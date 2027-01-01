package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.ServerIdentityParser
import com.trigco.nitrogen.data.DefaultServer
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.ui.OvpnForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.8.72 slice: safe setenv allowlist, auth auto-detection
 * badges + inline prefill, panel flag contract (Helsinki).
 */
class OpenVpnSetenvAuthTest {

    private val ca = "<ca>\n-----BEGIN CERTIFICATE-----\n" +
        "Q0E=\n-----END CERTIFICATE-----\n</ca>"
    private val cert = "<cert>\n-----BEGIN CERTIFICATE-----\n" +
        "Q0VSVA==\n-----END CERTIFICATE-----\n</cert>"
    private val key = "<key>\n-----BEGIN PRIVATE KEY-----\n" +
        "S0VZ\n-----END PRIVATE KEY-----\n</key>"
    private val tlsAuth = "<tls-auth>\n" +
        "-----BEGIN OpenVPN Static key V1-----\n" +
        "0123456789abcdef0123456789abcdef\n" +
        "-----END OpenVPN Static key V1-----\n</tls-auth>"

    private fun cfg(vararg lines: String): String =
        (listOf(
            "client", "dev tun", "proto udp",
            "remote fi-helsinki.example.test 1194",
        ) + lines).joinToString("\n")

    private fun profile(config: String) = TunnelProfile(
        profileType = ProfileType.OPENVPN,
        ovpnConfig = config,
    )

    @Test
    fun protonSetenvClientCertImportsAndConnects() {
        val config = cfg(
            "auth-user-pass", "setenv CLIENT_CERT 0", ca,
        )
        val parsed = OpenVpnConfig.parse(config)
        assertEquals(listOf("CLIENT_CERT"), parsed.setenvKept)
        assertTrue(parsed.setenvStripped.isEmpty())
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        // Kept once — prepare must not append a duplicate.
        assertEquals(
            1,
            prepared.lines().count {
                it.trim() == "setenv CLIENT_CERT 0"
            },
        )
    }

    @Test
    fun accessServerUvSetenvKept() {
        val config = cfg(
            "setenv FORWARD_COMPATIBLE 1",
            "setenv UV_ID synthetic0001",
            "setenv UV_NAME \"Synthetic User\"",
            "auth-user-pass",
            "static-challenge \"Enter code\" 1",
            ca, tlsAuth,
        )
        val parsed = OpenVpnConfig.parse(config)
        assertTrue("UV_ID" in parsed.setenvKept)
        assertTrue("UV_NAME" in parsed.setenvKept)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertTrue(prepared.contains("setenv UV_ID synthetic0001"))
        assertTrue(
            prepared.contains("setenv UV_NAME \"Synthetic User\""),
        )
        assertEquals(
            listOf(
                "Username/password", "tls-auth",
                "OTP / static challenge",
            ),
            parsed.authBadges(),
        )
    }

    @Test
    fun dangerousSetenvStrippedNotFatal() {
        val config = cfg(
            "auth-user-pass",
            "setenv PATH /tmp/evil",
            "setenv LD_PRELOAD /tmp/evil.so",
            "setenv FOO bar",
            "setenv IV_VER spoofed",
            "setenv CLIENT_CERT 9",
            ca,
        )
        val parsed = OpenVpnConfig.parse(config)
        assertTrue("PATH" in parsed.setenvStripped)
        assertTrue("LD_PRELOAD" in parsed.setenvStripped)
        assertTrue("FOO" in parsed.setenvStripped)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertFalse(prepared.contains("PATH"))
        assertFalse(prepared.contains("LD_PRELOAD"))
        assertFalse(prepared.contains("FOO"))
        assertFalse(prepared.contains("spoofed"))
        // Auth-only still gets the real CLIENT_CERT 0.
        assertTrue(prepared.contains("setenv CLIENT_CERT 0"))
    }

