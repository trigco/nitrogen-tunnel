package com.trigco.nitrogen

import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/**
 * Synthetic-link parser tests only — no real server, UUID or
 * credential from any user screenshot belongs in here.
 */
class XrayParseTest {

    private val uuid = "11111111-2222-3333-4444-555555555555"
    private val pinHex = "ab".repeat(32)

    private fun profile(config: String) = TunnelProfile(
        profileType = ProfileType.XRAY,
        xrayConfig = config,
        profileSet = true,
    )

    @Test
    fun vlessWsTlsAllParamsParsedAndCarried() {
        val link = XrayConfig.parseLink(
            "vless://$uuid@cdn.example.com:443" +
                "?encryption=none&type=ws&security=tls" +
                "&sni=bug.example.com&host=cdn.example.com" +
                "&path=%2Fws%3Fed%3D2048&fp=chrome" +
                "&alpn=http%2F1.1&pcs=$pinHex" +
                "&vcn=bug.example.com#SG%20WS",
        )!!
        assertEquals("vless", link.protocol)
        assertEquals("cdn.example.com", link.host)
        assertEquals(443, link.port)
        assertEquals(uuid, link.id)
        assertEquals("ws", link.network)
        assertEquals("tls", link.security)
        assertEquals("bug.example.com", link.sni)
        assertEquals("cdn.example.com", link.hostHeader)
        assertEquals("/ws?ed=2048", link.path)
        assertEquals("chrome", link.fingerprint)
        assertEquals("http/1.1", link.alpn)
        assertEquals(pinHex, link.pinnedPeerCertSha256)
        assertEquals("bug.example.com", link.verifyPeerCertByName)
        assertEquals("none", link.encryption)
        assertEquals("SG WS", link.name)

        val json = JSONObject(
            XrayConfig.structuredProfileJson(
                profile(
                    "vless://$uuid@cdn.example.com:443" +
                        "?type=ws&security=tls&sni=bug.example.com" +
                        "&host=cdn.example.com&path=%2Fws" +
                        "&pcs=$pinHex",
                ),
            ),
        )
        assertEquals("bug.example.com", json.getString("serverName"))
        assertEquals("cdn.example.com", json.getString("host"))
        assertEquals("/ws", json.getString("path"))
        assertEquals(pinHex, json.getString("pinnedPeerCertSha256"))
        assertEquals("ws", json.getString("transport"))
        assertEquals("tls", json.getString("security"))
    }

    @Test
    fun vlessWsDefaultsFillSniHostAndPath() {
        // CDN address is an IP, only sni given: WS Host must
        // default to the SNI, path to "/", or the CDN 403s and
        // the tunnel sits connected at 0 B/s.
        val ip = XrayConfig.parseLink(
            "vless://$uuid@203.0.113.10:443" +
                "?type=ws&security=tls&sni=bug.example.com",
        )!!
        assertEquals("bug.example.com", ip.sni)
        assertEquals("bug.example.com", ip.hostHeader)
        assertEquals("/", ip.path)

        // Only host given: SNI defaults to it.
        val hostOnly = XrayConfig.parseLink(
            "vless://$uuid@203.0.113.10:443" +
                "?type=websocket&security=tls&host=cdn.example.com" +
                "&path=ws-path",
        )!!
        assertEquals("ws", hostOnly.network)
        assertEquals("cdn.example.com", hostOnly.sni)
        assertEquals("/ws-path", hostOnly.path)

        // Neither: both default to the hostname address.
        val bare = XrayConfig.parseLink(
            "vless://$uuid@cdn.example.com:443?type=ws&security=tls",
        )!!
        assertEquals("cdn.example.com", bare.sni)
        assertEquals("cdn.example.com", bare.hostHeader)

        // WS path as the URL path instead of path=.
        val urlPath = XrayConfig.parseLink(
            "vless://$uuid@cdn.example.com:443/my-ws" +
                "?type=ws&security=tls&sni=bug.example.com",
        )!!
        assertEquals("/my-ws", urlPath.path)
    }

