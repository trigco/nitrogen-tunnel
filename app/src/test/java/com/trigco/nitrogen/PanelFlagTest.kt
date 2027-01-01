package com.trigco.nitrogen

import com.trigco.nitrogen.core.ServerIdentityParser
import com.trigco.nitrogen.data.DefaultServers
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Flag slice (v0.8.73): panel flag/country/city must reach
 * EVERY engine row — before, only OpenVPN carried them and
 * SSH/Xray/WireGuard/DNS dropped them at parse, in the cache
 * and in the row disc, so a Canada Xray server showed a bolt
 * glyph instead of the flag. Fake payload shapes only.
 */
class PanelFlagTest {

    private fun payload(): JSONObject = JSONObject()
        .put("version", 2)
        .put("servers", JSONArray())
        .put(
            "xrayProfiles", JSONArray().put(
                JSONObject()
                    .put("id", "x-ca").put("name", "Canada 1")
                    .put("icon", "shield-flag").put("flag", "CA")
                    .put("country", "Canada").put("city", "Toronto")
                    .put("config", "vless://fake@example.test:443")
                    .put("combo", "direct"),
            ).put(
                JSONObject()
                    .put("id", "x-custom").put("name", "Canada custom")
                    .put(
                        "icon",
                        "custom:https://example.test/icon.png",
                    )
                    .put("flag", "CA")
                    .put("config", "vless://fake@example.test:443")
                    .put("combo", "direct"),
            ),
        )
        .put(
            "wireguardProfiles", JSONArray().put(
                JSONObject()
                    .put("id", "w-ua").put("name", "WG 1")
                    .put("icon", "shield-flag")
                    .put("country", "Ukraine")
                    .put(
                        "privateKey",
                        "YAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=",
                    )
                    .put("address", "10.0.0.2/32")
                    .put(
                        "serverPublicKey",
                        "HIgo9xNzJMWLKASShiTqIybxZ0U3wGLiUeJ1PKf8ykw=",
                    )
                    .put("endpoint", "wg.example.test:51820"),
            ),
        )
        .put(
            "sshProfiles", JSONArray().put(
                JSONObject()
                    .put("id", "s-ua").put("name", "SSH 1")
                    .put("icon", "shield-flag").put("city", "Kyiv")
                    .put("mode", "DIRECT")
                    .put("host", "ssh.example.test").put("port", 22)
                    .put("username", "fake").put("password", "fake"),
            ),
        )
        .put(
            "dnsProfiles", JSONArray().put(
                JSONObject()
                    .put("id", "d-ca").put("name", "DNS 1")
                    .put("icon", "shield-flag").put("flag", "CA")
                    .put("domain", "dns.example.test")
                    .put("publicKey", "fake-key"),
            ),
        )

    @Test
    fun canadaXrayFlagShieldIconResolves() {
        val xray = DefaultServers.parseRoot(payload())
            .xrayProfiles.first { it.id == "x-ca" }
        assertEquals("CA", xray.flag)
        assertEquals("Canada", xray.country)
        assertEquals("Toronto", xray.city)
        assertEquals("CA", xray.flagCode)
        assertEquals("Canada", xray.flagCountryName)
        // shield-flag must not swallow the flag.
        assertEquals("flag:CA", xray.effectiveIcon)
    }

    @Test
    fun ukraineWireGuardCountryOnlyResolves() {
        val wg = DefaultServers.parseRoot(payload())
            .wireguardProfiles.single()
        assertEquals("", wg.flag)
        assertEquals("Ukraine", wg.country)
        assertEquals("UA", wg.flagCode)
        assertEquals("Ukraine", wg.flagCountryName)
        assertEquals("flag:UA", wg.effectiveIcon)
    }

    @Test
    fun sshCityOnlyResolves() {
        val ssh = DefaultServers.parseRoot(payload())
            .sshProfiles.single()
        assertEquals("Kyiv", ssh.city)
        assertEquals("UA", ssh.flagCode)
        assertEquals("flag:UA", ssh.effectiveIcon)
    }

    @Test
    fun dnsFlagOnlyResolves() {
        val dns = DefaultServers.parseRoot(payload())
            .dnsProfiles.single()
        assertEquals("CA", dns.flag)
        assertEquals("CA", dns.flagCode)
        assertEquals("Canada", dns.flagCountryName)
        assertEquals("flag:CA", dns.effectiveIcon)
    }

