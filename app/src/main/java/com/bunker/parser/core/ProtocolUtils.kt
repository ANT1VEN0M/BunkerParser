package com.bunker.parser.core

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.StringReader
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/**
 * Canonical connection description shared by the URI parser, the Mihomo YAML importer,
 * the Xray JSON importer and both outbound builders.
 */
data class ProxySpec(
    val type: String,
    val host: String,
    val port: Int,
    val uuid: String = "",
    val password: String = "",
    val method: String = "",
    val alterId: Int = 0,
    val cipher: String = "auto",
    val network: String = "tcp",
    val security: String = "none",
    val flow: String = "",
    val encryption: String = "none",
    val headerType: String = "none",
    val sni: String = "",
    val hostHeader: String = "",
    val path: String = "",
    val serviceName: String = "",
    val mode: String = "",
    val extra: String = "",
    val alpn: String = "",
    val fingerprint: String = "",
    val allowInsecure: Boolean = false,
    val publicKey: String = "",
    val shortId: String = "",
    val spiderX: String = "",
    val obfs: String = "",
    val obfsPassword: String = "",
    val up: String = "",
    val down: String = "",
    val authStr: String = "",
    val protocol: String = "udp",
    val token: String = "",
    val kcpSeed: String = "",
    val remark: String = ""
)

