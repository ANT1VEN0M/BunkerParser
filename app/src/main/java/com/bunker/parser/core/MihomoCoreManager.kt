package com.bunker.parser.core

import android.content.Context
import android.util.Base64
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
import java.net.URLDecoder
import kotlin.coroutines.resume

/** One embedded Mihomo instance checks the complete batch through native proxy adapters. */
object MihomoCoreManager {
    @Volatile private var ready = false
    @Volatile private var listenerMayBeRunning = false
    @Volatile private var lastFailure = ""
    private val names = HashMap<Int, String>()
    private val nativeActionMutex = Mutex()
    // Mihomo supports concurrent delay actions for different proxy names. Keep this bounded
    // to avoid a 7k-node feed being tested serially while still protecting the native bridge.
    private val testPermits = Semaphore(8)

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
                buildProxy(item, name)?.also { names[item.seq] = name }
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

    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
    private fun params(uri: String): Map<String, String> = uri.substringAfter("?", "").substringBefore("#")
        .split("&").mapNotNull { p ->
            val k = p.substringBefore("=", "").lowercase()
            if (k.isBlank()) null else k to try { URLDecoder.decode(p.substringAfter("=", ""), "UTF-8") } catch (_: Exception) { p.substringAfter("=", "") }
        }.toMap()
    private fun hp(value: String): Pair<String, Int> {
        val a = value.substringBefore("?").substringBefore("/")
        if (a.startsWith("[")) { val e = a.indexOf("]"); if (e > 0) return a.substring(1,e) to (a.substring(e+2).toIntOrNull() ?: 443) }
        return a.substringBeforeLast(":") to (a.substringAfterLast(":").toIntOrNull() ?: 443)
    }

    private fun buildProxy(item: CheckItem, name: String): String? {
        val uri = item.rawUri.substringBefore("#")
        val s = item.scheme.lowercase()
        val y = StringBuilder("  - name: ").appendLine(quote(name))
        when (s) {
            "vmess" -> {
                val b = uri.substringAfter("://").replace('-', '+').replace('_', '/')
                val decoded = try { String(Base64.decode(b + "=".repeat((4-b.length%4)%4), Base64.DEFAULT)) } catch (_: Exception) { return null }
                val j = try { JSONObject(decoded) } catch (_: Exception) { return null }
                val host = j.optString("add")
                if (host.isBlank()) return null
                y.appendLine("    type: vmess"); y.appendLine("    server: " + quote(host))
                y.appendLine("    port: " + j.optInt("port",443)); y.appendLine("    uuid: " + quote(j.optString("id")))
                y.appendLine("    alterId: " + j.optInt("aid",0)); y.appendLine("    cipher: " + quote(j.optString("scy","auto")))
                y.appendLine("    network: " + quote(j.optString("net","tcp")))
                if (j.optString("tls") == "tls") { y.appendLine("    tls: true"); y.appendLine("    servername: " + quote(j.optString("sni").ifBlank { host })) }
                if (j.optString("net") == "ws") { y.appendLine("    ws-opts:"); y.appendLine("      path: " + quote(j.optString("path","/"))) }
            }
            "vless", "trojan", "hysteria2", "hy2" -> {
                val rest = uri.substringAfter("://"); val auth = rest.substringBefore("@")
                val (host,port) = hp(rest.substringAfter("@","")); val q = params(uri)
                if (host.isBlank()) return null
                when (s) {
                    "vless" -> {
                        y.appendLine("    type: vless"); y.appendLine("    server: " + quote(host)); y.appendLine("    port: $port")
                        y.appendLine("    uuid: " + quote(URLDecoder.decode(auth,"UTF-8")))
                        y.appendLine("    network: " + quote(q["type"] ?: q["net"] ?: "tcp"))
                        if (q["security"] == "tls" || q["security"] == "reality") {
                            y.appendLine("    tls: true"); y.appendLine("    servername: " + quote(q["sni"] ?: host))
                            y.appendLine("    client-fingerprint: " + quote(q["fp"] ?: "chrome"))
                        }
                        if (!q["flow"].isNullOrBlank()) y.appendLine("    flow: " + quote(q["flow"]!!))
                        if (q["security"] == "reality") {
                            y.appendLine("    reality-opts:"); y.appendLine("      public-key: " + quote(q["pbk"] ?: q["publickey"] ?: ""))
                            y.appendLine("      short-id: " + quote(q["sid"] ?: q["shortid"] ?: ""))
                        }
                        if (q["type"] == "ws") { y.appendLine("    ws-opts:"); y.appendLine("      path: " + quote(q["path"] ?: "/")) }
                        if (q["type"] == "grpc") { y.appendLine("    grpc-opts:"); y.appendLine("      grpc-service-name: " + quote(q["servicename"] ?: "")) }
                    }
                    "trojan" -> {
                        y.appendLine("    type: trojan"); y.appendLine("    server: " + quote(host)); y.appendLine("    port: $port")
                        y.appendLine("    password: " + quote(URLDecoder.decode(auth,"UTF-8"))); y.appendLine("    sni: " + quote(q["sni"] ?: host))
                    }
                    else -> {
                        y.appendLine("    type: hysteria2"); y.appendLine("    server: " + quote(host)); y.appendLine("    port: $port")
                        y.appendLine("    password: " + quote(URLDecoder.decode(auth,"UTF-8"))); y.appendLine("    sni: " + quote(q["sni"] ?: host))
                        if (!q["obfs"].isNullOrBlank()) { y.appendLine("    obfs: " + quote(q["obfs"]!!)); y.appendLine("    obfs-password: " + quote(q["obfs-password"] ?: "")) }
                    }
                }
            }
            "ss" -> {
                val body = uri.substringAfter("://"); val user = body.substringBefore("@"); val (host,port) = hp(body.substringAfter("@",""))
                val credentials = try { String(Base64.decode(user,Base64.DEFAULT)).substringBefore("?") } catch (_: Exception) { user }
                if (!credentials.contains(":") || host.isBlank()) return null
                y.appendLine("    type: ss"); y.appendLine("    server: " + quote(host)); y.appendLine("    port: $port")
                y.appendLine("    cipher: " + quote(credentials.substringBefore(":"))); y.appendLine("    password: " + quote(credentials.substringAfter(":")))
            }
            else -> return null
        }
        return y.toString()
    }
}
