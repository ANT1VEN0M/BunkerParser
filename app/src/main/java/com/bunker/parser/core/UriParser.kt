package com.bunker.parser.core

import android.util.Base64
import com.bunker.parser.model.CheckItem
import com.google.gson.Gson
import com.google.gson.JsonObject
import java.net.URLDecoder
import java.net.URLEncoder

data class ExtractionResult(
    val items: List<CheckItem>,
    val totalFound: Int,
    val duplicatesRemoved: Int
)

object UriParser {
    private val gson = Gson()

    fun decodeSubscriptionIfBase64(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""

        // Check if starts directly with valid scheme or comment
        if (trimmed.startsWith("vless://", ignoreCase = true) ||
            trimmed.startsWith("vmess://", ignoreCase = true) ||
            trimmed.startsWith("trojan://", ignoreCase = true) ||
            trimmed.startsWith("ss://", ignoreCase = true) ||
            trimmed.startsWith("hysteria2://", ignoreCase = true) ||
            trimmed.startsWith("hy2://", ignoreCase = true)
        ) {
            return trimmed
        }

        // Check if first lines already contain URIs
        val sample = trimmed.lines().take(5).joinToString("\n")
        if (sample.contains("://")) {
            return trimmed
        }

        // Attempt Base64 decode
        val clean = trimmed.replace("\r", "").replace("\n", "").trim()
        val decoded = decodeBase64Safe(clean)
        if (decoded != null && (decoded.contains("://") || decoded.contains("ps="))) {
            return decoded
        }

        return trimmed
    }

    fun extractItems(text: String, deduplicate: Boolean = true): List<CheckItem> {
        return extractWithStats(text, deduplicate).items
    }

    fun extractWithStats(text: String, deduplicate: Boolean = true): ExtractionResult {
        val decoded = decodeSubscriptionIfBase64(text)
        // Native URI subscriptions and Mihomo YAML are both accepted.
        // YAML entries are converted to standard share URIs so the existing Xray
        // config builder, deduplication and checker pipeline remain unchanged.
        val rawList = decoded.lines()
            .mapIndexedNotNull { index, line -> parseLine(index + 1, line) }
            .toMutableList()

        val yamlItems = MihomoYamlParser.extract(decoded)
            .mapNotNull { (lineNo, uri) -> parseLine(lineNo, uri) }
        rawList.addAll(yamlItems)

        if (!deduplicate) {
            return ExtractionResult(rawList, rawList.size, 0)
        }

        val seen = HashSet<String>()
        val result = ArrayList<CheckItem>(rawList.size)
        var duplicates = 0

        for (item in rawList) {
            val key = buildDeduplicationKey(item)
            if (seen.add(key)) {
                result.add(item)
            } else {
                duplicates++
            }
        }
        return ExtractionResult(result, rawList.size, duplicates)
    }

    // A server can host many different working nodes on the same port.
    // Deduplicate by the actual connection data, not only host:port.
    // VMess remarks live inside the Base64 JSON as "ps", so remove that field
    // to still collapse identical nodes that only have different display names.
    private fun buildDeduplicationKey(item: CheckItem): String {
        if (item.scheme.equals("vmess", ignoreCase = true)) {
            return try {
                val encoded = item.baseUri.substringAfter("://").substringBefore("#").trim()
                val decoded = decodeBase64Safe(encoded) ?: return item.baseUri.substringBefore("#")
                val config = gson.fromJson(decoded, JsonObject::class.java) ?: return item.baseUri.substringBefore("#")
                config.remove("ps")
                val normalized = Base64.encodeToString(
                    gson.toJson(config).toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP
                )
                "vmess://$normalized"
            } catch (_: Exception) {
                item.baseUri.substringBefore("#")
            }
        }
        // baseUri excludes the display-name fragment for VLESS/Trojan/SS/Hy2.
        return item.baseUri.trim()
    }