    @Test
    fun setenvInsideConnectionFiltered() {
        val config = cfg(
            "auth-user-pass", ca,
            "<connection>",
            "remote fi-helsinki.example.test 443 tcp",
            "setenv CLIENT_CERT 0",
            "setenv PATH /tmp/evil",
            "</connection>",
        )
        OpenVpnConfig.parse(config)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config), null,
        )
        assertFalse(prepared.contains("/tmp/evil"))
    }

    @Test
    fun authBadgesEveryShape() {
        assertEquals(
            listOf("Username/password (default)"),
            OpenVpnConfig.parse(cfg(ca)).authBadges(),
        )
        assertEquals(
            listOf("Certificate + key"),
            OpenVpnConfig.parse(cfg(ca, cert, key)).authBadges(),
        )
        assertEquals(
            listOf(
                "Certificate + password", "Certificate + key",
            ),
            OpenVpnConfig.parse(
                cfg("auth-user-pass", ca, cert, key),
            ).authBadges(),
        )
        val pkcs12 = cfg(
            "auth-user-pass", ca,
            "<pkcs12>\nQUJD\n</pkcs12>",
        )
        assertEquals(
            "PKCS#12 + password",
            OpenVpnConfig.parse(pkcs12).authBadges().first(),
        )
        val tlsCrypt = cfg(
            "auth-user-pass", ca,
            "<tls-crypt>\n" +
                "-----BEGIN OpenVPN Static key V1-----\n" +
                "0123456789abcdef0123456789abcdef\n" +
                "-----END OpenVPN Static key V1-----\n" +
                "</tls-crypt>",
        )
        assertTrue(
            "tls-crypt" in
                OpenVpnConfig.parse(tlsCrypt).authBadges(),
        )
        val encryptedKey = cfg(
            ca, cert,
            "<key>\n-----BEGIN ENCRYPTED PRIVATE KEY-----\n" +
                "S0VZ\n-----END ENCRYPTED PRIVATE KEY-----\n</key>",
        )
        assertTrue(
            "Key passphrase" in
                OpenVpnConfig.parse(encryptedKey).authBadges(),
        )
    }

    @Test
    fun inlineCredentialsPrefillBothFields() {
        val config = cfg(
            ca,
            "<auth-user-pass>",
            "synthetic-user",
            "synthetic-pass",
            "</auth-user-pass>",
        )
        val form = OvpnForm(config = config)
        assertEquals("synthetic-user", form.username)
        assertEquals("synthetic-pass", form.password)
        assertTrue("Inline credentials" in form.authBadges())
        // Paste-edit re-detects into blank/auto fields only.
        form.username = "typed-user"
        form.onConfigEdited(
            config.replace("synthetic-user", "other-user")
                .replace("synthetic-pass", "other-pass"),
        )
        assertEquals("typed-user", form.username)
        assertEquals("other-pass", form.password)
    }

    @Test
    fun singleErrorNotDuplicated() {
        val form = OvpnForm(
            config = cfg("up /tmp/evil.sh", ca),
        )
        val built = form.build("x")
        assertTrue(built == null)
        // Supporting text carries it; visibleError dedupes.
        assertTrue(form.configInfo().contains("not allowed"))
        assertEquals(null, form.visibleError())
    }

    @Test
    fun helsinkiFlagContract() {
        assertEquals(
            "FI",
            ServerIdentityParser.resolveFlagCode(
                "", "", "Finland", "Helsinki",
            ),
        )
        assertEquals(
            "FI",
            ServerIdentityParser.resolveFlagCode(
                "", "", "Helsinki", "",
            ),
        )
        assertEquals(
            "FI",
            ServerIdentityParser.resolveFlagCode(
                "fi", "shield-flag", "Unknown", "Helsinki",
            ),
        )
        // Panel-set flag wins over country/city guessing.
        assertEquals(
            "LT",
            ServerIdentityParser.resolveFlagCode(
                "LT", "", "Finland", "Helsinki",
            ),
        )
        val server = DefaultServer(
            id = "s1", country = "Unknown", city = "Helsinki",
            proto = "udp", host = "h", port = 1194, config = "x",
            flag = "FI", icon = "shield-flag",
        )
        assertEquals("FI", server.flagCode)
        assertEquals("Finland", server.flagCountryName)
    }
}