    @Test
    fun queryAfterFragmentAndHtmlEscapedSeparators() {
        val afterFragment = XrayConfig.parseLink(
            "vless://$uuid@cdn.example.com:443#SG" +
                "?type=ws&security=tls&sni=bug.example.com" +
                "&host=cdn.example.com&path=%2Fws&pcs=$pinHex",
        )!!
        assertEquals("SG", afterFragment.name)
        assertEquals("ws", afterFragment.network)
        assertEquals("tls", afterFragment.security)
        assertEquals("bug.example.com", afterFragment.sni)
        assertEquals("cdn.example.com", afterFragment.hostHeader)
        assertEquals("/ws", afterFragment.path)
        assertEquals(pinHex, afterFragment.pinnedPeerCertSha256)

        // Params appended after the fragment name with '&'.
        val appended = XrayConfig.parseLink(
            "hysteria2://authpass@example.com:8443" +
                "/?sni=example.com#HY2&obfs=salamander" +
                "&obfs-password=secret",
        )!!
        assertEquals("HY2", appended.name)
        assertEquals("salamander", appended.obfs)

        val escaped = XrayConfig.parseLink(
            "vless://$uuid@cdn.example.com:443?type=ws" +
                "&amp;security=tls&amp;sni=bug.example.com" +
                "&amp;path=%2Fws#SG",
        )!!
        assertEquals("tls", escaped.security)
        assertEquals("bug.example.com", escaped.sni)
        assertEquals("/ws", escaped.path)
    }

    @Test
    fun tolerantSchemeKeysHostAndName() {
        // Uppercase scheme/keys, underscore hostname (java.net.URI
        // returns a null host), unencoded spaces in the name.
        val link = XrayConfig.parseLink(
            "VLESS://$uuid@my_host.example.com:8443" +
                "?Type=WS&Security=TLS&SNI=Bug.Example.com" +
                "&Host=cdn.example.com&Path=%2Fws#SG Server 1",
        )!!
        assertEquals("my_host.example.com", link.host)
        assertEquals(8443, link.port)
        assertEquals("ws", link.network)
        assertEquals("tls", link.security)
        assertEquals("Bug.Example.com", link.sni)
        assertEquals("SG Server 1", link.name)
        assertTrue(XrayConfig.looksLikeLink("VLESS://x"))
    }

    @Test
    fun percentDecodingKeepsPlusAndSurvivesBadSequences() {
        val link = XrayConfig.parseLink(
            "vless://$uuid@cdn.example.com:443?type=ws" +
                "&security=tls&sni=bug.example.com" +
                "&path=%2Fws%2Bplus%zz#SG",
        )!!
        assertEquals("/ws+plus%zz", link.path)
    }

    @Test
    fun aliasesEncryptionFlowGrpcXhttpReality() {
        val grpc = XrayConfig.parseLink(
            "vless://$uuid@example.com:443?type=grpc" +
                "&security=reality&peer=www.example.com" +
                "&fingerprint=firefox&publicKey=PUBKEY" +
                "&shortId=abcd&spiderX=%2F&serviceName=gun" +
                "&authority=cdn.example.com&flow=xtls-rprx-vision",
        )!!
        assertEquals("reality", grpc.security)
        assertEquals("www.example.com", grpc.sni)
        assertEquals("firefox", grpc.fingerprint)
        assertEquals("PUBKEY", grpc.publicKey)
        assertEquals("abcd", grpc.shortId)
        assertEquals("/", grpc.spiderX)
        assertEquals("gun", grpc.serviceName)
        assertEquals("/gun", grpc.path)
        assertEquals("cdn.example.com", grpc.hostHeader)

        // pbk alone implies reality; encryption is carried, and
        // flow is only emitted for TCP (not stapled onto WS).
        val enc = profile(
            "vless://$uuid@example.com:443?type=tcp" +
                "&encryption=mlkem768x25519plus.native.0rtt.KEY" +
                "&pbk=PUBKEY&sni=www.example.com" +
                "&flow=xtls-rprx-vision",
        )
        val encLink = XrayConfig.parseLink(enc.xrayConfig)!!
        assertEquals("reality", encLink.security)
        assertEquals(
            "mlkem768x25519plus.native.0rtt.KEY",
            encLink.encryption,
        )
        val encJson = JSONObject(
            XrayConfig.structuredProfileJson(enc),
        )
        assertEquals(
            "mlkem768x25519plus.native.0rtt.KEY",
            encJson.getString("encryption"),
        )
        assertEquals("xtls-rprx-vision", encJson.getString("flow"))

        val xhttp = XrayConfig.parseLink(
            "vless://$uuid@example.com:443?type=splithttp" +
                "&security=tls&sni=bug.example.com" +
                "&host=cdn.example.com&path=%2Fxh&mode=stream-one" +
                "&extra=%7B%22xmux%22%3A%7B%7D%7D",
        )!!
        assertEquals("xhttp", xhttp.network)
        assertEquals("stream-one", xhttp.mode)
        assertEquals("/xh", xhttp.path)
        assertTrue(xhttp.extra.contains("xmux"))
    }