    fun parseLine(lineNo: Int, rawLine: String): CheckItem? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || (trimmed.startsWith("#") && !trimmed.contains("://"))) {
            return null
        }

        val scheme = trimmed.substringBefore("://").lowercase()
        return when (scheme) {
            "vless", "trojan", "hysteria2", "hy2" -> parseStandardUri(lineNo, trimmed, scheme)
            "vmess" -> parseVmessUri(lineNo, trimmed)
            "ss" -> parseShadowsocksUri(lineNo, trimmed)
            else -> null
        }
    }

    private fun parseStandardUri(lineNo: Int, raw: String, scheme: String): CheckItem? {
        return try {
            val (base, frag) = splitBaseAndFrag(raw)
            val uriWithoutScheme = base.substringAfter("://")
            val userInfoAndRest = uriWithoutScheme.substringAfter("@")
            val hostAndPort = userInfoAndRest.substringBefore("?").substringBefore("/")

            val (host, port) = extractHostAndPort(hostAndPort, defaultPort = 443)
            if (host.isEmpty() || port !in 1..65535) return null

            val remark = if (frag.isNotEmpty()) try { URLDecoder.decode(frag, "UTF-8") } catch (_: Exception) { frag } else ""
            CheckItem(
                seq = lineNo,
                lineNo = lineNo,
                rawUri = raw,
                scheme = scheme,
                host = host,
                port = port,
                baseUri = base,
                origRemark = remark
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseVmessUri(lineNo: Int, raw: String): CheckItem? {
        return try {
            val b64 = raw.substringAfter("://").substringBefore("#").trim()
            val decoded = decodeBase64Safe(b64) ?: return null
            val obj = gson.fromJson(decoded, JsonObject::class.java) ?: return null

            val host = obj.get("add")?.asString?.trim().orEmpty()
            val port = obj.get("port")?.asString?.trim()?.toIntOrNull() ?: 443
            val id = obj.get("id")?.asString?.trim().orEmpty()
            val ps = obj.get("ps")?.asString.orEmpty()

            if (host.isEmpty() || id.isEmpty() || port !in 1..65535) return null

            CheckItem(
                seq = lineNo,
                lineNo = lineNo,
                rawUri = raw,
                scheme = "vmess",
                host = host,
                port = port,
                baseUri = raw.substringBefore("#"),
                origRemark = ps
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseShadowsocksUri(lineNo: Int, raw: String): CheckItem? {
        return try {
            val (base, frag) = splitBaseAndFrag(raw)
            val body = base.substringAfter("://")
            val remark = if (frag.isNotEmpty()) try { URLDecoder.decode(frag, "UTF-8") } catch (_: Exception) { frag } else ""

            val host: String
            val port: Int

            if (body.contains("@")) {
                val hostPort = body.substringAfter("@").substringBefore("/").substringBefore("?")
                val hp = extractHostAndPort(hostPort, defaultPort = 8388)
                host = hp.first
                port = hp.second
            } else {
                val decoded = decodeBase64Safe(body) ?: return null
                if (decoded.contains("@")) {
                    val hp = extractHostAndPort(decoded.substringAfter("@"), defaultPort = 8388)
                    host = hp.first
                    port = hp.second
                } else {
                    return null
                }
            }

            if (host.isEmpty() || port !in 1..65535) return null
            CheckItem(
                seq = lineNo,
                lineNo = lineNo,
                rawUri = raw,
                scheme = "ss",
                host = host,
                port = port,
                baseUri = base,
                origRemark = remark
            )
        } catch (_: Exception) {
            null
        }
    }

    fun rename(item: CheckItem, newRemark: String): String {
        return if (item.scheme == "vmess") {
            try {
                val b64 = item.baseUri.substringAfter("://").substringBefore("#").trim()
                val decoded = decodeBase64Safe(b64) ?: return item.rawUri
                val obj = gson.fromJson(decoded, JsonObject::class.java) ?: return item.rawUri
                obj.addProperty("ps", newRemark)
                val jsonStr = gson.toJson(obj)
                val encoded = Base64.encodeToString(jsonStr.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                "vmess://$encoded"
            } catch (_: Exception) {
                item.rawUri
            }
        } else {
            val sanitizedBase = sanitizeBaseUri(item.baseUri)
            val encodedFrag = URLEncoder.encode(newRemark, "UTF-8").replace("+", "%20")
            "$sanitizedBase#$encodedFrag"
        }
    }

    private fun sanitizeBaseUri(baseUri: String): String {
        if (!baseUri.contains("extra=")) return baseUri
        return try {
            val prefix = baseUri.substringBefore("extra=")
            val rest = baseUri.substringAfter("extra=")
            val rawExtraEncoded = rest.substringBefore("&")
            val suffix = if (rest.contains("&")) "&" + rest.substringAfter("&") else ""

            val decodedExtra = URLDecoder.decode(rawExtraEncoded, "UTF-8")
            val sanitized = XrayConfigBuilder.sanitizeExtraJson(decodedExtra)
            if (sanitized != null) {
                val newExtra = URLEncoder.encode(gson.toJson(sanitized), "UTF-8")
                "$prefix" + "extra=" + newExtra + suffix
            } else {
                // If extra was invalid, remove it
                if (prefix.endsWith("?") || prefix.endsWith("&")) {
                    prefix.dropLast(1) + suffix
                } else {
                    prefix + suffix
                }
            }
        } catch (_: Exception) {
            baseUri
        }
    }

    private fun splitBaseAndFrag(raw: String): Pair<String, String> {
        val hashIdx = raw.indexOf('#')
        return if (hashIdx >= 0) {
            raw.substring(0, hashIdx) to raw.substring(hashIdx + 1)
        } else {
            raw to ""
        }
    }

    private fun extractHostAndPort(hostPortStr: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = hostPortStr.trim()
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf("]")
            if (closeIdx > 1) {
                val host = trimmed.substring(1, closeIdx)
                val rest = trimmed.substring(closeIdx + 1)
                val port = rest.substringAfter(":", "").toIntOrNull() ?: defaultPort
                return host to port
            }
            return trimmed.removePrefix("[") to defaultPort
        }
        val colonCount = trimmed.count { it == ':' }
        if (colonCount == 1) {
            val host = trimmed.substringBeforeLast(":")
            val port = trimmed.substringAfterLast(":").toIntOrNull() ?: defaultPort
            return host to port
        }
        // No port, or unbracketed IPv6 literal.
        return trimmed to defaultPort
    }

    private fun decodeBase64Safe(input: String): String? {
        val sanitized = input.trim().replace('-', '+').replace('_', '/')
        val pad = sanitized.length % 4
        val padded = if (pad > 0) sanitized + "=".repeat(4 - pad) else sanitized
        return try {
            val bytes = Base64.decode(padded, Base64.DEFAULT)
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
