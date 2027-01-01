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
        // Modern-first NCP list containing the legacy cipher;
        // the legacy cipher itself is the fallback (slice F:
        // cipher-first would let a server downgrade to it).
        assertTrue(
            prepared.contains(
                "data-ciphers AES-256-GCM:AES-128-GCM:" +
                    "CHACHA20-POLY1305:AES-128-CBC",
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

/** Slice H security audit regressions. */
class OpenVpnSecurityTest {
    private val config = """
        client
        dev tun
        proto tcp-client
        remote hidden-vpn.example.com 443
        auth-user-pass
        <ca>
        -----BEGIN CERTIFICATE-----
        MIIB
        -----END CERTIFICATE-----
        </ca>
    """.trimIndent()

    private fun refused(text: String): String = try {
        OpenVpnConfig.parse(text)
        fail("must be refused")
        ""
    } catch (e: OpenVpnConfig.ConfigException) {
        e.message.orEmpty()
    }

    @Test
    fun scriptPluginManagementVariantsBlocked() {
        for (line in listOf(
            "up /tmp/evil.sh",
            "down /tmp/evil.sh",
            "down-pre /tmp/evil.sh",
            "route-up /tmp/evil.sh",
            "plugin /tmp/evil.so",
            "script-security 2",
            "management 127.0.0.1 7505",
            "management-client",
            "management-external-key",
            "management-up-down",
            "tls-verify /tmp/evil.sh",
            "auth-user-pass-verify /tmp/evil.sh via-env",
            "client-connect /tmp/evil.sh",
            "learn-address /tmp/evil.sh",
            "ipchange /tmp/evil.sh",
            "--up /tmp/evil.sh",
            "up=/tmp/evil.sh",
            "config /sdcard/other.ovpn",
            "cd /sdcard",
            "log /sdcard/openvpn.log",
            "status /sdcard/status.txt",
            "engine /tmp/evil.so",
            "pkcs11-providers /tmp/evil.so",
        )) {
            refused(config + "\n" + line)
        }
    }

    @Test
    fun connectionBlockInnerRulesApply() {
        refused(
            config + "\n<connection>\nremote a.example.com 443\n" +
                "up /tmp/evil.sh\n</connection>",
        )
        val msg = refused(
            config + "\n<connection>\nremote a.example.com 443\n" +
                "auth-user-pass ../../secret.txt\n</connection>",
        )
        // File path is never echoed (locked-profile leak).
        assertFalse(msg.contains("secret.txt"))
        val msg2 = refused(
            config.replace(
                "<ca>", "ca ../../ca.crt\n<ca>",
            ),
        )
        assertFalse(msg2.contains("ca.crt"))
    }

    @Test
    fun prepareForCoreStripsDangerousDirectives() {
        // Even a profile that bypassed parse() (panel payload,
        // restored backup) never hands these to the core.
        val profile = TunnelProfile(
            profileType = ProfileType.OPENVPN,
            locked = true,
            ovpnConfig = config +
                "\nup /tmp/evil.sh" +
                "\nmanagement 127.0.0.1 7505" +
                "\nca /sdcard/ca.crt" +
                "\nkey ../../key.pem" +
                "\nverb 9" +
                "\n<connection>\nremote a.example.com 443\n" +
                "down /tmp/evil.sh\nca /etc/ca.crt\n" +
                "</connection>",
            ovpnUsername = "hiddenuser",
            ovpnPassword = "hiddenpass",
        )
        val prepared = OpenVpnConfig.prepareForCore(profile, null)
        for (bad in listOf(
            "evil.sh", "management", "/sdcard/ca.crt",
            "key.pem", "verb 9", "/etc/ca.crt",
        )) {
            assertFalse(bad, prepared.contains(bad))
        }
        assertTrue(prepared.contains("verb 3"))
        assertTrue(prepared.contains("remote a.example.com 443"))
    }

    @Test
    fun prepareForCoreKeepsInlineCaPiaShape() {
        // Md device file shape (v0.8.74 "CA not defined"):
        // legacy cipher/auth, bare compress, disable-occ,
        // inline <ca> + inline <auth-user-pass>, no client
        // cert. The opening <ca> tag must survive prepare.
        val pia = """
            client
            dev tun
            proto udp
            remote vpn.example.com 1198
            resolv-retry infinite
            nobind
            persist-key
            persist-tun
            cipher aes-128-cbc
            auth sha1
            compress
            disable-occ
            remote-cert-tls server
            <ca>
            -----BEGIN CERTIFICATE-----
            MIIBsynthetic
            -----END CERTIFICATE-----
            </ca>
            <auth-user-pass>
            user1
            pass1
            </auth-user-pass>
        """.trimIndent()
        val parsed = OpenVpnConfig.parse(pia)
        assertTrue(parsed.hasInlineCa)
        assertTrue(parsed.hasInlineAuth)
        val profile = TunnelProfile(
            profileType = ProfileType.OPENVPN,
            ovpnConfig = pia,
            ovpnUsername = "user1",
            ovpnPassword = "pass1",
        )
        for (relay in listOf<Int?>(null, 54321)) {
            val prepared =
                OpenVpnConfig.prepareForCore(profile, relay)
            assertTrue(prepared.contains("<ca>"))
            assertTrue(prepared.contains("</ca>"))
            assertTrue(
                prepared.contains("BEGIN CERTIFICATE"),
            )
            assertTrue(
                prepared.indexOf("<ca>") <
                    prepared.indexOf("BEGIN CERTIFICATE"),
            )
            assertTrue(prepared.contains("auth-user-pass"))
            assertFalse(prepared.contains("pass1"))
        }
    }

    @Test
    fun prepareForCoreKeepsAllInlineBlocks() {
        // Second Md file shape: inline ca+cert+key+
        // tls-crypt-v2, AES-128-GCM/SHA256, no auth-user-pass.
        val cfg = """
            client
            proto udp
            remote vpn.example.com 1194
            dev tun
            remote-cert-tls server
            auth SHA256
            auth-nocache
            cipher AES-128-GCM
            data-ciphers AES-128-GCM
            tls-client
            tls-version-min 1.2
            <ca>
            -----BEGIN CERTIFICATE-----
            MIIBsynthetic
            -----END CERTIFICATE-----
            </ca>
            <cert>
            -----BEGIN CERTIFICATE-----
            MIIBsynthetic
            -----END CERTIFICATE-----
            </cert>
            <key>
            -----BEGIN PRIVATE KEY-----
            MIIBsynthetic
            -----END PRIVATE KEY-----
            </key>
            <tls-crypt-v2>
            -----BEGIN OpenVPN tls-crypt-v2 client key-----
            c3ludGhldGlj
            -----END OpenVPN tls-crypt-v2 client key-----
            </tls-crypt-v2>
        """.trimIndent()
        val profile = TunnelProfile(
            profileType = ProfileType.OPENVPN,
            ovpnConfig = cfg,
        )
        val prepared =
            OpenVpnConfig.prepareForCore(profile, null)
        for (tag in listOf(
            "ca", "cert", "key", "tls-crypt-v2",
        )) {
            assertTrue(tag, prepared.contains("<$tag>"))
            assertTrue(tag, prepared.contains("</$tag>"))
        }
    }

    @Test
    fun serverLockedProfileCannotExportPlain() {
        val profile = TunnelProfile(
            name = "Server",
            profileSet = true,
            profileType = ProfileType.OPENVPN,
            ovpnConfig = config,
            ovpnUsername = "hiddenuser",
            ovpnPassword = "hiddenpass",
            // locked flag lost (restored/tampered store):
            locked = false,
            serverProfileId = "srv-123",
        )
        try {
            ProfileNit.encode(profile, locked = false)
            fail("plain export of server-locked must refuse")
        } catch (e: ProfileNit.NitException) {
            assertTrue(
                e.message!!.contains("cannot be exported"),
            )
        }
    }

    @Test
    fun redactStripsOpenVpnSecrets() {
        val profile = TunnelProfile(
            profileType = ProfileType.OPENVPN,
            ovpnConfig = config,
            ovpnUsername = "hiddenuser",
            ovpnPassword = "hiddenpass",
            ovpnProxyHost = "hidden-proxy.example.com",
        )
        val out = com.trigco.nitrogen.core.Redact.safeMessage(
            profile,
            "TLS to hidden-vpn.example.com:443 user hiddenuser " +
                "pass hiddenpass via hidden-proxy.example.com",
            "openvpn core",
        )
        for (secret in listOf(
            "hidden-vpn", "hiddenuser", "hiddenpass",
            "hidden-proxy",
        )) {
            assertFalse(secret, out.contains(secret))
        }
    }
}
