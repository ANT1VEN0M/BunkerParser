package com.bunker.parser.core

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.oviron.libmihomo.Clash
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

data class MihomoNodeResult(
    val index: Int,
    val delays: Map<String, Long>
)

/**
 * Runs mihomo in-process and tests a batch of proxy nodes through native url-test groups.
 * The checker does not create a VPN/TUN interface: mihomo opens outbound connections
 * directly from the app process, so the existing Xray VPN/client state is untouched.
 */
object MihomoNativeManager {
    private const val TAG = "BunkerMihomo"
    private const val BATCH_SIZE = 100
    private val gson = com.google.gson.Gson()

    private data class Service(val tag: String, val url: String, val expectedStatus: String)

    suspend fun checkAll(
        context: Context,
        items: List<com.bunker.parser.model.CheckItem>,
        mode: com.bunker.parser.model.ParseMode,
        timeoutMs: Int,
        beforeBatch: suspend () -> Unit,
        onBatch: (List<MihomoNodeResult>, Int) -> Unit
    ) {
        ensureLoaded(context)
        val services = if (mode == com.bunker.parser.model.ParseMode.BS) {
            listOf(
                Service("YA", "https://ya.ru/", "200-399"),
                Service("VK", "https://vk.com/robots.txt", "200-399"),
                Service("TG", "https://web.telegram.org/", "200-399"),
                Service("204", "https://www.gstatic.com/generate_204", "204")
            )
        } else {
            listOf(
                Service("YT", "https://www.youtube.com/generate_204", "204"),
                Service("TG", "https://web.telegram.org/", "200-399"),
                Service("GPT", "https://chatgpt.com/", "200-399"),
                Service("GEM", "https://gemini.google.com/", "200-399")
            )
        }

        val home = File(context.filesDir, "mihomo_checker").apply { mkdirs() }
        var completed = 0
        items.chunked(BATCH_SIZE).forEachIndexed { batchIndex, batch ->
            beforeBatch()
            val excludedIndices = mutableSetOf<Int>()
            var validIndices: List<Int> = emptyList()
            val initJson = JsonObject().apply {
                addProperty("home-dir", home.absolutePath)
                addProperty("version", Build.VERSION.SDK_INT)
            }
            val setupJson = JsonObject().apply {
                add("selected-map", JsonObject())
            }

            // Mihomo rejects the entire profile when a single proxy entry is malformed.
            // Its error identifies the proxy ordinal ("proxy 13: ss"). Remove only that
            // source node, rebuild the profile and retry so the rest of the batch survives.
            var setupError: String? = null
            var attempts = 0
            do {
                val built = buildProfile(batch, services, excludedIndices)
                val yaml = built.first
                validIndices = built.second
                File(home, "config.yaml").writeText(yaml, Charsets.UTF_8)
                setupError = quickSetup(initJson.toString(), setupJson.toString())
                if (setupError.isNullOrBlank()) break

                val proxyOrdinal = Regex("""proxy\\s+(\\d+)\\s*:""")
                    .find(setupError.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
                val badSourceIndex = proxyOrdinal?.let { validIndices.getOrNull(it - 1) }
                if (badSourceIndex == null || !excludedIndices.add(badSourceIndex)) {
                    throw IllegalStateException("Mihomo не загрузил профиль: $setupError")
                }
                Log.w(TAG, "Mihomo rejected proxy #$proxyOrdinal in batch $batchIndex; skipping source index $badSourceIndex")
                attempts++
            } while (attempts <= batch.size)

            if (!setupError.isNullOrBlank()) {
                throw IllegalStateException("Mihomo не загрузил профиль после исключения некорректных узлов: $setupError")
            }

            val byNode = validIndices.associateWith { mutableMapOf<String, Long>() }
            // Test every service with its own URL. A single shared test-url made all
            // groups probe the first service and could mark blocked services as working.
            services.forEachIndexed { serviceIndex, service ->
                val payload = JsonObject().apply {
                    add("group-names", JsonArray().apply { add("BUNKER-SVC-$serviceIndex") })
                    addProperty("test-url", service.url)
                    addProperty("timeout", timeoutMs.coerceIn(1500, 10000))
                }
                val raw = invokeAction(
                    JsonObject().apply {
                        addProperty("id", "bunker-check-$batchIndex-$serviceIndex")
                        addProperty("method", "testGroups")
                        addProperty("data", payload.toString())
                    }.toString()
                )
                val root = JsonParser.parseString(raw).asJsonObject
                if (root.get("code")?.asInt != 0) {
                    Log.w(TAG, "Mihomo service test failed for ${service.tag}: ${root.get("data")}")
                    return@forEachIndexed
                }
                val delaysJson = root.get("data")?.asString.orEmpty()
                if (delaysJson.isBlank()) return@forEachIndexed
                val delayRows = gson.fromJson(delaysJson, Array<DelayRow>::class.java).toList()
                delayRows.forEach { row ->
                    val nodeIndex = row.name.removePrefix("BK-").toIntOrNull()?.minus(1)
                    if (nodeIndex != null && nodeIndex in batch.indices && row.value > 0) {
                        byNode[nodeIndex]?.set(service.tag, row.value.toLong())
                    }
                }
            }
            val results = batch.indices.map { localIndex ->
                MihomoNodeResult(
                    index = completed + localIndex,
                    delays = byNode[localIndex].orEmpty()
                )
            }
            completed += batch.size
            onBatch(results, completed)
        }
    }

    private data class DelayRow(
        val name: String = "",
        val url: String = "",
        val value: Int = -1
    )

    private suspend fun ensureLoaded(context: Context) {
        if (!Clash.isLoaded()) {
            synchronized(this) {
                if (!Clash.isLoaded()) Clash.load(context.applicationInfo.nativeLibraryDir)
            }
        }
        check(Clash.bridgeABI() == Clash.EXPECTED_BRIDGE_ABI) {
            "Несовместимая версия Mihomo JNI"
        }
    }

    private suspend fun quickSetup(initJson: String, setupJson: String): String? =
        suspendCancellableCoroutine { continuation ->
            try {
                Clash.quickSetup(initJson, setupJson) { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
            } catch (error: Throwable) {
                if (continuation.isActive) continuation.resume(error.message ?: "ошибка запуска")
            }
        }

    private suspend fun invokeAction(action: String): String =
        suspendCancellableCoroutine { continuation ->
            try {
                Clash.invokeAction(action) { result ->
                    if (continuation.isActive) continuation.resume(result.orEmpty())
                }
            } catch (error: Throwable) {
                if (continuation.isActive) {
                    val failed = JsonObject().apply {
                        addProperty("code", -1)
                        addProperty("data", error.message ?: "ошибка вызова Mihomo")
                    }
                    continuation.resume(failed.toString())
                }
            }
        }

    private fun buildProfile(
        items: List<com.bunker.parser.model.CheckItem>,
        services: List<Service>,
        excludedIndices: Set<Int> = emptySet()
    ): Pair<String, List<Int>> {
        val validIndices = mutableListOf<Int>()
        val proxies = mutableListOf<String>()
        items.forEachIndexed { index, item ->
            if (index in excludedIndices) return@forEachIndexed
            val tag = "BK-%05d".format(Locale.US, index + 1)
            val yaml = proxyYaml(item.rawUri, tag)
            if (yaml != null) {
                validIndices += index
                proxies += yaml
            }
        }
        require(proxies.isNotEmpty()) { "В этой пачке нет конфигов, поддерживаемых Mihomo" }
        val names = validIndices.map { "BK-%05d".format(Locale.US, it + 1) }
        val groups = services.mapIndexed { index, service ->
            """
- name: 'BUNKER-SVC-$index'
  type: url-test
  url: '${service.url}'
  interval: 3600
  tolerance: 0
  lazy: false
  expected-status: '${service.expectedStatus}'
  proxies:
${names.joinToString("\n") { "    - '$it'" }}
""".trim()
        }
        val profile = buildString {
            appendLine("mixed-port: 0")
            appendLine("allow-lan: false")
            appendLine("mode: global")
            appendLine("log-level: silent")
            appendLine("ipv6: false")
            appendLine("unified-delay: true")
            appendLine("find-process-mode: off")
            appendLine("proxies:")
            proxies.forEach { appendLine(it) }
            appendLine("proxy-groups:")
            groups.forEach { appendLine(it) }
        }
        return profile to validIndices
    }

    private fun proxyYaml(uri: String, tag: String): String? {
        return try {
            val config = XrayConfigBuilder.buildConfig(uri) ?: return null
            val root = JsonParser.parseString(config).asJsonObject
            // Go's YAML parser rejects control characters even when JSON-escaped in YAML.
            // Skip the affected node so one malformed credential/path cannot abort a batch.
            if (containsYamlControl(root)) {
                Log.w(TAG, "Skipping Mihomo URI containing YAML-forbidden control characters")
                return null
            }
            val outbound = root.getAsJsonArray("outbounds").first().asJsonObject
            val protocol = outbound.get("protocol").asString.lowercase()
            val settings = outbound.getAsJsonObject("settings")
            val stream = outbound.getAsJsonObject("streamSettings")
            val lines = mutableListOf<String>()
            fun put(key: String, value: String?) {
                if (!value.isNullOrBlank()) lines += "  $key: ${quote(value)}"
            }
            val isHy2 = protocol == "hysteria"
            if (isHy2) {
                val server = settings
                put("name", tag)
                put("type", "hysteria2")
                put("server", server.get("address")?.asString)
                lines += "  port: ${server.get("port")?.asInt ?: return null}"
                val hy = stream.getAsJsonObject("hysteriaSettings")
                put("password", hy.get("auth")?.asString)
                val tls = stream.getAsJsonObject("tlsSettings")
                put("sni", tls.get("serverName")?.asString)
                lines += "  skip-cert-verify: true"
            } else {
                val server: JsonObject
                val user: JsonObject?
                when (protocol) {
                    "vless", "vmess" -> {
                        server = settings.getAsJsonArray("vnext")[0].asJsonObject
                        user = server.getAsJsonArray("users")[0].asJsonObject
                    }
                    "trojan", "shadowsocks" -> {
                        server = settings.getAsJsonArray("servers")[0].asJsonObject
                        user = null
                    }
                    else -> return null
                }
                put("name", tag)
                put("type", if (protocol == "shadowsocks") "ss" else protocol)
                put("server", server.get("address")?.asString)
                lines += "  port: ${server.get("port")?.asInt ?: return null}"
                when (protocol) {
                    "vless" -> {
                        put("uuid", user?.get("id")?.asString)
                        put("encryption", user?.get("encryption")?.asString ?: "none")
                        put("flow", user?.get("flow")?.asString)
                    }
                    "vmess" -> {
                        put("uuid", user?.get("id")?.asString)
                        lines += "  alterId: ${user?.get("alterId")?.asInt ?: 0}"
                        put("cipher", user?.get("security")?.asString ?: "auto")
                    }
                    "trojan" -> put("password", server.get("password")?.asString)
                    "shadowsocks" -> {
                        put("cipher", server.get("method")?.asString)
                        put("password", server.get("password")?.asString)
                    }
                }
                lines += "  udp: true"
                val network = stream.get("network")?.asString ?: "tcp"
                if (network != "tcp") put("network", network)
                val security = stream.get("security")?.asString
                if (security == "tls" || security == "reality") {
                    lines += "  tls: true"
                    val tls = stream.getAsJsonObject("tlsSettings")
                    val reality = stream.getAsJsonObject("realitySettings")
                    put("servername", tls?.get("serverName")?.asString ?: reality?.get("serverName")?.asString)
                    put("client-fingerprint", tls?.get("fingerprint")?.asString ?: reality?.get("fingerprint")?.asString)
                    lines += "  skip-cert-verify: true"
                    if (security == "reality" && reality != null) {
                        lines += "  reality-opts:"
                        putNested(lines, "public-key", reality.get("publicKey")?.asString)
                        putNested(lines, "short-id", reality.get("shortId")?.asString)
                    }
                }
                when (network) {
                    "ws" -> {
                        val ws = stream.getAsJsonObject("wsSettings")
                        lines += "  ws-opts:"
                        putNested(lines, "path", ws?.get("path")?.asString ?: "/")
                        val host = ws?.getAsJsonObject("headers")?.get("Host")?.asString
                        if (!host.isNullOrBlank()) {
                            lines += "    headers:"
                            lines += "      Host: ${quote(host)}"
                        }
                    }
                    "grpc" -> {
                        val grpc = stream.getAsJsonObject("grpcSettings")
                        lines += "  grpc-opts:"
                        putNested(lines, "grpc-service-name", grpc?.get("serviceName")?.asString)
                    }
                    "httpupgrade" -> {
                        val hu = stream.getAsJsonObject("httpupgradeSettings")
                        lines += "  http-upgrade-opts:"
                        putNested(lines, "path", hu?.get("path")?.asString ?: "/")
                        putNested(lines, "host", hu?.get("host")?.asString)
                    }
                    "xhttp" -> {
                        val xhttp = stream.getAsJsonObject("xhttpSettings")
                        lines += "  xhttp-opts:"
                        putNested(lines, "path", xhttp?.get("path")?.asString ?: "/")
                        putNested(lines, "mode", xhttp?.get("mode")?.asString)
                        putNested(lines, "host", xhttp?.get("host")?.asString)
                    }
                }
            }
            lines.joinToString("\n").let { "- name: ${quote(tag)}\n" + it.lines().drop(1).joinToString("\n") }
        } catch (error: Throwable) {
            Log.w(TAG, "Skipping unsupported Mihomo URI", error)
            null
        }
    }

    private fun containsYamlControl(element: com.google.gson.JsonElement): Boolean {
        return when {
            element.isJsonObject -> element.asJsonObject.entrySet().any { containsYamlControl(it.value) }
            element.isJsonArray -> element.asJsonArray.any { containsYamlControl(it) }
            element.isJsonPrimitive && element.asJsonPrimitive.isString ->
                element.asString.any { ch -> ch.code < 0x20 || ch.code in 0x7f..0x9f }
            else -> false
        }
    }

    private fun putNested(lines: MutableList<String>, key: String, value: String?) {
        if (!value.isNullOrBlank()) lines += "    $key: ${quote(value)}"
    }

    // JSON string escaping is valid YAML double-quoted scalar syntax and safely escapes tabs, CR/LF and other control characters.
    private fun quote(value: String): String = gson.toJson(value)
}
