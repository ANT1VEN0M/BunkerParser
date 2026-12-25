package com.bunker.parser.core

import android.content.Context
import android.util.Log
import com.bunker.parser.core.DiagnosticLog
import com.bunker.parser.model.CheckItem
import io.github.oviron.libmihomo.Clash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** One embedded Mihomo instance checks the complete batch through native proxy adapters. */
object MihomoCoreManager {
    @Volatile private var ready = false
    @Volatile private var listenerMayBeRunning = false
    @Volatile private var lastFailure = ""
    private val names = ConcurrentHashMap<Int, String>()
    private val nativeActionMutex = Mutex()
    // Mihomo supports concurrent delay actions for different proxy names. Keep this bounded
    // to avoid a 7k-node feed being tested serially while still protecting the native bridge.
    private val testPermits = Semaphore(12)

    fun failureReason(): String = lastFailure.ifBlank { "причина не получена" }

    suspend fun prepare(context: Context, items: List<CheckItem>): Boolean = nativeActionMutex.withLock {
        withContext(Dispatchers.IO) {
        ready = false
        lastFailure = ""
        names.clear()
        DiagnosticLog.event("MIHOMO prepare | inputNodes=${items.size} nativeDir=${context.applicationInfo.nativeLibraryDir}")
        var stage = "загрузка native-библиотеки"

        fun fail(reason: String): Boolean {
            ready = false
            lastFailure = (stage + ": " + reason).take(200)
            DiagnosticLog.event("MIHOMO FAILED | $lastFailure")
            Log.e("BunkerParser/Mihomo", lastFailure)
            return false
        }

        try {
            Clash.load(context.applicationInfo.nativeLibraryDir)
            val loaded = Clash.isLoaded()
            val bridgeAbi = Clash.bridgeABI()
            DiagnosticLog.event("MIHOMO native loaded=$loaded bridgeABI=$bridgeAbi expectedABI=${Clash.EXPECTED_BRIDGE_ABI}")
            check(loaded) { "Clash.load не загрузил библиотеку" }
            check(bridgeAbi == Clash.EXPECTED_BRIDGE_ABI) { "несовместимый bridge ABI: $bridgeAbi" }

            stage = "подготовка прокси"
            val proxies = items.mapNotNull { item ->
                val name = "BK_" + item.seq
                runCatching { buildProxy(item, name) }.getOrNull()?.also { names[item.seq] = name }
            }
            DiagnosticLog.event("MIHOMO proxy conversion | accepted=${proxies.size} input=${items.size}")
            if (proxies.isEmpty()) return@withContext fail("нет поддерживаемых конфигураций в партии")

            stage = "запись конфига"
            val home = File(context.filesDir, "mihomo-check").apply {
                check(exists() || mkdirs()) { "не удалось создать рабочую папку" }
            }
            val configFile = File(home, "config.yaml")
            configFile.writeText(buildString {
                appendLine("mixed-port: 17891")
                appendLine("allow-lan: false")
                appendLine("bind-address: 127.0.0.1")
                appendLine("mode: rule")
                appendLine("log-level: silent")
                appendLine("ipv6: false")
                appendLine("proxies:")
                proxies.forEach { append(it) }
                appendLine("rules:")
                appendLine("  - MATCH,DIRECT")
            })

            stage = "проверка YAML"
            val validationRaw = withTimeout(10_000) {
                suspendCancellableCoroutine<String?> { c ->
                    val action = JSONObject()
                        .put("id", "bk-validate-" + System.nanoTime())
                        .put("method", "validateConfig")
                        .put("data", configFile.absolutePath)
                        .toString()
                    Clash.invokeAction(action) { raw ->
                        if (c.isActive) c.resume(raw)
                    }
                }
            }
            val validation = JSONObject(validationRaw.orEmpty())
            DiagnosticLog.event("MIHOMO YAML validation | code=${validation.optInt("code", -1)} response=${validation.optString("data").take(300)}")
            if (validation.optInt("code", -1) != 0) {
                return@withContext fail(validation.optString("data").ifBlank { "не удалось проверить YAML" })
            }
            val validationError = validation.optString("data")
            if (validationError.isNotBlank()) return@withContext fail(validationError)

            stage = "запуск и применение конфига"
            val init = JSONObject().put("home-dir", home.absolutePath)
                .put("version", android.os.Build.VERSION.SDK_INT).toString()
            listenerMayBeRunning = true
            val setupStarted = System.currentTimeMillis()
            DiagnosticLog.event("MIHOMO quickSetup begin | home=${home.absolutePath}")
            val error = withTimeout(60_000) {
                suspendCancellableCoroutine<String?> { c ->
                    Clash.quickSetup(init, "{}") { result ->
                        if (c.isActive) c.resume(result)
                    }
                }
            }
            DiagnosticLog.event("MIHOMO quickSetup end | elapsed=${System.currentTimeMillis() - setupStarted}ms error=${error.orEmpty().take(300)}")
            if (error == null) return@withContext fail("quickSetup вернул пустой ответ")
            if (error.isNotBlank()) return@withContext fail(error)

            ready = true
            lastFailure = ""
            DiagnosticLog.event("MIHOMO ready | proxies=${proxies.size}")
            true
        } catch (e: TimeoutCancellationException) {
            fail("тайм-аут")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            fail(e.javaClass.simpleName + ": " + (e.message ?: "без описания"))
        }
        }
    }