    @Test
    fun pinFormatsNormalize() {
        val colon = (0 until 32).joinToString(":") { "ab" }
        assertEquals(pinHex, XrayConfig.normalizePin(colon))
        assertEquals(
            pinHex,
            XrayConfig.normalizePin("sha256/$pinHex"),
        )
        val bytes = ByteArray(32) { 0xab.toByte() }
        val b64 = Base64.getEncoder().encodeToString(bytes)
        assertEquals(pinHex, XrayConfig.normalizePin(b64))
        // URL-safe, padding stripped (pcs dialect).
        val b64Url = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(bytes)
        assertEquals(pinHex, XrayConfig.normalizePin(b64Url))
        assertEquals(
            "$pinHex,$pinHex",
            XrayConfig.normalizePins("$pinHex;$pinHex"),
        )
        assertNull(XrayConfig.normalizePin("not-a-pin"))

        // A malformed pin is a plain validation error and the
        // structured builder throws instead of dropping it.
        val bad = profile(
            "vless://$uuid@example.com:443?type=ws" +
                "&security=tls&pcs=not-a-pin",
        )
        assertTrue(
            XrayConfig.validate(bad)!!.contains("pin", true),
        )
        try {
            XrayConfig.structuredProfileJson(bad)
            fail("malformed pin must not be silently dropped")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("pin", true))
        }
    }

    @Test
    fun trojanAliasesAndInsecureLegacy() {
        val link = XrayConfig.parseLink(
            "trojan://p%40ss%3Aword@cdn.example.com:443" +
                "?type=ws&peer=bug.example.com&host=cdn.example.com" +
                "&path=%2Ft&allowInsecure=1&fp=chrome#TJ",
        )!!
        assertEquals("p@ss:word", link.id)
        assertEquals("tls", link.security)
        assertEquals("bug.example.com", link.sni)
        assertEquals("/t", link.path)
        assertTrue(link.allowInsecureLegacy)
        assertNull(XrayConfig.validate(profile(
            "trojan://secret@cdn.example.com:443?type=ws" +
                "&sni=bug.example.com&path=%2Ft",
        )))
    }

    @Test
    fun vmessBase64AndUriForms() {
        val json = """{"v":"2","ps":"VM","add":"cdn.example.com",""" +
            """"port":"443","id":"$uuid","aid":"0","scy":"auto",""" +
            """"net":"ws","type":"none","host":"cdn.example.com",""" +
            """"path":"/vm","tls":"tls","sni":"bug.example.com",""" +
            """"alpn":"h2,http/1.1","fp":"chrome"}"""
        val b64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.toByteArray())
        val link = XrayConfig.parseLink("vmess://$b64#VM")!!
        assertEquals("vmess", link.protocol)
        assertEquals("cdn.example.com", link.host)
        assertEquals("ws", link.network)
        assertEquals("tls", link.security)
        assertEquals("bug.example.com", link.sni)
        assertEquals("cdn.example.com", link.hostHeader)
        assertEquals("/vm", link.path)
        assertEquals("h2,http/1.1", link.alpn)
        assertEquals("VM", link.name)

        val uri = XrayConfig.parseLink(
            "vmess://$uuid@cdn.example.com:443?type=grpc" +
                "&security=tls&sni=bug.example.com" +
                "&serviceName=gun&encryption=aes-128-gcm#VM2",
        )!!
        assertEquals("grpc", uri.network)
        assertEquals("gun", uri.serviceName)
        assertEquals("aes-128-gcm", uri.method)
        assertEquals("bug.example.com", uri.hostHeader)
    }

    @Test
    fun shadowsocksFormsAndStreamParams() {
        // SIP002 base64 userinfo.
        val sip002 = XrayConfig.parseLink(
            "ss://YWVzLTI1Ni1nY206c2VjcmV0@example.com:8388#SG",
        )!!
        assertEquals("aes-256-gcm", sip002.method)
        assertEquals("secret", sip002.id)
        assertEquals(8388, sip002.port)

        // 2022 plain method:password, ws/tls stream params.
        val ws = XrayConfig.parseLink(
            "ss://2022-blake3-aes-256-gcm:cGFzc3dvcmQ%3D" +
                "@cdn.example.com:443?type=ws&security=tls" +
                "&sni=bug.example.com&host=cdn.example.com" +
                "&path=%2Fss&pcs=$pinHex#SSWS",
        )!!
        assertEquals("2022-blake3-aes-256-gcm", ws.method)
        // 2022 password is the base64 key itself, kept as-is.
        assertEquals("cGFzc3dvcmQ=", ws.id)
        assertEquals("ws", ws.network)
        assertEquals("tls", ws.security)
        assertEquals("bug.example.com", ws.sni)
        assertEquals("/ss", ws.path)
        assertEquals(pinHex, ws.pinnedPeerCertSha256)

        // v2ray-plugin form.
        val plugin = XrayConfig.parseLink(
            "ss://YWVzLTI1Ni1nY206c2VjcmV0@cdn.example.com:443" +
                "?plugin=v2ray-plugin%3Btls%3Bhost%3Dcdn.example.com" +
                "%3Bpath%3D%2Fplug#SSP",
        )!!
        assertEquals("ws", plugin.network)
        assertEquals("tls", plugin.security)
        assertEquals("cdn.example.com", plugin.hostHeader)
        assertEquals("/plug", plugin.path)
        assertEquals("cdn.example.com", plugin.sni)

        // Legacy whole-link base64, URL-safe without padding.
        val legacy = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(
                "aes-128-gcm:secret@example.com:8388"
                    .toByteArray(),
            )
        val legacyLink = XrayConfig.parseLink("ss://$legacy#L")!!
        assertEquals("aes-128-gcm", legacyLink.method)
        assertEquals("example.com", legacyLink.host)
    }

    @Test
    fun hysteria2AndSocksParsing() {
        val hy2 = XrayConfig.parseLink(
            "hy2://authpass@example.com:8443" +
                "/?sni=bug.example.com&insecure=1" +
                "&pcs=$pinHex&fp=chrome#HY2",
        )!!
        assertEquals("hysteria", hy2.protocol)
        assertEquals("hysteria", hy2.network)
        assertEquals("tls", hy2.security)
        assertEquals("bug.example.com", hy2.sni)
        assertEquals(pinHex, hy2.pinnedPeerCertSha256)
        assertTrue(hy2.allowInsecureLegacy)
        assertNull(XrayConfig.validate(profile(
            "hysteria2://authpass@example.com:8443" +
                "/?sni=example.com&pinSHA256=$pinHex#HY2",
        )))

        // Port hopping parses but validates plainly.
        val hopping = profile(
            "hysteria2://authpass@example.com:20000-30000" +
                "/?sni=example.com#HY2",
        )
        assertEquals(
            "20000-30000",
            XrayConfig.parseLink(hopping.xrayConfig)!!.portHopping,
        )
        assertTrue(
            XrayConfig.validate(hopping)!!
                .contains("port hopping"),
        )

        val socks = XrayConfig.parseLink(
            "socks5://user:pass@proxy.example.com:1080#SK",
        )!!
        assertEquals("socks", socks.protocol)
        assertEquals("proxy.example.com", socks.host)
        assertEquals(1080, socks.port)
        assertEquals("user", socks.username)
        assertEquals("pass", socks.id)
        assertTrue(XrayConfig.looksLikeLink("socks://x"))
        // No Go socks outbound yet: plain error, never a
        // silent 0 B/s connect.
        assertTrue(
            XrayConfig.validate(profile(
                "socks5://user:pass@proxy.example.com:1080#SK",
            ))!!.contains("SOCKS"),
        )
    }

    @Test
    fun jsonOutboundAllStreamFields() {
        val config = """
            {"outbounds":[{"tag":"SG","protocol":"vless",
              "settings":{"vnext":[{"address":"203.0.113.10",
                "port":443,"users":[{"id":"$uuid",
                "encryption":"none","flow":""}]}]},
              "streamSettings":{"network":"ws","security":"tls",
                "tlsSettings":{"serverName":"bug.example.com",
                  "alpn":["http/1.1"],"fingerprint":"chrome",
                  "pinnedPeerCertSha256":"$pinHex",
                  "verifyPeerCertByName":"bug.example.com"},
                "wsSettings":{"path":"/ws",
                  "headers":{"host":"cdn.example.com"}}}}]}
        """.trimIndent()
        val link = XrayConfig.parseJsonLink(config)!!
        assertEquals("203.0.113.10", link.host)
        assertEquals("bug.example.com", link.sni)
        assertEquals("cdn.example.com", link.hostHeader)
        assertEquals("/ws", link.path)
        assertEquals("http/1.1", link.alpn)
        assertEquals("chrome", link.fingerprint)
        assertEquals(pinHex, link.pinnedPeerCertSha256)
        assertEquals("SG", link.name)
        val json = JSONObject(
            XrayConfig.structuredProfileJson(profile(config)),
        )
        assertEquals("bug.example.com", json.getString("serverName"))
        assertEquals("cdn.example.com", json.getString("host"))
        assertEquals("/ws", json.getString("path"))
        assertEquals(pinHex, json.getString("pinnedPeerCertSha256"))

        // Flat settings + xhttp mode/host/path, bare outbound.
        val flat = """
            {"protocol":"vless",
             "settings":{"address":"cdn.example.com","port":443,
               "id":"$uuid","encryption":"none"},
             "streamSettings":{"network":"xhttp","security":"tls",
               "tlsSettings":{"serverName":"bug.example.com"},
               "xhttpSettings":{"host":"cdn.example.com",
                 "path":"/xh","mode":"packet-up"}}}
        """.trimIndent()
        assertTrue(XrayConfig.looksLikeJson(flat))
        val flatLink = XrayConfig.parseAny(flat)!!
        assertEquals("xhttp", flatLink.network)
        assertEquals("packet-up", flatLink.mode)
        assertEquals("cdn.example.com", flatLink.hostHeader)
        assertEquals("/xh", flatLink.path)

        // httpupgrade + grpc authority shapes.
        val hu = XrayConfig.parseJsonLink(
            """{"outbounds":[{"protocol":"trojan",
                "settings":{"servers":[{"address":"example.com",
                  "port":443,"password":"secret"}]},
                "streamSettings":{"network":"httpupgrade",
                  "security":"tls",
                  "tlsSettings":{"serverName":"bug.example.com"},
                  "httpupgradeSettings":{
                    "host":"cdn.example.com","path":"/hu"}}}]}""",
        )!!
        assertEquals("httpupgrade", hu.network)
        assertEquals("cdn.example.com", hu.hostHeader)
        assertEquals("/hu", hu.path)

        val grpc = XrayConfig.parseJsonLink(
            """{"outbounds":[{"protocol":"vless",
                "settings":{"address":"example.com","port":443,
                  "id":"$uuid"},
                "streamSettings":{"network":"grpc",
                  "security":"reality",
                  "realitySettings":{
                    "serverName":"www.example.com",
                    "publicKey":"PUBKEY","shortId":"abcd",
                    "fingerprint":"chrome"},
                  "grpcSettings":{"serviceName":"gun",
                    "authority":"cdn.example.com"}}}]}""",
        )!!
        assertEquals("reality", grpc.security)
        assertEquals("gun", grpc.serviceName)
        assertEquals("cdn.example.com", grpc.hostHeader)
        assertEquals("PUBKEY", grpc.publicKey)
    }

    @Test
    fun unknownTransportAndSecurityRejectedPlainly() {
        assertTrue(
            XrayConfig.validate(profile(
                "vless://$uuid@example.com:443?type=quic" +
                    "&security=tls",
            ))!!.contains("Transport"),
        )
        assertTrue(
            XrayConfig.validate(profile(
                "vless://$uuid@example.com:443?type=ws" +
                    "&security=banana",
            ))!!.contains("Security"),
        )
        assertNotNull(XrayConfig.parseLink(
            "vless://$uuid@example.com:443?type=ws&security=tls",
        ))
        assertNull(XrayConfig.parseLink("http://example.com"))
        assertNull(XrayConfig.parseLink("vless://@example.com"))
    }
}
