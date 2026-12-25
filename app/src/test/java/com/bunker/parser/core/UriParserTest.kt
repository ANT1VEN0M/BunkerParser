package com.bunker.parser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UriParserTest {

    @Test
    fun extractsMixedFormatsUnescapesHtmlDedupsAndRenumbers() {
        val input = """
            # comment
            vless://11111111-2222-3333-4444-555555555555@e.com:443?type=ws&amp;security=tls&amp;sni=e.com#One
            vless://11111111-2222-3333-4444-555555555555@e.com:443?type=ws&security=tls&sni=e.com#Duplicate
            trojan://pass@t.com:443?sni=t.com#Trojan
        """.trimIndent()
        val result = UriParser.extractWithStats(input)
        assertEquals(2, result.items.size)
        assertEquals(1, result.duplicatesRemoved)
        assertEquals(listOf(1, 2), result.items.map { it.seq })
        assertEquals("One", result.items[0].origRemark)
        assertEquals("trojan", result.items[1].scheme)
    }

    @Test
    fun extractsMihomoYamlBlockAndFlow() {
        val yaml = """
            mixed-port: 7890
            proxies:
              - name: "vless reality"
                type: vless
                server: edge.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                network: ws
                tls: true
                servername: cdn.example.com
                client-fingerprint: chrome
                reality-opts:
                  public-key: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ"
                  short-id: "ab12"
                ws-opts:
                  path: /ws
                  headers:
                    Host: cdn.example.com
              - {name: "hy2 node", type: hysteria2, server: hy.example.com, port: 443, password: "pw", sni: hy.example.com, obfs: salamander, obfs-password: obf, skip-cert-verify: true}
              - name: tuic node
                type: tuic
                server: tu.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                password: pass
                congestion-controller: bbr
                udp-relay-mode: native
                alpn: [h3, h2]
            rules:
              - MATCH,DIRECT
        """.trimIndent()
        val extracted = MihomoYamlParser.extract(yaml)
        assertEquals(3, extracted.size)
        val items = UriParser.extractItems(yaml)
        assertEquals(3, items.size)
        assertEquals("vless", items[0].scheme)
        assertEquals("edge.example.com", items[0].host)
        assertEquals("hysteria2", items[1].scheme)
        assertEquals("tuic", items[2].scheme)

        val vless = ProtocolUtils.parseProxySpec(items[0].rawUri)!!
        assertEquals("reality", vless.security)
        assertEquals("ws", vless.network)
        assertEquals("/ws", vless.path)
        assertEquals("cdn.example.com", vless.hostHeader)
        assertEquals("vless reality", vless.remark)
        assertTrue(ProtocolUtils.isXraySupported(vless))

        val hy2 = ProtocolUtils.parseProxySpec(items[1].rawUri)!!
        assertEquals("salamander", hy2.obfs)
        assertEquals("obf", hy2.obfsPassword)
        assertTrue(hy2.allowInsecure)

        val tuic = ProtocolUtils.parseProxySpec(items[2].rawUri)!!
        assertEquals("bbr", tuic.protocol)
        assertEquals("native", tuic.mode)
        assertEquals("h3,h2", tuic.alpn)
    }

    @Test
    fun extractsJsonOutboundsAndNdjson() {
        val json = """
            {
              "outbounds": [
                {
                  "tag": "vless-ws",
                  "protocol": "vless",
                  "settings": {"vnext": [{"address": "j.example.com", "port": 443, "users": [{"id": "11111111-2222-3333-4444-555555555555", "encryption": "none", "flow": ""}]}]},
                  "streamSettings": {"network": "ws", "security": "tls", "tlsSettings": {"serverName": "j.example.com", "allowInsecure": true}, "wsSettings": {"path": "/json", "headers": {"Host": "j.example.com"}}}
                },
                {
                  "tag": "hy2-json",
                  "protocol": "hysteria",
                  "settings": {"address": "hy.example.com", "port": 443, "version": 2},
                  "streamSettings": {"hysteriaSettings": {"version": 2, "auth": "authkey"}, "tlsSettings": {"serverName": "hy.example.com"}}
                }
              ]
            }
        """.trimIndent()
        val items = UriParser.extractItems(json)
        assertEquals(2, items.size)
        assertEquals("vless", items[0].scheme)
        assertEquals("hysteria2", items[1].scheme)
        val vless = ProtocolUtils.parseProxySpec(items[0].rawUri)!!
        assertEquals("/json", vless.path)
        assertEquals("j.example.com", vless.hostHeader)
        assertTrue(vless.allowInsecure)
        val hy2 = ProtocolUtils.parseProxySpec(items[1].rawUri)!!
        assertEquals("authkey", hy2.password)
        assertEquals("hy.example.com", hy2.host)
    }

    @Test
    fun renamesVmessAndOtherNodes() {
        val vmess = UriParser.parseLine(1, "vmess://11111111-2222-3333-4444-555555555555@h.com:443?type=ws&tls=tls#Old")!!
        val renamed = UriParser.rename(vmess, "New VMess")
        val repo = ProtocolUtils.parseProxySpec(renamed)
        assertNotNull(repo)
        assertEquals("New VMess", repo!!.remark)

        val vless = UriParser.parseLine(2, "vless://11111111-2222-3333-4444-555555555555@e.com:443?type=ws&amp;security=tls#Old")!!
        val renamedVless = UriParser.rename(vless, "New VLESS")
        assertTrue(renamedVless.startsWith("vless://"))
        assertEquals("New VLESS", ProtocolUtils.parseProxySpec(renamedVless)!!.remark)
    }

    @Test
    fun decodesBase64Subscription() {
        val raw = "vless://u@a.com:443?type=ws&security=tls#A\ntrojan://p@b.com:443#B"
        val encoded = ProtocolUtils.encodeBase64(raw)
        val items = UriParser.extractItems(encoded)
        assertEquals(2, items.size)
    }
}