    suspend fun test(item: CheckItem, checks: List<Pair<String, String>>, requiredSuccesses: Int = checks.size): Map<String, Long> = testPermits.withPermit {
        if (!ready || checks.isEmpty()) return@withPermit emptyMap()
        val proxy = names[item.seq] ?: return@withPermit emptyMap()
        val testStarted = System.currentTimeMillis()
        val passed = linkedMapOf<String, Long>()
        val required = requiredSuccesses.coerceIn(1, checks.size)

        suspend fun probe(tag: String, url: String): Pair<String, Long> {
            val delay = try {
                withTimeout(5_500) {
                    suspendCancellableCoroutine<Long> { c ->
                        val data = JSONObject().put("proxy-name", proxy).put("test-url", url).put("timeout", 4500)
                        val action = JSONObject().put("id", "bk-" + System.nanoTime())
                            .put("method", "testDelay").put("data", data.toString()).toString()
                        try {
                            Clash.invokeAction(action) { raw ->
                                if (!c.isActive) return@invokeAction
                                val ms = try {
                                    val obj = JSONObject(raw.orEmpty())
                                    if (obj.optInt("code", -1) == 0) (obj.opt("data") as? Number)?.toLong() ?: -1L else -1L
                                } catch (_: Exception) { -1L }
                                c.resume(ms)
                            }
                        } catch (_: Throwable) { if (c.isActive) c.resume(-1L) }
                    }
                }
            } catch (_: Throwable) { -1L }
            return tag to delay
        }

        // Preserve the fast path: most nodes pass the first service immediately.
        // If it fails (or more services are required), probe the remaining URLs
        // concurrently instead of adding up three or four native 4.5s timeouts.
        val first = checks.firstOrNull()
        if (first != null) {
            val (tag, delay) = probe(first.first, first.second)
            if (delay > 0) passed[tag] = delay
        }
        if (passed.size < required && checks.size > 1) {
            val remaining = checks.drop(if (first == null) 0 else 1)
            val results = coroutineScope {
                remaining.map { (tag, url) -> async(Dispatchers.IO) { probe(tag, url) } }.awaitAll()
            }
            for ((tag, delay) in results) if (delay > 0) passed[tag] = delay
        }

        val elapsed = System.currentTimeMillis() - testStarted
        if (elapsed >= 3000L || passed.isEmpty()) {
            DiagnosticLog.event("MIHOMO test | ${item.scheme} ${item.host}:${item.port} | services=${passed.keys.joinToString(",").ifBlank { "-" }} | required=$required | parallelFallback=${checks.size - 1} | elapsed=${elapsed}ms")
        }
        passed
    }

