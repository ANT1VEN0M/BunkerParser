package com.bunker.parser.core

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

object XrayConfigBuilder {
    private val gson = Gson()

    fun buildConfig(rawUri: String): String? {
        val spec = ProtocolUtils.parseProxySpec(rawUri) ?: return null
        if (!ProtocolUtils.isXraySupported(spec)) return null
        val outbound = when (spec.type) {
            "vless" -> buildVlessOutbound(spec)
            "vmess" -> buildVmessOutbound(spec)
            "trojan" -> buildTrojanOutbound(spec)
            "ss" -> buildShadowsocksOutbound(spec)
            "hysteria2" -> buildHysteria2Outbound(spec)
            else -> null
        } ?: return null

        val root = JsonObject()
        root.add("log", JsonObject().apply { addProperty("loglevel", "none") })
        root.add("outbounds", JsonArray().apply { add(outbound) })
        return gson.toJson(root)
    }

    private fun buildVlessOutbound(spec: ProxySpec): JsonObject? {
        if (spec.uuid.isBlank()) return null
        val outbound = JsonObject().apply {
            addProperty("tag", "proxy")
            addProperty("protocol", "vless")
        }
        val user = JsonObject().apply {
            addProperty("id", spec.uuid)
            addProperty("encryption", spec.encryption.ifBlank { "none" })
            if (spec.network == "tcp" && spec.flow.isNotBlank()) {
                addProperty("flow", spec.flow)
            }
        }
        val server = JsonObject().apply {
            addProperty("address", spec.host)
            addProperty("port", spec.port)
            add("users", JsonArray().apply { add(user) })
        }
        outbound.add("settings", JsonObject().apply {
            add("vnext", JsonArray().apply { add(server) })
        })
        val stream = buildStreamSettings(spec) ?: return null
        outbound.add("streamSettings", stream)
        return outbound
    }

    private fun buildVmessOutbound(spec: ProxySpec): JsonObject? {
        if (spec.uuid.isBlank()) return null
        val outbound = JsonObject().apply {
            addProperty("tag", "proxy")
            addProperty("protocol", "vmess")
        }
        val user = JsonObject().apply {
            addProperty("id", spec.uuid)
            addProperty("alterId", spec.alterId)
            addProperty("security", spec.cipher.ifBlank { "auto" })
        }
        val server = JsonObject().apply {
            addProperty("address", spec.host)
            addProperty("port", spec.port)
            add("users", JsonArray().apply { add(user) })
        }
        outbound.add("settings", JsonObject().apply {
            add("vnext", JsonArray().apply { add(server) })
        })
        val stream = buildStreamSettings(spec) ?: return null
        outbound.add("streamSettings", stream)
        return outbound
    }

    private fun buildTrojanOutbound(spec: ProxySpec): JsonObject? {
        if (spec.password.isBlank()) return null
        val outbound = JsonObject().apply {
            addProperty("tag", "proxy")
            addProperty("protocol", "trojan")
        }
        val server = JsonObject().apply {
            addProperty("address", spec.host)
            addProperty("port", spec.port)
            addProperty("password", spec.password)
        }
        outbound.add("settings", JsonObject().apply {
            add("servers", JsonArray().apply { add(server) })
        })
        val stream = buildStreamSettings(spec) ?: return null
        outbound.add("streamSettings", stream)
        return outbound
    }

    private fun buildShadowsocksOutbound(spec: ProxySpec): JsonObject? {
        if (spec.method.isBlank()) return null
        val outbound = JsonObject().apply {
            addProperty("tag", "proxy")
            addProperty("protocol", "shadowsocks")
        }
        val server = JsonObject().apply {
            addProperty("address", spec.host)
            addProperty("port", spec.port)
            addProperty("method", spec.method)
            addProperty("password", spec.password)
        }
        outbound.add("settings", JsonObject().apply {
            add("servers", JsonArray().apply { add(server) })
        })
        outbound.add("streamSettings", JsonObject().apply { addProperty("network", "tcp") })
        return outbound
    }

    private fun buildHysteria2Outbound(spec: ProxySpec): JsonObject? {
        // Xray's Hysteria client supports only v2 and has no Salamander obfs support.
        if (spec.obfs.isNotBlank()) return null
        val outbound = JsonObject().apply {
            addProperty("tag", "proxy")
            addProperty("protocol", "hysteria")
        }
        val settings = JsonObject().apply {
            addProperty("address", spec.host)
            addProperty("port", spec.port)
            addProperty("version", 2)
        }
        outbound.add("settings", settings)

        val stream = JsonObject().apply {
            addProperty("network", "hysteria")
            addProperty("security", "tls")
            add("hysteriaSettings", JsonObject().apply {
                addProperty("version", 2)
                addProperty("auth", spec.password)
            })
            val tls = JsonObject().apply {
                addProperty("serverName", spec.sni.ifBlank { spec.host })
                if (spec.allowInsecure) addProperty("allowInsecure", true)
                if (spec.alpn.isNotBlank()) {
                    add("alpn", JsonArray().apply {
                        spec.alpn.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
                    })
                }
                if (spec.fingerprint.isNotBlank()) addProperty("fingerprint", spec.fingerprint)
            }
            add("tlsSettings", tls)
        }
        outbound.add("streamSettings", stream)
        return outbound
    }

