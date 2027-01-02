package com.trigco.nitrogen

import com.trigco.nitrogen.core.WireGuardConfig
import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class XrayWireGuardTest {

    @Test
    fun vlessWsTlsLinkParses() {
        val link = XrayConfig.parseLink(
            "vless://11111111-2222-3333-4444-555555555555@cdn.example.com:443" +
                "?type=ws&security=tls&sni=bug.example.com&host=cdn.example.com" +
                "&path=%2Fws#SG",
        )
        assertNotNull(link)
        assertEquals("vless", link!!.protocol)
        assertEquals("ws", link.network)
        assertEquals("tls", link.security)
        assertEquals("bug.example.com", link.sni)
        assertEquals("/ws", link.path)
    }

    @Test
    fun vlessRealityNeedsPublicKey() {
        val profile = TunnelProfile(
            profileType = ProfileType.XRAY,
            xrayConfig = "vless://11111111-2222-3333-4444-555555555555" +
                "@example.com:443?type=tcp&security=reality&sni=www.microsoft.com",
            profileSet = true,
        )
        assertTrue(XrayConfig.validate(profile)!!.contains("Reality"))
    }

    @Test
    fun trojanAndSsLinksParse() {
        val trojan = XrayConfig.parseLink(
            "trojan://secret@example.com:443?sni=example.com&type=ws&path=%2Ft",
        )
        assertEquals("trojan", trojan!!.protocol)
        assertEquals("tls", trojan.security)
        val ss = XrayConfig.parseLink(
            "ss://YWVzLTI1Ni1nY206c2VjcmV0@example.com:8388#SG",
        )
        assertEquals("shadowsocks", ss!!.protocol)
        assertEquals("aes-256-gcm", ss.method)
        assertEquals(8388, ss.port)
    }

    @Test
    fun structuredProfileComboAndOverDns() {
        val profile = TunnelProfile(
            profileType = ProfileType.XRAY,
            xrayConfig = "vless://u@example.com:443?type=ws&security=tls",
            xrayCombo = "proxy-payload",
            xrayProxyHost = "proxy.example.com",
            xrayProxyPort = 8080,
            xrayPayload = "GET / HTTP/1.1[crlf][crlf]",
            profileSet = true,
        )
        val json = XrayConfig.structuredProfileJson(profile)
        // Go schema only: no raw-config keys ever.
        assertTrue(json.contains("\"protocol\":\"vless\""))
        assertTrue(json.contains("\"comboVia\":\"predialer\""))
        assertTrue(json.contains("connect-payload"))
        assertTrue(!json.contains("outbounds"))
        assertTrue(!json.contains("inbounds"))
        assertTrue(!json.contains("streamSettings"))
        // Xray-over-DNS: combo socks5 to DNS engine SOCKS 1081.
        val dns = profile.copy(
            xrayCombo = "direct",
            xrayOverDns = true,
            domain = "v.example.com",
            publicKey = "a".repeat(64),
        )
        assertNull(XrayConfig.validate(dns))
        val dnsJson = XrayConfig.structuredProfileJson(dns)
        assertTrue(dnsJson.contains("\"mode\":\"socks5\""))
        assertTrue(dnsJson.contains("\"proxyPort\":1081"))
        // Combo + over-DNS together is a plain validation error.
        assertTrue(
            XrayConfig.validate(
                dns.copy(xrayCombo = "proxy-payload"),
            )!!.contains("either"),
        )
    }

    @Test
    fun vlessWsOverDnsttRidesDnsSocksPredialer() {
        // VLESS + WS transport + DNSTT (SlowDNS) underlay:
        // validates, and the structured profile keeps the
        // server hostname unresolved so the SOCKS pre-dialer
        // resolves it at the tunnel far end (no system-DNS
        // lookup, no direct dial).
        val profile = TunnelProfile(
            profileType = ProfileType.XRAY,
            xrayConfig = "vless://" +
                "11111111-2222-3333-4444-555555555555" +
                "@cdn.example.com:443?type=ws&security=tls" +
                "&sni=cdn.example.com&host=cdn.example.com" +
                "&path=%2Fws",
            xrayCombo = "direct",
            xrayOverDns = true,
            xrayDnsEngine = "dnstt",
            xrayDnsDomain = "ns.example.com",
            xrayDnsPublicKey = "a".repeat(64),
            xrayDnsResolver = "",
            xrayDnsTransport = "udp",
            xrayDnsRecord = "txt",
            profileSet = true,
        )
        assertNull(XrayConfig.validate(profile))
        val json = XrayConfig.structuredProfileJson(profile)
        assertTrue(json.contains("\"transport\":\"ws\""))
        assertTrue(
            json.contains("\"address\":\"cdn.example.com\""),
        )
        // DNSTT upstream is raw (provider Xray listener):
        // no SOCKS greeting may be spoken into it.
        assertTrue(json.contains("\"mode\":\"raw\""))
        assertTrue(json.contains("\"proxyPort\":1081"))
        assertTrue(json.contains("\"comboVia\":\"predialer\""))
        // Explicit SOCKS5 upstream (own server -> microsocks).
        val socksJson = XrayConfig.structuredProfileJson(
            profile.copy(xrayDnsUpstream = "socks5"),
        )
        assertTrue(socksJson.contains("\"mode\":\"socks5\""))
        // Summary names the engine, never the NS domain/key.
        val summary = XrayConfig.summary(profile)
        assertTrue(summary.contains("DNSTT"))
        assertTrue(!summary.contains("ns.example.com"))
        // Missing DNSTT key / Nitrogen domain name the engine.
        assertTrue(
            XrayConfig.validate(
                profile.copy(xrayDnsPublicKey = ""),
            )!!.contains("DNSTT public key"),
        )
        assertTrue(
            XrayConfig.validate(
                profile.copy(
                    xrayDnsEngine = "nitrogen",
                    xrayDnsDomain = "",
                ),
            )!!.contains("Nitrogen DNS domain"),
        )
        // TCP resolver transport is rejected for both engines.
        assertTrue(
            XrayConfig.validate(
                profile.copy(xrayDnsTransport = "tcp"),
            )!!.contains("UDP, DoH or DoT"),
        )
    }

    private val wgConf = """
        [Interface]
        PrivateKey = YAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=
        Address = 10.0.0.2/32, fd00::2/128
        DNS = 1.1.1.1
        MTU = 1280

        [Peer]
        PublicKey = HIgo9xNzJMWLKASShiTqIybxZ0U3wGLiUeJ1PKf8ykw=
        Endpoint = wg.example.com:51820
        AllowedIPs = 0.0.0.0/0, ::/0
        PersistentKeepalive = 25
    """.trimIndent()

    @Test
    fun wireGuardConfParsesAndUapi() {
        val cfg = WireGuardConfig.parse(wgConf)
        assertEquals(1, cfg.peers.size)
        assertTrue(cfg.hasV4Route && cfg.hasV6Route)
        val uapi = WireGuardConfig.toUapi(cfg) { it }
        assertTrue(uapi.contains("private_key="))
        assertTrue(uapi.contains("endpoint=wg.example.com:51820"))
        assertTrue(uapi.contains("allowed_ip=0.0.0.0/0"))
    }

    /**
     * MTU regression (API 27 screenshot: "failed to set MTU of TUN
     * device: permission denied"): Auto must resolve to 1280 for
     * Builder.setMtu, profile/config values clamp 576..1420, and
     * the source label feeds the stage logs. Go mirrors this in
     * clampWireGuardMTU and never ioctls the MTU.
     */
    @Test
    fun wireGuardMtuAutoDefaultAndClamp() {
        val autoProfile = TunnelProfile(
            profileType = ProfileType.WIREGUARD,
            wgConfig = wgConf.replace("MTU = 1280\n", ""),
            wgMtu = 0,
            profileSet = true,
        )
        val autoCfg = WireGuardConfig.parse(autoProfile.wgConfig)
        assertEquals(1280, WireGuardConfig.effectiveMtu(autoProfile, autoCfg))
        assertEquals("auto", WireGuardConfig.mtuSource(autoProfile, autoCfg))

        val cfg1500 = WireGuardConfig.parse(
            wgConf.replace("MTU = 1280", "MTU = 1500"),
        )
        assertEquals(1420, WireGuardConfig.effectiveMtu(autoProfile, cfg1500))
        assertEquals("config", WireGuardConfig.mtuSource(autoProfile, cfg1500))

        val profileOverride = autoProfile.copy(wgMtu = 9000)
        assertEquals(
            1420,
            WireGuardConfig.effectiveMtu(profileOverride, cfg1500),
        )
        assertEquals(
            "profile",
            WireGuardConfig.mtuSource(profileOverride, cfg1500),
        )
        assertEquals(
            576,
            WireGuardConfig.effectiveMtu(
                autoProfile.copy(wgMtu = 100), autoCfg,
            ),
        )
        assertEquals(
            1400,
            WireGuardConfig.effectiveMtu(
                autoProfile.copy(wgMtu = 1400), autoCfg,
            ),
        )
    }

    @Test
    fun wireGuardScriptsRejected() {
        try {
            WireGuardConfig.parse(
                wgConf.replace("MTU = 1280", "PostUp = rm -rf /"),
            )
            fail("PostUp must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("not supported"))
        }
    }

    @Test
    fun nitV7RoundTripXrayAndWireGuard() {
        val xray = TunnelProfile(
            name = "SG Xray",
            profileType = ProfileType.XRAY,
            xrayConfig = "vless://u@example.com:443?type=ws&security=tls",
            xrayCombo = "proxy-payload",
            xrayProxyHost = "proxy.example.com",
            xrayProxyPort = 8080,
            profileSet = true,
            profileCustomized = true,
        )
        val decodedX = ProfileNit.decode(ProfileNit.encode(xray, locked = true))
        assertEquals(ProfileType.XRAY, decodedX.profileType)
        assertEquals("proxy-payload", decodedX.xrayCombo)
        assertTrue(decodedX.locked)

        val wg = TunnelProfile(
            name = "SG WG",
            profileType = ProfileType.WIREGUARD,
            wgConfig = wgConf,
            profileSet = true,
            profileCustomized = true,
        )
        val decodedW = ProfileNit.decode(ProfileNit.encode(wg, locked = true))
        assertEquals(ProfileType.WIREGUARD, decodedW.profileType)
        assertTrue(decodedW.wgConfig.contains("[Peer]"))
    }

    @Test
    fun hysteria2LinkStructuredProfile() {
        val pin = "ab".repeat(32)
        val profile = TunnelProfile(
            profileType = ProfileType.XRAY,
            xrayConfig = "hysteria2://authpass@example.com:8443" +
                "/?sni=example.com&insecure=1&pinSHA256=" + pin +
                "#HY2",
            profileSet = true,
        )
        assertNull(XrayConfig.validate(profile))
        val json = XrayConfig.structuredProfileJson(profile)
        assertTrue(json.contains("\"protocol\":\"hysteria\""))
        assertTrue(json.contains("\"transport\":\"hysteria\""))
        assertTrue(json.contains("\"auth\":\"authpass\""))
        // Pin carries; legacy insecure is not forwarded when a
        // pin is set (Go would translate it to verify anyway).
        assertTrue(!json.contains("allowInsecure"))
        assertTrue(json.contains(pin))
        // Salamander obfs has no Go schema field: plain reject.
        // Params belong in the query, before the #fragment.
        val obfs = profile.copy(
            xrayConfig = profile.xrayConfig.replace(
                "#HY2",
                "&obfs=salamander&obfs-password=obfspass#HY2",
            ),
        )
        assertTrue(
            XrayConfig.validate(obfs)!!.contains("obfs"),
        )
    }

    @Test
    fun jsonConfigExtractedToStructuredProfile() {
        val profile = TunnelProfile(
            profileType = ProfileType.XRAY,
            xrayConfig = """
                {"inbounds":[{"port":9999,"protocol":"http"}],
                 "outbounds":[
                   {"tag":"direct","protocol":"freedom"},
                   {"tag":"proxy","protocol":"trojan",
                    "settings":{"servers":[{"address":"example.com",
                      "port":443,"password":"secret"}]},
                    "streamSettings":{"network":"ws",
                      "security":"tls",
                      "tlsSettings":{"serverName":"example.com",
                        "allowInsecure":true},
                      "wsSettings":{"path":"/t"}}}],
                 "routing":{"rules":[]}}
            """.trimIndent(),
            xrayVerifyPeerCertByName = "example.com",
            profileSet = true,
        )
        assertNull(XrayConfig.validate(profile))
        val json = XrayConfig.structuredProfileJson(profile)
        // Structured schema only; user inbounds/routing and
        // allowInsecure never reach Go as raw config.
        assertTrue(json.contains("\"protocol\":\"trojan\""))
        assertTrue(!json.contains("9999"))
        assertTrue(!json.contains("outbounds"))
        assertTrue(!json.contains("allowInsecure"))
        assertTrue(json.contains("verifyPeerCertByName"))
    }

    @Test
    fun wireGuardLinkParsesToConf() {
        val parsed = WireGuardConfig.parseLink(
            "wireguard://YAnz5TF%2BlXXJte14tji3zlMNq%2Bhd2rYUIgJBgB3fBmk%3D" +
                "@wg.example.com:51820" +
                "?publicKey=HIgo9xNzJMWLKASShiTqIybxZ0U3wGLiUeJ1PKf8ykw%3D" +
                "&address=10.0.0.2%2F32&dns=1.1.1.1&mtu=1280#SG%20WG",
        )
        assertNotNull(parsed)
        assertEquals("SG WG", parsed!!.name)
        val cfg = WireGuardConfig.parse(parsed.config)
        assertEquals("wg.example.com:51820", cfg.peers[0].endpoint)
        // Non-zero reserved (WARP) is rejected, never guessed.
        assertNull(
            WireGuardConfig.parseLink(
                "wireguard://YAnz5TF%2BlXXJte14tji3zlMNq%2Bhd2rYUIgJBgB3fBmk%3D" +
                    "@wg.example.com:51820" +
                    "?publicKey=HIgo9xNzJMWLKASShiTqIybxZ0U3wGLiUeJ1PKf8ykw%3D" +
                    "&reserved=1,2,3",
            ),
        )
    }

    @Test
    fun structuredProfileDnsServer() {
        val profile = TunnelProfile(
            profileType = ProfileType.XRAY,
            xrayConfig = "vless://u@example.com:443" +
                "?type=ws&security=tls&sni=example.com" +
                "&host=example.com&path=%2Fws",
            xrayDnsOverride = "9.9.9.9, 1.1.1.1",
            profileSet = true,
        )
        // Override first IP becomes the TUN DNS resolver in
        // the Go generated config.
        val json = XrayConfig.structuredProfileJson(profile)
        assertTrue(json.contains("\"dnsServer\":\"9.9.9.9\""))
    }

    @Test
    fun unknownComboRejectedInNit() {
        assertNull(XrayConfig.parseLink("http://example.com"))
    }
}
