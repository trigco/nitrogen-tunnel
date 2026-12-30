package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.ProfileLibrary
import com.trigco.nitrogen.model.ProfileMigration
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OpenVpnConfigTest {
    private val udpConfig = """
        client
        dev tun
        proto udp
        remote vpn.example.com 1194
        resolv-retry infinite
        nobind
        persist-key
        auth-user-pass
        remote-cert-tls server
        cipher AES-256-GCM
        <ca>
        -----BEGIN CERTIFICATE-----
        MIIB
        -----END CERTIFICATE-----
        </ca>
    """.trimIndent()

    private val tcpConfig = udpConfig
        .replace("proto udp", "proto tcp-client")
        .replace("1194", "443")

    @Test
    fun looksLikeOvpnDetectsConfigNotNit() {
        assertTrue(OpenVpnConfig.looksLikeOvpn(udpConfig))
        assertFalse(OpenVpnConfig.looksLikeOvpn("{\"formatVersion\":4}"))
        assertFalse(OpenVpnConfig.looksLikeOvpn("hello world"))
    }

    @Test
    fun parseDirectUdpAndTcp() {
        val udp = OpenVpnConfig.parse(udpConfig)
        assertEquals("udp", udp.proto)
        assertFalse(udp.isTcp)
        assertEquals("vpn.example.com", udp.primary?.host)
        assertEquals(1194, udp.primary?.port)
        assertTrue(udp.needsAuthUserPass)
        assertTrue(udp.hasInlineCa)

        val tcp = OpenVpnConfig.parse(tcpConfig, OvpnMode.HTTP_PROXY)
        assertEquals("tcp", tcp.proto)
        assertTrue(tcp.isTcp)
        assertEquals(443, tcp.primary?.port)
    }

    @Test
    fun proxyModesRequireTcp() {
        try {
            OpenVpnConfig.parse(udpConfig, OvpnMode.SOCKS5)
            fail("UDP + SOCKS5 must be refused")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("TCP"))
        }
    }

    @Test
    fun blockedScriptAndExternalCertNamed() {
        try {
            OpenVpnConfig.parse(udpConfig + "\nup /tmp/evil.sh")
            fail("up script must be blocked")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("up"))
        }
        try {
            OpenVpnConfig.parse(
                udpConfig.replace(
                    "<ca>", "ca ca.crt\n<ca>",
                ),
            )
            fail("external ca file must be refused")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("ca"))
        }
        try {
            OpenVpnConfig.parse(udpConfig.replace("dev tun", "dev tap"))
            fail("TAP must be refused")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.lowercase().contains("tap"))
        }
    }

    @Test
    fun relayRewritePinsLoopbackAndStripsProxy() {
        val profile = TunnelProfile(
            profileType = ProfileType.OPENVPN,
            ovpnConfig = tcpConfig +
                "\nhttp-proxy 10.0.0.1 8080\n" +
                "<connection>\nremote other.example.com 443\n" +
                "</connection>",
            ovpnMode = OvpnMode.HTTP_PROXY,
            ovpnUsername = "user",
            ovpnPassword = "pass",
        )
        val prepared = OpenVpnConfig.prepareForCore(profile, 54321)
        assertTrue(prepared.contains("remote 127.0.0.1 54321"))
        assertTrue(prepared.contains("proto tcp-client"))
        assertFalse(prepared.contains("http-proxy"))
        assertFalse(prepared.contains("other.example.com"))
        assertFalse(prepared.contains("remote vpn.example.com"))
        assertTrue(prepared.contains("auth-user-pass"))
    }

    @Test
    fun cipherAndCompressProvenPathKept() {
        // Legacy cipher + comp-lzo config: both survive, cipher
        // leads data-ciphers and is the fallback.
        val legacy = TunnelProfile(
            profileType = ProfileType.OPENVPN,
            ovpnConfig = udpConfig
                .replace("cipher AES-256-GCM", "cipher AES-128-CBC") +
                "\ncomp-lzo yes",
            ovpnUsername = "user",
            ovpnPassword = "pass",
        )
        val prepared = OpenVpnConfig.prepareForCore(legacy, null)
        assertTrue(prepared.contains("comp-lzo yes"))
        assertTrue(prepared.contains("cipher AES-128-CBC"))
        assertTrue(
            prepared.contains(
                "data-ciphers AES-128-CBC:AES-256-GCM",
            ),
        )
        assertTrue(
            prepared.contains(
                "data-ciphers-fallback AES-128-CBC",
            ),
        )
        assertTrue(OpenVpnConfig.hasCompression(legacy.ovpnConfig))
        assertFalse(OpenVpnConfig.hasCompression(udpConfig))

        // Config naming its own data-ciphers is untouched.
        val own = legacy.copy(
            ovpnConfig = udpConfig +
                "\ndata-ciphers AES-256-GCM",
        )
        val ownPrepared = OpenVpnConfig.prepareForCore(own, null)
        assertEquals(
            1,
            ownPrepared.lines().count {
                it.startsWith("data-ciphers ")
            },
        )
        assertFalse(
            ownPrepared.contains("data-ciphers-fallback"),
        )
    }

    @Test
    fun ephemeralSlotSharedByOvpnAndDns() {
        val ovpn = TunnelProfile(
            name = "Server", locked = true,
            serverProfileId = "default-ovpn",
            profileType = ProfileType.OPENVPN,
        )
        val dns = TunnelProfile(
            name = "DNS", locked = true,
            serverProfileId = "default-dns",
            profileType = ProfileType.DNS,
        )
        val lib = ProfileLibrary().replaceEphemeral(ovpn)
            .replaceEphemeral(dns)
        assertEquals(1, lib.profiles.size)
        assertEquals("default-dns", lib.active?.serverProfileId)
        assertTrue(lib.active!!.isDefaultEphemeral)
    }

    @Test
    fun payloadExpansion() {
        val expanded = OpenVpnConfig.expandPayload(
            "CONNECT [host_port] [protocol][crlf]Host: [host]" +
                "[crlf]SNI: [sni][crlf][crlf][split]",
            OpenVpnConfig.Remote("vpn.example.com", 443, "tcp"),
            "proxy.example.com",
            8080,
            "sni.example.com",
        )
        assertTrue(
            expanded.startsWith(
                "CONNECT vpn.example.com:443 HTTP/1.1\r\n",
            ),
        )
        assertTrue(expanded.contains("SNI: sni.example.com"))
        assertTrue(expanded.contains(OpenVpnConfig.SPLIT_MARKER))
    }
}

