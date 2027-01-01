package com.trigco.nitrogen

import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XrayEditorTest {
    private fun profile(config: String) = TunnelProfile(
        name = "Test",
        xrayConfig = config,
    )

    @Test
    fun grpcRealityLinkRoundTrips() {
        val link = "vless://11111111-2222-3333-4444-" +
            "555555555555@grpc.example.com:443" +
            "?type=grpc&security=reality&sni=cdn.example.com" +
            "&authority=auth.example.com&serviceName=svc" +
            "&pbk=PUBLICKEY&sid=abcd&fp=chrome#gRPC"
        val built = XrayConfig.buildLink(profile(link))
        assertNotNull(built)
        val parsed = XrayConfig.parseLink(built!!)
        assertNotNull(parsed)
        assertEquals("grpc", parsed!!.network)
        assertEquals("reality", parsed.security)
        assertEquals("svc", parsed.serviceName)
        assertEquals("auth.example.com", parsed.hostHeader)
        assertEquals("PUBLICKEY", parsed.publicKey)
        assertEquals("abcd", parsed.shortId)
        assertFalse(built.contains("path="))
    }

    @Test
    fun wsTlsAndXhttpRoundTrip() {
        val ws = XrayConfig.buildLink(
            profile(
                "vless://11111111-2222-3333-4444-" +
                    "555555555555@ws.example.com:443" +
                    "?type=ws&security=tls&sni=s.example.com" +
                    "&host=h.example.com&path=%2Fws",
            ),
        )!!
        val wsParsed = XrayConfig.parseLink(ws)!!
        assertEquals("ws", wsParsed.network)
        assertEquals("/ws", wsParsed.path)
        assertEquals("h.example.com", wsParsed.hostHeader)

        val xh = XrayConfig.buildLink(
            profile(
                "vless://11111111-2222-3333-4444-" +
                    "555555555555@xh.example.com:443" +
                    "?type=xhttp&security=tls" +
                    "&sni=s.example.com&host=h.example.com" +
                    "&path=%2Fx&mode=stream-one",
            ),
        )!!
        val xhParsed = XrayConfig.parseLink(xh)!!
        assertEquals("xhttp", xhParsed.network)
        assertEquals("stream-one", xhParsed.mode)
        assertEquals("/x", xhParsed.path)
    }

    @Test
    fun maskedPreviewHidesSecret() {
        val masked = XrayConfig.maskedStructuredJson(
            profile(
                "trojan://secretpass@t.example.com:443" +
                    "?type=tcp&security=tls&sni=s.example.com",
            ),
        )
        assertNotNull(masked)
        assertFalse(masked!!.contains("secretpass"))
        assertTrue(masked.contains("••••••••"))
    }
}
