package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Slice B: tls-auth / tls-crypt / tls-crypt-v2 / static key /
 * auth-token. Engine truth (tim06 libovpn3): the three tls
 * modes + key-direction are real core features; `secret`
 * static-key mode is fatal in OpenVPN3; auth-token in a
 * client config is push-only fatal, so it is stripped and
 * the server-pushed token is handled by the core.
 */
class OpenVpnTlsTest {
    // 2048-bit static key = 512 hex digits.
    private val staticHex = "ab".repeat(256)
    private val staticKeyBody = staticHex.chunked(32)
        .joinToString("\n")
    private val staticBlock = """
        -----BEGIN OpenVPN Static key V1-----
        $staticKeyBody
        -----END OpenVPN Static key V1-----
    """.trimIndent()

    // Wrapped tls-crypt-v2 client key shape: base64 body.
    private val v2Body = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVph"
        .repeat(8)
    private val v2Block = """
        -----BEGIN OpenVPN tls-crypt-v2 client key-----
        $v2Body
        -----END OpenVPN tls-crypt-v2 client key-----
    """.trimIndent()

    private val base = """
        client
        dev tun
        proto udp
        remote vpn.example.com 1194
        auth-user-pass
        <ca>
        -----BEGIN CERTIFICATE-----
        MIIB
        -----END CERTIFICATE-----
        </ca>
    """.trimIndent()

    private fun profile(config: String) = TunnelProfile(
        profileType = ProfileType.OPENVPN,
        ovpnConfig = config,
        ovpnUsername = "user",
        ovpnPassword = "pass",
    )

    private fun expectError(
        config: String,
        vararg needles: String,
    ): String {
        try {
            OpenVpnConfig.parse(config)
            fail("config must be refused: $config")
        } catch (e: OpenVpnConfig.ConfigException) {
            for (needle in needles) {
                assertTrue(
                    "error '${e.message}' must mention '$needle'",
                    e.message!!.contains(needle, ignoreCase = true),
                )
            }
            return e.message!!
        }
        error("unreachable")
    }

    @Test
    fun noTlsModeReportsNone() {
        val parsed = OpenVpnConfig.parse(base)
        assertEquals("none", parsed.tlsMode)
        assertNull(parsed.keyDirection)
        assertFalse(parsed.hasAuthToken)
    }

    @Test
    fun tlsAuthBlockPlusKeyDirection1() {
        val config = base + "\nkey-direction 1\n" +
            "<tls-auth>\n$staticBlock\n</tls-auth>"
        val parsed = OpenVpnConfig.parse(config)
        assertEquals("tls-auth", parsed.tlsMode)
        assertEquals(1, parsed.keyDirection)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertTrue(prepared.contains("key-direction 1"))
        assertTrue(prepared.contains("<tls-auth>"))
        assertTrue(prepared.contains(staticHex.take(32)))
        // Header already present: exactly one wrapper.
        assertEquals(
            1,
            prepared.lines().count {
                it.contains("BEGIN OpenVPN Static key")
            },
        )
    }

    @Test
    fun tlsAuthInlineDirectiveDirection0() {
        val config = base + "\ntls-auth [inline] 0\n" +
            "<tls-auth>\n$staticBlock\n</tls-auth>"
        val parsed = OpenVpnConfig.parse(config)
        assertEquals("tls-auth", parsed.tlsMode)
        assertEquals(0, parsed.keyDirection)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertTrue(prepared.contains("tls-auth [inline] 0"))
        assertFalse(prepared.contains("key-direction"))
    }

    @Test
    fun tlsAuthBidirectionalNoDirection() {
        val config = base +
            "\n<tls-auth>\n$staticBlock\n</tls-auth>"
        val parsed = OpenVpnConfig.parse(config)
        assertEquals("tls-auth", parsed.tlsMode)
        assertNull(parsed.keyDirection)
    }

    @Test
    fun duplicateSameDirectionNormalizedOnce() {
        val config = base + "\ntls-auth [inline] 1\n" +
            "key-direction 1\n" +
            "<tls-auth>\n$staticBlock\n</tls-auth>"
        assertEquals(
            1, OpenVpnConfig.parse(config).keyDirection,
        )
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertTrue(prepared.contains("tls-auth [inline] 1"))
        assertFalse(prepared.contains("key-direction"))
    }

    @Test
    fun conflictingDirectionsRefused() {
        expectError(
            base + "\ntls-auth [inline] 0\nkey-direction 1\n" +
                "<tls-auth>\n$staticBlock\n</tls-auth>",
            "conflicting", "key direction",
        )
        expectError(
            base + "\nkey-direction 0\nkey-direction 1\n" +
                "<tls-auth>\n$staticBlock\n</tls-auth>",
            "conflicting", "key-direction",
        )
    }

    @Test
    fun badKeyDirectionValuesRefused() {
        for (bad in listOf("2", "-1", "x", "")) {
            expectError(
                base + "\nkey-direction $bad\n" +
                    "<tls-auth>\n$staticBlock\n</tls-auth>",
                "key-direction", "0 or 1",
            )
        }
        expectError(
            base + "\ntls-auth [inline] 2\n" +
                "<tls-auth>\n$staticBlock\n</tls-auth>",
            "0 or 1",
        )
    }

