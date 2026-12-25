package com.bunker.parser.core

import com.bunker.parser.model.CheckItem
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuilderTest {

    private fun item(uri: String) = CheckItem(1, 1, uri, "test", "host", 443, uri.substringBefore("#"))

    @Test
    fun xrayBuildsVlessRealityWithExtraAndRejectsUnsupported() {
        val extra = "%7B%22downloadSettings%22%3A%7B%22address%22%3A%22d.example%22%2C%22port%22%3A443%7D%7D"
        val uri = "vless://11111111-2222-3333-4444-555555555555@e.com:443?type=xhttp&security=reality&sni=e.com&pbk=abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ&sid=ab12&mode=packet-up&extra=$extra&fp=chrome&spx=%2F#X"
        val config = XrayConfigBuilder.buildConfig(uri)
        assertNotNull(config)
        val root = JsonParser.parseString(config).asJsonObject
        val outbound = root.getAsJsonArray("outbounds")[0].asJsonObject
        assertEquals("vless", outbound.get("protocol").asString)
        val stream = outbound.getAsJsonObject("streamSettings")
        assertEquals("xhttp", stream.get("network").asString)
        assertEquals("reality", stream.get("security").asString)
        val reality = stream.getAsJsonObject("realitySettings")
        assertEquals("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ", reality.get("publicKey").asString)
        assertEquals("ab12", reality.get("shortId").asString)
        val xhttp = stream.getAsJsonObject("xhttpSettings")
        assertEquals("packet-up", xhttp.get("mode").asString)
        assertEquals("d.example", xhttp.getAsJsonObject("extra").getAsJsonObject("downloadSettings").get("address").asString)

        assertNotNull(XrayConfigBuilder.buildConfig("vless://u@e.com:443?type=ws&security=tls#a"))
        assertNotNull(XrayConfigBuilder.buildConfig("vmess://11111111-2222-3333-4444-555555555555@e.com:443?type=grpc&tls=tls&path=svc#a"))
        assertNotNull(XrayConfigBuilder.buildConfig("trojan://p@e.com:443?type=ws&sni=e.com#a"))
        assertNotNull(XrayConfigBuilder.buildConfig("ss://" + ProtocolUtils.encodeBase64Url("aes-256-gcm:pw") + "@e.com:8388#a"))
        assertNotNull(XrayConfigBuilder.buildConfig("hysteria2://pw@e.com:443?sni=e.com#a"))
        assertNull(XrayConfigBuilder.buildConfig("vless://u@e.com:443?type=h2&security=tls#a"))
        assertNull(XrayConfigBuilder.buildConfig("vless://u@e.com:443?type=ws&security=reality&pbk=short#a"))
        assertNull(XrayConfigBuilder.buildConfig("hysteria2://pw@e.com:443?obfs=salamander#a"))
        assertNull(XrayConfigBuilder.buildConfig("tuic://11111111-2222-3333-4444-555555555555:pw@e.com:443#a"))
    }

    @Test
    fun xrayHysteria2UsesVersionTwoSettings() {
        val config = XrayConfigBuilder.buildConfig("hysteria2://auth@hy.example:443?sni=hy.example&alpn=h3&insecure=1#H")!!
        val outbound = JsonParser.parseString(config).asJsonObject.getAsJsonArray("outbounds")[0].asJsonObject
        assertEquals("hysteria", outbound.get("protocol").asString)
        val settings = outbound.getAsJsonObject("settings")
        assertEquals(2, settings.get("version").asInt)
        assertEquals("auth", outbound.getAsJsonObject("streamSettings").getAsJsonObject("hysteriaSettings").get("auth").asString)
        assertTrue(outbound.getAsJsonObject("streamSettings").getAsJsonObject("tlsSettings").get("allowInsecure").asBoolean)
    }

    @Test
    fun mihomoBuildsAllSupportedProtocols() {
        val cases = listOf(
            "vless://11111111-2222-3333-4444-555555555555@e.com:443?type=ws&security=tls&sni=e.com&path=%2Fws#a" to "type: vless",
            "vmess://11111111-2222-3333-4444-555555555555@e.com:443?type=h2&tls=tls&host=e.com&path=%2Fh2#a" to "type: vmess",
            "trojan://pw@e.com:443?type=grpc&serviceName=svc&sni=e.com#a" to "type: trojan",
            "ss://" + ProtocolUtils.encodeBase64Url("aes-256-gcm:pw") + "@e.com:8388#a" to "type: ss",
            "hysteria2://pw@e.com:443?sni=e.com&obfs=salamander&obfs-password=ob#a" to "type: hysteria2",
            "hysteria://e.com:443?auth=a&peer=e.com&obfsParam=ob#a" to "type: hysteria",
            "tuic://11111111-2222-3333-4444-555555555555:pw@e.com:443?sni=e.com&alpn=h3#a" to "type: tuic",
            "anytls://pw@e.com:443?sni=e.com&fp=chrome#a" to "type: anytls"
        )
        cases.forEach { (uri, expected) ->
            val yaml = MihomoCoreManager.buildProxy(item(uri), "n1")
            assertNotNull("expected supported: $uri", yaml)
            assertTrue("missing $expected in\n$yaml", yaml!!.contains(expected))
            assertTrue(yaml.contains("  - name: \"n1\""))
        }
        val hy2 = MihomoCoreManager.buildProxy(item("hysteria2://pw@e.com:443?sni=e.com&obfs=salamander&obfs-password=ob#a"), "n1")!!
        assertTrue(hy2.contains("obfs-password: \"ob\""))
        val vmess = MihomoCoreManager.buildProxy(item("vmess://11111111-2222-3333-4444-555555555555@e.com:443?type=h2&tls=tls&host=e.com&path=%2Fh2#a"), "n1")!!
        assertTrue(vmess.contains("h2-opts:"))
        assertTrue(vmess.contains("      - \"e.com\""))
        val tuic = MihomoCoreManager.buildProxy(item("tuic://11111111-2222-3333-4444-555555555555:pw@e.com:443?sni=e.com&alpn=h3#a"), "n1")!!
        assertTrue(tuic.contains("alpn:"))
        assertTrue(tuic.contains("password: \"pw\""))
        assertFalse(tuic.contains("line:"))
    }

    @Test
    fun mihomoRejectsInvalidAndUnknownNodes() {
        assertNull(MihomoCoreManager.buildProxy(item("vless://u@e.com:443?type=unknown#a"), "n1"))
        assertNull(MihomoCoreManager.buildProxy(item("vless://@e.com:443#a"), "n1"))
        assertNull(MihomoCoreManager.buildProxy(item("wireguard://key@e.com:51820#a"), "n1"))
        assertNull(MihomoCoreManager.buildProxy(item("not-a-uri"), "n1"))
    }
}
