package com.trigco.nitrogen

import com.trigco.nitrogen.core.WgStage
import com.trigco.nitrogen.core.WireGuardConfig
import com.trigco.nitrogen.core.WireGuardStages
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Panel WireGuard server (v0.8.72): the panel delivers its own
 * client private key/address locked; a fields-only payload
 * must assemble a config the engine accepts, and confValue(s)
 * must recover fields from a full .conf. Keys below are the
 * long-standing fake test keys, never a real server's.
 */
class PanelWireGuardTest {

    private val priv = "YAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk="
    private val pub = "HIgo9xNzJMWLKASShiTqIybxZ0U3wGLiUeJ1PKf8ykw="
    private val psk = "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM="

    @Test
    fun fieldsOnlyPayloadAssemblesConnectableConfig() {
        val conf = WireGuardConfig.assemblePanelConfig(
            privateKey = priv,
            address = "10.0.0.2/32, fd00::2/128",
            dns = "1.1.1.1",
            mtu = 1280,
            serverPublicKey = pub,
            presharedKey = psk,
            endpoint = "wg.example.com:51820",
            allowedIps = "0.0.0.0/0, ::/0",
            keepalive = 25,
        )
        val cfg = WireGuardConfig.parse(conf)
        assertEquals(priv, cfg.privateKey)
        assertEquals(listOf("10.0.0.2/32", "fd00::2/128"), cfg.addresses)
        assertEquals(listOf("1.1.1.1"), cfg.dns)
        assertEquals(1280, cfg.mtu)
        assertEquals(pub, cfg.peers.single().publicKey)
        assertEquals(psk, cfg.peers.single().presharedKey)
        assertEquals("wg.example.com:51820", cfg.peers.single().endpoint)
        assertEquals(25, cfg.peers.single().keepalive)
        // The locked profile the tap creates validates clean.
        val profile = TunnelProfile(
            profileSet = true,
            locked = true,
            profileType = ProfileType.WIREGUARD,
            wgConfig = conf,
        )
        assertTrue(profile.hasUsableCredentials)
        assertNull(WireGuardConfig.validate(profile))
    }

    @Test
    fun optionalLinesOmittedWhenBlank() {
        val conf = WireGuardConfig.assemblePanelConfig(
            privateKey = priv,
            address = "10.0.0.2/32",
            dns = "",
            mtu = 0,
            serverPublicKey = pub,
            presharedKey = "",
            endpoint = "203.0.113.7:51820",
            allowedIps = "",
            keepalive = 0,
        )
        assertTrue(!conf.contains("PresharedKey"))
        assertTrue(!conf.contains("DNS"))
        val cfg = WireGuardConfig.parse(conf)
        assertEquals("", cfg.peers.single().presharedKey)
        assertEquals(
            listOf("0.0.0.0/0", "::/0"),
            cfg.peers.single().allowedIps,
        )
    }

    @Test
    fun confValuesRecoverEveryFieldFromFullConf() {
        val conf = """
            [Interface]
            PrivateKey = $priv
            Address = 10.0.0.2/32
            Address = fd00::2/128
            DNS = 1.1.1.1
            MTU = 1420

            [Peer]
            PublicKey = $pub
            PresharedKey = $psk
            Endpoint = wg.example.com:51820
            AllowedIPs = 0.0.0.0/0
            AllowedIPs = ::/0
            PersistentKeepalive = 15
        """.trimIndent()
        assertEquals(priv, WireGuardConfig.confValue(conf, "PrivateKey"))
        assertEquals(
            "10.0.0.2/32, fd00::2/128",
            WireGuardConfig.confValues(conf, "Address"),
        )
        assertEquals("1.1.1.1", WireGuardConfig.confValue(conf, "DNS"))
        assertEquals("1420", WireGuardConfig.confValue(conf, "MTU"))
        assertEquals(pub, WireGuardConfig.confValue(conf, "PublicKey"))
        assertEquals(psk, WireGuardConfig.confValue(conf, "PresharedKey"))
        assertEquals(
            "wg.example.com:51820",
            WireGuardConfig.confValue(conf, "Endpoint"),
        )
        assertEquals(
            "0.0.0.0/0, ::/0",
            WireGuardConfig.confValues(conf, "AllowedIPs"),
        )
        assertEquals(
            "15",
            WireGuardConfig.confValue(conf, "PersistentKeepalive"),
        )
        assertEquals("", WireGuardConfig.confValue(conf, "ListenPort"))
    }

