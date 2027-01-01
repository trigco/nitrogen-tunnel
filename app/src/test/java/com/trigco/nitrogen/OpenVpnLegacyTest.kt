package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Slice F: legacy/compat directive audit. Every case is a
 * config shape seen in the wild (old providers, injector
 * configs, Windows-generated configs) that previously either
 * failed in the core with a cryptic error, silently dialed
 * the wrong thing, or was silently ignored.
 */
class OpenVpnLegacyTest {
    private fun config(vararg extra: String): String = (
        listOf(
            "client",
            "dev tun",
            "proto udp",
            "remote vpn.example.com 1194",
            "auth-user-pass",
            "<ca>",
            "-----BEGIN CERTIFICATE-----",
            "MIIB",
            "-----END CERTIFICATE-----",
            "</ca>",
        ) + extra
        ).joinToString("\n")

    private fun profile(
        text: String,
        mode: OvpnMode = OvpnMode.DIRECT,
        mtu: Int = 0,
    ) = TunnelProfile(
        profileType = ProfileType.OPENVPN,
        ovpnConfig = text,
        ovpnMode = mode,
        ovpnUsername = "user",
        ovpnPassword = "pass",
        ovpnMtu = mtu,
    )

    private fun prepared(
        text: String,
        relayPort: Int? = null,
        mtu: Int = 0,
    ): String = OpenVpnConfig.prepareForCore(
        profile(text, mtu = mtu),
        relayPort,
    )

    private fun expectError(text: String, needle: String) {
        try {
            OpenVpnConfig.parse(text)
            fail("expected ConfigException containing '$needle'")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(
                "error '${e.message}' should mention '$needle'",
                e.message!!.contains(needle, ignoreCase = true),
            )
        }
    }

    // ---- cipher / auth / data-ciphers ----------------------------

    @Test
    fun legacyCiphersBecomeFallbackNotDowngrade() {
        for (cipher in listOf(
            "BF-CBC", "DES-EDE3-CBC", "DES-CBC", "CAST5-CBC",
            "CAMELLIA-256-CBC", "SEED-CBC",
        )) {
            val out = prepared(config("cipher $cipher", "auth SHA1"))
            assertTrue(out.contains("cipher $cipher"))
            assertTrue(
                out.contains("data-ciphers-fallback $cipher"),
            )
            val list = out.lines()
                .first { it.startsWith("data-ciphers ") }
            assertTrue(
                "modern first: $list",
                list.startsWith("data-ciphers AES-256-GCM:"),
            )
            assertTrue(list.contains(cipher))
        }
    }

    @Test
    fun cipherAliasesAndCaseNormalized() {
        val out = prepared(config("cipher bf", "auth sha256"))
        assertTrue(out.contains("cipher BF-CBC"))
        assertTrue(out.contains("data-ciphers-fallback BF-CBC"))
        assertTrue(out.contains("auth SHA256"))
        val des = prepared(config("cipher DES3"))
        assertTrue(des.contains("cipher DES-EDE3-CBC"))
        assertTrue(
            des.contains("data-ciphers-fallback DES-EDE3-CBC"),
        )
    }

    @Test
    fun cipherNoneNeverGainsEncryption() {
        val out = prepared(config("cipher none", "auth SHA256"))
        assertTrue(out.contains("cipher none"))
        assertTrue(out.contains("data-ciphers-fallback none"))
        assertTrue(out.contains("ncp-disable"))
        assertFalse(out.contains("data-ciphers AES"))
        val both = prepared(config("cipher none", "auth none"))
        assertTrue(both.contains("auth none"))
        assertFalse(both.contains("data-ciphers AES"))
    }

    @Test
    fun noCipherGetsLegacyTailAndProvenFallback() {
        val out = prepared(config())
        val list = out.lines()
            .first { it.startsWith("data-ciphers ") }
        assertTrue(list.contains("BF-CBC"))
        assertTrue(list.contains("DES-EDE3-CBC"))
        assertTrue(list.contains("CAST5-CBC"))
        assertTrue(
            out.contains("data-ciphers-fallback AES-128-CBC"),
        )
    }

    @Test
    fun ncpCiphersRenamedAndDefaultExpanded() {
        val out = prepared(
            config("ncp-ciphers AES-256-GCM:AES-128-CBC"),
        )
        assertTrue(
            out.contains(
                "data-ciphers AES-256-GCM:AES-128-CBC",
            ),
        )
        assertFalse(out.contains("ncp-ciphers"))
        val def = prepared(
            config("data-ciphers DEFAULT:AES-128-CBC"),
        )
        assertTrue(
            def.contains(
                "data-ciphers AES-256-GCM:AES-128-GCM:" +
                    "CHACHA20-POLY1305:AES-128-CBC",
            ),
        )
    }

