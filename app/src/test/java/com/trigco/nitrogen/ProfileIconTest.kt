package com.trigco.nitrogen

import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.PROFILE_ICON_DEFAULT
import com.trigco.nitrogen.model.ProfileIconSpec
import com.trigco.nitrogen.model.ProfileIcons
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileIconTest {
    @Test
    fun defaultAndUnknownFallBackToShieldBangladesh() {
        for (raw in listOf(null, "", "  ", PROFILE_ICON_DEFAULT,
            "flag:XX", "flag:", "operator:nope", "op:nope",
            "resolver:nope", "record:NOPE", "proto:nope",
            "custom:http://x.co/a.png", "url:http://x.co/a.png",
            "javascript:alert(1)", "file:///etc/passwd")) {
            assertEquals(
                ProfileIconSpec.ShieldFlag("Bangladesh"),
                ProfileIcons.parse(raw),
            )
            assertEquals(PROFILE_ICON_DEFAULT, ProfileIcons.sanitize(raw))
        }
    }

    @Test
    fun flagCodesResolveAndNormalise() {
        assertEquals(
            ProfileIconSpec.ShieldFlag("United States"),
            ProfileIcons.parse("flag:us"),
        )
        assertEquals("flag:US", ProfileIcons.sanitize("flag:us"))
        // UK is an alias; canonical stored form is GB.
        assertEquals("flag:GB", ProfileIcons.sanitize("flag:UK"))
        // BD is the default badge, stored as the default type.
        assertEquals(PROFILE_ICON_DEFAULT, ProfileIcons.sanitize("flag:BD"))
    }

    @Test
    fun operatorsResolveWithAliases() {
        val robi = ProfileIcons.parse("operator:robi")
        assertTrue(robi is ProfileIconSpec.Operator)
        assertEquals(
            "operator:grameenphone",
            ProfileIcons.sanitize("operator:GP"),
        )
        assertEquals(
            "operator:banglalink",
            ProfileIcons.sanitize("operator:bl"),
        )
    }

    @Test
    fun panelFormatsResolve() {
        // Panel spellings canonicalise to the stored forms.
        assertEquals(
            PROFILE_ICON_DEFAULT,
            ProfileIcons.sanitize("shield-flag"),
        )
        assertEquals(
            "operator:robi",
            ProfileIcons.sanitize("op:robi"),
        )
        assertEquals(
            "operator:grameenphone",
            ProfileIcons.sanitize("op:GP"),
        )
        assertEquals("flag:US", ProfileIcons.sanitize("flag:US"))
        assertEquals(
            "custom:https://cdn.example.com/icon.png",
            ProfileIcons.sanitize("url:https://cdn.example.com/icon.png"),
        )
        assertEquals(
            "custom:https://cdn.example.com/icon.png",
            ProfileIcons.sanitize("https://cdn.example.com/icon.png"),
        )
    }

    @Test
    fun resolversResolveWithPanelSpellings() {
        for (id in listOf(
            "cloudflare", "google", "quad9", "adguard", "opendns",
            "nextdns", "controld", "cleanbrowsing", "mullvad",
            "dnssb",
        )) {
            val spec = ProfileIcons.parse("resolver:$id")
            assertTrue("$id -> $spec", spec is ProfileIconSpec.Resolver)
            assertEquals("resolver:$id", ProfileIcons.sanitize("resolver:$id"))
        }
        assertEquals(
            "resolver:cleanbrowsing",
            ProfileIcons.sanitize("resolver:clean-browsing"),
        )
        assertEquals(
            "resolver:controld",
            ProfileIcons.sanitize("resolver:control-d"),
        )
        assertEquals(
            "resolver:dnssb",
            ProfileIcons.sanitize("resolver:dns.sb"),
        )
        assertEquals(
            "resolver:cloudflare",
            ProfileIcons.sanitize("resolver:CF"),
        )
        assertEquals(
            PROFILE_ICON_DEFAULT,
            ProfileIcons.sanitize("resolver:nope"),
        )
    }

    @Test
    fun recordsResolveAllTypes() {
        for (type in listOf(
            "TXT", "NULL", "A", "AAAA", "CNAME", "MX", "SRV",
            "HTTPS", "SVCB", "NS", "SOA", "PTR", "CAA", "DNSKEY",
            "DS", "RRSIG", "NAPTR", "TLSA", "SSHFP", "CERT",
            "DNAME", "HINFO", "LOC", "SPF",
        )) {
            val spec = ProfileIcons.parse("record:$type")
            assertTrue("$type -> $spec", spec is ProfileIconSpec.Record)
            assertEquals(
                "record:$type",
                ProfileIcons.sanitize("record:${type.lowercase()}"),
            )
        }
        assertEquals(
            PROFILE_ICON_DEFAULT,
            ProfileIcons.sanitize("record:NOPE"),
        )
    }

    @Test
    fun protosResolveWithAliases() {
        for (id in listOf("dns", "doh", "dot", "doq", "dnscrypt")) {
            val spec = ProfileIcons.parse("proto:$id")
            assertTrue("$id -> $spec", spec is ProfileIconSpec.Proto)
            assertEquals("proto:$id", ProfileIcons.sanitize("proto:$id"))
        }
        assertEquals("proto:doh", ProfileIcons.sanitize("proto:DoH"))
        assertEquals(
            "proto:doh",
            ProfileIcons.sanitize("proto:dns-over-https"),
        )
        assertEquals(
            "proto:dot",
            ProfileIcons.sanitize("protocol:dns-over-tls"),
        )
        assertEquals(
            PROFILE_ICON_DEFAULT,
            ProfileIcons.sanitize("proto:wireguard"),
        )
    }

    @Test
    fun customUrlGate() {
        assertEquals(
            ProfileIconSpec.Custom("https://cdn.example.com/icon.png"),
            ProfileIcons.parse("custom:https://cdn.example.com/icon.png"),
        )
        // Bare https URL normalises to the custom: form.
        assertEquals(
            "custom:https://cdn.example.com/icon.png",
            ProfileIcons.sanitize("https://cdn.example.com/icon.png"),
        )
        for (bad in listOf(
            "custom:http://cdn.example.com/icon.png",
            "custom:https://user:pass@cdn.example.com/icon.png",
            "custom:https://localhost/icon.png",
            "custom:https://cdn.example.com/a b.png",
        )) {
            assertEquals(PROFILE_ICON_DEFAULT, ProfileIcons.sanitize(bad))
        }
    }

    @Test
    fun iconSurvivesNitRoundTripPlainAndLocked() {
        val profile = TunnelProfile(
            name = "Icon test",
            domain = "v.example.bond",
            publicKey = "a".repeat(64),
            icon = "operator:robi",
            profileSet = true,
            profileCustomized = true,
        )
        val plain = ProfileNit.decode(
            ProfileNit.encode(profile, locked = false),
        )
        assertEquals("operator:robi", plain.icon)
        val locked = ProfileNit.decode(
            ProfileNit.encode(profile, locked = true),
        )
        assertTrue(locked.locked)
        assertEquals("operator:robi", locked.icon)
        // Glyph-disc icons ride the same field through .nit.
        val glyph = profile.copy(icon = "record:DNSKEY")
        assertEquals(
            "record:DNSKEY",
            ProfileNit.decode(
                ProfileNit.encode(glyph, locked = true),
            ).icon,
        )
    }
}
