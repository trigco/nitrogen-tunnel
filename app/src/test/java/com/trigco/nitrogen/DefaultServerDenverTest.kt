package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.OpenVpnErrorStage
import com.trigco.nitrogen.core.OpenVpnErrors
import com.trigco.nitrogen.data.DefaultServer
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Denver Direct-TCP generic-error regression matrix: fake
 * payload shapes only, no real hosts or credentials.
 */
class DefaultServerDenverTest {

    private fun config(proto: String, port: Int, extra: String = "") =
        """
        client
        dev tun
        proto $proto
        remote denver.example.test $port
        auth-user-pass
        remote-cert-tls server
        cipher AES-256-GCM
        $extra
        <ca>
        -----BEGIN CERTIFICATE-----
        MIIBfake
        -----END CERTIFICATE-----
        </ca>
        """.trimIndent()

    private fun serverJson(
        id: String,
        city: String,
        protoLabel: String,
        cfg: String,
        cred: String = "shared",
    ) = JSONObject()
        .put("id", id).put("country", "United States")
        .put("city", city).put("proto", protoLabel)
        .put("host", "denver.example.test")
        .put("port", 443).put("config", cfg)
        .put("cred", cred)

    private fun payload(
        servers: JSONArray,
        mutate: (JSONObject) -> Unit = {},
    ): JSONObject {
        val root = JSONObject()
            .put("version", 2).put("servers", servers)
        mutate(root)
        return root
    }

    private fun denverPair() = JSONArray()
        .put(serverJson("den-tcp", "Denver", "tcp",
            config("tcp-client", 443)))
        .put(serverJson("den-udp", "Denver", "udp",
            config("udp", 1194)))
        .put(serverJson("ash-udp", "Ashburn", "udp",
            config("udp", 1194)))

    @Test
    fun tcpConfigSuffixlessRemoteIsTcp() {
        // The common shape that read as proto="" / not-TCP.
        val parsed = OpenVpnConfig.parse(
            config("tcp-client", 443), OvpnMode.DIRECT,
        )
        assertEquals("tcp", parsed.proto)
        assertTrue(parsed.isTcp)
        assertEquals("tcp", parsed.primary?.proto)
        // Proxy modes must accept it too (relay path).
        val relay = OpenVpnConfig.parse(
            config("tcp-client", 443), OvpnMode.HTTP_PROXY,
        )
        assertTrue(relay.relayRemotes.all { it.proto == "tcp" })
    }

    @Test
    fun remoteSuffixAndConnectionProtoWin() {
        val suffix = OpenVpnConfig.parse(
            config("udp", 443).replace(
                "remote denver.example.test 443",
                "remote denver.example.test 443 tcp-client",
            ),
        )
        assertEquals("tcp", suffix.proto)

        val multi = OpenVpnConfig.parse(
            """
            client
            dev tun
            auth-user-pass
            <connection>
            remote a.example.test 1194
            proto udp
            </connection>
            <connection>
            proto tcp-client
            remote b.example.test 443
            </connection>
            <ca>
            -----BEGIN CERTIFICATE-----
            MIIBfake
            -----END CERTIFICATE-----
            </ca>
            """.trimIndent(),
        )
        assertEquals(listOf("udp", "tcp"),
            multi.remotes.map { it.proto })
        assertEquals("udp", multi.proto)
        assertEquals(listOf("tcp"),
            multi.relayRemotes.map { it.proto })
    }

    @Test
    fun prepareDropsExplicitExitNotifyAndStaleProtoOnTcp() {
        val cfg = config(
            "tcp-client", 443, "explicit-exit-notify 1",
        ).replace("proto tcp-client", "proto udp\nproto tcp-client")
        val profile = TunnelProfile(
            name = "Denver", profileSet = true,
            profileType = ProfileType.OPENVPN,
            ovpnConfig = cfg, ovpnMode = OvpnMode.DIRECT,
            ovpnUsername = "fake-user",
            ovpnPassword = "fake-pass",
        )
        val prepared = OpenVpnConfig.prepareForCore(profile, null)
        assertFalse(prepared.contains("explicit-exit-notify"))
        assertFalse(
            prepared.lineSequence()
                .any { it.trim() == "proto udp" },
        )
        assertTrue(prepared.contains("proto tcp-client"))
        assertTrue(prepared.contains("setenv CLIENT_CERT 0"))
    }

