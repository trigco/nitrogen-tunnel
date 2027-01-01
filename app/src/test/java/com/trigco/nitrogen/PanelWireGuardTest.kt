package com.trigco.nitrogen

import com.trigco.nitrogen.core.WireGuardConfig
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
