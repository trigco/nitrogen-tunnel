package com.trigco.nitrogen

import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.ui.XrayForm
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** Manual-form round-trip: link -> fields -> link -> fields
 *  must be lossless for every protocol, and fields -> link
 *  -> structured Go JSON must carry every manual value.
 *  Synthetic values only. */
class XrayManualTest {

    private val uuid = "11111111-2222-3333-4444-555555555555"
    private val pinHex = "ab".repeat(32)

    private fun profile(config: String) = TunnelProfile(
        profileType = ProfileType.XRAY,
        xrayConfig = config,
        profileSet = true,
    )

    private fun roundTrip(link: String) {
        val first = XrayConfig.parseAny(link)
        assertNotNull("parse: $link", first)
        val generated = XrayConfig.toLink(first!!)
        val second = XrayConfig.parseLink(generated)
        assertNotNull("reparse: $generated", second)
        assertEquals(
            "round-trip $link -> $generated",
            first, second,
        )
        // Idempotent: generating again changes nothing.
        assertEquals(generated, XrayConfig.toLink(second!!))
    }

    @Test
    fun vlessRealityGrpcRoundTrip() = roundTrip(
        "vless://$uuid@edge.example.com:443" +
            "?encryption=none&type=grpc&security=reality" +
            "&sni=www.example.com&host=edge.example.com" +
            "&serviceName=grpc-svc&mode=multi&fp=chrome" +
            "&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "&sid=0123abcd&spx=%2Fspider&alpn=h2" +
            "&fragment=tlshello,100-200,10-20&mux=1" +
            "&muxConcurrency=16&unknownParam=keep-me#Reality%20gRPC",
    )

    @Test
    fun vlessWsTlsFinalMaskRoundTrip() = roundTrip(
        "vless://$uuid@cdn.example.com:443" +
            "?encryption=none&type=ws&security=tls" +
            "&sni=bug.example.com&host=cdn.example.com" +
            "&path=%2Fws%3Fed%3D2048&fp=firefox" +
            "&alpn=http%2F1.1&pcs=$pinHex&vcn=bug.example.com" +
            "&fm=%7B%22tcp%22%3A%5B%7B%22type%22%3A" +
            "%22fragment%22%7D%5D%7D#WS",
    )

    @Test
    fun vmessBase64RoundTrip() {
        val json = """{"v":"2","ps":"VM WS","add":"vm.example.com","port":"443","id":"$uuid","aid":"0","scy":"aes-128-gcm","net":"ws","type":"none","host":"vm.example.com","path":"/vm","tls":"tls","sni":"vm.example.com","fp":"safari","alpn":"h2"}"""
        val b64 = Base64.getEncoder()
            .encodeToString(json.toByteArray())
        roundTrip("vmess://$b64")
    }

    @Test
    fun vmessUriXhttpRoundTrip() = roundTrip(
        "vmess://$uuid@xh.example.com:8443" +
            "?encryption=chacha20-poly1305&type=xhttp" +
            "&security=tls&sni=xh.example.com" +
            "&host=xh.example.com&path=%2Fxh&mode=stream-up" +
            "&aid=2#XH",
    )

    @Test
    fun trojanTcpVisionRoundTrip() = roundTrip(
        "trojan://p%40ss%3Aword@tr.example.com:443" +
            "?type=tcp&security=tls&sni=tr.example.com" +
            "&flow=xtls-rprx-vision&fp=chrome#Trojan",
    )

    @Test
    fun shadowsocks2022WsRoundTrip() = roundTrip(
        "ss://2022-blake3-aes-128-gcm:c2VjcmV0a2V5" +
            "@ss.example.com:8388?type=ws&security=tls" +
            "&sni=ss.example.com&host=ss.example.com" +
            "&path=%2Fss#SS2022",
    )

    @Test
    fun shadowsocksLegacyRoundTrip() {
        val legacy = Base64.getEncoder().encodeToString(
            "aes-256-gcm:legacy-pass@old.example.com:8388"
                .toByteArray(),
        )
        roundTrip("ss://$legacy#Legacy")
    }

