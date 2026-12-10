package com.bunker.parser.core

import android.util.Base64
import com.google.gson.JsonObject
import java.net.URLEncoder

/**
 * Extracts Mihomo's inline proxies from YAML without requiring a full YAML runtime.
 * Supports the common VLESS, VMess, Trojan and Shadowsocks fields used by subscriptions.
 */
object MihomoYamlParser {
    fun extract(text: String): List<Pair<Int, String>> {
        val lines = text.lines()
        val result = mutableListOf<Pair<Int, String>>()
        var inProxies = false
        var sectionIndent = -1
        var block = mutableListOf<Pair<Int, String>>()

        fun flush() {
            if (block.isEmpty()) return
            val startLine = block.first().first
            val raw = block.joinToString("\n") { it.second }
            buildUri(raw)?.let { result.add(startLine to it) }
            block = mutableListOf()
        }

        lines.forEachIndexed { index, line ->
            val trimmed = line.trim()
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            if (!inProxies) {
                if (trimmed == "proxies:" || trimmed.startsWith("proxies: #")) {
                    inProxies = true
                    sectionIndent = indent
                }
                return@forEachIndexed
            }

            if (trimmed.isNotEmpty() && !trimmed.startsWith("#") &&
                indent <= sectionIndent && !trimmed.startsWith("-")) {
                flush()
                inProxies = false
                return@forEachIndexed
            }

            if (trimmed.startsWith("- ")) {
                flush()
                block.add(index + 1 to line.trimEnd().removePrefix(line.takeWhile { it.isWhitespace() } + "- ").trimStart())
            } else if (block.isNotEmpty() && trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                block.add(index + 1 to line.trimEnd())
            }
        }
        flush()
        return result
    }

    private fun buildUri(raw: String): String? {
        val type = scalar(raw, "type")?.lowercase() ?: return null
        val server = scalar(raw, "server")?.trim()?.trim('"', '\'')?.takeIf { it.isNotBlank() } ?: return null
        val port = scalar(raw, "port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null

        val query = linkedMapOf<String, String>()
        fun put(key: String, value: String?) { if (!value.isNullOrBlank()) query[key] = value }

        val network = scalar(raw, "network") ?: "tcp"
        val tlsEnabled = scalar(raw, "tls")?.toBooleanStrictOrNull() ?: false
        val sni = scalar(raw, "servername") ?: scalar(raw, "sni")
        val fp = scalar(raw, "client-fingerprint")
        val wsPath = nestedScalar(raw, "ws-opts", "path")
        val wsHost = nestedScalar(raw, "ws-opts", "headers", "Host")
        val grpcService = nestedScalar(raw, "grpc-opts", "grpc-service-name")
        val realityKey = nestedScalar(raw, "reality-opts", "public-key")
        val realitySid = nestedScalar(raw, "reality-opts", "short-id")
        val flow = scalar(raw, "flow")

        when (type) {
            "vless" -> {
                val id = scalar(raw, "uuid") ?: return null
                put("type", network)
                if (tlsEnabled || realityKey != null) put("security", if (realityKey != null) "reality" else "tls")
                put("sni", sni)
                put("fp", fp)
                put("flow", flow)
                put("path", wsPath)
                put("host", wsHost)
                put("serviceName", grpcService)
                put("pbk", realityKey)
                put("sid", realitySid)
                val q = queryString(query)
                return "vless://$id@$server:$port?$q"
            }
            "vmess" -> {
                val id = scalar(raw, "uuid") ?: return null
                val obj = JsonObject().apply {
                    addProperty("v", "2")
                    addProperty("ps", scalar(raw, "name") ?: "Mihomo")
                    addProperty("add", server)
                    addProperty("port", port.toString())
                    addProperty("id", id)
                    addProperty("aid", scalar(raw, "alterId") ?: "0")
                    addProperty("scy", scalar(raw, "cipher") ?: "auto")
                    addProperty("net", network)
                    addProperty("tls", if (tlsEnabled) "tls" else "")
                    addProperty("sni", sni ?: "")
                    addProperty("host", wsHost ?: "")
                    addProperty("path", wsPath ?: "")
                }
                val encoded = Base64.encodeToString(obj.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                return "vmess://$encoded"
            }
            "trojan" -> {
                val password = scalar(raw, "password") ?: return null
                put("type", network)
                put("security", if (tlsEnabled) "tls" else "none")
                put("sni", sni)
                put("fp", fp)
                put("path", wsPath)
                put("host", wsHost)
                put("serviceName", grpcService)
                return "trojan://${enc(password)}@$server:$port?${queryString(query)}"
            }
            "ss" -> {
                val cipher = scalar(raw, "cipher") ?: return null
                val password = scalar(raw, "password") ?: return null
                val credentials = Base64.encodeToString("$cipher:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                return "ss://$credentials@$server:$port"
            }
            "hysteria2", "hy2" -> {
                val password = scalar(raw, "password") ?: scalar(raw, "auth") ?: return null

                // Xray's current Hysteria2 builder does not support Mihomo Salamander obfuscation.
                // Skip these entries instead of silently generating a broken connection.
                if (scalar(raw, "obfs") != null || scalar(raw, "obfs-password") != null) return null

                put("sni", sni)
                val q = queryString(query)
                val queryPart = if (q.isNotEmpty()) "?$q" else ""
                val name = scalar(raw, "name") ?: "Mihomo Hysteria2"
                return "hysteria2://${enc(password)}@$server:$port$queryPart#${enc(name)}"
            }
            else -> return null
        }
    }

    private fun scalar(raw: String, key: String): String? {
        val regex = Regex("(?m)^\\s*${Regex.escape(key)}\\s*:\\s*(.*?)\\s*$")
        val value = regex.find(raw)?.groupValues?.get(1)?.trim()?.trim('"', '\'') ?: return null
        if (value.isBlank() || value == "null" || value == "~") return null
        return value.substringBefore(" #").trim()
    }

    private fun nestedScalar(raw: String, vararg path: String): String? {
        if (path.size == 2) {
            val section = Regex("(?ms)^\\s*${Regex.escape(path[0])}\\s*:\\s*\\n((?:\\s+.*\\n?)*)")
                .find(raw)?.groupValues?.get(1) ?: return null
            return scalar(section, path[1])
        }
        if (path.size == 3) {
            val first = Regex("(?ms)^\\s*${Regex.escape(path[0])}\\s*:\\s*\\n((?:\\s+.*\\n?)*)")
                .find(raw)?.groupValues?.get(1) ?: return null
            val second = Regex("(?ms)^\\s*${Regex.escape(path[1])}\\s*:\\s*\\n((?:\\s+.*\\n?)*)")
                .find(first)?.groupValues?.get(1) ?: return null
            return scalar(second, path[2])
        }
        return null
    }

    private fun queryString(values: Map<String, String>): String =
        values.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
