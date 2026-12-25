package com.bunker.parser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolUtilsTest {

    @Test
    fun parsesVlessRealityAndRoundTrips() {
        val uri = "vless://11111111-2222-3333-4444-555555555555@example.com:443?type=ws&security=reality&sni=cdn.example.com&host=cdn.example.com&path=%2Fws%3Fed%3D2048&pbk=abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ&sid=ab12&fp=chrome&spx=%2F&flow=xtls-rprx-vision&encryption=none#Node%201"
        val spec = ProtocolUtils.parseProxySpec(uri)
        assertNotNull(spec)
        spec!!
        assertEquals("vless", spec.type)
        assertEquals("example.com", spec.host)
        assertEquals(443, spec.port)
        assertEquals("ws", spec.network)
        assertEquals("reality", spec.security)
        assertEquals("cdn.example.com", spec.sni)
        assertEquals("/ws?ed=2048", spec.path)
        assertEquals("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ", spec.publicKey)
        assertEquals("Node 1", spec.remark)

        val encoded = ProtocolUtils.encodeProxySpec(spec)
        val reparsed = ProtocolUtils.parseProxySpec(encoded)
        assertNotNull(reparsed)
        assertEquals(spec.copy(remark = ""), reparsed!!.copy(remark = ""))
    }

    @Test
    fun parsesLegacyVmessBase64AndEncodesBack() {
        val json = "{\"v\":\"2\",\"ps\":\"Legacy\",\"add\":\"1.2.3.4\",\"port\":\"8443\",\"id\":\"11111111-2222-3333-4444-555555555555\",\"aid\":\"0\",\"scy\":\"auto\",\"net\":\"grpc\",\"type\":\"none\",\"host\":\"\",\"path\":\"svc\",\"tls\":\"tls\",\"sni\":\"grpc.example.com\"}"
        val uri = "vmess://" + ProtocolUtils.encodeBase64(json)
        val spec = ProtocolUtils.parseProxySpec(uri)
        assertNotNull(spec)
        spec!!
        assertEquals("vmess", spec.type)
        assertEquals("1.2.3.4", spec.host)
        assertEquals(8443, spec.port)
        assertEquals("tls", spec.security)
        assertEquals("grpc", spec.network)
        assertEquals("svc", spec.serviceName)
        assertEquals("Legacy", spec.remark)
        val encoded = ProtocolUtils.encodeProxySpec(spec, "Renamed")
        val reparsed = ProtocolUtils.parseProxySpec(encoded)
        assertNotNull(reparsed)
        assertEquals("Renamed", reparsed!!.remark)
        assertEquals("svc", reparsed.serviceName)
    }

    @Test
    fun parsesVmessUriFormatAndFlagTls() {
        val uri = "vmess://11111111-2222-3333-4444-555555555555@host.example:443?type=ws&path=%2Fvm&host=cdn.example&tls=1&sni=cdn.example#VM"
        val spec = ProtocolUtils.parseProxySpec(uri)
        assertNotNull(spec)
        spec!!
        assertEquals("vmess", spec.type)
        assertEquals("tls", spec.security)
        assertEquals("ws", spec.network)
        assertEquals("/vm", spec.path)
        assertEquals("cdn.example", spec.hostHeader)
    }

    @Test
    fun parsesTrojanShadowsocksHysteriaTuicAndAnyTls() {
        val trojan = ProtocolUtils.parseProxySpec("trojan://p%40ss@t.example:443?type=ws&path=%2Ft&sni=t.example#T")
        assertNotNull(trojan)
        assertEquals("p@ss", trojan!!.password)
        assertEquals("tls", trojan.security)
        assertEquals("ws", trojan.network)

        val ss = ProtocolUtils.parseProxySpec("ss://" + ProtocolUtils.encodeBase64Url("aes-256-gcm:secret") + "@s.example:8388#SS")
        assertNotNull(ss)
        assertEquals("aes-256-gcm", ss!!.method)
        assertEquals("secret", ss.password)
        assertNull(ProtocolUtils.parseProxySpec("ss://" + ProtocolUtils.encodeBase64Url("aes-256-gcm:secret") + "@s.example:8388?plugin=obfs-local#SS"))

        val hy2 = ProtocolUtils.parseProxySpec("hysteria2://pass@h.example:443?obfs=salamander&obfs-password=ob&sni=h.example&insecure=1#H2")
        assertNotNull(hy2)
        assertEquals("hysteria2", hy2!!.type)
        assertEquals("salamander", hy2.obfs)
        assertEquals("ob", hy2.obfsPassword)
        assertTrue(hy2.allowInsecure)
        assertFalse(ProtocolUtils.isXraySupported(hy2))

        val hy1 = ProtocolUtils.parseProxySpec("hysteria://h1.example:443?auth=authstr&peer=h1.example&upmbps=20&downmbps=100#H1")
        assertNotNull(hy1)
        assertEquals("hysteria", hy1!!.type)
        assertEquals("authstr", hy1.authStr)
        assertFalse(ProtocolUtils.isXraySupported(hy1))

        val tuic = ProtocolUtils.parseProxySpec("tuic://11111111-2222-3333-4444-555555555555:pass@tu.example:443?sni=tu.example&alpn=h3&congestion_control=bbr&udp_relay_mode=native#TU")
        assertNotNull(tuic)
        assertEquals("tuic", tuic!!.type)
        assertEquals("11111111-2222-3333-4444-555555555555", tuic.uuid)
        assertEquals("bbr", tuic.protocol)
        assertFalse(ProtocolUtils.isXraySupported(tuic))

        val anytls = ProtocolUtils.parseProxySpec("anytls://secret@a.example:443?sni=a.example&fp=chrome#A")
        assertNotNull(anytls)
        assertEquals("anytls", anytls!!.type)
        assertFalse(ProtocolUtils.isXraySupported(anytls))
    }

    @Test
    fun xraySupportMatrixMatchesEmbeddedCore() {
        assertTrue(ProtocolUtils.isXraySupported("vless://u@e.com:443?type=ws&security=tls#a"))
        assertTrue(ProtocolUtils.isXraySupported("vless://u@e.com:443?type=xhttp&security=tls#a"))
        assertTrue(ProtocolUtils.isXraySupported("vless://u@e.com:443?type=httpupgrade&security=tls#a"))
        assertTrue(ProtocolUtils.isXraySupported("vmess://u@e.com:443?type=tcp&tls=tls#a"))
        assertFalse(ProtocolUtils.isXraySupported("vless://u@e.com:443?type=h2&security=tls#a"))
        assertFalse(ProtocolUtils.isXraySupported("vless://u@e.com:443?type=quic&security=tls#a"))
        assertFalse(ProtocolUtils.isXraySupported("vless://u@e.com:443?type=tcp&security=reality&pbk=short#a"))
        assertTrue(ProtocolUtils.isXraySupported("hysteria2://p@e.com:443?sni=e.com#a"))
        assertFalse(ProtocolUtils.isXraySupported("hysteria2://p@e.com:443?sni=e.com&obfs=salamander#a"))
    }

    @Test
    fun dedupKeyIgnoresRemarkAndNormalizesEquivalentUris() {
        val a = "vless://11111111-2222-3333-4444-555555555555@e.com:443?type=ws&security=tls&sni=e.com#One"
        val b = "vless://11111111-2222-3333-4444-555555555555@e.com:443?security=tls&sni=e.com&type=ws#Two"
        assertEquals(ProtocolUtils.dedupKey(a), ProtocolUtils.dedupKey(b))
        assertTrue(ProtocolUtils.unescapeHtml("a=1&amp;b=2").contains("&"))
    }
}