class OpenVpnProfileNitTest {
    private val config = """
        client
        dev tun
        proto tcp-client
        remote vpn.example.com 443
        auth-user-pass
        <ca>
        -----BEGIN CERTIFICATE-----
        MIIB
        -----END CERTIFICATE-----
        </ca>
    """.trimIndent()

    private val profile = TunnelProfile(
        name = "My OVPN",
        profileSet = true,
        profileCustomized = true,
        profileType = ProfileType.OPENVPN,
        ovpnConfig = config,
        ovpnMode = OvpnMode.HTTP_PROXY,
        ovpnProxyHost = "proxy.example.com",
        ovpnProxyPort = 8080,
        ovpnPayload = "CONNECT [host_port] [protocol][crlf][crlf] ",
        ovpnUsername = "user",
        ovpnPassword = "p@ss word ",
        ovpnDnsOverride = "1.1.1.1",
        ovpnMtu = 1400,
    )

    @Test
    fun plainOvpnRoundTripKeepsRawSecrets() {
        val bytes = ProfileNit.encode(profile, locked = false)
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(Regex("\"formatVersion\"\\s*:\\s*5").containsMatchIn(text))
        val decoded = ProfileNit.decode(bytes)
        assertTrue(decoded.isOpenVpn)
        assertEquals(config, decoded.ovpnConfig)
        assertEquals(OvpnMode.HTTP_PROXY, decoded.ovpnMode)
        assertEquals("proxy.example.com", decoded.ovpnProxyHost)
        assertEquals(8080, decoded.ovpnProxyPort)
        // Raw whitespace in payload/password is preserved.
        assertEquals(profile.ovpnPayload, decoded.ovpnPayload)
        assertEquals("p@ss word ", decoded.ovpnPassword)
        assertEquals("OpenVPN", decoded.kindLabel)
    }

    @Test
    fun lockedOvpnRoundTripHidesConfig() {
        val bytes = ProfileNit.encode(profile, locked = true)
        val text = bytes.toString(Charsets.UTF_8)
        assertFalse(text.contains("vpn.example.com"))
        assertFalse(text.contains("p@ss"))
        val decoded = ProfileNit.decode(bytes)
        assertTrue(decoded.locked)
        assertTrue(decoded.isOpenVpn)
        assertEquals(config, decoded.ovpnConfig)
        assertEquals("Locked · OpenVPN", decoded.kindLabel)
    }

    @Test
    fun lockedPasswordOvpnRoundTrip() {
        val bytes = ProfileNit.encode(
            profile, locked = true, password = "open sesame",
        )
        val decoded = ProfileNit.decode(bytes, password = "open sesame")
        assertTrue(decoded.isOpenVpn)
        assertEquals(config, decoded.ovpnConfig)
    }

    @Test
    fun dnsExportStaysVersion4() {
        val dns = TunnelProfile(
            name = "DNS",
            domain = "v.example.bond",
            publicKey = "a".repeat(64),
            profileSet = true,
            profileCustomized = true,
        )
        val text = ProfileNit.encode(dns, locked = false)
            .toString(Charsets.UTF_8)
        assertTrue(Regex("\"formatVersion\"\\s*:\\s*4").containsMatchIn(text))
        assertEquals(
            ProfileType.DNS,
            ProfileNit.decode(text.toByteArray()).profileType,
        )
    }

    @Test
    fun libraryNameStripsOvpnAndMigrationSkipsOvpn() {
        val library = ProfileLibrary().add(
            profile, suggestedName = "my-server.ovpn",
        )
        assertEquals("my-server", library.active?.name)
        assertFalse(ProfileMigration.isUntouchedFactory(profile))
    }
}