    @Test
    fun cipherListSpacesAndAuthOptional() {
        val out = prepared(
            config(
                "data-ciphers AES-256-GCM: AES-128-CBC",
                "auth-user-pass-optional",
            ),
        )
        assertTrue(
            out.contains(
                "data-ciphers AES-256-GCM:AES-128-CBC",
            ),
        )
        assertFalse(out.contains("auth-user-pass-optional"))
        assertTrue(out.contains("auth-user-pass"))
    }

    @Test
    fun badCipherAndAuthNamedAtImport() {
        expectError(config("cipher AES-256-ECB"), "cipher")
        expectError(config("cipher FOO-CBC-BAR"), "cipher")
        expectError(
            config("data-ciphers AES-256-GCM:ROT13"),
            "data-ciphers",
        )
        expectError(config("auth SHA999"), "auth")
        // Valid legacy digests pass.
        OpenVpnConfig.parse(config("auth MD5"))
        OpenVpnConfig.parse(config("auth SHA512"))
        OpenVpnConfig.parse(config("auth none"))
    }

    @Test
    fun duplicateSingletonsLastWins() {
        val out = prepared(
            config(
                "cipher AES-128-CBC",
                "cipher BF-CBC",
                "auth SHA1",
                "auth SHA256",
                "tun-mtu 1500",
                "tun-mtu 1280",
            ),
        )
        assertEquals(
            1,
            out.lines().count { it.startsWith("cipher ") },
        )
        assertTrue(out.contains("cipher BF-CBC"))
        assertFalse(out.contains("cipher AES-128-CBC"))
        assertTrue(out.contains("auth SHA256"))
        assertFalse(out.contains("auth SHA1"))
        assertTrue(out.contains("tun-mtu 1280"))
        assertFalse(out.contains("tun-mtu 1500"))
        assertTrue(
            out.contains("data-ciphers-fallback BF-CBC"),
        )
    }

    // ---- compress -------------------------------------------------

    @Test
    fun compressVariantsAndMode() {
        assertEquals(
            "yes",
            OpenVpnConfig.compressionMode(
                config("compress lz4"),
            ),
        )
        assertEquals(
            "yes",
            OpenVpnConfig.compressionMode(
                config("compress stub-v2"),
            ),
        )
        // comp-lzo no is still framing.
        assertEquals(
            "yes",
            OpenVpnConfig.compressionMode(config("comp-lzo no")),
        )
        assertTrue(
            OpenVpnConfig.hasCompression(config("comp-lzo no")),
        )
        assertEquals(
            "no",
            OpenVpnConfig.compressionMode(
                config("allow-compression no"),
            ),
        )
        assertEquals(
            "yes",
            OpenVpnConfig.compressionMode(
                config("allow-compression yes"),
            ),
        )
        assertEquals(
            "asym",
            OpenVpnConfig.compressionMode(config()),
        )
        // Framing wins over allow-compression no (stub = no
        // actual compression, framing still required).
        assertEquals(
            "yes",
            OpenVpnConfig.compressionMode(
                config("allow-compression no", "compress stub"),
            ),
        )
    }

    @Test
    fun compressNormalizationAndErrors() {
        val migrate = prepared(config("compress migrate"))
        assertTrue(migrate.contains("compress stub-v2"))
        assertFalse(migrate.contains("migrate"))
        val bare = prepared(config("compress"))
        assertTrue(bare.contains("compress lzo"))
        // Both present: last wins, earlier dropped.
        val both = prepared(
            config("comp-lzo yes", "compress lz4-v2"),
        )
        assertTrue(both.contains("compress lz4-v2"))
        assertFalse(both.contains("comp-lzo"))
        // allow-compression is encoded in the mode, not sent.
        val allow = prepared(config("allow-compression no"))
        assertFalse(allow.contains("allow-compression"))
        expectError(config("compress snappy"), "compress")
        expectError(config("comp-lzo maybe"), "comp-lzo")
        expectError(
            config("allow-compression sometimes"),
            "allow-compression",
        )
    }

    // ---- fragment / mssfix / tun-mtu ------------------------------

    @Test
    fun fragmentIsClearErrorNotSilentStrip() {
        expectError(config("fragment 1300"), "fragment")
        expectError(
            config(
                "<connection>",
                "remote other.example.com 1194",
                "fragment 1300",
                "</connection>",
            ),
            "fragment",
        )
    }