    suspend fun stopAndWait() = nativeActionMutex.withLock {
        if (listenerMayBeRunning && Clash.isLoaded()) {
            try {
                withTimeout(3_000) {
                    suspendCancellableCoroutine<Unit> { c ->
                        val action = JSONObject().put("id", "bk-stop-" + System.nanoTime())
                            .put("method", "stopListener").put("data", "").toString()
                        Clash.invokeAction(action) {
                            listenerMayBeRunning = false
                            if (c.isActive) c.resume(Unit)
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                Log.w("BunkerParser/Mihomo", "stopListener did not confirm shutdown")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                Log.w("BunkerParser/Mihomo", "stopListener action failed")
            }
        }
        ready = false
        names.clear()
        DiagnosticLog.event("MIHOMO listener stopped/reset")
    }

    internal fun quote(s: String): String = buildString {
        append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }

    private fun line(y: StringBuilder, indent: Int, key: String, value: String) {
        y.append(" ".repeat(indent)).append(key).append(": ").append(quote(value)).append('\n')
    }

    private fun lineBool(y: StringBuilder, indent: Int, key: String, value: Boolean) {
        y.append(" ".repeat(indent)).append(key).append(": ").append(if (value) "true" else "false").append('\n')
    }

    private fun lineInt(y: StringBuilder, indent: Int, key: String, value: Int) {
        y.append(" ".repeat(indent)).append(key).append(": ").append(value).append('\n')
    }

    private fun lineList(y: StringBuilder, indent: Int, key: String, values: String) {
        val items = values.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return
        y.append(" ".repeat(indent)).append(key).append(":\n")
        items.forEach { item ->
            y.append(" ".repeat(indent + 2)).append("- ").append(quote(item)).append('\n')
        }
    }

    private fun lineListItem(y: StringBuilder, indent: Int, value: String) {
        y.append(" ".repeat(indent)).append("- ").append(quote(value)).append('\n')
    }

    private fun lineMap(y: StringBuilder, indent: Int, key: String, values: List<Pair<String, String>>) {
        if (values.isEmpty()) return
        y.append(" ".repeat(indent)).append(key).append(":\n")
        values.forEach { (k, v) -> line(y, indent + 2, k, v) }
    }

    private fun wsOptions(y: StringBuilder, spec: ProxySpec) {
        y.append("    ws-opts:\n")
        line(y, 6, "path", spec.path.ifBlank { "/" })
        val host = spec.hostHeader.ifBlank { spec.sni }
        if (host.isNotBlank()) {
            y.append("      headers:\n")
            line(y, 8, "Host", host)
        }
        if (spec.network == "httpupgrade") lineBool(y, 6, "v2ray-http-upgrade", true)
    }

    private fun alpnList(y: StringBuilder, spec: ProxySpec) {
        if (spec.alpn.isNotBlank()) lineList(y, 4, "alpn", spec.alpn)
    }

    private fun speedValue(raw: String, default: String): String {
        val value = raw.trim().ifBlank { return default }
        return if (value.any { it.isLetter() }) value else "$value Mbps"
    }

    internal fun buildProxy(item: CheckItem, name: String): String? {
        val spec = ProtocolUtils.parseProxySpec(item.rawUri) ?: return null
        return buildProxy(spec, name)
    }

    internal fun buildProxy(spec: ProxySpec, name: String): String? {
        if (spec.host.isBlank() || spec.port !in 1..65535) return null
        val y = StringBuilder()
        y.append("  - name: ").append(quote(name)).append('\n')
        y.append("    type: ").append(spec.type).append('\n')
        line(y, 4, "server", spec.host)
        lineInt(y, 4, "port", spec.port)

        fun yamlNetwork(raw: String): String? = when (raw.trim().lowercase()) {
            "", "tcp", "raw" -> "tcp"
            "ws", "websocket" -> "ws"
            "httpupgrade" -> "ws"
            "grpc", "gun" -> "grpc"
            "xhttp", "splithttp" -> "xhttp"
            "h2" -> "h2"
            "http" -> "http"
            else -> null
        }

        when (spec.type) {
            "vless" -> {
                if (spec.uuid.isBlank()) return null
                line(y, 4, "uuid", spec.uuid)
                lineBool(y, 4, "udp", true)
                val network = spec.network.ifBlank { "tcp" }
                val net = yamlNetwork(network) ?: return null
                if (spec.security == "tls" || spec.security == "reality") {
                    lineBool(y, 4, "tls", true)
                    line(y, 4, "servername", spec.sni.ifBlank { spec.hostHeader }.ifBlank { spec.host })
                    val fp = spec.fingerprint.ifBlank { if (spec.security == "reality") "chrome" else "" }
                    if (fp.isNotBlank()) line(y, 4, "client-fingerprint", fp)
                    if (spec.security == "reality") {
                        lineMap(y, 4, "reality-opts", listOf(
                            "public-key" to spec.publicKey,
                            "short-id" to spec.shortId
                        ).filter { it.second.isNotBlank() })
                    }
                }
                if (spec.flow.isNotBlank()) line(y, 4, "flow", spec.flow)
                if (spec.encryption.isNotBlank() && spec.encryption != "none") line(y, 4, "encryption", spec.encryption)
                if (spec.allowInsecure) lineBool(y, 4, "skip-cert-verify", true)
                alpnList(y, spec)
                line(y, 4, "network", net)
                when (net) {
                    "ws" -> wsOptions(y, spec)
                    "grpc" -> {
                        y.append("    grpc-opts:\n")
                        line(y, 6, "grpc-service-name", spec.serviceName.ifBlank { spec.path })
                    }
                    "xhttp" -> {
                        y.append("    xhttp-opts:\n")
                        line(y, 6, "path", spec.path.ifBlank { "/" })
                        val host = spec.hostHeader.ifBlank { spec.sni }
                        if (host.isNotBlank()) line(y, 6, "host", host)
                        if (spec.mode.isNotBlank()) line(y, 6, "mode", spec.mode)
                    }
                    "h2" -> {
                        y.append("    h2-opts:\n")
                        val host = spec.hostHeader.ifBlank { spec.sni }
                        if (host.isNotBlank()) {
                            y.append("      host:\n")
                            lineListItem(y, 8, host)
                        }
                        line(y, 6, "path", spec.path.ifBlank { "/" })
                    }
                    "http" -> {
                        y.append("    http-opts:\n")
                        y.append("      method: \"GET\"\n")
                        y.append("      path:\n")
                        lineListItem(y, 8, spec.path.ifBlank { "/" })
                        val host = spec.hostHeader.ifBlank { spec.sni }
                        if (host.isNotBlank()) {
                            y.append("      headers:\n")
                            y.append("        Host:\n")
                            lineListItem(y, 10, host)
                        }
                    }
                }
            }
            "vmess" -> {
                if (spec.uuid.isBlank()) return null
                val net = yamlNetwork(spec.network.ifBlank { "tcp" }) ?: return null
                if (net !in setOf("tcp", "ws", "grpc", "h2", "http")) return null
                line(y, 4, "uuid", spec.uuid)
                lineInt(y, 4, "alterId", spec.alterId)
                line(y, 4, "cipher", spec.cipher.ifBlank { "auto" })
                lineBool(y, 4, "udp", true)
                if (spec.security == "tls" || spec.security == "reality") {
                    lineBool(y, 4, "tls", true)
                    line(y, 4, "servername", spec.sni.ifBlank { spec.hostHeader }.ifBlank { spec.host })
                    val fp = spec.fingerprint.ifBlank { if (spec.security == "reality") "chrome" else "" }
                    if (fp.isNotBlank()) line(y, 4, "client-fingerprint", fp)
                    if (spec.security == "reality") {
                        lineMap(y, 4, "reality-opts", listOf(
                            "public-key" to spec.publicKey,
                            "short-id" to spec.shortId
                        ).filter { it.second.isNotBlank() })
                    }
                }
                if (spec.allowInsecure) lineBool(y, 4, "skip-cert-verify", true)
                alpnList(y, spec)
                line(y, 4, "network", net)
                when (net) {
                    "ws" -> wsOptions(y, spec)
                    "grpc" -> {
                        y.append("    grpc-opts:\n")
                        line(y, 6, "grpc-service-name", spec.serviceName.ifBlank { spec.path })
                    }
                    "h2" -> {
                        y.append("    h2-opts:\n")
                        val host = spec.hostHeader.ifBlank { spec.sni }
                        if (host.isNotBlank()) {
                            y.append("      host:\n")
                            lineListItem(y, 8, host)
                        }
                        line(y, 6, "path", spec.path.ifBlank { "/" })
                    }
                    "http" -> {
                        y.append("    http-opts:\n")
                        y.append("      method: \"GET\"\n")
                        y.append("      path:\n")
                        lineListItem(y, 8, spec.path.ifBlank { "/" })
                        val host = spec.hostHeader.ifBlank { spec.sni }
                        if (host.isNotBlank()) {
                            y.append("      headers:\n")
                            y.append("        Host:\n")
                            lineListItem(y, 10, host)
                        }
                    }
                }
            }
            "trojan" -> {
                if (spec.password.isBlank()) return null
                val net = yamlNetwork(spec.network.ifBlank { "tcp" }) ?: return null
                if (net !in setOf("tcp", "ws", "grpc")) return null
                line(y, 4, "password", spec.password)
                line(y, 4, "sni", spec.sni.ifBlank { spec.hostHeader }.ifBlank { spec.host })
                lineBool(y, 4, "udp", true)
                if (spec.allowInsecure) lineBool(y, 4, "skip-cert-verify", true)
                val fp = spec.fingerprint.ifBlank { if (spec.security == "reality") "chrome" else "" }
                if (fp.isNotBlank()) line(y, 4, "client-fingerprint", fp)
                if (spec.security == "reality") {
                    lineMap(y, 4, "reality-opts", listOf(
                        "public-key" to spec.publicKey,
                        "short-id" to spec.shortId
                    ).filter { it.second.isNotBlank() })
                }
                alpnList(y, spec)
                line(y, 4, "network", net)
                when (net) {
                    "ws" -> wsOptions(y, spec)
                    "grpc" -> {
                        y.append("    grpc-opts:\n")
                        line(y, 6, "grpc-service-name", spec.serviceName.ifBlank { spec.path })
                    }
                }
            }
            "ss" -> {
                if (spec.method.isBlank()) return null
                line(y, 4, "cipher", spec.method)
                line(y, 4, "password", spec.password)
                lineBool(y, 4, "udp", true)
            }
            "hysteria2" -> {
                if (spec.password.isNotBlank()) line(y, 4, "password", spec.password)
                line(y, 4, "sni", spec.sni.ifBlank { spec.host })
                if (spec.allowInsecure) lineBool(y, 4, "skip-cert-verify", true)
                alpnList(y, spec)
                if (spec.obfs.isNotBlank()) {
                    line(y, 4, "obfs", spec.obfs)
                    if (spec.obfsPassword.isNotBlank()) line(y, 4, "obfs-password", spec.obfsPassword)
                }
                if (spec.up.isNotBlank()) line(y, 4, "up", speedValue(spec.up, "10 Mbps"))
                if (spec.down.isNotBlank()) line(y, 4, "down", speedValue(spec.down, "50 Mbps"))
            }
            "hysteria" -> {
                line(y, 4, "protocol", spec.protocol.ifBlank { "udp" })
                line(y, 4, "up", speedValue(spec.up, "10 Mbps"))
                line(y, 4, "down", speedValue(spec.down, "50 Mbps"))
                if (spec.authStr.isNotBlank()) line(y, 4, "auth-str", spec.authStr)
                if (spec.obfsPassword.isNotBlank()) line(y, 4, "obfs", spec.obfsPassword)
                else if (spec.obfs.isNotBlank() && spec.obfs != "xplus") line(y, 4, "obfs", spec.obfs)
                line(y, 4, "sni", spec.sni.ifBlank { spec.host })
                if (spec.allowInsecure) lineBool(y, 4, "skip-cert-verify", true)
                alpnList(y, spec)
            }
            "tuic" -> {
                if (spec.uuid.isNotBlank()) {
                    line(y, 4, "uuid", spec.uuid)
                    if (spec.password.isNotBlank()) line(y, 4, "password", spec.password)
                } else if (spec.token.isNotBlank()) {
                    line(y, 4, "token", spec.token)
                } else return null
                line(y, 4, "sni", spec.sni.ifBlank { spec.host })
                if (spec.allowInsecure) lineBool(y, 4, "skip-cert-verify", true)
                alpnList(y, spec)
                if (spec.protocol.isNotBlank()) line(y, 4, "congestion-controller", spec.protocol)
                if (spec.mode.isNotBlank()) line(y, 4, "udp-relay-mode", spec.mode)
                if (spec.headerType.equals("true", true)) lineBool(y, 4, "disable-sni", true)
            }
            "anytls" -> {
                if (spec.password.isBlank()) return null
                line(y, 4, "password", spec.password)
                line(y, 4, "sni", spec.sni.ifBlank { spec.host })
                lineBool(y, 4, "udp", true)
                if (spec.allowInsecure) lineBool(y, 4, "skip-cert-verify", true)
                alpnList(y, spec)
                if (spec.fingerprint.isNotBlank()) line(y, 4, "client-fingerprint", spec.fingerprint)
            }
            else -> return null
        }
        return y.toString()
    }
}