    @Test
    fun hysteria2SalamanderRoundTrip() = roundTrip(
        "hysteria2://auth-pass@hy.example.com:443" +
            "?sni=hy.example.com&obfs=salamander" +
            "&obfs-password=obfs-pass&pinSHA256=$pinHex" +
            "&insecure=0#HY2",
    )

    @Test
    fun manualFieldsGenerateLinkAndStructuredJson() {
        val form = XrayForm()
        form.name = "Manual Reality"
        form.protocol = "vless"
        form.address = "edge.example.com"
        form.port = "443"
        form.credential = uuid
        form.transport = "tcp"
        form.security = "reality"
        form.sni = "www.example.com"
        form.flow = "xtls-rprx-vision"
        form.fingerprint = "chrome"
        form.alpn = "h2"
        form.publicKey =
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        form.shortId = "0123abcd"
        form.spiderX = "/spider"
        form.fragment = "tlshello,100-200,10-20"
        form.mux = true
        form.muxConcurrency = "16"
        form.onManualChange()
        assertTrue(form.config.startsWith("vless://$uuid@"))
        assertNull(form.validationError())
        val o = JSONObject(
            XrayConfig.structuredProfileJson(form.build()),
        )
        assertEquals("vless", o.getString("protocol"))
        assertEquals("edge.example.com", o.getString("address"))
        assertEquals("xtls-rprx-vision", o.getString("flow"))
        assertEquals("reality", o.getString("security"))
        assertEquals(
            "tlshello,100-200,10-20", o.getString("fragment"),
        )
        assertTrue(o.getBoolean("mux"))
        assertEquals(16, o.getInt("muxConcurrency"))
        assertEquals("0123abcd", o.getString("shortId"))
        // Edit round-trip: reopening the saved profile fills
        // every manual field back.
        val reopened = XrayForm(form.build())
        assertEquals("vless", reopened.protocol)
        assertEquals("edge.example.com", reopened.address)
        assertEquals(uuid, reopened.credential)
        assertEquals("reality", reopened.security)
        assertEquals("www.example.com", reopened.sni)
        assertEquals(form.publicKey, reopened.publicKey)
        assertEquals("0123abcd", reopened.shortId)
        assertEquals("/spider", reopened.spiderX)
        assertEquals("tlshello,100-200,10-20", reopened.fragment)
        assertTrue(reopened.mux)
        assertEquals("16", reopened.muxConcurrency)
        assertEquals(form.config, reopened.config)
    }

    @Test
    fun pasteFillsManualFieldsThenEditRegenerates() {
        val form = XrayForm()
        assertTrue(
            form.applyText(
                "trojan://pw@tr.example.com:8443?type=ws" +
                    "&security=tls&sni=tr.example.com" +
                    "&host=cdn.example.com&path=%2Ftr#T1",
            ),
        )
        assertEquals("trojan", form.protocol)
        assertEquals("tr.example.com", form.address)
        assertEquals("8443", form.port)
        assertEquals("pw", form.credential)
        assertEquals("ws", form.transport)
        assertEquals("cdn.example.com", form.wsHost)
        assertEquals("/tr", form.wsPath)
        form.address = "new.example.com"
        form.onManualChange()
        val link = XrayConfig.parseLink(form.config)!!
        assertEquals("new.example.com", link.host)
        assertEquals("cdn.example.com", link.hostHeader)
        assertEquals("/tr", link.path)
    }

    @Test
    fun hysteriaObfsValidatesAndCarriesToGoJson() {
        val cfg = "hysteria2://auth@hy.example.com:443" +
            "?sni=hy.example.com&obfs=salamander" +
            "&obfs-password=obfs-pass#HY"
        assertNull(XrayConfig.validate(profile(cfg)))
        val o = JSONObject(
            XrayConfig.structuredProfileJson(profile(cfg)),
        )
        assertEquals("salamander", o.getString("obfs"))
        assertEquals("obfs-pass", o.getString("obfsPassword"))
    }

