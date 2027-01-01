package com.trigco.nitrogen

import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.core.XraySubscription
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.ui.XrayForm
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SOCKS5/SOCKS4/HTTP(S) proxy as the single Xray outbound:
 *  link parse, manual form, structured Go JSON, subscription
 *  lines, validation. Synthetic values only. */
class XrayProxyTest {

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
        assertEquals("round-trip $link -> $generated", first, second)
        assertEquals(generated, XrayConfig.toLink(second!!))
    }

    @Test
    fun socks5Forms() {
        roundTrip("socks5://user:pass@proxy.example.com:1080#SK5")
        roundTrip("socks5://proxy.example.com:1080#NoAuth")
        roundTrip("socks5://user@proxy.example.com:1080#UserOnly")
        // Aliases normalise to socks5 on generation.
        val alias = XrayConfig.parseLink(
            "socks://u:p@[2001:db8::1]:1080#V6",
        )!!
        assertEquals("socks", alias.protocol)
        assertEquals("2001:db8::1", alias.host)
        assertTrue(
            XrayConfig.toLink(alias).startsWith("socks5://u:p@["),
        )
        assertEquals(
            "socks",
            XrayConfig.parseLink(
                "socks5h://proxy.example.com:1080",
            )!!.protocol,
        )
        assertNull(
            XrayConfig.validate(
                profile("socks5://proxy.example.com:1080"),
            ),
        )
    }

    @Test
    fun socks4Forms() {
        roundTrip("socks4://userid@proxy.example.com:1080#SK4")
        roundTrip("socks4://proxy.example.com:1080#SK4NoAuth")
        assertEquals(
            "socks4",
            XrayConfig.parseLink(
                "socks4a://proxy.example.com:1080",
            )!!.protocol,
        )
        // Password / TLS / combo are plain errors, never silent.
        assertTrue(
            XrayConfig.validate(
                profile("socks4://u:p@proxy.example.com:1080"),
            )!!.contains("SOCKS4 has no password"),
        )
        assertTrue(
            XrayConfig.validate(
                profile("socks4://proxy.example.com:1080")
                    .copy(
                        xrayCombo = "socks5",
                        xrayProxyHost = "127.0.0.1",
                        xrayProxyPort = 1080,
                    ),
            )!!.contains("already the proxy"),
        )
    }

    @Test
    fun httpProxyForms() {
        roundTrip("http://user:pass@proxy.example.com:8080#HTTP")
        roundTrip("http://proxy.example.com:3128#HTTPNoAuth")
        val https = XrayConfig.parseLink(
            "https://user:pass@proxy.example.com:8443#HTTPS",
        )!!
        assertEquals("http", https.protocol)
        assertEquals("tls", https.security)
        assertEquals("proxy.example.com", https.sni)
        roundTrip("https://user:pass@proxy.example.com:8443" +
            "?sni=proxy.example.com#HTTPS")
        // A subscription/web URL is not a proxy link.
        assertNull(
            XrayConfig.parseLink(
                "https://panel.example.com/sub/token123",
            ),
        )
        assertFalse(
            XrayConfig.isHttpProxyLink(
                "https://panel.example.com/sub/token123",
            ),
        )
        assertTrue(
            XrayConfig.isHttpProxyLink(
                "http://user:pass@proxy.example.com:8080#X",
            ),
        )
        assertTrue(
            XrayConfig.isHttpProxyLink(
                "http://proxy.example.com:8080",
            ),
        )
        assertTrue(
            XraySubscription.looksLikeSubscriptionUrl(
                "https://panel.example.com/sub/token123",
            ),
        )
        assertFalse(
            XraySubscription.looksLikeSubscriptionUrl(
                "https://user:pass@proxy.example.com:8443#X",
            ),
        )
    }

    @Test
    fun proxyValidation() {
        assertTrue(
            XrayConfig.validate(
                profile("http://:pass@proxy.example.com:8080"),
            )!!.contains("needs a username"),
        )
        assertTrue(
            XrayConfig.validate(
                profile(
                    "socks5://proxy.example.com:1080" +
                        "?security=reality&pbk=abc",
                ),
            )!!.contains("Reality"),
        )
        assertNull(
            XrayConfig.validate(
                profile("https://proxy.example.com:8443"),
            ),
        )
    }

    @Test
    fun structuredJsonCarriesProxy() {
        val socks = JSONObject(
            XrayConfig.structuredProfileJson(
                profile("socks5://user:pass@proxy.example.com:1080"),
            ),
        )
        assertEquals("socks", socks.getString("protocol"))
        assertEquals("user", socks.getString("username"))
        assertEquals("pass", socks.getString("password"))
        assertEquals("tcp", socks.getString("transport"))
        assertEquals("none", socks.getString("security"))

        val https = JSONObject(
            XrayConfig.structuredProfileJson(
                profile("https://user:pass@proxy.example.com:8443"),
            ),
        )
        assertEquals("http", https.getString("protocol"))
        assertEquals("tls", https.getString("security"))
        assertEquals(
            "proxy.example.com", https.getString("serverName"),
        )

        val socks4 = JSONObject(
            XrayConfig.structuredProfileJson(
                profile("socks4://userid@proxy.example.com:1080"),
            ),
        )
        assertEquals("socks4", socks4.getString("protocol"))
        assertEquals("userid", socks4.getString("username"))
        assertFalse(socks4.has("password"))

        // Masked preview never carries the password.
        val masked = XrayConfig.maskedStructuredJson(
            profile("http://user:pass@proxy.example.com:8080"),
        )!!
        assertFalse(masked.contains("pass\""))
        assertTrue(masked.contains("••••"))
    }

    @Test
    fun jsonConfigRoundTrip() {
        for (link in listOf(
            "socks5://user:pass@proxy.example.com:1080#SK",
            "socks4://userid@proxy.example.com:1080#SK4",
            "https://user:pass@proxy.example.com:8443" +
                "?sni=proxy.example.com#HTTPS",
            "http://proxy.example.com:8080#HTTP",
        )) {
            val parsed = XrayConfig.parseLink(link)!!
            val json = XrayConfig.fullJsonConfig(parsed)
            val back = XrayConfig.parseJsonLink(json)
            assertNotNull("json round-trip $link: $json", back)
            assertEquals(parsed.protocol, back!!.protocol)
            assertEquals(parsed.host, back.host)
            assertEquals(parsed.port, back.port)
            assertEquals(parsed.username, back.username)
            assertEquals(parsed.id, back.id)
            assertEquals(parsed.security, back.security)
        }
        // Core flat shape (address/port/user/pass) also parses.
        val flat = XrayConfig.parseJsonLink(
            """{"outbounds":[{"protocol":"http","settings":""" +
                """{"address":"proxy.example.com","port":8080,""" +
                """"user":"u","pass":"p"}}]}""",
        )!!
        assertEquals("http", flat.protocol)
        assertEquals("u", flat.username)
        assertEquals("p", flat.id)
    }

    @Test
    fun buildLinkProxy() {
        val built = XrayConfig.buildLink(
            profile("http://user:pass@proxy.example.com:8080")
                .copy(name = "My HTTP"),
        )!!
        assertEquals(
            "http://user:pass@proxy.example.com:8080#My%20HTTP",
            built,
        )
    }

    @Test
    fun subscriptionProxyLines() {
        val body = listOf(
            "socks5://u:p@us.example.com:1080#US%20SOCKS5",
            "socks4://uk.example.com:1080#UK%20SOCKS4",
            "http://u:p@de.example.com:8080#DE%20HTTP",
            "https://u:p@fr.example.com:8443#FR%20HTTPS",
            "https://panel.example.com/sub/token123",
        ).joinToString("\n")
        val result = XraySubscription.parseBody(body)
        assertEquals(4, result.servers.size)
        assertEquals(1, result.skipped)
        assertEquals(
            listOf("socks", "socks4", "http", "http"),
            result.servers.map { it.protocol },
        )
        assertTrue(
            result.servers[0].subtitle(false)
                .startsWith("SOCKS5"),
        )
        assertTrue(
            result.servers[2].subtitle(false)
                .startsWith("HTTP proxy"),
        )
        // Locked rows never leak host.
        assertFalse(
            result.servers[0].subtitle(true)
                .contains("example.com"),
        )
    }

    @Test
    fun manualFormProxy() {
        val form = XrayForm()
        form.onProtocolChange("socks")
        form.address = "proxy.example.com"
        assertEquals("1080", form.port)
        form.username = "user"
        form.credential = "pass"
        form.onManualChange()
        assertEquals(
            "socks5://user:pass@proxy.example.com:1080",
            form.config,
        )
        assertNull(form.validationError())

        // No-auth HTTP proxy: blank password still generates.
        val http = XrayForm()
        http.onProtocolChange("http")
        http.address = "proxy.example.com"
        assertEquals("8080", http.port)
        http.onManualChange()
        assertEquals(
            "http://proxy.example.com:8080", http.config,
        )
        assertNull(http.validationError())

        // Paste fills manual fields (username included).
        val pasted = XrayForm()
        pasted.onConfigChange(
            "https://user:pass@proxy.example.com:8443#HTTPS",
        )
        assertEquals("http", pasted.protocol)
        assertEquals("user", pasted.username)
        assertEquals("pass", pasted.credential)
        assertEquals("tls", pasted.security)
        assertEquals("proxy.example.com", pasted.address)
        assertEquals("8443", pasted.port)
    }
}