    @Test
    fun mssfixAndMtuValidationAndNormalization() {
        assertTrue(
            prepared(config("mssfix")).contains("mssfix 1450"),
        )
        assertTrue(
            prepared(config("mssfix 1300 fixed"))
                .contains("mssfix 1300 fixed"),
        )
        assertTrue(
            prepared(config("mssfix 0")).contains("mssfix 0"),
        )
        expectError(config("mssfix abc"), "mssfix")
        expectError(config("mssfix 64"), "mssfix")
        expectError(config("tun-mtu 100"), "tun-mtu")
        expectError(config("tun-mtu huge"), "tun-mtu")
        OpenVpnConfig.parse(config("tun-mtu 9000"))
        // Profile MTU replaces config tun-mtu (no duplicate).
        val out = prepared(config("tun-mtu 1500"), mtu = 1280)
        assertEquals(
            1,
            out.lines().count { it.startsWith("tun-mtu ") },
        )
        assertTrue(out.contains("tun-mtu 1280"))
    }

    // ---- proto / remote -------------------------------------------

    @Test
    fun protoSpellingsNormalized() {
        val tcp = config().replace("proto udp", "proto tcp")
        assertEquals("tcp", OpenVpnConfig.parse(tcp).proto)
        assertTrue(prepared(tcp).contains("proto tcp-client"))
        val udp4 = config().replace("proto udp", "proto udp4")
        assertEquals("udp", OpenVpnConfig.parse(udp4).proto)
        assertTrue(prepared(udp4).contains("proto udp"))
        expectError(
            config().replace("proto udp", "proto tcp-server"),
            "server",
        )
        expectError(
            config().replace("proto udp", "proto sctp"),
            "proto",
        )
    }

    @Test
    fun remoteStrictness() {
        // Non-numeric port used to silently become 1194.
        expectError(
            config().replace(
                "remote vpn.example.com 1194",
                "remote vpn.example.com abc",
            ),
            "remote",
        )
        expectError(
            config().replace(
                "remote vpn.example.com 1194",
                "remote vpn.example.com 70000",
            ),
            "port",
        )
        expectError(
            config().replace(
                "remote vpn.example.com 1194",
                "remote vpn.example.com 1194 sctp",
            ),
            "proto",
        )
        // No port / proto-only forms are valid OpenVPN.
        val noPort = OpenVpnConfig.parse(
            config().replace(
                "remote vpn.example.com 1194",
                "remote vpn.example.com",
            ),
        )
        assertEquals(1194, noPort.primary?.port)
        val protoOnly = OpenVpnConfig.parse(
            config().replace(
                "remote vpn.example.com 1194",
                "remote vpn.example.com tcp",
            ),
        )
        assertEquals("tcp", protoOnly.primary?.proto)
        assertEquals(1194, protoOnly.primary?.port)
    }

    @Test
    fun multipleRemotesPerRemoteProtoAndRandom() {
        val text = config(
            "remote second.example.com 443 tcp",
            "remote third.example.com 1195",
            "remote-random",
            "remote-random-hostname",
        )
        val parsed = OpenVpnConfig.parse(text)
        assertEquals(3, parsed.remotes.size)
        assertEquals("udp", parsed.remotes[0].proto)
        assertEquals("tcp", parsed.remotes[1].proto)
        assertEquals("udp", parsed.remotes[2].proto)
        assertTrue(parsed.remoteRandom)
        assertTrue(parsed.remoteRandomHostname)
        // Direct: all remotes + random flags reach the core.
        val direct = prepared(text)
        assertTrue(direct.contains("remote second.example.com"))
        assertTrue(direct.contains("remote-random"))
        assertTrue(direct.contains("remote-random-hostname"))
        // Relay: loopback pin, flags stripped (relay shuffles).
        val relay = prepared(text, relayPort = 54321)
        assertTrue(relay.contains("remote 127.0.0.1 54321"))
        assertFalse(relay.contains("second.example.com"))
        assertFalse(relay.contains("remote-random"))
        // Proxy mode accepts the config (one TCP remote) and
        // warns that UDP remotes are skipped there.
        val proxy = OpenVpnConfig.parse(text, OvpnMode.HTTP_PROXY)
        assertEquals(1, proxy.relayRemotes.size)
        assertEquals(443, proxy.relayRemotes[0].port)
        assertTrue(
            proxy.warnings.any { it.contains("UDP remotes") },
        )
    }

