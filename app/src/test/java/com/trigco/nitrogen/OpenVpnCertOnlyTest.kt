package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cert-only (VPN Gate / OpenGW) regression, v0.8.82: inline
 * ca/cert/key, NO auth-user-pass, AES-128-CBC + SHA1, CRLF.
 * The panel shared pair must never be injected into such a
 * config — that converted it to cert+user/pass and the
 * server rejected the foreign pair. Fake PEM markers only.
 */
class OpenVpnCertOnlyTest {

    private val ca = "<ca>\n-----BEGIN CERTIFICATE-----\n" +
        "Q0E=\n-----END CERTIFICATE-----\n</ca>"
    private val cert = "<cert>\n-----BEGIN CERTIFICATE-----\n" +
        "Q0VSVA==\n-----END CERTIFICATE-----\n</cert>"
    private val key = "<key>\n-----BEGIN PRIVATE KEY-----\n" +
        "S0VZ\n-----END PRIVATE KEY-----\n</key>"

    /** VPN Gate shape, CRLF exactly as shipped. */
    private val vpnGate = listOf(
        "client", "dev tun", "proto udp",
        "remote gate.example.test 1194",
        "resolv-retry infinite", "nobind",
        "persist-key", "persist-tun",
        "cipher AES-128-CBC", "data-ciphers AES-128-CBC",
        "auth SHA1", "verb 3",
        ca, cert, key,
    ).joinToString("\r\n")

    private fun profile(
        cfg: String,
        user: String = "",
        pass: String = "",
    ) = TunnelProfile(
        name = "test", profileSet = true, locked = true,
        profileType = ProfileType.OPENVPN,
        ovpnConfig = cfg, ovpnMode = OvpnMode.DIRECT,
        ovpnUsername = user, ovpnPassword = pass,
        ovpnAltUsername = "alt-user",
        ovpnAltPassword = "alt-pass",
    )

    @Test
    fun vpnGateShapeIsCertOnly() {
        val parsed = OpenVpnConfig.parse(vpnGate)
        assertEquals(
            OpenVpnConfig.AuthKind.CERT_ONLY, parsed.authKind,
        )
        assertTrue(parsed.isCertOnly)
        assertFalse(parsed.needsAuthUserPass)
        assertTrue(parsed.hasClientCert)
    }

    @Test
    fun certOnlyPreparedHasNoAuthUserPassEvenWithSharedPair() {
        // Profile carries the panel shared pair (the bug):
        // prepared config must still be cert-only.
        val prepared = OpenVpnConfig.prepareForCore(
            profile(vpnGate, "shared-user", "shared-pass"),
            null,
        )
        assertFalse(
            prepared.lineSequence().any {
                it.trim().lowercase()
                    .startsWith("auth-user-pass")
            },
        )
        assertFalse(prepared.contains("shared-user"))
        // ca/cert/key blocks intact, opening tags included.
        for (tag in listOf("ca", "cert", "key")) {
            assertTrue(prepared.contains("<$tag>"))
            assertTrue(prepared.contains("</$tag>"))
        }
        assertTrue(prepared.contains("Q0E="))
        assertTrue(prepared.contains("Q0VSVA=="))
        assertTrue(prepared.contains("S0VZ"))
        // Legacy CBC/SHA1 shape preserved for the core.
        assertTrue(prepared.contains("cipher AES-128-CBC"))
        assertTrue(
            prepared.contains("data-ciphers AES-128-CBC"),
        )
        assertTrue(prepared.contains("auth SHA1"))
        // Client cert present: never disabled.
        assertFalse(prepared.contains("CLIENT_CERT 0"))
    }