    private fun buildStreamSettings(spec: ProxySpec): JsonObject? {
        val stream = JsonObject()
        val network = when (spec.network.trim().lowercase()) {
            "", "tcp", "raw" -> "tcp"
            "ws", "websocket" -> "ws"
            "grpc", "gun" -> "grpc"
            "xhttp", "splithttp" -> "xhttp"
            "httpupgrade" -> "httpupgrade"
            "kcp", "mkcp" -> "kcp"
            // The pinned Xray core removed the legacy HTTP/2 and QUIC transports.
            "h2", "http", "quic" -> return null
            else -> return null
        }
        stream.addProperty("network", network)

        val sni = spec.sni.ifBlank { spec.hostHeader }.ifBlank { spec.host }
        val hostValue = spec.hostHeader.ifBlank { spec.sni }.ifBlank { spec.host }
        val path = spec.path.ifBlank { "/" }

        when (network) {
            "ws" -> {
                val ws = JsonObject().apply {
                    addProperty("path", path)
                    if (hostValue.isNotBlank()) {
                        add("headers", JsonObject().apply { addProperty("Host", hostValue) })
                    }
                }
                stream.add("wsSettings", ws)
            }
            "httpupgrade" -> {
                stream.add("httpupgradeSettings", JsonObject().apply {
                    addProperty("path", path)
                    if (hostValue.isNotBlank()) addProperty("host", hostValue)
                })
            }
            "grpc" -> {
                val serviceName = spec.serviceName.ifBlank { spec.path.trim('/') }
                stream.add("grpcSettings", JsonObject().apply {
                    if (serviceName.isNotEmpty()) addProperty("serviceName", serviceName)
                    if (spec.hostHeader.isNotBlank()) addProperty("authority", spec.hostHeader)
                    if (spec.mode.equals("multi", true)) addProperty("multiMode", true)
                })
            }
            "xhttp" -> {
                val xhttp = JsonObject().apply {
                    addProperty("path", path)
                    addProperty("mode", spec.mode.ifBlank { "auto" })
                    if (hostValue.isNotBlank()) addProperty("host", hostValue)
                    if (spec.extra.isNotBlank()) {
                        sanitizeExtraJson(spec.extra)?.let { add("extra", it) }
                    }
                }
                stream.add("xhttpSettings", xhttp)
            }
            "kcp" -> {
                val kcp = JsonObject().apply {
                    if (spec.kcpSeed.isNotBlank()) addProperty("seed", spec.kcpSeed)
                    if (spec.headerType.isNotBlank() && spec.headerType != "none") {
                        add("header", JsonObject().apply { addProperty("type", spec.headerType) })
                    }
                }
                stream.add("kcpSettings", kcp)
            }
            "tcp" -> {
                if (spec.headerType.equals("http", true)) {
                    val tcp = JsonObject()
                    val req = JsonObject().apply {
                        add("path", JsonArray().apply { add(if (spec.path.isBlank()) "/" else spec.path) })
                        if (hostValue.isNotBlank()) {
                            add("headers", JsonObject().apply {
                                add("Host", JsonArray().apply { add(hostValue) })
                            })
                        }
                    }
                    val hdr = JsonObject().apply {
                        addProperty("type", "http")
                        add("request", req)
                    }
                    tcp.add("header", hdr)
                    stream.add("tcpSettings", tcp)
                }
            }
        }

        when (spec.security.trim().lowercase()) {
            "reality" -> {
                val pbk = spec.publicKey.trim()
                if (pbk.length !in 40..50) return null
                stream.addProperty("security", "reality")
                stream.add("realitySettings", JsonObject().apply {
                    addProperty("serverName", sni)
                    addProperty("fingerprint", spec.fingerprint.ifBlank { "chrome" })
                    addProperty("show", false)
                    addProperty("publicKey", pbk)
                    addProperty("shortId", spec.shortId.trim())
                    addProperty("spiderX", spec.spiderX.ifBlank { "/" })
                })
            }
            "tls", "xtls" -> {
                stream.addProperty("security", "tls")
                val tls = JsonObject().apply {
                    addProperty("serverName", sni)
                    if (spec.allowInsecure) addProperty("allowInsecure", true)
                    val fp = spec.fingerprint.ifBlank { "chrome" }
                    if (fp.isNotEmpty()) addProperty("fingerprint", fp)
                    if (spec.alpn.isNotBlank()) {
                        add("alpn", JsonArray().apply {
                            spec.alpn.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
                        })
                    }
                }
                stream.add("tlsSettings", tls)
            }
            else -> stream.addProperty("security", "none")
        }
        return stream
    }

    fun sanitizeExtraJson(rawExtra: String): JsonObject? {
        return try {
            val element = gson.fromJson(rawExtra, JsonElement::class.java)
            if (element != null && element.isJsonObject) {
                sanitizeElement(element.asJsonObject)
                element.asJsonObject
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeElement(obj: JsonObject) {
        val keys = obj.keySet().toList()
        for (k in keys) {
            val v = obj.get(k)
            if (v.isJsonPrimitive && v.asJsonPrimitive.isString) {
                val str = v.asString
                val intVal = str.toLongOrNull()
                if (intVal != null) {
                    obj.addProperty(k, intVal)
                }
            } else if (v.isJsonObject) {
                sanitizeElement(v.asJsonObject)
            }
        }
    }
}