    @Test
    fun connectionBlockProtoAppliesToItsRemotes() {
        val text = config(
            "<connection>",
            "proto tcp-client",
            "remote other.example.com 443",
            "</connection>",
        )
        val parsed = OpenVpnConfig.parse(text)
        assertEquals(2, parsed.remotes.size)
        assertEquals("tcp", parsed.remotes[1].proto)
        // Direct prepare keeps the block, proto normalized.
        val out = prepared(text)
        assertTrue(out.contains("<connection>"))
        assertTrue(out.contains("remote other.example.com 443"))
    }

    // ---- float / nobind / persist / ping / inactive ---------------

    @Test
    fun floatNobindPersistHandling() {
        val text = config(
            "float",
            "nobind",
            "persist-tun",
            "persist-key",
        )
        val parsed = OpenVpnConfig.parse(text)
        assertTrue(
            parsed.warnings.any { it.contains("persist-tun") },
        )
        val direct = prepared(text)
        assertTrue(direct.contains("float"))
        assertTrue(direct.contains("nobind"))
        assertFalse(direct.contains("persist-tun"))
        assertFalse(direct.contains("persist-key"))
        // Relay peer is fixed loopback: float goes too.
        val relay = prepared(text, relayPort = 54321)
        assertFalse(relay.contains("float"))
    }

    @Test
    fun pingInactiveExitNotifyValidation() {
        val text = config(
            "ping 10",
            "ping-restart 60",
            "inactive 3600",
            "explicit-exit-notify 1",
        )
        OpenVpnConfig.parse(text)
        val direct = prepared(text)
        assertTrue(direct.contains("ping 10"))
        assertTrue(direct.contains("ping-restart 60"))
        assertTrue(direct.contains("inactive 3600"))
        // UDP direct keeps explicit-exit-notify…
        assertTrue(direct.contains("explicit-exit-notify 1"))
        // …TCP direct and relay strip it (UDP-only).
        val tcp = text.replace("proto udp", "proto tcp-client")
        assertFalse(
            prepared(tcp).contains("explicit-exit-notify"),
        )
        assertFalse(
            prepared(text, relayPort = 54321)
                .contains("explicit-exit-notify"),
        )
        OpenVpnConfig.parse(config("keepalive 10 60"))
        expectError(config("ping soon"), "ping")
        expectError(config("ping-restart -5"), "ping-restart")
        expectError(config("inactive never"), "inactive")
        expectError(
            config("explicit-exit-notify 99"),
            "explicit-exit-notify",
        )
    }

    // ---- dhcp-option / route / redirect / block-outside-dns -------

    @Test
    fun dhcpOptionDnsCollectedAndValidated() {
        val text = config(
            "dhcp-option DNS 1.1.1.1",
            "dhcp-option DNS 9.9.9.9",
            "dhcp-option DOMAIN-SEARCH example.com",
            "dhcp-option NTP 129.6.15.28",
        )
        val parsed = OpenVpnConfig.parse(text)
        assertEquals(listOf("1.1.1.1", "9.9.9.9"), parsed.configDns)
        assertEquals(listOf("example.com"), parsed.searchDomains)
        // Lines stay for the core as well.
        assertTrue(prepared(text).contains("dhcp-option DNS"))
        expectError(
            config("dhcp-option DNS dns.example.com"),
            "dhcp-option",
        )
    }

    @Test
    fun routeRedirectAndBlockOutsideDnsHonest() {
        val text = config(
            "redirect-gateway def1 bypass-dns",
            "route 10.0.0.0 255.0.0.0",
            "route-ipv6 2001:db8::/32",
            "block-outside-dns",
        )
        val parsed = OpenVpnConfig.parse(text)
        assertTrue(parsed.blockOutsideDns)
        assertTrue(
            parsed.warnings.any {
                it.contains("block-outside-dns")
            },
        )
        assertTrue(
            parsed.warnings.any { it.contains("bypass-dns") },
        )
        val out = prepared(text)
        assertTrue(out.contains("redirect-gateway def1"))
        assertTrue(out.contains("route 10.0.0.0"))
        assertTrue(out.contains("route-ipv6"))
        // Stripped for the core (unknown there); the client
        // forces DNS through the tunnel instead.
        assertFalse(out.contains("block-outside-dns"))
        expectError(
            config("route-ipv6 2001:db8::/999"),
            "route-ipv6",
        )
    }

    @Test
    fun serverConfigAndDevNullNamed() {
        expectError(config("tls-server"), "server")
        expectError(
            config().replace("dev tun", "dev null"),
            "dev null",
        )
        val tun0 = config().replace("dev tun", "dev tun0")
        assertTrue(prepared(tun0).contains("dev tun"))
        assertFalse(prepared(tun0).contains("tun0"))
    }
}