    @Test
    fun customIconOverridesFlagButKeepsBadgeCode() {
        val xray = DefaultServers.parseRoot(payload())
            .xrayProfiles.first { it.id == "x-custom" }
        assertEquals(
            "custom:https://example.test/icon.png",
            xray.effectiveIcon,
        )
        // Flag still resolved for the disc badge.
        assertEquals("CA", xray.flagCode)
        assertEquals("Canada", xray.flagCountryName)
        assertTrue(
            ServerIdentityParser.isExplicitIcon(xray.icon),
        )
    }

    @Test
    fun cacheRoundTripKeepsFlagFields() {
        val list = DefaultServers.parseRoot(payload())
        val back = DefaultServers.parseRoot(
            DefaultServers.cacheJson(list),
        )
        val xray = back.xrayProfiles.first { it.id == "x-ca" }
        assertEquals("CA", xray.flag)
        assertEquals("Canada", xray.country)
        assertEquals("Toronto", xray.city)
        assertEquals("flag:CA", xray.effectiveIcon)
        assertEquals(
            "custom:https://example.test/icon.png",
            back.xrayProfiles.first { it.id == "x-custom" }
                .effectiveIcon,
        )
        val wg = back.wireguardProfiles.single()
        assertEquals("Ukraine", wg.country)
        assertEquals("UA", wg.flagCode)
        val ssh = back.sshProfiles.single()
        assertEquals("Kyiv", ssh.city)
        assertEquals("UA", ssh.flagCode)
        val dns = back.dnsProfiles.single()
        assertEquals("CA", dns.flag)
        assertEquals("CA", dns.flagCode)
    }

    @Test
    fun resolveFlagCodeNameFallback() {
        // Name-only place (panel row named for its country).
        assertEquals(
            "CA",
            ServerIdentityParser.resolveFlagCode(
                "", "shield-flag", "", "", "Canada 1",
            ),
        )
        assertEquals(
            "UA",
            ServerIdentityParser.resolveFlagCode(
                "", "shield-flag", "", "", "Ukraine relay",
            ),
        )
        assertEquals(
            "UA",
            ServerIdentityParser.resolveFlagCode(
                "", "", "", "", "Kyiv relay",
            ),
        )
        // Emoji flag in the name decodes, never renders.
        assertEquals(
            "CA",
            ServerIdentityParser.resolveFlagCode(
                "", "", "", "", "🇨🇦 Toronto 1",
            ),
        )
        // Explicit flag beats every guess, name included.
        assertEquals(
            "LT",
            ServerIdentityParser.resolveFlagCode(
                "LT", "shield-flag", "Canada", "Toronto",
                "Canada 1",
            ),
        )
        // Icon flag:XX beats country/city/name.
        assertEquals(
            "UA",
            ServerIdentityParser.resolveFlagCode(
                "", "flag:UA", "Canada", "Toronto", "Canada 1",
            ),
        )
        // Country beats name; city beats name.
        assertEquals(
            "UA",
            ServerIdentityParser.resolveFlagCode(
                "", "shield-flag", "Ukraine", "", "Canada 1",
            ),
        )
        assertEquals(
            "UA",
            ServerIdentityParser.resolveFlagCode(
                "", "shield-flag", "", "Kyiv", "Canada 1",
            ),
        )
        // No place anywhere: no invented flag.
        assertNull(
            ServerIdentityParser.resolveFlagCode(
                "", "shield-flag", "", "", "Fast server 1",
            ),
        )
    }

    @Test
    fun effectiveIconContract() {
        assertEquals(
            "flag:CA",
            ServerIdentityParser.effectiveIcon("shield-flag", "CA"),
        )
        assertEquals(
            "flag:CA",
            ServerIdentityParser.effectiveIcon("", "CA"),
        )
        assertEquals(
            "flag:CA",
            ServerIdentityParser.effectiveIcon("bolt", "CA"),
        )
        assertEquals(
            "operator:robi",
            ServerIdentityParser.effectiveIcon(
                "operator:robi", "CA",
            ),
        )
        assertEquals(
            "bolt",
            ServerIdentityParser.effectiveIcon("bolt", null),
        )
        assertFalse(
            ServerIdentityParser.isExplicitIcon("shield-flag"),
        )
        assertFalse(ServerIdentityParser.isExplicitIcon("flag:CA"))
        assertFalse(ServerIdentityParser.isExplicitIcon("bolt"))
        assertTrue(
            ServerIdentityParser.isExplicitIcon(
                "custom:https://example.test/i.png",
            ),
        )
    }
}