object ProtocolUtils {
    private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()
    private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-5][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$")

    fun unescapeHtml(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")

    fun encodeBase64(input: String): String = Base64.getEncoder().encodeToString(input.toByteArray(Charsets.UTF_8))

    fun encodeBase64Url(input: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(input.toByteArray(Charsets.UTF_8))

    fun decodeBase64(input: String): String? {
        val clean = input.trim().replace("\r", "").replace("\n", "").replace(" ", "")
        if (clean.isEmpty()) return null
        val normalized = clean.replace('-', '+').replace('_', '/')
        val pad = normalized.length % 4
        val padded = if (pad > 0) normalized + "=".repeat(4 - pad) else normalized
        return try {
            String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun urlDecode(value: String): String =
        try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: Exception) {
            value
        }

    fun urlEncode(value: String): String =
        try {
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        } catch (_: Exception) {
            value
        }

    fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, String>()
        query.trim().removePrefix("?").split("&").forEach { part ->
            if (part.isEmpty()) return@forEach
            val idx = part.indexOf('=')
            val key = if (idx >= 0) part.substring(0, idx) else part
            val rawVal = if (idx >= 0) part.substring(idx + 1) else ""
            val k = urlDecode(key).lowercase().trim()
            if (k.isNotEmpty()) result[k] = urlDecode(rawVal)
        }
        return result
    }

    fun buildQuery(values: Map<String, String>): String = values.entries
        .filter { it.value.isNotBlank() }
        .joinToString("&") { "${urlEncode(it.key)}=${urlEncode(it.value)}" }

    fun splitBaseAndFrag(raw: String): Pair<String, String> {
        val idx = raw.indexOf('#')
        return if (idx >= 0) raw.substring(0, idx) to raw.substring(idx + 1) else raw to ""
    }

    fun extractHostAndPort(hostPortStr: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = hostPortStr.trim()
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx > 1) {
                val host = trimmed.substring(1, closeIdx)
                val rest = trimmed.substring(closeIdx + 1)
                val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: defaultPort else defaultPort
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
        return trimmed to defaultPort
    }

    private fun truthy(value: String?): Boolean {
        val v = value?.trim()?.lowercase() ?: return false
        return v == "1" || v == "true" || v == "yes" || v == "on"
    }

    private fun normalizeNetwork(value: String?): String = when (value?.trim()?.lowercase()) {
        null, "", "tcp", "raw" -> "tcp"
        "ws", "websocket" -> "ws"
        "grpc", "gun" -> "grpc"
        "xhttp", "splithttp" -> "xhttp"
        "httpupgrade" -> "httpupgrade"
        "kcp", "mkcp" -> "kcp"
        "http" -> "http"
        "h2" -> "h2"
        else -> value.trim().lowercase()
    }

    private fun normalizeSecurity(value: String?): String = when (value?.trim()?.lowercase()) {
        null, "", "none", "false", "0" -> "none"
        "tls", "xtls", "1", "true", "yes", "on" -> "tls"
        "reality" -> "reality"
        else -> value.trim().lowercase()
    }

    private fun normalizeType(value: String?): String = when (val t = value?.trim()?.lowercase().orEmpty()) {
        "hy2" -> "hysteria2"
        "shadowsocks" -> "ss"
        else -> t
    }

    fun parseProxySpec(rawUri: String): ProxySpec? {
        val raw = rawUri.trim()
        val scheme = normalizeType(raw.substringBefore("://"))
        return try {
            when (scheme) {
                "vless" -> parseVless(raw, scheme)
                "vmess" -> parseVmess(raw)
                "trojan" -> parseTrojan(raw)
                "ss" -> parseShadowsocks(raw)
                "hysteria2" -> parseHysteria2(raw)
                "hysteria" -> parseHysteria1(raw)
                "tuic" -> parseTuic(raw)
                "anytls" -> parseAnyTls(raw)
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun splitUserHost(raw: String): Triple<String, String, String> {
        val (base, _) = splitBaseAndFrag(raw)
        val withoutScheme = base.substringAfter("://")
        val atIdx = withoutScheme.lastIndexOf('@')
        val userInfo = if (atIdx >= 0) withoutScheme.substring(0, atIdx) else ""
        val hostAndRest = if (atIdx >= 0) withoutScheme.substring(atIdx + 1) else withoutScheme
        val hostPort = hostAndRest.substringBefore("?").substringBefore("/")
        val query = if (hostAndRest.contains("?")) hostAndRest.substringAfter("?").substringBefore("/") else ""
        return Triple(userInfo, hostPort, query)
    }

    private fun remarkOf(raw: String): String {
        val (_, frag) = splitBaseAndFrag(raw)
        return if (frag.isNotEmpty()) urlDecode(frag) else ""
    }

    private fun parseVless(raw: String, type: String): ProxySpec? {
        val (userInfo, hostPort, query) = splitUserHost(raw)
        val (host, port) = extractHostAndPort(hostPort, 443)
        val uuid = urlDecode(userInfo).trim()
        if (host.isBlank() || uuid.isBlank() || port !in 1..65535) return null
        val q = parseQuery(query)
        val network = normalizeNetwork(q["type"] ?: q["net"])
        val security = normalizeSecurity(q["security"])
        val pbk = (q["pbk"] ?: q["publickey"] ?: q["public-key"]).orEmpty()
        val sid = (q["sid"] ?: q["shortid"] ?: q["short-id"]).orEmpty()
        return ProxySpec(
            type = type,
            host = host,
            port = port,
            uuid = uuid,
            network = network,
            security = security,
            flow = q["flow"].orEmpty(),
            encryption = q["encryption"]?.ifBlank { "none" } ?: "none",
            headerType = (q["headertype"] ?: q["header-type"] ?: "none").ifBlank { "none" },
            sni = (q["sni"] ?: q["peer"] ?: q["servername"]).orEmpty(),
            hostHeader = q["host"].orEmpty(),
            path = q["path"].orEmpty(),
            serviceName = (q["servicename"] ?: q["service-name"]).orEmpty(),
            mode = q["mode"].orEmpty(),
            extra = q["extra"].orEmpty(),
            alpn = q["alpn"].orEmpty(),
            fingerprint = (q["fp"] ?: q["fingerprint"]).orEmpty(),
            allowInsecure = truthy(q["allowinsecure"] ?: q["insecure"] ?: q["allow_insecure"]),
            publicKey = pbk,
            shortId = sid,
            spiderX = (q["spx"] ?: q["spiderx"]).orEmpty(),
            remark = remarkOf(raw)
        )
    }

    private fun parseVmess(raw: String): ProxySpec? {
        val body = raw.substringAfter("://")
        val hashIdx = body.indexOf('#')
        val main = if (hashIdx >= 0) body.substring(0, hashIdx) else body
        val fragRemark = if (hashIdx >= 0) urlDecode(body.substring(hashIdx + 1)) else ""

        if (main.contains("@")) {
            // v2rayN URI format: vmess://uuid@host:port?params#remark
            val (userInfo, hostPort, query) = splitUserHost(raw)
            val (host, port) = extractHostAndPort(hostPort, 443)
            val uuid = urlDecode(userInfo).trim()
            if (host.isBlank() || uuid.isBlank() || port !in 1..65535) return null
            val q = parseQuery(query)
            return ProxySpec(
                type = "vmess",
                host = host,
                port = port,
                uuid = uuid,
                alterId = q["alterid"]?.toIntOrNull() ?: q["aid"]?.toIntOrNull() ?: 0,
                cipher = (q["encryption"] ?: q["scy"] ?: q["security"] ?: "auto").ifBlank { "auto" },
                network = normalizeNetwork(q["type"] ?: q["net"]),
                security = normalizeSecurity(q["security"]?.takeIf { !it.equals("none", true) } ?: q["tls"]),
                headerType = (q["headertype"] ?: "none").ifBlank { "none" },
                sni = (q["sni"] ?: q["peer"] ?: q["servername"]).orEmpty(),
                hostHeader = q["host"].orEmpty(),
                path = q["path"].orEmpty(),
                serviceName = (q["servicename"] ?: q["service-name"]).orEmpty(),
                mode = q["mode"].orEmpty(),
                alpn = q["alpn"].orEmpty(),
                fingerprint = (q["fp"] ?: q["fingerprint"]).orEmpty(),
                allowInsecure = truthy(q["allowinsecure"] ?: q["insecure"]),
                publicKey = (q["pbk"] ?: q["publickey"]).orEmpty(),
                shortId = (q["sid"] ?: q["shortid"]).orEmpty(),
                spiderX = (q["spx"] ?: q["spiderx"]).orEmpty(),
                kcpSeed = q["seed"].orEmpty(),
                remark = fragRemark
            )
        }

        val decoded = decodeBase64(main) ?: return null
        val obj = JsonParser.parseString(decoded).asJsonObject ?: return null
        val host = obj.str("add").trim()
        val port = obj.str("port").toIntOrNull() ?: 443
        val id = obj.str("id").trim()
        if (host.isBlank() || id.isBlank() || port !in 1..65535) return null

        val net = normalizeNetwork(obj.str("net").ifBlank { "tcp" })
        val tlsField = obj.str("tls").lowercase()
        val security = when {
            obj.str("security").equals("reality", true) || obj.str("pbk").isNotBlank() -> "reality"
            tlsField == "tls" || tlsField == "1" || tlsField == "true" -> "tls"
            else -> "none"
        }
        val path = obj.str("path")
        return ProxySpec(
            type = "vmess",
            host = host,
            port = port,
            uuid = id,
            alterId = obj.str("aid").toIntOrNull() ?: 0,
            cipher = obj.str("scy").ifBlank { "auto" },
            network = net,
            security = security,
            headerType = obj.str("type").ifBlank { "none" },
            sni = obj.str("sni"),
            hostHeader = obj.str("host"),
            path = if (net == "grpc" && obj.str("serviceName").isBlank()) path else path,
            serviceName = obj.str("serviceName").ifBlank { if (net == "grpc") path else "" },
            mode = obj.str("mode"),
            alpn = obj.str("alpn"),
            fingerprint = obj.str("fp"),
            allowInsecure = truthy(obj.str("allowInsecure").ifBlank { obj.str("skip-cert-verify") }),
            publicKey = obj.str("pbk"),
            shortId = obj.str("sid"),
            spiderX = obj.str("spx"),
            kcpSeed = obj.str("seed"),
            remark = obj.str("ps").ifBlank { fragRemark }
        )
    }

    private fun parseTrojan(raw: String): ProxySpec? {
        val (userInfo, hostPort, query) = splitUserHost(raw)
        val (host, port) = extractHostAndPort(hostPort, 443)
        val password = urlDecode(userInfo).trim()
        if (host.isBlank() || password.isBlank() || port !in 1..65535) return null
        val q = parseQuery(query)
        val network = normalizeNetwork(q["type"] ?: q["net"])
        val security = normalizeSecurity(q["security"] ?: "tls")
        return ProxySpec(
            type = "trojan",
            host = host,
            port = port,
            password = password,
            network = network,
            security = security,
            headerType = (q["headertype"] ?: q["header-type"] ?: "none").ifBlank { "none" },
            sni = (q["sni"] ?: q["peer"] ?: q["servername"]).orEmpty(),
            hostHeader = q["host"].orEmpty(),
            path = q["path"].orEmpty(),
            serviceName = (q["servicename"] ?: q["service-name"]).orEmpty(),
            mode = q["mode"].orEmpty(),
            alpn = q["alpn"].orEmpty(),
            fingerprint = (q["fp"] ?: q["fingerprint"]).orEmpty(),
            allowInsecure = truthy(q["allowinsecure"] ?: q["insecure"]),
            publicKey = (q["pbk"] ?: q["publickey"]).orEmpty(),
            shortId = (q["sid"] ?: q["shortid"]).orEmpty(),
            spiderX = (q["spx"] ?: q["spiderx"]).orEmpty(),
            remark = remarkOf(raw)
        )
    }

    private fun parseShadowsocks(raw: String): ProxySpec? {
        val (base, _) = splitBaseAndFrag(raw)
        val body = base.substringAfter("://")
        val host: String
        val port: Int
        val method: String
        val password: String
        val queryPart = if (body.contains("?")) body.substringAfter("?").substringBefore("/") else ""
        val q = parseQuery(queryPart)
        if (q["plugin"]?.isNotBlank() == true) return null

        if (body.contains("@")) {
            val atIdx = body.lastIndexOf('@')
            val userInfo = body.substring(0, atIdx).substringBefore("?")
            val hostPort = body.substring(atIdx + 1).substringBefore("?").substringBefore("/")
            val hp = extractHostAndPort(hostPort, 8388)
            host = hp.first
            port = hp.second
            val creds = decodeBase64(userInfo) ?: urlDecode(userInfo)
            if (!creds.contains(":")) return null
            method = creds.substringBefore(":")
            password = creds.substringAfter(":")
        } else {
            val decoded = decodeBase64(body.substringBefore("?")) ?: return null
            if (!decoded.contains("@")) return null
            val atIdx = decoded.lastIndexOf('@')
            val userInfo = decoded.substring(0, atIdx)
            val hostPort = decoded.substring(atIdx + 1).substringBefore("/")
            val hp = extractHostAndPort(hostPort, 8388)
            host = hp.first
            port = hp.second
            if (!userInfo.contains(":")) return null
            method = userInfo.substringBefore(":")
            password = userInfo.substringAfter(":")
        }
        if (host.isBlank() || method.isBlank() || port !in 1..65535) return null
        return ProxySpec(
            type = "ss",
            host = host,
            port = port,
            method = method.trim(),
            password = password,
            remark = remarkOf(raw)
        )
    }

    private fun parseHysteria2(raw: String): ProxySpec? {
        val (userInfo, hostPort, query) = splitUserHost(raw)
        val (host, port) = extractHostAndPort(hostPort, 443)
        val password = urlDecode(userInfo).trim()
        if (host.isBlank() || port !in 1..65535) return null
        val q = parseQuery(query)
        val obfs = q["obfs"]?.trim().orEmpty()
        if (obfs.isNotEmpty() && obfs != "salamander") return null
        return ProxySpec(
            type = "hysteria2",
            host = host,
            port = port,
            password = password,
            security = "tls",
            sni = (q["sni"] ?: q["peer"]).orEmpty(),
            obfs = obfs,
            obfsPassword = (q["obfs-password"] ?: q["obfspassword"] ?: q["obfs_password"]).orEmpty(),
            alpn = q["alpn"].orEmpty(),
            fingerprint = (q["fp"] ?: q["pinSHA256"]).orEmpty(),
            allowInsecure = truthy(q["insecure"] ?: q["allowinsecure"]),
            up = q["up"]?.ifBlank { q["upmbps"] }.orEmpty(),
            down = q["down"]?.ifBlank { q["downmbps"] }.orEmpty(),
            remark = remarkOf(raw)
        )
    }

    private fun parseHysteria1(raw: String): ProxySpec? {
        val (userInfo, hostPort, query) = splitUserHost(raw)
        val (host, port) = extractHostAndPort(hostPort, 443)
        if (host.isBlank() || port !in 1..65535) return null
        val q = parseQuery(query)
        val auth = q["auth"].orEmpty().ifBlank { q["auth-str"].orEmpty() }.ifBlank { urlDecode(userInfo).trim() }
        val peer = (q["peer"] ?: q["sni"]).orEmpty()
        val rawObfs = q["obfs"]?.trim().orEmpty()
        val rawObfsParam = (q["obfsparam"] ?: q["obfs-password"] ?: q["obfs_param"]).orEmpty()
        var obfsType = ""
        var obfsPass = ""
        if (rawObfsParam.isNotEmpty()) {
            obfsType = rawObfs.ifBlank { "xplus" }
            obfsPass = rawObfsParam
        } else if (rawObfs.isNotEmpty()) {
            if (rawObfs.equals("xplus", true)) {
                obfsType = "xplus"
            } else if (!rawObfs.equals("none", true)) {
                obfsType = "xplus"
                obfsPass = rawObfs
            }
        }
        return ProxySpec(
            type = "hysteria",
            host = host,
            port = port,
            authStr = auth,
            protocol = q["protocol"]?.ifBlank { "udp" } ?: "udp",
            sni = peer,
            up = (q["upmbps"] ?: q["up"]).orEmpty(),
            down = (q["downmbps"] ?: q["down"]).orEmpty(),
            obfs = obfsType,
            obfsPassword = obfsPass,
            alpn = q["alpn"].orEmpty(),
            allowInsecure = truthy(q["insecure"] ?: q["allowinsecure"]),
            remark = remarkOf(raw)
        )
    }

    private fun parseTuic(raw: String): ProxySpec? {
        val (userInfo, hostPort, query) = splitUserHost(raw)
        val (host, port) = extractHostAndPort(hostPort, 443)
        if (host.isBlank() || lenientPort(port).not()) return null
        val decodedUser = urlDecode(userInfo)
        val uuid: String
        val password: String
        val token: String
        if (decodedUser.contains(":")) {
            uuid = decodedUser.substringBefore(":")
            password = decodedUser.substringAfter(":")
            token = ""
        } else if (UUID_RE.matches(decodedUser.trim())) {
            uuid = decodedUser.trim()
            password = ""
            token = ""
        } else {
            uuid = ""
            password = ""
            token = decodedUser.trim()
        }
        if (uuid.isBlank() && token.isBlank()) return null
        val q = parseQuery(query)
        return ProxySpec(
            type = "tuic",
            host = host,
            port = port,
            uuid = uuid,
            password = password,
            token = token,
            security = "tls",
            sni = (q["sni"] ?: q["peer"]).orEmpty(),
            alpn = q["alpn"].orEmpty(),
            allowInsecure = truthy(q["allow_insecure"] ?: q["allowinsecure"] ?: q["insecure"]),
            fingerprint = (q["fp"] ?: q["fingerprint"]).orEmpty(),
            mode = (q["udp_relay_mode"] ?: q["udp-relay-mode"]).orEmpty(),
            protocol = (q["congestion_control"] ?: q["congestion-controller"]).orEmpty(),
            headerType = (q["disable_sni"] ?: q["disable-sni"]).orEmpty(),
            remark = remarkOf(raw)
        )
    }

    private fun parseAnyTls(raw: String): ProxySpec? {
        val (userInfo, hostPort, query) = splitUserHost(raw)
        val (host, port) = extractHostAndPort(hostPort, 443)
        val password = urlDecode(userInfo).trim()
        if (host.isBlank() || password.isBlank() || port !in 1..65535) return null
        val q = parseQuery(query)
        return ProxySpec(
            type = "anytls",
            host = host,
            port = port,
            password = password,
            security = "tls",
            sni = (q["sni"] ?: q["peer"]).orEmpty(),
            alpn = q["alpn"].orEmpty(),
            fingerprint = (q["fp"] ?: q["fingerprint"]).orEmpty(),
            allowInsecure = truthy(q["insecure"] ?: q["allowinsecure"]),
            remark = remarkOf(raw)
        )
    }

    private fun lenientPort(port: Int): Boolean = port in 1..65535

    private fun JsonObject.str(key: String): String {
        val el = get(key) ?: return ""
        if (el.isJsonNull) return ""
        return try {
            if (el.isJsonPrimitive) el.asString else ""
        } catch (_: Exception) {
            ""
        }
    }

    fun encodeProxySpec(spec: ProxySpec, remark: String = spec.remark): String {
        val frag = if (remark.isNotBlank()) "#" + urlEncode(remark) else ""
        val hostPart = if (spec.host.contains(':') && !spec.host.startsWith("[")) "[${spec.host}]" else spec.host
        return when (spec.type) {
            "vless" -> {
                val q = linkedMapOf<String, String>()
                q["type"] = spec.network
                if (spec.security != "none") q["security"] = spec.security
                q["encryption"] = spec.encryption.ifBlank { "none" }
                if (spec.flow.isNotBlank()) q["flow"] = spec.flow
                if (spec.sni.isNotBlank()) q["sni"] = spec.sni
                if (spec.hostHeader.isNotBlank()) q["host"] = spec.hostHeader
                if (spec.path.isNotBlank()) q["path"] = spec.path
                if (spec.serviceName.isNotBlank()) q["serviceName"] = spec.serviceName
                if (spec.mode.isNotBlank()) q["mode"] = spec.mode
                if (spec.extra.isNotBlank()) q["extra"] = spec.extra
                if (spec.headerType.isNotBlank() && spec.headerType != "none") q["headerType"] = spec.headerType
                if (spec.alpn.isNotBlank()) q["alpn"] = spec.alpn
                if (spec.fingerprint.isNotBlank()) q["fp"] = spec.fingerprint
                if (spec.allowInsecure) q["allowInsecure"] = "1"
                if (spec.publicKey.isNotBlank()) q["pbk"] = spec.publicKey
                if (spec.shortId.isNotBlank()) q["sid"] = spec.shortId
                if (spec.spiderX.isNotBlank()) q["spx"] = spec.spiderX
                if (spec.kcpSeed.isNotBlank()) q["seed"] = spec.kcpSeed
                val query = buildQuery(q)
                "vless://${urlEncode(spec.uuid)}@$hostPart:${spec.port}${if (query.isNotEmpty()) "?$query" else ""}$frag"
            }
            "vmess" -> {
                val obj = JsonObject().apply {
                    addProperty("v", "2")
                    addProperty("ps", remark)
                    addProperty("add", spec.host)
                    addProperty("port", spec.port.toString())
                    addProperty("id", spec.uuid)
                    addProperty("aid", spec.alterId.toString())
                    addProperty("scy", spec.cipher.ifBlank { "auto" })
                    addProperty("net", spec.network)
                    addProperty("type", spec.headerType.ifBlank { "none" })
                    addProperty("host", spec.hostHeader)
                    addProperty("path", if (spec.network == "grpc" && spec.serviceName.isNotBlank()) spec.serviceName else spec.path)
                    addProperty("tls", if (spec.security == "tls" || spec.security == "reality") "tls" else "")
                    addProperty("sni", spec.sni)
                    if (spec.alpn.isNotBlank()) addProperty("alpn", spec.alpn)
                    if (spec.fingerprint.isNotBlank()) addProperty("fp", spec.fingerprint)
                    if (spec.security == "reality") addProperty("security", "reality")
                    if (spec.publicKey.isNotBlank()) addProperty("pbk", spec.publicKey)
                    if (spec.shortId.isNotBlank()) addProperty("sid", spec.shortId)
                    if (spec.spiderX.isNotBlank()) addProperty("spx", spec.spiderX)
                    if (spec.mode.isNotBlank()) addProperty("mode", spec.mode)
                    if (spec.allowInsecure) addProperty("allowInsecure", "1")
                    if (spec.kcpSeed.isNotBlank()) addProperty("seed", spec.kcpSeed)
                }
                "vmess://" + encodeBase64(gson.toJson(obj))
            }
            "trojan" -> {
                val q = linkedMapOf<String, String>()
                if (spec.network.isNotBlank() && spec.network != "tcp") q["type"] = spec.network
                if (spec.security != "none") q["security"] = spec.security
                if (spec.sni.isNotBlank()) q["sni"] = spec.sni
                if (spec.hostHeader.isNotBlank()) q["host"] = spec.hostHeader
                if (spec.path.isNotBlank()) q["path"] = spec.path
                if (spec.serviceName.isNotBlank()) q["serviceName"] = spec.serviceName
                if (spec.mode.isNotBlank()) q["mode"] = spec.mode
                if (spec.headerType.isNotBlank() && spec.headerType != "none") q["headerType"] = spec.headerType
                if (spec.alpn.isNotBlank()) q["alpn"] = spec.alpn
                if (spec.fingerprint.isNotBlank()) q["fp"] = spec.fingerprint
                if (spec.allowInsecure) q["allowInsecure"] = "1"
                if (spec.publicKey.isNotBlank()) q["pbk"] = spec.publicKey
                if (spec.shortId.isNotBlank()) q["sid"] = spec.shortId
                if (spec.spiderX.isNotBlank()) q["spx"] = spec.spiderX
                val query = buildQuery(q)
                "trojan://${urlEncode(spec.password)}@$hostPart:${spec.port}${if (query.isNotEmpty()) "?$query" else ""}$frag"
            }
            "ss" -> {
                val creds = encodeBase64Url("${spec.method}:${spec.password}")
                "ss://$creds@$hostPart:${spec.port}$frag"
            }
            "hysteria2" -> {
                val q = linkedMapOf<String, String>()
                if (spec.sni.isNotBlank()) q["sni"] = spec.sni
                if (spec.allowInsecure) q["insecure"] = "1"
                if (spec.obfs.isNotBlank()) q["obfs"] = spec.obfs
                if (spec.obfsPassword.isNotBlank()) q["obfs-password"] = spec.obfsPassword
                if (spec.alpn.isNotBlank()) q["alpn"] = spec.alpn
                if (spec.fingerprint.isNotBlank()) q["fp"] = spec.fingerprint
                if (spec.up.isNotBlank()) q["up"] = spec.up
                if (spec.down.isNotBlank()) q["down"] = spec.down
                val query = buildQuery(q)
                "hysteria2://${urlEncode(spec.password)}@$hostPart:${spec.port}${if (query.isNotEmpty()) "?$query" else ""}$frag"
            }
            "hysteria" -> {
                val q = linkedMapOf<String, String>()
                q["protocol"] = spec.protocol.ifBlank { "udp" }
                if (spec.authStr.isNotBlank()) q["auth"] = spec.authStr
                if (spec.sni.isNotBlank()) q["peer"] = spec.sni
                if (spec.up.isNotBlank()) q["upmbps"] = spec.up
                if (spec.down.isNotBlank()) q["downmbps"] = spec.down
                if (spec.obfs.isNotBlank()) q["obfs"] = spec.obfs
                if (spec.obfsPassword.isNotBlank()) q["obfsParam"] = spec.obfsPassword
                if (spec.alpn.isNotBlank()) q["alpn"] = spec.alpn
                if (spec.allowInsecure) q["insecure"] = "1"
                val query = buildQuery(q)
                "hysteria://$hostPart:${spec.port}${if (query.isNotEmpty()) "?$query" else ""}$frag"
            }
            "tuic" -> {
                val user = if (spec.uuid.isNotBlank()) "${urlEncode(spec.uuid)}:${urlEncode(spec.password)}" else urlEncode(spec.token)
                val q = linkedMapOf<String, String>()
                if (spec.sni.isNotBlank()) q["sni"] = spec.sni
                if (spec.allowInsecure) q["allow_insecure"] = "1"
                if (spec.alpn.isNotBlank()) q["alpn"] = spec.alpn
                if (spec.mode.isNotBlank()) q["udp_relay_mode"] = spec.mode
                if (spec.protocol.isNotBlank()) q["congestion_control"] = spec.protocol
                if (spec.fingerprint.isNotBlank()) q["fp"] = spec.fingerprint
                if (spec.headerType.isNotBlank()) q["disable_sni"] = spec.headerType
                val query = buildQuery(q)
                "tuic://$user@$hostPart:${spec.port}${if (query.isNotEmpty()) "?$query" else ""}$frag"
            }
            "anytls" -> {
                val q = linkedMapOf<String, String>()
                if (spec.sni.isNotBlank()) q["sni"] = spec.sni
                if (spec.allowInsecure) q["insecure"] = "1"
                if (spec.alpn.isNotBlank()) q["alpn"] = spec.alpn
                if (spec.fingerprint.isNotBlank()) q["fp"] = spec.fingerprint
                val query = buildQuery(q)
                "anytls://${urlEncode(spec.password)}@$hostPart:${spec.port}${if (query.isNotEmpty()) "?$query" else ""}$frag"
            }
            else -> ""
        }
    }

    fun dedupKey(rawUri: String): String {
        val spec = parseProxySpec(rawUri)
        if (spec != null) {
            val normalized = encodeProxySpec(spec, "")
            if (normalized.isNotBlank()) return normalized
        }
        val (base, _) = splitBaseAndFrag(rawUri)
        return base.trim()
    }

    private val XRAY_NETWORKS = setOf("tcp", "ws", "grpc", "xhttp", "httpupgrade", "kcp")

    fun isXraySupported(spec: ProxySpec): Boolean {
        val network = spec.network.trim().lowercase().ifBlank { "tcp" }
        val realityOk = spec.security != "reality" || spec.publicKey.trim().length in 40..50
        return realityOk && when (spec.type) {
            "vless", "vmess" -> spec.uuid.isNotBlank() && network in XRAY_NETWORKS
            "trojan" -> spec.password.isNotBlank() && network in XRAY_NETWORKS
            "ss" -> spec.method.isNotBlank()
            "hysteria2" -> spec.obfs.isBlank()
            else -> false
        }
    }

    fun isXraySupported(uri: String): Boolean {
        val spec = parseProxySpec(uri) ?: return false
        return isXraySupported(spec)
    }

    fun encodeFromJsonObject(obj: JsonObject, lineHint: Int = 1): Pair<Int, String>? {
        val protocol = obj.str("protocol").trim().lowercase()
        if (protocol.isBlank()) return null
        val spec = jsonOutboundToSpec(obj, protocol) ?: return null
        val uri = encodeProxySpec(spec, obj.str("tag").ifBlank { spec.remark })
        if (uri.isBlank()) return null
        return lineHint to uri
    }

    private fun jsonOutboundToSpec(obj: JsonObject, protocol: String): ProxySpec? {
        val settings = obj.getAsJsonObject("settings") ?: JsonObject()
        return when (protocol) {
            "vless" -> {
                val vnext = settings.arr("vnext")?.firstOrNull()?.asJsonObject ?: return null
                val host = vnext.str("address").trim()
                val port = vnext.get("port")?.let { runCatching { it.asInt }.getOrNull() } ?: 443
                val user = vnext.arr("users")?.firstOrNull()?.asJsonObject ?: return null
                val id = user.str("id").trim()
                if (host.isBlank() || id.isBlank() || port !in 1..65535) return null
                val stream = obj.getAsJsonObject("streamSettings") ?: JsonObject()
                val base = streamToSpecBase(stream, host)
                ProxySpec(
                    type = "vless",
                    host = host,
                    port = port,
                    uuid = id,
                    encryption = user.str("encryption").ifBlank { "none" },
                    flow = user.str("flow"),
                    network = base.network,
                    security = base.security,
                    headerType = base.headerType,
                    sni = base.sni,
                    hostHeader = base.hostHeader,
                    path = base.path,
                    serviceName = base.serviceName,
                    mode = base.mode,
                    extra = base.extra,
                    alpn = base.alpn,
                    fingerprint = base.fingerprint,
                    allowInsecure = base.allowInsecure,
                    publicKey = base.publicKey,
                    shortId = base.shortId,
                    spiderX = base.spiderX,
                    kcpSeed = base.kcpSeed,
                    remark = obj.str("tag")
                )
            }
            "vmess" -> {
                val vnext = settings.arr("vnext")?.firstOrNull()?.asJsonObject ?: return null
                val host = vnext.str("address").trim()
                val port = vnext.get("port")?.let { runCatching { it.asInt }.getOrNull() } ?: 443
                val user = vnext.arr("users")?.firstOrNull()?.asJsonObject ?: return null
                val id = user.str("id").trim()
                if (host.isBlank() || id.isBlank() || port !in 1..65535) return null
                val stream = obj.getAsJsonObject("streamSettings") ?: JsonObject()
                val base = streamToSpecBase(stream, host)
                ProxySpec(
                    type = "vmess",
                    host = host,
                    port = port,
                    uuid = id,
                    alterId = user.get("alterId")?.let { runCatching { it.asInt }.getOrNull() } ?: user.str("alterId").toIntOrNull() ?: 0,
                    cipher = user.str("security").ifBlank { "auto" },
                    network = base.network,
                    security = base.security,
                    headerType = base.headerType,
                    sni = base.sni,
                    hostHeader = base.hostHeader,
                    path = base.path,
                    serviceName = base.serviceName,
                    mode = base.mode,
                    extra = base.extra,
                    alpn = base.alpn,
                    fingerprint = base.fingerprint,
                    allowInsecure = base.allowInsecure,
                    publicKey = base.publicKey,
                    shortId = base.shortId,
                    spiderX = base.spiderX,
                    kcpSeed = base.kcpSeed,
                    remark = obj.str("tag")
                )
            }
            "trojan" -> {
                val server = settings.arr("servers")?.firstOrNull()?.asJsonObject ?: return null
                val host = server.str("address").trim()
                val port = server.get("port")?.let { runCatching { it.asInt }.getOrNull() } ?: 443
                val password = server.str("password")
                if (host.isBlank() || password.isBlank() || port !in 1..65535) return null
                val stream = obj.getAsJsonObject("streamSettings") ?: JsonObject()
                val base = streamToSpecBase(stream, host, defaultSecurity = "tls")
                ProxySpec(
                    type = "trojan",
                    host = host,
                    port = port,
                    password = password,
                    network = base.network,
                    security = base.security,
                    headerType = base.headerType,
                    sni = base.sni,
                    hostHeader = base.hostHeader,
                    path = base.path,
                    serviceName = base.serviceName,
                    mode = base.mode,
                    extra = base.extra,
                    alpn = base.alpn,
                    fingerprint = base.fingerprint,
                    allowInsecure = base.allowInsecure,
                    publicKey = base.publicKey,
                    shortId = base.shortId,
                    spiderX = base.spiderX,
                    remark = obj.str("tag")
                )
            }
            "shadowsocks" -> {
                val server = settings.arr("servers")?.firstOrNull()?.asJsonObject ?: return null
                val host = server.str("address").trim()
                val port = server.get("port")?.let { runCatching { it.asInt }.getOrNull() } ?: 8388
                val method = server.str("method")
                val password = server.str("password")
                if (host.isBlank() || method.isBlank() || port !in 1..65535) return null
                ProxySpec(
                    type = "ss",
                    host = host,
                    port = port,
                    method = method,
                    password = password,
                    remark = obj.str("tag")
                )
            }
            "hysteria" -> {
                val addr = settings.str("address").trim()
                val port = settings.get("port")?.let { runCatching { it.asInt }.getOrNull() } ?: 443
                val version = settings.get("version")?.let { runCatching { it.asInt }.getOrNull() } ?: 2
                val stream = obj.getAsJsonObject("streamSettings") ?: JsonObject()
                val hy = stream.getAsJsonObject("hysteriaSettings")
                val hyVersion = hy?.get("version")?.let { runCatching { it.asInt }.getOrNull() } ?: version
                if (addr.isBlank() || port !in 1..65535 || hyVersion != 2 || version != 2) return null
                val auth = hy?.str("auth").orEmpty().ifBlank { settings.str("auth") }
                val tls = stream.getAsJsonObject("tlsSettings") ?: JsonObject()
                ProxySpec(
                    type = "hysteria2",
                    host = addr,
                    port = port,
                    password = auth,
                    security = "tls",
                    sni = tls.str("serverName"),
                    alpn = tls.arrToString("alpn"),
                    fingerprint = tls.str("fingerprint"),
                    allowInsecure = tls.bool("allowInsecure"),
                    remark = obj.str("tag")
                )
            }
            else -> null
        }
    }

    private data class StreamBase(
        var network: String = "tcp",
        var security: String = "none",
        var headerType: String = "none",
        var sni: String = "",
        var hostHeader: String = "",
        var path: String = "",
        var serviceName: String = "",
        var mode: String = "",
        var extra: String = "",
        var alpn: String = "",
        var fingerprint: String = "",
        var allowInsecure: Boolean = false,
        var publicKey: String = "",
        var shortId: String = "",
        var spiderX: String = "",
        var kcpSeed: String = ""
    )

    private fun streamToSpecBase(stream: JsonObject, fallbackHost: String, defaultSecurity: String = "none"): StreamBase {
        val b = StreamBase()
        b.network = normalizeNetwork(stream.str("network"))
        b.security = normalizeSecurity(stream.str("security").ifBlank { defaultSecurity })
        val tls = stream.getAsJsonObject("tlsSettings")
        val reality = stream.getAsJsonObject("realitySettings")
        b.sni = (tls?.str("serverName")?.ifBlank { null } ?: reality?.str("serverName").orEmpty()).ifBlank { "" }
        b.alpn = tls?.arrToString("alpn").orEmpty().ifBlank { stream.arrToString("alpn") }
        b.fingerprint = tls?.str("fingerprint").orEmpty().ifBlank { reality?.str("fingerprint").orEmpty() }
        b.allowInsecure = tls?.bool("allowInsecure") == true
        b.publicKey = reality?.str("publicKey").orEmpty()
        b.shortId = reality?.str("shortId").orEmpty()
        b.spiderX = reality?.str("spiderX").orEmpty()

        when (b.network) {
            "ws" -> {
                val ws = stream.getAsJsonObject("wsSettings")
                b.path = ws?.str("path").orEmpty().ifBlank { "/" }
                b.hostHeader = ws?.getAsJsonObject("headers")?.str("Host").orEmpty().ifBlank { ws?.str("host").orEmpty() }
            }
            "httpupgrade" -> {
                val hu = stream.getAsJsonObject("httpupgradeSettings")
                b.path = hu?.str("path").orEmpty().ifBlank { "/" }
                b.hostHeader = hu?.str("host").orEmpty()
            }
            "grpc" -> {
                val grpc = stream.getAsJsonObject("grpcSettings")
                b.serviceName = grpc?.str("serviceName").orEmpty()
                b.hostHeader = grpc?.str("authority").orEmpty()
                if (grpc?.bool("multiMode") == true) b.mode = "multi"
            }
            "xhttp" -> {
                val xhttp = stream.getAsJsonObject("xhttpSettings") ?: stream.getAsJsonObject("splithttpSettings")
                b.path = xhttp?.str("path").orEmpty().ifBlank { "/" }
                b.hostHeader = xhttp?.str("host").orEmpty()
                b.mode = xhttp?.str("mode").orEmpty()
                val extra = xhttp?.get("extra")
                if (extra != null && !extra.isJsonNull) b.extra = gson.toJson(extra)
            }
            "kcp" -> {
                val kcp = stream.getAsJsonObject("kcpSettings")
                b.kcpSeed = kcp?.str("seed").orEmpty()
                val hdr = kcp?.getAsJsonObject("header")
                b.headerType = hdr?.str("type").orEmpty().ifBlank { "none" }
            }
            "tcp" -> {
                val tcp = stream.getAsJsonObject("rawSettings") ?: stream.getAsJsonObject("tcpSettings")
                val hdr = tcp?.getAsJsonObject("header")
                val hdrType = hdr?.str("type").orEmpty()
                if (hdrType == "http") {
                    b.headerType = "http"
                    val req = hdr?.getAsJsonObject("request")
                    b.path = req?.arr("path")?.firstOrNull()?.let { runCatching { it.asString }.getOrNull() }.orEmpty()
                    val hostEl = req?.getAsJsonObject("headers")?.get("Host")
                    b.hostHeader = when {
                        hostEl == null || hostEl.isJsonNull -> ""
                        hostEl.isJsonArray -> hostEl.asJsonArray.firstOrNull()?.let { runCatching { it.asString }.getOrNull() }.orEmpty()
                        hostEl.isJsonPrimitive -> hostEl.asString
                        else -> ""
                    }
                }
            }
        }
        if (b.sni.isBlank() && b.hostHeader.isNotBlank()) b.sni = b.hostHeader
        return b
    }

    private fun JsonObject.arr(key: String) = try {
        getAsJsonArray(key)
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.arrToString(key: String): String = try {
        getAsJsonArray(key)?.mapNotNull { el -> runCatching { el.asString }.getOrNull() }?.joinToString(",") ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun JsonObject.bool(key: String): Boolean = try {
        val el = get(key) ?: return false
        if (el.isJsonPrimitive) {
            if (el.asJsonPrimitive.isBoolean) el.asBoolean else truthy(el.asString)
        } else false
    } catch (_: Exception) {
        false
    }
}

/** Extracts Xray/V2Box/Happ/Streisand JSON outbounds from JSON or NDJSON input. */
object JsonConfigParser {
    fun extract(text: String): List<Pair<Int, String>> {
        val trimmed = text.trim()
        if (!trimmed.contains("\"outbounds\"") && !trimmed.contains("\"protocol\"") && !trimmed.startsWith("{") && !trimmed.startsWith("[")) {
            return emptyList()
        }
        val roots = mutableListOf<JsonElement>()
        try {
            val reader = com.google.gson.stream.JsonReader(StringReader(trimmed))
            reader.isLenient = true
            while (reader.hasNext()) {
                val el = JsonParser.parseReader(reader)
                if (el != null && !el.isJsonNull) roots.add(el)
            }
        } catch (_: Exception) {
            return emptyList()
        }
        if (roots.isEmpty()) return emptyList()

        val result = mutableListOf<Pair<Int, String>>()
        var hint = 1
        fun addElement(el: JsonElement) {
            when {
                el.isJsonArray -> el.asJsonArray.forEach { addElement(it) }
                el.isJsonObject -> {
                    val obj = el.asJsonObject
                    val outbounds = obj.get("outbounds")
                    if (outbounds != null && outbounds.isJsonArray) {
                        outbounds.asJsonArray.forEach { ob ->
                            if (ob.isJsonObject) {
                                val built = ProtocolUtils.encodeFromJsonObject(ob.asJsonObject, hint)
                                if (built != null) {
                                    result.add(built)
                                    hint++
                                }
                            }
                        }
                    } else if (obj.has("protocol") && obj.has("settings")) {
                        val built = ProtocolUtils.encodeFromJsonObject(obj, hint)
                        if (built != null) {
                            result.add(built)
                            hint++
                        }
                    }
                }
            }
        }
        roots.forEach { addElement(it) }
        return result
    }
}