    /**
     * UAPI golden (v0.8.73): exact text Go receives for the
     * panel config — hex keys, PSK, resolved endpoint,
     * AllowedIPs, keepalive, replace flags. Any drift here
     * is a connect-breaking change and must be deliberate.
     */
    @Test
    fun uapiGoldenForPanelConfig() {
        val conf = WireGuardConfig.assemblePanelConfig(
            privateKey = priv,
            address = "10.0.0.2/32, fd00::2/128",
            dns = "1.1.1.1",
            mtu = 1280,
            serverPublicKey = pub,
            presharedKey = psk,
            endpoint = "wg.example.com:51820",
            allowedIps = "0.0.0.0/0, ::/0",
            keepalive = 25,
        )
        val cfg = WireGuardConfig.parse(conf)
        // Resolver stub: pre-resolved ip:port, as the service
        // now passes after resolve-before-establish.
        val uapi = WireGuardConfig.toUapi(cfg) {
            "203.0.113.7:51820"
        }
        val expected = listOf(
            "private_key=" +
                "6009f3e5317e9575c9b5ed78b638b7ce" +
                "530dabe85ddab614220241801ddf0669",
            "replace_peers=true",
            "public_key=" +
                "1c8828f7137324c58b2804928624ea23" +
                "26f1674537c062e251e2753ca7fcca4c",
            "preshared_key=" +
                "03030303030303030303030303030303" +
                "03030303030303030303030303030303",
            "endpoint=203.0.113.7:51820",
            "replace_allowed_ips=true",
            "allowed_ip=0.0.0.0/0",
            "allowed_ip=::/0",
            "persistent_keepalive_interval=25",
        ).joinToString("\n") + "\n"
        assertEquals(expected, uapi)
    }

    /** Go error text -> stage, exactly as mobile/wireguard.go
     *  phrases it; unknown text is never guessed. */
    @Test
    fun goMessagesMapToStages() {
        assertEquals(
            WgStage.HANDSHAKE_TIMEOUT,
            WireGuardStages.fromGoMessage(
                "wireguard handshake timeout (endpoint " +
                    "unreachable or key mismatch)",
            ),
        )
        assertEquals(
            WgStage.PROBE,
            WireGuardStages.fromGoMessage(
                "wireguard handshake ok but no data through " +
                    "tunnel (server forwarding or AllowedIPs " +
                    "mismatch)",
            ),
        )
        assertEquals(
            WgStage.CONFIG,
            WireGuardStages.fromGoMessage(
                "wireguard config rejected (check keys, " +
                    "endpoint IP:port and AllowedIPs)",
            ),
        )
        assertEquals(
            WgStage.TUN,
            WireGuardStages.fromGoMessage(
                "wireguard tun: failed to set MTU of TUN " +
                    "device: permission denied",
            ),
        )
        assertEquals(
            WgStage.STOPPED,
            WireGuardStages.fromGoMessage(
                "wireguard start stopped",
            ),
        )
        assertEquals(
            WgStage.UNKNOWN,
            WireGuardStages.fromGoMessage("something else"),
        )
        assertEquals(
            WgStage.UNKNOWN,
            WireGuardStages.fromGoMessage(null),
        )
    }

    /** Stage messages are secret-free and name their stage;
     *  handshake names the carrier-UDP / WiFi test honestly. */
    @Test
    fun stageMessagesAreSecretFreeAndNamed() {
        for (stage in WgStage.values()) {
            val msg = WireGuardStages.userMessage(stage)
            assertTrue(msg.contains("stage=${stage.wire}"))
            assertFalse(msg.contains(priv))
            assertFalse(msg.contains(pub))
            assertFalse(msg.contains("wg.example.com"))
        }
        val hs = WireGuardStages.userMessage(
            WgStage.HANDSHAKE_TIMEOUT,
        )
        assertTrue(hs.contains("UDP"))
        assertTrue(hs.contains("WiFi"))
    }

    /** tx/rx verdict split: the three debug directions. */
    @Test
    fun snapshotVerdictsSplitCauses() {
        assertTrue(
            WireGuardStages.snapshotVerdict(
                WgStage.HANDSHAKE_TIMEOUT, 0, 0,
            ).startsWith("tx=0"),
        )
        assertTrue(
            WireGuardStages.snapshotVerdict(
                WgStage.HANDSHAKE_TIMEOUT, 500, 0,
            ).startsWith("tx>0 rx=0"),
        )
        assertTrue(
            WireGuardStages.snapshotVerdict(
                WgStage.HANDSHAKE_TIMEOUT, 500, 200,
            ).startsWith("rx>0 no-handshake"),
        )
        assertTrue(
            WireGuardStages.snapshotVerdict(
                WgStage.PROBE, 900, 300,
            ).startsWith("handshake-ok-probe-fail"),
        )
        assertEquals(
            "no-snapshot",
            WireGuardStages.snapshotVerdict(
                WgStage.HANDSHAKE_TIMEOUT, -1, -1,
            ),
        )
        val line = WireGuardStages.failureLogLine(
            WgStage.HANDSHAKE_TIMEOUT, 2, 3, 500, 0,
        )
        assertTrue(line.contains("stage=handshake-timeout"))
        assertTrue(line.contains("attempt=2/3"))
        assertTrue(line.contains("tx=500 rx=0"))
    }

    /** Retry budget: all A records up to the cap, shorter
     *  per-attempt wait when retrying. */
    @Test
    fun attemptBudget() {
        assertEquals(1, WireGuardStages.attemptCount(listOf(1)))
        assertEquals(3, WireGuardStages.attemptCount(listOf(3)))
        assertEquals(
            4,
            WireGuardStages.attemptCount(listOf(2, 4)),
        )
        assertEquals(
            WireGuardStages.MAX_ATTEMPTS,
            WireGuardStages.attemptCount(listOf(50)),
        )
        assertEquals(
            20L,
            WireGuardStages.attemptTimeoutSeconds(1),
        )
        assertEquals(
            10L,
            WireGuardStages.attemptTimeoutSeconds(3),
        )
    }
}
