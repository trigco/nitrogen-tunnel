package com.trigco.nitrogen

import com.trigco.nitrogen.core.ServerIdentityParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Subscription server identity: emoji flags decode to vector
 * flag countries, emoji never survives into the display name,
 * country/city parse from provider name spellings.
 */
class ServerIdentityTest {

    @Test
    fun emojiFlagDecodesAndStrips() {
        val id = ServerIdentityParser.parse("🇩🇪 Frankfurt 01")
        assertEquals("DE", id.countryCode)
        assertEquals("Germany", id.countryName)
        assertEquals("Frankfurt", id.city)
        assertEquals("Frankfurt 01", id.displayName)
        assertEquals("Frankfurt, Germany", id.placeLabel)
    }

    @Test
    fun emojiFlagAnywhereInName() {
        val id = ServerIdentityParser.parse("Premium 🇸🇬 SG-2 ⚡")
        assertEquals("SG", id.countryCode)
        assertEquals("Singapore", id.countryName)
        assertEquals("Premium SG-2", id.displayName)
    }

    @Test
    fun subdivisionTagFlagIsGb() {
        // England tag flag: U+1F3F4 + tag "gbeng" + U+E007F.
        val england = "\uD83C\uDFF4" +
            "\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65" +
            "\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"
        val id = ServerIdentityParser.parse("$england London 1")
        assertEquals("GB", id.countryCode)
        assertEquals("United Kingdom", id.countryName)
        assertEquals("London 1", id.displayName)
    }

    @Test
    fun russiaEmojiFlagDrawsVector() {
        val id = ServerIdentityParser.parse("🇷🇺 Moscow")
        assertEquals("Russia", id.countryName)
        assertEquals("Moscow, Russia", id.placeLabel)
    }

    @Test
    fun countryAndCityFromText() {
        val id = ServerIdentityParser.parse("Netherlands - Amsterdam 03")
        assertEquals("NL", id.countryCode)
        assertEquals("Amsterdam", id.city)
        assertEquals("Amsterdam, Netherlands", id.placeLabel)
    }

    @Test
    fun cityOnlyInfersCountry() {
        val id = ServerIdentityParser.parse("Tokyo relay 2")
        assertEquals("JP", id.countryCode)
        assertEquals("Japan", id.countryName)
    }

    @Test
    fun aliasesResolve() {
        assertEquals(
            "US",
            ServerIdentityParser.parse("USA Los Angeles").countryCode,
        )
        assertEquals(
            "GB",
            ServerIdentityParser.parse("UK London").countryCode,
        )
        assertEquals(
            "NL",
            ServerIdentityParser.parse("Holland 1").countryCode,
        )
    }

    @Test
    fun isoTokenForms() {
        assertEquals(
            "DE",
            ServerIdentityParser.parse("[DE] node 7").countryCode,
        )
        assertEquals(
            "SG",
            ServerIdentityParser.parse("SG-01").countryCode,
        )
        // Unknown prefix never invents a country.
        assertNull(
            ServerIdentityParser.parse("IP relay 01").countryCode,
        )
    }

    @Test
    fun emojiFlagWinsOverCityMismatch() {
        // Dutch flag + Frankfurt text: flag wins, city dropped
        // rather than claiming Frankfurt, Netherlands.
        val id = ServerIdentityParser.parse("🇳🇱 Frankfurt relay")
        assertEquals("NL", id.countryCode)
        assertNull(id.city)
        assertEquals("Netherlands", id.placeLabel)
    }

    @Test
    fun unknownNameFallsBackClean() {
        val id = ServerIdentityParser.parse("🚀 Turbo Node ⭐")
        assertNull(id.countryCode)
        assertNull(id.countryName)
        assertNull(id.placeLabel)
        assertEquals("Turbo Node", id.displayName)
    }

    @Test
    fun emojiOnlyNameNeverBlank() {
        val id = ServerIdentityParser.parse("🇧🇩")
        assertEquals("Bangladesh", id.countryName)
        assertTrue(id.displayName.isNotBlank())
    }

    @Test
    fun banglaTextPreserved() {
        val id = ServerIdentityParser.parse("🇧🇩 ঢাকা সার্ভার ১")
        assertEquals("BD", id.countryCode)
        assertEquals("ঢাকা সার্ভার ১", id.displayName)
    }

    @Test
    fun longestCountryMatchWins() {
        // "United States" must not resolve via a shorter alias,
        // and city New York agrees with it.
        val id = ServerIdentityParser.parse("United States - New York")
        assertEquals("US", id.countryCode)
        assertEquals("New York", id.city)
    }
}