    @Test
    fun piaInlineAuthStillGetsCredentials() {
        val pia = listOf(
            "client", "dev tun", "proto udp",
            "remote pia.example.test 1198",
            "cipher AES-128-CBC", "auth SHA1",
            "<auth-user-pass>", "pia-user", "pia-pass",
            "</auth-user-pass>", ca,
        ).joinToString("\n")
        val parsed = OpenVpnConfig.parse(pia)
        assertFalse(parsed.isCertOnly)
        assertTrue(parsed.needsAuthUserPass)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(pia), null,
        )
        // Directive remains (creds via API), block stripped.
        assertTrue(
            prepared.lineSequence().any {
                it.trim() == "auth-user-pass"
            },
        )
        assertFalse(prepared.contains("pia-pass"))
    }

    @Test
    fun sharedCredDefaultShapeUnchanged() {
        val shared = listOf(
            "client", "dev tun", "proto udp",
            "remote shared.example.test 1194",
            "auth-user-pass", "cipher AES-256-GCM", ca,
        ).joinToString("\n")
        val prepared = OpenVpnConfig.prepareForCore(
            profile(shared, "shared-user", "shared-pass"),
            null,
        )
        assertTrue(
            prepared.lineSequence().any {
                it.trim() == "auth-user-pass"
            },
        )
        assertTrue(prepared.contains("setenv CLIENT_CERT 0"))
    }

    @Test
    fun certPlusAuthUserPassStillAuthenticates() {
        val both = vpnGate.replace(
            "verb 3", "verb 3\r\nauth-user-pass",
        )
        val parsed = OpenVpnConfig.parse(both)
        assertEquals(
            OpenVpnConfig.AuthKind.CERT_AND_USER_PASS,
            parsed.authKind,
        )
        assertFalse(parsed.isCertOnly)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(both, "u", "p"), null,
        )
        assertTrue(
            prepared.lineSequence().any {
                it.trim() == "auth-user-pass"
            },
        )
    }

    private fun serverJson(
        id: String,
        cfg: String,
        cred: String?,
    ): JSONObject {
        val o = JSONObject()
            .put("id", id).put("country", "Japan")
            .put("city", "Tokyo").put("proto", "udp")
            .put("host", "example.test").put("port", 1194)
            .put("config", cfg)
        if (cred != null) o.put("cred", cred)
        return o
    }

    @Test
    fun panelParseCertOnlyBecomesNone() {
        val authCfg = listOf(
            "client", "dev tun", "proto udp",
            "remote shared.example.test 1194",
            "auth-user-pass", ca,
        ).joinToString("\n")
        val root = JSONObject().put("version", 2).put(
            "servers",
            JSONArray()
                // Stored as shared (panel bug): shape wins.
                .put(serverJson("gate-shared", vpnGate, "shared"))
                .put(serverJson("gate-absent", vpnGate, null))
                .put(serverJson("gate-none", vpnGate, "none"))
                // Auth configs: existing behaviour kept.
                .put(serverJson("auth-absent", authCfg, null))
                .put(serverJson("auth-shared", authCfg, "shared"))
                .put(serverJson("auth-inline", authCfg, "inline"))
                .put(serverJson("auth-none", authCfg, "none")),
        )
        val byId = DefaultServers.parseRoot(root).servers
            .associateBy { it.id }
        assertEquals("none", byId.getValue("gate-shared").cred)
        assertEquals("none", byId.getValue("gate-absent").cred)
        assertEquals("none", byId.getValue("gate-none").cred)
        assertEquals("shared", byId.getValue("auth-absent").cred)
        assertEquals("shared", byId.getValue("auth-shared").cred)
        assertEquals("inline", byId.getValue("auth-inline").cred)
        assertEquals("none", byId.getValue("auth-none").cred)
    }

    @Test
    fun opengwAttemptsCertOnlyThenPublicPair() {
        val opengw = vpnGate.replace(
            "gate.example.test", "vpn123.opengw.net",
        )
        // Panel profile: no pair injected (shared pair gone).
        val attempts = OpenVpnConfig.credentialAttempts(
            profile(opengw).copy(
                ovpnAltUsername = "", ovpnAltPassword = "",
            ),
        )
        assertEquals(
            listOf("" to "", "vpn" to "vpn"),
            attempts.map { it.username to it.password },
        )
        assertFalse(attempts[0].forceAuthUserPass)
        assertTrue(attempts[1].forceAuthUserPass)
        // vpn/vpn attempt: directive forced onto cert-only.
        val prepared = OpenVpnConfig.prepareForCore(
            profile(opengw, "vpn", "vpn"), null,
            forceAuthUserPass = true,
        )
        assertTrue(
            prepared.lineSequence().any {
                it.trim() == "auth-user-pass"
            },
        )
    }

    @Test
    fun softetherIpHostAlsoGetsPublicPair() {
        // Md Vladivostok shape: bare IP remote, SoftEther
        // auto-generated header is the fingerprint.
        val soft = "# AUTO-GENERATED BY SOFTETHER VPN " +
            "SERVER MANAGEMENT TOOL\r\n" +
            vpnGate.replace(
                "gate.example.test", "203.0.113.10",
            )
        val attempts = OpenVpnConfig.credentialAttempts(
            profile(soft).copy(
                ovpnAltUsername = "", ovpnAltPassword = "",
            ),
        )
        assertEquals(
            listOf("" to "", "vpn" to "vpn"),
            attempts.map { it.username to it.password },
        )
    }

    @Test
    fun genericCertOnlyNoPublicPairPerServerFirst() {
        // No per-server pair: single no-auth attempt.
        assertEquals(
            listOf("" to ""),
            OpenVpnConfig.credentialAttempts(
                profile(vpnGate).copy(
                    ovpnAltUsername = "",
                    ovpnAltPassword = "",
                ),
            ).map { it.username to it.password },
        )
        // Per-server pair on profile: tried first, then
        // no-auth; alt/shared-style pair never appears.
        val attempts = OpenVpnConfig.credentialAttempts(
            profile(vpnGate, "server-user", "server-pass"),
        )
        assertEquals(
            listOf(
                "server-user" to "server-pass", "" to "",
            ),
            attempts.map { it.username to it.password },
        )
        assertTrue(attempts[0].forceAuthUserPass)
    }

    @Test
    fun russiaPackBareAuthPlusPanelFieldsReachCore() {
        // Russia pack shape after panel import with the
        // username/password fields filled: bare directive
        // in config + inline block written by the panel.
        val cfg = listOf(
            "client", "dev tun", "proto udp",
            "remote vpn123.opengw.net 1713",
            "cipher AES-128-CBC",
            "data-ciphers AES-128-CBC", "auth SHA1",
            "auth-user-pass", ca, cert, key,
            "<auth-user-pass>", "vpn", "vpn",
            "</auth-user-pass>",
        ).joinToString("\r\n")
        val parsed = OpenVpnConfig.parse(cfg)
        assertEquals(
            OpenVpnConfig.AuthKind.CERT_AND_USER_PASS,
            parsed.authKind,
        )
        assertEquals("vpn", parsed.inlineUsername)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg, "vpn", "vpn"), null,
        )
        assertTrue(
            prepared.lineSequence().any {
                it.trim() == "auth-user-pass"
            },
        )
        // Auth config: primary+alt chain unchanged.
        assertEquals(
            listOf("vpn" to "vpn", "alt-user" to "alt-pass"),
            OpenVpnConfig.credentialAttempts(
                profile(cfg, "vpn", "vpn"),
            ).map { it.username to it.password },
        )
        // Panel parse keeps it inline, not none/shared.
        val root = JSONObject().put("version", 2).put(
            "servers",
            JSONArray().put(serverJson("ru", cfg, "inline")),
        )
        assertEquals(
            "inline",
            DefaultServers.parseRoot(root).servers[0].cred,
        )
    }

    @Test
    fun inlinePairPrimarySharedFallbackNoneDropped() {
        // Config carries its own inline pair; profile slots
        // hold shared + second shared (old ordering put
        // inline third and dropped it). Chain must be
        // inline first, then every shared pair.
        val cfg = listOf(
            "client", "dev tun", "proto udp",
            "remote inline.example.test 1194",
            "auth-user-pass", ca,
            "<auth-user-pass>", "inline-user", "inline-pass",
            "</auth-user-pass>",
        ).joinToString("\n")
        val prof = profile(cfg, "shared-user", "shared-pass")
            .copy(
                ovpnAltUsername = "second-user",
                ovpnAltPassword = "second-pass",
                ovpnAlt2Username = "third-user",
                ovpnAlt2Password = "third-pass",
            )
        assertEquals(
            listOf(
                "inline-user" to "inline-pass",
                "shared-user" to "shared-pass",
                "second-user" to "second-pass",
                "third-user" to "third-pass",
            ),
            OpenVpnConfig.credentialAttempts(prof)
                .map { it.username to it.password },
        )
        // Panel per-server pair parses and round-trips.
        val root = JSONObject().put("version", 2).put(
            "servers",
            JSONArray().put(
                serverJson("ps", cfg, "inline")
                    .put("username", "per-server-user")
                    .put("password", "per-server-pass"),
            ),
        )
        val server = DefaultServers.parseRoot(root).servers[0]
        assertEquals("inline", server.cred)
        assertEquals("per-server-user", server.username)
        assertEquals("per-server-pass", server.password)
    }
}
