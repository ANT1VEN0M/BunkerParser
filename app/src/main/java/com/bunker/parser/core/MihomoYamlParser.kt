package com.bunker.parser.core

/**
 * Extracts Mihomo proxies from YAML without a full YAML runtime.
 * Supports block mappings, inline flow maps/lists and nested options used by
 * VLESS, VMess, Trojan, Shadowsocks, Hysteria, Hysteria2, TUIC and AnyTLS.
 */
object MihomoYamlParser {
    private data class Line(val indent: Int, val text: String)

    fun extract(text: String): List<Pair<Int, String>> {
        val result = mutableListOf<Pair<Int, String>>()
        val allLines = text.lines()
        var inProxies = false
        var sectionIndent = -1
        val sectionLines = mutableListOf<Line>()
        val lineNumbers = mutableListOf<Int>()

        fun flush() {
            if (sectionLines.isEmpty()) return
            val parsed = parseProxyList(sectionLines)
            parsed.forEachIndexed { idx, map ->
                val uri = buildUri(map)
                if (!uri.isNullOrBlank()) {
                    val lineNo = lineNumbers.getOrElse(idx) { lineNumbers.firstOrNull() ?: 1 }
                    result.add(lineNo to uri)
                }
            }
            sectionLines.clear()
            lineNumbers.clear()
        }

        allLines.forEachIndexed { index, line ->
            val clean = stripComment(line).trimEnd()
            val trimmed = clean.trim()
            val leading = clean.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            if (!inProxies) {
                if (trimmed == "proxies:" || trimmed.startsWith("proxies: #")) {
                    inProxies = true
                    sectionIndent = leading
                }
                return@forEachIndexed
            }
            if (trimmed.isEmpty()) return@forEachIndexed
            if (leading <= sectionIndent && !trimmed.startsWith("-")) {
                flush()
                inProxies = false
                return@forEachIndexed
            }
            if (trimmed.startsWith("#")) return@forEachIndexed
            sectionLines.add(Line(leading, trimmed))
            lineNumbers.add(index + 1)
        }
        flush()
        return result
    }