    @Test
    fun externalTlsKeyFilesRefusedWithDirectionKept() {
        val message = expectError(
            base + "\ntls-auth ta.key 1",
            "external key file", "<tls-auth>", "key-direction 1",
        )
        // File path is not echoed back.
        assertFalse(message.contains("ta.key"))
        expectError(
            base + "\ntls-crypt tc.key",
            "external key file", "<tls-crypt>",
        )
        expectError(
            base + "\ntls-crypt-v2 client.key",
            "external key file", "<tls-crypt-v2>",
        )
        // prepareForCore refuses too if parse was skipped.
        try {
            OpenVpnConfig.prepareForCore(
                profile(base + "\ntls-auth ta.key 1"), null,
            )
            fail("external tls-auth must not reach the core")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("external"))
        }
    }

    @Test
    fun tlsCryptBlockAndStrayDirectionDropped() {
        val config = base + "\nkey-direction 1\n" +
            "<tls-crypt>\n$staticBlock\n</tls-crypt>"
        val parsed = OpenVpnConfig.parse(config)
        assertEquals("tls-crypt", parsed.tlsMode)
        assertNull(parsed.keyDirection)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertTrue(prepared.contains("<tls-crypt>"))
        assertFalse(prepared.contains("key-direction"))
    }

    @Test
    fun tlsCryptDirectionArgumentRefused() {
        expectError(
            base + "\ntls-crypt [inline] 1\n" +
                "<tls-crypt>\n$staticBlock\n</tls-crypt>",
            "tls-crypt", "no key-direction",
        )
        expectError(
            base + "\ntls-crypt-v2 [inline] 1\n" +
                "<tls-crypt-v2>\n$v2Block\n</tls-crypt-v2>",
            "tls-crypt-v2", "no key-direction",
        )
    }

    @Test
    fun tlsCryptV2BlockPassesThrough() {
        val config = base +
            "\n<tls-crypt-v2>\n$v2Block\n</tls-crypt-v2>"
        val parsed = OpenVpnConfig.parse(config)
        assertEquals("tls-crypt-v2", parsed.tlsMode)
        assertNull(parsed.keyDirection)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertTrue(prepared.contains("<tls-crypt-v2>"))
        assertTrue(
            prepared.contains(
                "BEGIN OpenVPN tls-crypt-v2 client key",
            ),
        )
        assertTrue(prepared.contains(v2Body.take(32)))
    }

    @Test
    fun wrongKindKeyInBlockRefused() {
        expectError(
            base + "\n<tls-crypt-v2>\n$staticBlock\n" +
                "</tls-crypt-v2>",
            "tls-crypt-v2", "static key",
        )
        expectError(
            base + "\n<tls-auth>\n$v2Block\n</tls-auth>",
            "tls-auth", "tls-crypt-v2",
        )
    }

    @Test
    fun emptyTruncatedAndNonHexKeysRefused() {
        expectError(
            base + "\n<tls-auth>\n</tls-auth>",
            "tls-auth", "empty",
        )
        expectError(
            base + "\n<tls-crypt>\n" + "ab".repeat(50) +
                "\n</tls-crypt>",
            "512", "truncated",
        )
        expectError(
            base + "\n<tls-auth>\n" + "zz".repeat(256) +
                "\n</tls-auth>",
            "static key", "hex",
        )
        expectError(
            base + "\n<tls-crypt-v2>\nQUJD\n</tls-crypt-v2>",
            "tls-crypt-v2", "truncated",
        )
    }

    @Test
    fun headerlessKeysWrappedForCore() {
        val authConfig = base +
            "\n<tls-auth>\n$staticKeyBody\n</tls-auth>"
        assertEquals(
            "tls-auth",
            OpenVpnConfig.parse(authConfig).tlsMode,
        )
        val preparedAuth = OpenVpnConfig.prepareForCore(
            profile(authConfig), null,
        )
        assertTrue(
            preparedAuth.contains(
                "-----BEGIN OpenVPN Static key V1-----",
            ),
        )
        assertTrue(
            preparedAuth.contains(
                "-----END OpenVPN Static key V1-----",
            ),
        )

        val v2Config = base +
            "\n<tls-crypt-v2>\n$v2Body\n</tls-crypt-v2>"
        assertEquals(
            "tls-crypt-v2",
            OpenVpnConfig.parse(v2Config).tlsMode,
        )
        val preparedV2 = OpenVpnConfig.prepareForCore(
            profile(v2Config), null,
        )
        assertTrue(
            preparedV2.contains(
                "-----BEGIN OpenVPN tls-crypt-v2 " +
                    "client key-----",
            ),
        )
        assertTrue(
            preparedV2.contains(
                "-----END OpenVPN tls-crypt-v2 " +
                    "client key-----",
            ),
        )
    }

    @Test
    fun mixedAndDuplicateTlsModesRefused() {
        expectError(
            base + "\n<tls-auth>\n$staticBlock\n</tls-auth>\n" +
                "<tls-crypt>\n$staticBlock\n</tls-crypt>",
            "mixes", "tls-auth", "tls-crypt",
        )
        expectError(
            base + "\n<tls-crypt>\n$staticBlock\n</tls-crypt>\n" +
                "<tls-crypt-v2>\n$v2Block\n</tls-crypt-v2>",
            "mixes",
        )
        expectError(
            base + "\n<tls-auth>\n$staticBlock\n</tls-auth>\n" +
                "<tls-auth>\n$staticBlock\n</tls-auth>",
            "2 <tls-auth>",
        )
        expectError(
            base + "\ntls-auth [inline] 1",
            "no matching", "<tls-auth>",
        )
        // prepareForCore defense if parse was skipped.
        try {
            OpenVpnConfig.prepareForCore(
                profile(
                    base +
                        "\n<tls-auth>\n$staticBlock\n</tls-auth>\n" +
                        "<tls-crypt>\n$staticBlock\n</tls-crypt>",
                ),
                null,
            )
            fail("mixed tls modes must not reach the core")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("mixes"))
        }
    }

    @Test
    fun secretStaticKeyModeClearErrorEverySpelling() {
        expectError(
            base + "\nsecret static.key 1",
            "static-key", "not supported", "OpenVPN3",
        )
        expectError(
            base + "\n<secret>\n$staticBlock\n</secret>",
            "static-key", "not supported",
        )
        expectError(
            base + "\n<connection>\n" +
                "remote other.example.com 1194\n" +
                "secret static.key 1\n</connection>",
            "static-key", "not supported",
        )
        // prepareForCore defense if parse was skipped.
        try {
            OpenVpnConfig.prepareForCore(
                profile(base + "\n<secret>\n$staticBlock\n</secret>"),
                null,
            )
            fail("secret mode must not reach the core")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("static-key"))
        }
    }

    @Test
    fun authTokenStrippedNeverEchoed() {
        val token = "SESS_TOKEN_VALUE_12345"
        val config = base + "\nauth-token $token\n" +
            "auth-token-user someuser\n" +
            "auth-gen-token 3600\n" +
            "auth-gen-token-secret gen-secret-value"
        val parsed = OpenVpnConfig.parse(config)
        assertTrue(parsed.hasAuthToken)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertFalse(prepared.contains(token))
        assertFalse(prepared.contains("auth-token"))
        assertFalse(prepared.contains("auth-gen-token"))
        assertFalse(prepared.contains("gen-secret-value"))
        // Rest of the config survives.
        assertTrue(prepared.contains("remote vpn.example.com"))
        assertTrue(prepared.contains("auth-user-pass"))
    }

    @Test
    fun authTokenInsideConnectionStripped() {
        val token = "CONN_TOKEN_VALUE_67890"
        val config = base + "\n<connection>\n" +
            "remote other.example.com 1194\n" +
            "auth-token $token\n</connection>"
        assertTrue(OpenVpnConfig.parse(config).hasAuthToken)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertFalse(prepared.contains(token))
        assertFalse(prepared.contains("auth-token"))
        assertTrue(prepared.contains("other.example.com"))
    }

    @Test
    fun tlsCryptV2VerifyServerOnlyRefused() {
        expectError(
            base + "\ntls-crypt-v2-verify /tmp/verify.sh",
            "server-only",
        )
    }

    @Test
    fun relayPrepareKeepsTlsKeyStripsToken() {
        val tcp = base.replace("proto udp", "proto tcp-client")
        val config = tcp + "\nauth-token RELAY_TOKEN_1\n" +
            "<tls-crypt>\n$staticBlock\n</tls-crypt>"
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), 54321,
        )
        assertTrue(prepared.contains("remote 127.0.0.1 54321"))
        assertTrue(prepared.contains("<tls-crypt>"))
        assertTrue(prepared.contains(staticHex.take(32)))
        assertFalse(prepared.contains("RELAY_TOKEN_1"))
        assertFalse(prepared.contains("auth-token"))
    }

    @Test
    fun strayKeyDirectionWithoutTlsDropped() {
        val config = base + "\nkey-direction 1"
        val parsed = OpenVpnConfig.parse(config)
        assertEquals("none", parsed.tlsMode)
        assertNull(parsed.keyDirection)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertFalse(prepared.contains("key-direction"))
    }

    @Test
    fun looksLikeOvpnSeesTlsCryptV2AndSecret() {
        assertTrue(
            OpenVpnConfig.looksLikeOvpn(
                "client\nremote vpn.example.com 1194\n" +
                    "<tls-crypt-v2>\n$v2Body\n</tls-crypt-v2>",
            ),
        )
        assertTrue(
            OpenVpnConfig.looksLikeOvpn(
                "dev tun\nremote vpn.example.com 1194\n" +
                    "secret static.key 1\nkey-direction 1",
            ),
        )
    }
}
