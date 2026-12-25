package com.bunker.parser.core

import com.bunker.parser.model.CheckItem
import com.google.gson.Gson

data class ExtractionResult(
    val items: List<CheckItem>,
    val totalFound: Int,
    val duplicatesRemoved: Int
)

object UriParser {
    private val gson = Gson()

    private val STANDARD_SCHEMES = listOf(
        "vless://", "vmess://", "trojan://", "ss://", "shadowsocks://",
        "hysteria2://", "hy2://", "hysteria://", "tuic://", "anytls://", "wireguard://"
    )

    fun decodeSubscriptionIfBase64(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""

        if (STANDARD_SCHEMES.any { trimmed.startsWith(it, ignoreCase = true) }) return trimmed
        if (trimmed.startsWith("{") || trimmed.startsWith("[") ||
            trimmed.startsWith("proxies:", ignoreCase = true)
        ) {
            return trimmed
        }

        val sample = trimmed.lines().take(8).joinToString("\n")
        if (sample.contains("://") || sample.contains("proxies:") ||
            sample.contains("\"outbounds\"") || sample.contains("\"protocol\"")
        ) {
            return trimmed
        }

        val clean = trimmed.replace("\r", "").replace("\n", "").trim()
        val decoded = ProtocolUtils.decodeBase64(clean)
        if (decoded != null && (decoded.contains("://") || decoded.contains("proxies:") ||
                decoded.contains("\"outbounds\"") || decoded.contains("\"protocol\""))
        ) {
            return decoded
        }
        return trimmed
    }

    fun extractItems(text: String, deduplicate: Boolean = true): List<CheckItem> {
        return extractWithStats(text, deduplicate).items
    }

    fun extractWithStats(text: String, deduplicate: Boolean = true): ExtractionResult {
        val unescaped = ProtocolUtils.unescapeHtml(text)
        val decoded = decodeSubscriptionIfBase64(unescaped)

        val rawList = mutableListOf<Pair<Int, CheckItem>>()
        decoded.lines().forEachIndexed { index, line ->
            parseLine(index + 1, line)?.let { rawList.add((index + 1) to it) }
        }

        MihomoYamlParser.extract(decoded).forEach { (lineNo, uri) ->
            parseLine(lineNo, uri)?.let { rawList.add(lineNo to it) }
        }
        JsonConfigParser.extract(decoded).forEach { (lineNo, uri) ->
            parseLine(lineNo, uri)?.let { rawList.add(lineNo to it) }
        }

        if (!deduplicate) {
            val list = rawList.mapIndexed { idx, (_, item) -> item.copy(seq = idx + 1) }
            return ExtractionResult(list, rawList.size, 0)
        }

        val seen = HashSet<String>()
        val result = ArrayList<CheckItem>(rawList.size)
        var duplicates = 0
        for ((_, item) in rawList) {
            val key = ProtocolUtils.dedupKey(item.rawUri)
            if (seen.add(key)) {
                result.add(item)
            } else {
                duplicates++
            }
        }
        val renumbered = result.mapIndexed { idx, item -> item.copy(seq = idx + 1) }
        return ExtractionResult(renumbered, rawList.size, duplicates)
    }

    fun parseLine(lineNo: Int, rawLine: String): CheckItem? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || (trimmed.startsWith("#") && !trimmed.contains("://"))) return null
        if (!trimmed.contains("://")) return null
        val spec = ProtocolUtils.parseProxySpec(trimmed) ?: return null
        val (base, _) = ProtocolUtils.splitBaseAndFrag(trimmed.trim())
        return CheckItem(
            seq = lineNo,
            lineNo = lineNo,
            rawUri = trimmed.trim(),
            scheme = spec.type,
            host = spec.host,
            port = spec.port,
            baseUri = base,
            origRemark = spec.remark
        )
    }

    fun rename(item: CheckItem, newRemark: String): String {
        if (item.scheme.equals("vmess", ignoreCase = true)) {
            return try {
                val spec = ProtocolUtils.parseProxySpec(item.rawUri) ?: return item.rawUri
                ProtocolUtils.encodeProxySpec(spec, newRemark)
            } catch (_: Exception) {
                item.rawUri
            }
        }
        val sanitizedBase = sanitizeBaseUri(item.baseUri)
        val encodedFrag = ProtocolUtils.urlEncode(newRemark)
        return "$sanitizedBase#$encodedFrag"
    }

    private fun sanitizeBaseUri(baseUri: String): String {
        if (!baseUri.contains("extra=")) return baseUri
        return try {
            val prefix = baseUri.substringBefore("extra=")
            val rest = baseUri.substringAfter("extra=")
            val rawExtraEncoded = rest.substringBefore("&")
            val suffix = if (rest.contains("&")) "&" + rest.substringAfter("&") else ""

            val decodedExtra = ProtocolUtils.urlDecode(rawExtraEncoded)
            val sanitized = XrayConfigBuilder.sanitizeExtraJson(decodedExtra)
            if (sanitized != null) {
                val newExtra = ProtocolUtils.urlEncode(gson.toJson(sanitized))
                prefix + "extra=" + newExtra + suffix
            } else {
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
}