    private fun stripComment(line: String): String {
        var single = false
        var double = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '\'' && !double) single = !single
            else if (ch == '"' && !single) {
                if (i == 0 || line[i - 1] != '\\') double = !double
            } else if (ch == '#' && !single && !double) {
                if (i == 0 || line[i - 1].isWhitespace()) return line.substring(0, i)
            }
            i++
        }
        return line
    }

    private fun parseProxyList(lines: List<Line>): List<Map<String, Any?>> {
        val result = mutableListOf<Map<String, Any?>>()
        val baseIndent = lines.firstOrNull()?.indent ?: return result
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.indent != baseIndent || !line.text.startsWith("-")) {
                i++
                continue
            }
            val content = line.text.removePrefix("-").trimStart()
            if (content.isEmpty()) {
                i++
                if (i < lines.size && lines[i].indent > baseIndent) {
                    val childIndent = lines[i].indent
                    val childLines = mutableListOf<Line>()
                    while (i < lines.size && lines[i].indent >= childIndent) {
                        childLines.add(lines[i]); i++
                    }
                    val parsed = parseBlock(childLines, 0, childLines.size, childIndent).first
                    if (parsed is Map<*, *>) result.add(toStringMap(parsed))
                }
            } else if (content.startsWith("{")) {
                val parsed = FlowParser(content).parseValue()
                if (parsed is Map<*, *>) result.add(toStringMap(parsed))
                i++
            } else if (content.contains(":")) {
                val virtualIndent = baseIndent + 2
                val itemLines = mutableListOf(Line(virtualIndent, content))
                i++
                while (i < lines.size && lines[i].indent > baseIndent) {
                    itemLines.add(lines[i]); i++
                }
                val parsed = parseBlock(itemLines, 0, itemLines.size, virtualIndent).first
                if (parsed is Map<*, *>) result.add(toStringMap(parsed))
            } else {
                i++
            }
            while (i < lines.size && lines[i].indent > baseIndent) i++
        }
        return result
    }

    private fun parseBlock(lines: List<Line>, start: Int, end: Int, indent: Int): Pair<Any?, Int> {
        if (start >= end) return null to start
        return if (lines[start].text.startsWith("-")) {
            parseList(lines, start, end, indent)
        } else {
            parseMap(lines, start, end, indent)
        }
    }

    private fun parseList(lines: List<Line>, start: Int, end: Int, indent: Int): Pair<Any?, Int> {
        val list = mutableListOf<Any?>()
        var i = start
        while (i < end) {
            val line = lines[i]
            if (line.indent < indent) break
            if (line.indent > indent) { i++; continue }
            if (!line.text.startsWith("-")) break
            val content = line.text.removePrefix("-").trimStart()
            if (content.isEmpty()) {
                i++
                if (i < end && lines[i].indent > indent) {
                    val childIndent = lines[i].indent
                    val childStart = i
                    while (i < end && lines[i].indent >= childIndent) i++
                    list.add(parseBlock(lines, childStart, i, childIndent).first)
                } else {
                    list.add(null)
                }
            } else if (content.startsWith("{") || content.startsWith("[")) {
                list.add(FlowParser(content).parseValue())
                i++
            } else if (content.contains(":")) {
                val childIndent = indent + 2
                val itemLines = mutableListOf(Line(childIndent, content))
                i++
                while (i < end && lines[i].indent > indent) {
                    itemLines.add(lines[i]); i++
                }
                val parsed = parseBlock(itemLines, 0, itemLines.size, childIndent).first
                list.add(if (parsed is Map<*, *>) toStringMap(parsed) else parsed)
            } else {
                list.add(parseScalar(content))
                i++
            }
        }
        return list to i
    }

    private fun parseMap(lines: List<Line>, start: Int, end: Int, indent: Int): Pair<Any?, Int> {
        val map = linkedMapOf<String, Any?>()
        var i = start
        while (i < end) {
            val line = lines[i]
            if (line.indent < indent) break
            if (line.indent > indent) { i++; continue }
            if (line.text.startsWith("-")) break
            val colonIdx = findTopLevelColon(line.text)
            if (colonIdx <= 0) { i++; continue }
            val key = unquote(line.text.substring(0, colonIdx).trim())
            val valuePart = line.text.substring(colonIdx + 1).trim()
            i++
            if (valuePart.isEmpty()) {
                if (i < end && lines[i].indent > indent) {
                    val childIndent = lines[i].indent
                    val childStart = i
                    while (i < end && lines[i].indent >= childIndent) i++
                    map[key] = parseBlock(lines, childStart, i, childIndent).first
                } else {
                    map[key] = null
                }
            } else if (valuePart.startsWith("{") || valuePart.startsWith("[")) {
                // A flow collection may span multiple lines; join until balanced.
                var combined = valuePart
                while (!isBalancedFlow(combined) && i < end) {
                    combined += " " + lines[i].text
                    i++
                }
                map[key] = FlowParser(combined).parseValue()
            } else {
                map[key] = parseScalar(valuePart)
            }
        }
        return map to i
    }

    private fun isBalancedFlow(s: String): Boolean {
        var depth = 0
        var single = false
        var double = false
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\'' && !double) single = !single
            else if (ch == '"' && !single && (i == 0 || s[i - 1] != '\\')) double = !double
            else if (!single && !double) {
                if (ch == '{' || ch == '[') depth++
                else if (ch == '}' || ch == ']') depth--
            }
            i++
        }
        return depth <= 0 && !single && !double
    }

    private fun findTopLevelColon(s: String): Int {
        var single = false
        var double = false
        var depth = 0
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\'' && !double) single = !single
            else if (ch == '"' && !single && (i == 0 || s[i - 1] != '\\')) double = !double
            else if (!single && !double) {
                if (ch == '{' || ch == '[') depth++
                else if (ch == '}' || ch == ']') depth--
                else if (ch == ':' && depth == 0) return i
            }
            i++
        }
        return -1
    }

    private fun parseScalar(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value == "null" || value == "~") return null
        return unquote(value)
    }

    private fun unquote(raw: String): String {
        val value = raw.trim()
        if (value.length >= 2) {
            val first = value.first()
            val last = value.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                val inner = value.substring(1, value.length - 1)
                return if (first == '"') {
                    inner.replace("\\\"", "\"").replace("\\n", "\n")
                        .replace("\\r", "\r").replace("\\t", "\t").replace("\\\\", "\\")
                } else inner.replace("''", "'")
            }
        }
        return value
    }

    private fun toStringMap(map: Map<*, *>): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        map.forEach { (k, v) -> if (k != null) out[k.toString()] = v }
        return out
    }

    private class FlowParser(private val s: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> parseMap()
                '[' -> parseList()
                '\'', '"' -> parseQuoted()
                else -> parsePlain()
            }
        }

        private fun parseMap(): Map<String, Any?> {
            val map = linkedMapOf<String, Any?>()
            pos++ // {
            while (pos < s.length) {
                skipWs()
                if (pos >= s.length) break
                if (s[pos] == '}') { pos++; break }
                val key = if (s[pos] == '\'' || s[pos] == '"') parseQuoted() else readUntil(":}]")
                skipWs()
                if (pos < s.length && s[pos] == ':') pos++
                skipWs()
                val value = if (pos < s.length && s[pos] != ',' && s[pos] != '}') parseValue() else null
                map[key.trim()] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') pos++
            }
            return map
        }

        private fun parseList(): List<Any?> {
            val list = mutableListOf<Any?>()
            pos++ // [
            while (pos < s.length) {
                skipWs()
                if (pos >= s.length) break
                if (s[pos] == ']') { pos++; break }
                list.add(parseValue())
                skipWs()
                if (pos < s.length && s[pos] == ',') pos++
            }
            return list
        }

        private fun parseQuoted(): String {
            val quote = s[pos]
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos]
                if (ch == quote) { pos++; break }
                if (quote == '"' && ch == '\\' && pos + 1 < s.length) {
                    pos++
                    sb.append(
                        when (s[pos]) {
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            else -> s[pos]
                        }
                    )
                    pos++
                } else {
                    sb.append(ch); pos++
                }
            }
            return sb.toString()
        }

        private fun parsePlain(): String? {
            val raw = readUntil(",}]").trim()
            return if (raw.isEmpty() || raw == "null" || raw == "~") null else raw
        }

        private fun readUntil(stops: String): String {
            val sb = StringBuilder()
            var single = false
            var double = false
            var depth = 0
            while (pos < s.length) {
                val ch = s[pos]
                if (ch == '\'' && !double) single = !single
                else if (ch == '"' && !single && (pos == 0 || s[pos - 1] != '\\')) double = !double
                if (!single && !double) {
                    if (ch == '{' || ch == '[') depth++
                    else if (ch == '}' || ch == ']') {
                        if (depth == 0 && stops.contains(ch)) break
                        depth--
                    }
                    if (depth == 0 && stops.contains(ch) && ch != '}' && ch != ']') break
                    if (depth == 0 && (ch == '}' || ch == ']') && stops.contains(ch)) break
                }
                sb.append(ch)
                pos++
            }
            return sb.toString()
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }
    }

    // ---- map -> ProxySpec ----

    @Suppress("UNCHECKED_CAST")
    private fun mapOf(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

    private fun str(map: Map<String, Any?>?, key: String): String {
        val v = map?.get(key) ?: return ""
        return when (v) {
            null -> ""
            is String -> v
            is List<*> -> v.joinToString(",") { it?.toString().orEmpty() }
            else -> v.toString()
        }
    }

    private fun firstStr(map: Map<String, Any?>, vararg keys: String): String {
        for (k in keys) {
            val v = str(map, k)
            if (v.isNotBlank()) return v
        }
        return ""
    }

    private fun bool(map: Map<String, Any?>?, key: String): Boolean {
        val v = str(map, key).trim().lowercase()
        return v == "true" || v == "1" || v == "yes" || v == "on"
    }

    private fun mapValue(map: Map<String, Any?>?, key: String): Map<String, Any?>? {
        val v = map?.get(key) ?: return null
        if (v is Map<*, *>) return toStringMap(v)
        return null
    }

    private fun firstScalar(v: Any?): String = when (v) {
        null -> ""
        is List<*> -> v.firstOrNull()?.toString().orEmpty()
        is Map<*, *> -> ""
        else -> v.toString()
    }

    private fun headerHost(headers: Map<String, Any?>?): String {
        if (headers == null) return ""
        for (key in listOf("Host", "host", "HOST")) {
            val v = firstScalar(headers[key])
            if (v.isNotBlank()) return v
        }
        return ""
    }

    private fun buildUri(map: Map<String, Any?>): String? {
        val type = firstStr(map, "type").trim().lowercase()
        val server = firstStr(map, "server").trim()
        val port = firstStr(map, "port").toIntOrNull() ?: return null
        if (server.isBlank() || port !in 1..65535) return null
        val name = firstStr(map, "name")

        val networkRaw = firstStr(map, "network").ifBlank { "tcp" }.lowercase()
        val wsOpts = mapValue(map, "ws-opts")
        val grpcOpts = mapValue(map, "grpc-opts")
        val h2Opts = mapValue(map, "h2-opts")
        val httpOpts = mapValue(map, "http-opts")
        val xhttpOpts = mapValue(map, "xhttp-opts")
        val realityOpts = mapValue(map, "reality-opts")
        val mkcpOpts = mapValue(map, "mkcp-opts")

        val tlsEnabled = bool(map, "tls")
        val hasReality = realityOpts != null && (str(realityOpts, "public-key").isNotBlank() || str(realityOpts, "publicKey").isNotBlank())
        val security = when {
            hasReality -> "reality"
            tlsEnabled -> "tls"
            type == "trojan" -> "tls"
            type in listOf("hysteria2", "hy2", "hysteria", "tuic", "anytls") -> "tls"
            else -> "none"
        }
        val wsUpgrade = bool(wsOpts, "v2ray-http-upgrade")
        val network = when {
            networkRaw == "ws" && wsUpgrade -> "httpupgrade"
            networkRaw == "raw" -> "tcp"
            else -> networkRaw
        }
        val wsPath = str(wsOpts, "path").ifBlank { if (network == "ws" || network == "httpupgrade") "/" else "" }
        val wsHost = headerHost(mapValue(wsOpts, "headers")).ifBlank { str(wsOpts, "host") }
        val grpcService = firstStr(grpcOpts ?: emptyMap(), "grpc-service-name", "service-name")
        val grpcAuthority = str(grpcOpts, "authority").ifBlank { headerHost(mapValue(grpcOpts, "headers")) }

        val sni = firstStr(map, "servername", "sni").ifBlank { str(realityOpts, "server-name") }
        val fingerprint = firstStr(map, "client-fingerprint", "fingerprint")
        val alpn = firstStr(map, "alpn")
        val skipCert = bool(map, "skip-cert-verify")

        val xhttpPath = str(xhttpOpts, "path").ifBlank { "/" }
        val xhttpHost = str(xhttpOpts, "host").ifBlank { headerHost(mapValue(xhttpOpts, "headers")) }
        val xhttpMode = str(xhttpOpts, "mode")
        val h2Host = if (h2Opts != null) firstScalar(h2Opts["host"]).ifBlank { headerHost(mapValue(h2Opts, "headers")) } else ""
        val h2Path = if (h2Opts != null) str(h2Opts, "path").ifBlank { "/" } else ""
        val httpPath = if (httpOpts != null) {
            val p = httpOpts["path"]
            when (p) {
                is List<*> -> p.firstOrNull()?.toString().orEmpty().ifBlank { "/" }
                is String -> p.ifBlank { "/" }
                else -> "/"
            }
        } else ""
        val httpHost = if (httpOpts != null) {
            val headers = mapValue(httpOpts, "headers")
            val hostVal = headers?.get("Host") ?: headers?.get("host")
            when (hostVal) {
                is List<*> -> hostVal.firstOrNull()?.toString().orEmpty()
                is String -> hostVal
                else -> ""
            }
        } else ""

        val publicKey = firstStr(realityOpts ?: emptyMap(), "public-key", "publicKey")
        val shortId = firstStr(realityOpts ?: emptyMap(), "short-id", "shortId")

        val spec = when (type) {
            "vless" -> {
                val uuid = firstStr(map, "uuid")
                if (uuid.isBlank()) return null
                ProxySpec(
                    type = "vless",
                    host = server,
                    port = port,
                    uuid = uuid,
                    network = network,
                    security = security,
                    flow = str(map, "flow"),
                    encryption = firstStr(map, "encryption").ifBlank { "none" },
                    sni = sni,
                    hostHeader = when (network) {
                        "ws", "httpupgrade" -> wsHost
                        "grpc" -> grpcAuthority
                        "xhttp" -> xhttpHost
                        "h2" -> h2Host
                        "http" -> httpHost
                        else -> ""
                    },
                    path = when (network) {
                        "ws", "httpupgrade" -> wsPath
                        "xhttp" -> xhttpPath
                        "h2" -> h2Path
                        "http" -> httpPath
                        else -> ""
                    },
                    serviceName = if (network == "grpc") grpcService else "",
                    mode = when (network) {
                        "xhttp" -> xhttpMode
                        else -> ""
                    },
                    alpn = alpn,
                    fingerprint = fingerprint,
                    allowInsecure = skipCert,
                    publicKey = publicKey,
                    shortId = shortId,
                    remark = name
                )
            }
            "vmess" -> {
                val uuid = firstStr(map, "uuid")
                if (uuid.isBlank()) return null
                ProxySpec(
                    type = "vmess",
                    host = server,
                    port = port,
                    uuid = uuid,
                    alterId = firstStr(map, "alterId", "alter-id").toIntOrNull() ?: 0,
                    cipher = firstStr(map, "cipher").ifBlank { "auto" },
                    network = network,
                    security = security,
                    headerType = str(mkcpOpts, "header"),
                    sni = sni,
                    hostHeader = when (network) {
                        "ws", "httpupgrade" -> wsHost
                        "grpc" -> grpcAuthority
                        "h2" -> h2Host
                        "http" -> httpHost
                        else -> ""
                    },
                    path = when (network) {
                        "ws", "httpupgrade" -> wsPath
                        "grpc" -> grpcService
                        "h2" -> h2Path
                        "http" -> httpPath
                        else -> ""
                    },
                    serviceName = if (network == "grpc") grpcService else "",
                    mode = str(mkcpOpts, "header"),
                    alpn = alpn,
                    fingerprint = fingerprint,
                    allowInsecure = skipCert,
                    publicKey = publicKey,
                    shortId = shortId,
                    kcpSeed = str(mkcpOpts, "seed"),
                    remark = name
                )
            }
            "trojan" -> {
                val password = firstStr(map, "password")
                if (password.isBlank()) return null
                ProxySpec(
                    type = "trojan",
                    host = server,
                    port = port,
                    password = password,
                    network = network,
                    security = security,
                    sni = sni,
                    hostHeader = when (network) {
                        "ws", "httpupgrade" -> wsHost
                        "grpc" -> grpcAuthority
                        else -> ""
                    },
                    path = when (network) {
                        "ws", "httpupgrade" -> wsPath
                        "grpc" -> grpcService
                        else -> ""
                    },
                    serviceName = if (network == "grpc") grpcService else "",
                    alpn = alpn,
                    fingerprint = fingerprint,
                    allowInsecure = skipCert,
                    publicKey = publicKey,
                    shortId = shortId,
                    remark = name
                )
            }
            "ss" -> {
                val cipher = firstStr(map, "cipher")
                val password = firstStr(map, "password")
                if (cipher.isBlank()) return null
                ProxySpec(
                    type = "ss",
                    host = server,
                    port = port,
                    method = cipher,
                    password = password,
                    remark = name
                )
            }
            "hysteria2", "hy2" -> {
                val password = firstStr(map, "password", "auth")
                ProxySpec(
                    type = "hysteria2",
                    host = server,
                    port = port,
                    password = password,
                    security = "tls",
                    sni = sni,
                    obfs = firstStr(map, "obfs"),
                    obfsPassword = firstStr(map, "obfs-password"),
                    alpn = alpn,
                    allowInsecure = skipCert,
                    up = firstStr(map, "up"),
                    down = firstStr(map, "down"),
                    remark = name
                )
            }
            "hysteria" -> {
                val authPlain = firstStr(map, "auth-str")
                val authRaw = firstStr(map, "auth")
                val auth = authPlain.ifBlank {
                    if (authRaw.isNotBlank()) ProtocolUtils.decodeBase64(authRaw) ?: authRaw else ""
                }
                val obfsValue = firstStr(map, "obfs")
                ProxySpec(
                    type = "hysteria",
                    host = server,
                    port = port,
                    authStr = auth,
                    protocol = firstStr(map, "protocol", "obfs-protocol").ifBlank { "udp" },
                    sni = sni,
                    up = firstStr(map, "up"),
                    down = firstStr(map, "down"),
                    obfs = if (obfsValue.isNotBlank()) "xplus" else "",
                    obfsPassword = obfsValue,
                    alpn = alpn,
                    allowInsecure = skipCert,
                    remark = name
                )
            }
            "tuic" -> {
                val uuid = firstStr(map, "uuid")
                val password = firstStr(map, "password")
                val token = firstStr(map, "token")
                if (uuid.isBlank() && token.isBlank()) return null
                ProxySpec(
                    type = "tuic",
                    host = server,
                    port = port,
                    uuid = uuid,
                    password = password,
                    token = token,
                    security = "tls",
                    sni = sni,
                    alpn = alpn,
                    allowInsecure = skipCert,
                    mode = firstStr(map, "udp-relay-mode"),
                    protocol = firstStr(map, "congestion-controller"),
                    headerType = if (bool(map, "disable-sni")) "true" else "",
                    remark = name
                )
            }
            "anytls" -> {
                val password = firstStr(map, "password")
                if (password.isBlank()) return null
                ProxySpec(
                    type = "anytls",
                    host = server,
                    port = port,
                    password = password,
                    security = "tls",
                    sni = sni,
                    alpn = alpn,
                    fingerprint = fingerprint,
                    allowInsecure = skipCert,
                    remark = name
                )
            }
            else -> return null
        }
        val uri = ProtocolUtils.encodeProxySpec(spec, name)
        return uri.ifBlank { null }
    }
}