    @Test
    fun badFragmentAndFinalMaskRejectedPlainly() {
        assertNotNull(
            XrayConfig.validate(
                profile(
                    "vless://$uuid@a.example.com:443" +
                        "?type=tcp&fragment=nope",
                ),
            ),
        )
        assertNotNull(
            XrayConfig.validate(
                profile(
                    "vless://$uuid@a.example.com:443" +
                        "?type=tcp&fm=not-json",
                ),
            ),
        )
    }

    @Test
    fun grpcRealityLinkHasNoWsFields() {
        val link = XrayConfig.parseLink(
            "vless://$uuid@edge.example.com:443?type=grpc" +
                "&security=reality&sni=www.example.com" +
                "&serviceName=svc&mode=multi&fp=chrome" +
                "&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                "&sid=0123abcd#GR",
        )!!
        val generated = XrayConfig.toLink(link)
        assertTrue(generated.contains("serviceName=svc"))
        assertTrue(!generated.contains("path="))
        roundTrip(generated)
        val form = XrayForm(profile(generated))
        assertEquals("grpc", form.transport)
        assertEquals("svc", form.serviceName)
        assertEquals("multi", form.mode)
        assertEquals("reality", form.security)
    }

    @Test
    fun dynamicTransportsRoundTrip() {
        roundTrip(
            "vless://$uuid@ws.example.com:443?type=ws" +
                "&security=tls&sni=ws.example.com" +
                "&host=ws.example.com&path=%2Fws" +
                "&headers=%7B%22User-Agent%22%3A%22N%22%7D" +
                "&ech=ECHDATA#WSH",
        )
        roundTrip(
            "vless://$uuid@xh.example.com:443?type=xhttp" +
                "&security=tls&sni=xh.example.com" +
                "&host=xh.example.com&path=%2Fxh" +
                "&mode=stream-up" +
                "&extra=%7B%22xmux%22%3A%7B%7D%7D#XH",
        )
        roundTrip(
            "vmess://$uuid@kcp.example.com:12345?type=kcp" +
                "&security=none&headerType=wechat-video" +
                "&seed=seed1&encryption=auto#KCP",
        )
        roundTrip(
            "trojan://pw@tcp.example.com:443?type=tcp" +
                "&security=tls&sni=tcp.example.com" +
                "&headerType=http&host=h.example.com" +
                "&path=%2Fp#TCPH",
        )
        roundTrip(
            "vless://$uuid@hu.example.com:443" +
                "?type=httpupgrade&security=tls" +
                "&sni=hu.example.com&host=hu.example.com" +
                "&path=%2Fhu#HU",
        )
    }

    @Test
    fun presetsValidationAndJsonPreview() {
        val form = XrayForm()
        form.address = "edge.example.com"
        form.credential = uuid
        form.applyPreset("reality-grpc")
        assertEquals("grpc", form.transport)
        assertEquals("reality", form.security)
        // Inline validation: pbk missing under Reality.
        assertEquals(
            "Reality public key required",
            form.fieldErrors()["publicKey"],
        )
        form.publicKey =
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        form.shortId = "xyz"
        form.onManualChange()
        assertEquals("Even-length hex", form.fieldErrors()["shortId"])
        form.shortId = "0123abcd"
        form.onManualChange()
        assertTrue(form.fieldErrors().isEmpty())
        assertNull(form.validationError())
        // JSON preview parses back to the same fields.
        val json = XrayConfig.fullJsonConfig(form.manualLink())
        val back = XrayConfig.parseJsonLink(json)!!
        assertEquals("grpc", back.network)
        assertEquals("reality", back.security)
        assertEquals(form.serviceName, back.serviceName)
        assertEquals(form.publicKey, back.publicKey)
        // Bad UUID inline.
        form.credential = "not-a-uuid"
        assertEquals(
            "UUID format expected",
            form.fieldErrors()["credential"],
        )
    }
}
