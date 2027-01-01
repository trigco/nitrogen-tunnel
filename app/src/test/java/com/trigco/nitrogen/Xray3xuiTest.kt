package com.trigco.nitrogen

import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.core.XraySubscription
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3x-ui client slice: HTTP/WireGuard outbounds, JSON/SIP008/
 *  Clash subscription bodies, fallback order. Fake values only. */
class Xray3xuiTest {

    private fun profile(config: String) = TunnelProfile(
        profileType = ProfileType.XRAY, xrayConfig = config,
    )

    @Test
    fun httpProxyLinkParsesAndValidates() {
        val link = XrayConfig.parseLink(
            "http-proxy://user:pass@proxy.example.com:8080#HTTP1",
        )
        assertNotNull(link)
        assertEquals("http", link!!.protocol)
        assertEquals("user", link.username)
        assertEquals("pass", link.id)
        assertNull(
            XrayConfig.validate(
                profile(
                    "https-proxy://u:p@proxy.example.com:443",
                ),
            ),
        )
        // Password without username: core would drop it.
        assertTrue(
            XrayConfig.validate(
                profile("http-proxy://:p@proxy.example.com:8080"),
            ) != null,
        )
        // Round-trip keeps the explicit scheme.
        assertTrue(
            XrayConfig.toLink(link)
                .startsWith("http-proxy://user:pass@"),
        )
    }

    @Test
    fun wireGuardLinkParsesAndValidates() {
        val secret = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        val peer = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB="
        val text = "wireguard://${java.net.URLEncoder.encode(secret, "UTF-8")}" +
            "@wg.example.com:51820?publickey=" +
            java.net.URLEncoder.encode(peer, "UTF-8") +
            "&address=172.16.0.2/32&reserved=1,2,3&mtu=1280#WG1"
        val link = XrayConfig.parseLink(text)
        assertNotNull(link)
        assertEquals("wireguard", link!!.protocol)
        assertEquals(peer, link.wgPeerPublicKey)
        assertEquals("1,2,3", link.wgReserved)
        assertNull(XrayConfig.validate(profile(text)))
        assertTrue(
            XrayConfig.validate(
                profile(
                    "wireguard://$secret@wg.example.com:51820",
                ),
            )!!.contains("public key"),
        )
        assertTrue(XrayConfig.toLink(link).startsWith("wireguard://"))
    }

    @Test
    fun hysteriaPortHoppingNoLongerRejected() {
        // Go finalmask udpHop supports it; validate() used to
        // reject what the engine already accepted.
        assertNull(
            XrayConfig.validate(
                profile(
                    "hysteria2://auth@hy.example.com:443" +
                        "?sni=hy.example.com&mport=20000-30000",
                ),
            ),
        )
    }

    @Test
    fun sip008BodyParses() {
        val body = """
            {"version":1,"servers":[
              {"server":"ss.example.com","server_port":8388,
               "password":"pw","method":"aes-256-gcm",
               "remarks":"SS One"},
              {"server":"ss2.example.com","server_port":8388,
               "password":"pw","method":"aes-256-gcm",
               "plugin":"obfs-local","remarks":"Plugin"}
            ]}
        """.trimIndent()
        val result = XraySubscription.parseBody(body)
        assertEquals(1, result.servers.size)
        assertEquals("shadowsocks", result.servers[0].protocol)
        assertEquals("SS One", result.servers[0].name)
        assertEquals(1, result.skipped)
    }

    @Test
    fun xrayJsonArrayBodyParses() {
        // 3x-ui JSON subscription shape: array of configs.
        val body = """
            [{"remarks":"VLESS Reality","outbounds":[
               {"tag":"proxy","protocol":"vless",
                "settings":{"vnext":[{"address":"a.example.com",
                  "port":443,"users":[{"id":"11111111-2222-3333-4444-555555555555",
                  "flow":"xtls-rprx-vision","encryption":"none"}]}]},
                "streamSettings":{"network":"tcp","security":"reality",
                  "realitySettings":{"serverName":"www.example.com",
                  "publicKey":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                  "shortId":"0123abcd"}}},
               {"tag":"direct","protocol":"freedom"}]},
             {"remarks":"WG","outbounds":[
               {"protocol":"wireguard","settings":{
                 "secretKey":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                 "address":["172.16.0.2/32"],
                 "peers":[{"publicKey":"BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
                   "endpoint":"wg.example.com:51820"}]}}]},
             {"remarks":"TUIC","outbounds":[
               {"protocol":"tuic","settings":{}}]}]
        """.trimIndent()
        val result = XraySubscription.parseBody(body)
        assertEquals(2, result.servers.size)
        assertEquals("vless", result.servers[0].protocol)
        assertEquals("VLESS Reality", result.servers[0].name)
        assertEquals("wireguard", result.servers[1].protocol)
        assertEquals("wg.example.com", result.servers[1].host)
        assertEquals(1, result.skipped)
    }

    @Test
    fun clashYamlBodyParses() {
        val body = """
            mixed-port: 7890
            proxies:
              - name: "VLESS WS"
                type: vless
                server: a.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                network: ws
                tls: true
                servername: a.example.com
                ws-opts:
                  path: /ws
                  headers:
                    Host: a.example.com
              - name: HY2
                type: hysteria2
                server: hy.example.com
                port: 443
                password: authpw
                obfs: salamander
                obfs-password: obfspw
                ports: 20000-30000
              - name: HTTP1
                type: http
                server: proxy.example.com
                port: 8080
                username: user
                password: pass
              - name: WG1
                type: wireguard
                server: wg.example.com
                port: 51820
                ip: 172.16.0.2/32
                private-key: AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
                public-key: BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=
                reserved: [1, 2, 3]
                mtu: 1280
              - name: TUIC1
                type: tuic
                server: tuic.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                password: pw
            proxy-groups:
              - name: PROXY
                type: select
                proxies: [VLESS WS]
        """.trimIndent()
        val result = XraySubscription.parseBody(body)
        assertEquals(
            result.servers.map { it.protocol }.toString(),
            4, result.servers.size,
        )
        assertEquals(
            listOf("vless", "hysteria", "http", "wireguard"),
            result.servers.map { it.protocol },
        )
        assertEquals(1, result.skipped)
        val vless = XrayConfig.parseLink(result.servers[0].link)
        assertEquals("ws", vless!!.network)
        assertEquals("/ws", vless.path)
        val wg = XrayConfig.parseLink(result.servers[3].link)
        assertEquals("1,2,3", wg!!.wgReserved)
        assertEquals(1280, wg.wgMtu)
    }

    @Test
    fun fallbackOrderPutsFavouriteAliveFirstDeadLast() {
        fun server(name: String, ping: Int?, fav: Boolean) =
            XraySubscription.Server(
                id = name, name = name, protocol = "vless",
                host = "a.example.com", port = 443,
                link = "vless://x", favourite = fav, pingMs = ping,
            )
        val order = XraySubscription.fallbackOrder(
            listOf(
                server("dead", -1, true),
                server("slow", 300, false),
                server("fav", 120, true),
                server("unmeasured", null, false),
                server("fast", 50, false),
            ),
        ).map { it.name }
        assertEquals(
            listOf("fav", "fast", "slow", "unmeasured", "dead"),
            order,
        )
    }
}