    @Test
    fun payloadCredentialShapesAllResolve() {
        // Panel current: top mirror + credentials[].
        var list = DefaultServers.parseRoot(payload(denverPair()) {
            it.put("username", "pair-one")
                .put("password", "fake-one")
                .put("credentials", JSONArray()
                    .put(JSONObject().put("username", "pair-one")
                        .put("password", "fake-one"))
                    .put(JSONObject().put("username", "pair-two")
                        .put("password", "fake-two")))
        })
        assertEquals("pair-one", list.username)
        assertEquals("pair-two", list.altUsername)

        // credentials[] only, no top mirror: primary must
        // be pair one, not blank (the old bug).
        list = DefaultServers.parseRoot(payload(denverPair()) {
            it.put("credentials", JSONArray()
                .put(JSONObject().put("username", "pair-one")
                    .put("password", "fake-one"))
                .put(JSONObject().put("username", "pair-two")
                    .put("password", "fake-two")))
        })
        assertEquals("pair-one", list.username)
        assertEquals("fake-one", list.password)
        assertEquals("pair-two", list.altUsername)

        // Top-level only (legacy).
        list = DefaultServers.parseRoot(payload(denverPair()) {
            it.put("username", "solo").put("password", "fake")
        })
        assertEquals("solo", list.username)
        assertEquals("", list.altUsername)

        // Single credentials object + user/pass spellings.
        list = DefaultServers.parseRoot(payload(denverPair()) {
            it.put("credentials", JSONObject()
                .put("user", "obj-user").put("pass", "obj-pass"))
        })
        assertEquals("obj-user", list.username)

        // Incomplete/duplicate pairs skipped, distinct alt kept.
        list = DefaultServers.parseRoot(payload(denverPair()) {
            it.put("credentials", JSONArray()
                .put(JSONObject().put("username", "half"))
                .put(JSONObject().put("username", "pair-one")
                    .put("password", "fake-one"))
                .put(JSONObject().put("username", "pair-one")
                    .put("password", "fake-one"))
                .put(JSONObject().put("username", "pair-two")
                    .put("password", "fake-two")))
        })
        assertEquals("pair-one", list.username)
        assertEquals("pair-two", list.altUsername)
    }

    @Test
    fun payloadProtoComesFromConfigNotLabel() {
        val servers = JSONArray()
            // Label says tcp, config is UDP (and vice versa).
            .put(serverJson("a", "Denver", "tcp",
                config("udp", 1194)))
            .put(serverJson("b", "Denver", "udp",
                config("tcp-client", 443)))
            .put(serverJson("c", "Denver", "tcp-client",
                config("tcp", 443), cred = "inline"))
            // Malformed entries do not kill the catalogue.
            .put(JSONObject().put("id", "broken"))
            .put("not-an-object")
        val list = DefaultServers.parseRoot(payload(servers))
        assertEquals(3, list.servers.size)
        assertEquals("udp", list.servers[0].proto)
        assertFalse(list.servers[0].isTcp)
        assertEquals("tcp", list.servers[1].proto)
        assertTrue(list.servers[1].isTcp)
        assertEquals("inline", list.servers[2].cred)
        assertEquals("shared", list.servers[0].cred)
    }

    @Test
    fun fallbackSameCityOppositeProtoBothWays() {
        val list = DefaultServers.parseRoot(payload(denverPair()))
        val tcp = list.servers.first { it.id == "den-tcp" }
        val udp = list.servers.first { it.id == "den-udp" }
        // Denver TCP -> Denver UDP, not Ashburn.
        assertEquals("den-udp",
            DefaultServers.fallbackFor(tcp, list.servers)?.id)
        assertEquals("den-tcp",
            DefaultServers.fallbackFor(udp, list.servers)?.id)
        // No sibling at all -> null, never invented.
        val lone = DefaultServer(
            id = "x", country = "Canada", city = "Toronto",
            proto = "tcp", host = "x.example.test", port = 443,
            config = config("tcp-client", 443),
        )
        assertNull(DefaultServers.fallbackFor(lone, list.servers))
    }

    @Test
    fun classifierNamesStagesNotGeneric() {
        fun stage(vararg raw: String) =
            OpenVpnErrors.classify(*raw).stage
        // Option echoes must not mask a plain auth failure.
        assertEquals(OpenVpnErrorStage.AUTH_REJECTED, stage(
            "AUTH_FAILED",
            "tls-auth [inline] data-ciphers AES-256-GCM " +
                "negotiated cipher AES-256-GCM",
        ))
        assertEquals(OpenVpnErrorStage.TLS_CRYPT_MISMATCH, stage(
            "Authenticate/Decrypt packet error: " +
                "packet HMAC authentication failed",
        ))
        assertEquals(OpenVpnErrorStage.CIPHER_UNSUPPORTED, stage(
            "Unsupported cipher in --data-ciphers: BF-CBC",
        ))
        assertEquals(OpenVpnErrorStage.TIMEOUT,
            stage("CONNECTION_TIMEOUT"))
        assertEquals(OpenVpnErrorStage.NETWORK_UNREACHABLE,
            stage("TCP connect error: Connection refused"))
        assertEquals(OpenVpnErrorStage.CERT_MISSING,
            stage("Missing External PKI alias"))
        assertEquals(OpenVpnErrorStage.CONFIG_INVALID,
            stage("Options error: unknown option"))
    }
}
