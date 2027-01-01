package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.PROFILE_FLAG_COUNTRIES

/**
 * Subscription server identity parsed from the free-form server
 * name a provider ships in a share link ("🇩🇪 Frankfurt 01",
 * "[SG] Singapore | VLESS", "US - Los Angeles ⚡").
 *
 * Rules (owner design, no emoji ever renders):
 *  - An emoji flag in the name is decoded to its ISO alpha-2
 *    code (regional-indicator pair, or a subdivision tag flag
 *    such as England/Scotland/Wales -> GB) and drawn as the
 *    vector PremiumFlag instead. The emoji itself is removed
 *    from the display name.
 *  - Without an emoji flag, the country/city is parsed from
 *    the name text: known country names and aliases, known
 *    VPN-hub cities, and a bracketed/prefixed ISO code token
 *    ("[DE]", "DE-Frankfurt", "SG 01").
 *  - All other emoji/pictographs are stripped from the display
 *    name too — a row never shows a raw emoji glyph.
 *  - [countryName] is only set when PremiumFlag can actually
 *    draw that flag (see PROFILE_FLAG_COUNTRIES); otherwise
 *    the row falls back to the Shield N tonal disc. A parsed
 *    [countryCode]/[city] still shows in the subtitle.
 *
 * Pure Kotlin, no Android: unit-tested in ServerIdentityTest.
 */
data class ServerIdentity(
    /** Name with every emoji/pictograph removed, separators tidied. */
    val displayName: String,
    /** ISO alpha-2 when one could be determined, else null. */
    val countryCode: String?,
    /** PremiumFlag key when the flag is drawable, else null. */
    val countryName: String?,
    /** Recognised city as written in the canonical table. */
    val city: String?,
) {
    /** "Frankfurt, Germany" / "Germany" / "Frankfurt" / null. */
    val placeLabel: String?
        get() = when {
            city != null && countryName != null &&
                !city.equals(countryName, ignoreCase = true) ->
                "$city, $countryName"
            countryName != null -> countryName
            city != null -> city
            else -> null
        }
}

object ServerIdentityParser {

    /**
     * Flag contract for panel servers (v0.8.72): the panel-set
     * flag wins, then an icon `flag:XX`, then the country
     * name/code, then a known city (Helsinki -> FI). Before
     * this the app dropped panel flag/icon entirely and the
     * row guessed from the exact country string, so a
     * Helsinki server whose country was not literally
     * "Finland" rendered the fallback tricolour.
     */
    fun resolveFlagCode(
        flag: String?,
        icon: String?,
        country: String?,
        city: String?,
        name: String? = null,
    ): String? {
        fun code(raw: String?): String? {
            val c = raw?.trim()?.uppercase().orEmpty()
            return c.takeIf {
                it.length == 2 && it in PROFILE_FLAG_COUNTRIES
            }
        }
        code(flag)?.let { return it }
        val iconFlag = icon?.trim()
            ?.takeIf { it.startsWith("flag:", ignoreCase = true) }
            ?.substringAfter(':')
        code(iconFlag)?.let { return it }
        // Panel icon stored as a raw emoji flag: decode it,
        // never render the glyph itself.
        icon?.let { code(emojiFlagCode(it)) }?.let { return it }
        code(country)?.let { return it }
        country?.let { findCountry(it)?.first }?.let { return it }
        city?.let { findCity(it)?.second }?.let { return it }
        // City stored in the country field ("Helsinki").
        country?.let { findCity(it)?.second }?.let { return it }
        // Name fallback (v0.8.73): panel rows for SSH/Xray/
        // WireGuard/DNS often carry the place only in the
        // name ("Canada 1", "Kyiv relay", emoji flag prefix).
        // Explicit flag/icon/country/city above always win.
        name?.let { code(emojiFlagCode(it)) }?.let { return it }
        name?.let { findCountry(it)?.first }?.let { return it }
        name?.let { findCity(it)?.second }?.let { return it }
        return null
    }

    /**
     * Explicit operator/custom/resolver/record/proto icon:
     * the operator picked a real identity disc, so it wins
     * over the flag (flag rides as its badge). Blank,
     * shield/shield-flag/default-shield-flag, flag:XX and
     * plain glyph names (bolt/globe/…) are NOT explicit.
     */
    fun isExplicitIcon(icon: String?): Boolean {
        val v = icon?.trim()?.lowercase().orEmpty()
        return v.startsWith("custom:") || v.startsWith("url:") ||
            v.startsWith("operator:") || v.startsWith("op:") ||
            v.startsWith("resolver:") || v.startsWith("record:") ||
            v.startsWith("proto:") || v.startsWith("protocol:") ||
            v.startsWith("https://")
    }

    /**
     * Icon spec to store/show for a panel server: explicit
     * icon wins; otherwise a resolved flag becomes flag:XX
     * (the shield-flag default must not swallow it — that
     * was the v0.8.72 non-OVPN bug); otherwise the raw
     * icon (glyph name / shield-flag / blank) is kept.
     */
    fun effectiveIcon(icon: String?, flagCode: String?): String {
        val raw = icon?.trim().orEmpty()
        if (isExplicitIcon(raw)) return raw
        val code = flagCode?.trim()?.uppercase()
            ?.takeIf { it in PROFILE_FLAG_COUNTRIES }
        if (code != null) return "flag:$code"
        return raw
    }

    /** PremiumFlag country key for an ISO code, or null. */
    fun countryNameForCode(code: String?): String? =
        code?.trim()?.uppercase()?.let {
            PROFILE_FLAG_COUNTRIES[it]
        }

    fun parse(rawName: String): ServerIdentity {
        val name = rawName.trim()
        val emojiCode = emojiFlagCode(name)
        val display = stripEmoji(name)
        val cityHit = findCity(display)
        val countryHit = findCountry(display)
        val tokenCode = isoTokenCode(display)

        val code = emojiCode
            ?: countryHit?.first
            ?: cityHit?.second
            ?: tokenCode
        val countryName = code?.let { PROFILE_FLAG_COUNTRIES[it] }
        // City only counts when it agrees with the chosen
        // country (a name like "🇳🇱 Frankfurt relay" must not
        // claim Frankfurt, Germany under a Dutch flag).
        val city = cityHit?.first?.takeIf {
            code == null || cityHit.second == code
        }
        return ServerIdentity(
            displayName = display.ifBlank { "Server" },
            countryCode = code,
            countryName = countryName,
            city = city,
        )
    }

    /**
     * First emoji flag in [name] as ISO alpha-2: a regional
     * indicator pair (U+1F1E6..U+1F1FF x2), or a subdivision
     * tag flag (U+1F3F4 + tag letters + U+E007F) for
     * gbeng/gbsct/gbwls -> GB.
     */
    internal fun emojiFlagCode(name: String): String? {
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            if (cp in 0x1F1E6..0x1F1FF) {
                val next = i + Character.charCount(cp)
                if (next < name.length) {
                    val cp2 = name.codePointAt(next)
                    if (cp2 in 0x1F1E6..0x1F1FF) {
                        val a = ('A' + (cp - 0x1F1E6)).toChar()
                        val b = ('A' + (cp2 - 0x1F1E6)).toChar()
                        return "$a$b"
                    }
                }
            }
            if (cp == 0x1F3F4) {
                // Tag sequence: U+E0061..U+E007A letters.
                val tag = StringBuilder()
                var j = i + Character.charCount(cp)
                while (j < name.length) {
                    val t = name.codePointAt(j)
                    if (t in 0xE0061..0xE007A) {
                        tag.append(('a' + (t - 0xE0061)).toChar())
                        j += Character.charCount(t)
                    } else {
                        break
                    }
                }
                if (tag.toString() in SUBDIVISION_FLAGS) return "GB"
            }
            i += Character.charCount(cp)
        }
        return null
    }

    private val SUBDIVISION_FLAGS = setOf("gbeng", "gbsct", "gbwls")

    /**
     * Remove emoji/pictographs (flags, symbols, dingbats,
     * variation selectors, ZWJ sequences, keycaps, tag chars)
     * and tidy the separators they leave behind. Letters —
     * including Bangla and other scripts — are never touched.
     */
    internal fun stripEmoji(name: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            if (!isPictograph(cp)) out.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return out.toString()
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('-', '–', '—', '|', '·', '•', ':', '：', '/', '\\', ' ')
            .trim()
    }

    private fun isPictograph(cp: Int): Boolean = when {
        cp in 0x1F000..0x1FAFF -> true // emoji blocks incl. flags
        cp in 0x2600..0x27BF -> true // misc symbols + dingbats
        cp in 0x2B00..0x2BFF -> true // stars/arrows
        cp in 0xE0020..0xE007F -> true // tag characters
        cp == 0xFE0F || cp == 0x200D || cp == 0x20E3 -> true
        cp == 0x203C || cp == 0x2049 || cp == 0x3030 ||
            cp == 0x303D || cp == 0x3297 || cp == 0x3299 -> true
        else -> false
    }

    /** Bracketed or leading ISO token: "[DE] x", "DE-Frankfurt". */
    private fun isoTokenCode(display: String): String? {
        val bracket = Regex("^\\[([A-Za-z]{2})[])]")
            .find(display)?.groupValues?.get(1)
        val leading = Regex("^([A-Z]{2})(?=[\\s\\-|·•:/])")
            .find(display)?.groupValues?.get(1)
        val code = (bracket ?: leading)?.uppercase() ?: return null
        // Only codes we can draw, so "IP 01" / "TV relay" style
        // prefixes never invent a country.
        return code.takeIf { it in PROFILE_FLAG_COUNTRIES }
    }

    private fun findCountry(display: String): Pair<String, String>? {
        val lower = display.lowercase()
        var best: Pair<String, String>? = null
        var bestLen = 0
        for ((alias, code) in COUNTRY_ALIASES) {
            if (alias.length <= bestLen) continue
            if (containsWord(lower, alias)) {
                best = code to alias
                bestLen = alias.length
            }
        }
        return best
    }

    private fun findCity(display: String): Pair<String, String>? {
        val lower = display.lowercase()
        var best: Pair<String, String>? = null
        var bestLen = 0
        for ((city, code) in CITIES) {
            if (city.length <= bestLen) continue
            if (containsWord(lower, city.lowercase())) {
                best = city to code
                bestLen = city.length
            }
        }
        return best
    }

    /** Word-boundary contains on already-lowercased text. */
    private fun containsWord(haystack: String, needle: String): Boolean {
        var from = 0
        while (true) {
            val at = haystack.indexOf(needle, from)
            if (at < 0) return false
            val beforeOk = at == 0 ||
                !haystack[at - 1].isLetterOrDigit()
            val end = at + needle.length
            val afterOk = end >= haystack.length ||
                !haystack[end].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            from = at + 1
        }
    }

    /**
     * Country names + provider aliases -> ISO. Canonical names
     * come from PROFILE_FLAG_COUNTRIES so the table can never
     * claim a flag PremiumFlag cannot draw; aliases cover the
     * spellings providers actually use.
     */
    private val COUNTRY_ALIASES: List<Pair<String, String>> =
        buildList {
            for ((code, country) in PROFILE_FLAG_COUNTRIES) {
                add(country.lowercase() to code)
            }
            addAll(
                listOf(
                    "usa" to "US", "u.s.a" to "US",
                    "united states of america" to "US",
                    "america" to "US",
                    "uk" to "GB", "britain" to "GB",
                    "great britain" to "GB", "england" to "GB",
                    "scotland" to "GB", "wales" to "GB",
                    "holland" to "NL", "nederland" to "NL",
                    "korea" to "KR", "south korea" to "KR",
                    "russia" to "RU", "russian federation" to "RU",
                    "uae" to "AE", "emirates" to "AE",
                    "turkiye" to "TR", "türkiye" to "TR",
                    "viet nam" to "VN",
                    "czechia" to "CZ",
                    "hongkong" to "HK",
                    "taiwan" to "TW",
                    "iran" to "IR", "belarus" to "BY",
                    "afghanistan" to "AF", "iraq" to "IQ",
                    "maldives" to "MV", "fiji" to "FJ",
                ),
            )
        }

    /** VPN-hub cities -> ISO. Longest match wins. */
    private val CITIES: List<Pair<String, String>> = listOf(
        "Frankfurt" to "DE", "Berlin" to "DE", "Munich" to "DE",
        "Nuremberg" to "DE", "Dusseldorf" to "DE",
        "Düsseldorf" to "DE", "Hamburg" to "DE",
        "Amsterdam" to "NL", "Rotterdam" to "NL",
        "London" to "GB", "Manchester" to "GB",
        "Paris" to "FR", "Marseille" to "FR",
        "Singapore" to "SG",
        "Tokyo" to "JP", "Osaka" to "JP",
        "Hong Kong" to "HK",
        "Taipei" to "TW",
        "Seoul" to "KR",
        "Sydney" to "AU", "Melbourne" to "AU", "Perth" to "AU",
        "Toronto" to "CA", "Vancouver" to "CA",
        "Montreal" to "CA",
        "New York" to "US", "Los Angeles" to "US",
        "Chicago" to "US", "Dallas" to "US", "Miami" to "US",
        "Seattle" to "US", "San Jose" to "US",
        "Ashburn" to "US", "Phoenix" to "US", "Denver" to "US",
        "Atlanta" to "US", "Houston" to "US",
        "Stockholm" to "SE", "Oslo" to "NO",
        "Copenhagen" to "DK", "Helsinki" to "FI",
        "Zurich" to "CH", "Zürich" to "CH", "Geneva" to "CH",
        "Vienna" to "AT", "Warsaw" to "PL", "Prague" to "CZ",
        "Budapest" to "HU", "Bucharest" to "RO",
        "Sofia" to "BG", "Zagreb" to "HR", "Belgrade" to "RS",
        "Athens" to "GR", "Lisbon" to "PT", "Madrid" to "ES",
        "Barcelona" to "ES", "Milan" to "IT", "Rome" to "IT",
        "Brussels" to "BE", "Dublin" to "IE",
        "Reykjavik" to "IS", "Tallinn" to "EE", "Riga" to "LV",
        "Vilnius" to "LT", "Bratislava" to "SK",
        "Ljubljana" to "SI", "Luxembourg" to "LU",
        "Moscow" to "RU", "Saint Petersburg" to "RU",
        "Kyiv" to "UA", "Kiev" to "UA",
        "Istanbul" to "TR", "Ankara" to "TR",
        "Dubai" to "AE", "Doha" to "QA",
        "Mumbai" to "IN", "Delhi" to "IN", "Chennai" to "IN",
        "Bangalore" to "IN", "Hyderabad" to "IN",
        "Dhaka" to "BD", "Chattogram" to "BD",
        "Karachi" to "PK", "Lahore" to "PK", "Islamabad" to "PK",
        "Kathmandu" to "NP", "Colombo" to "LK",
        "Bangkok" to "TH", "Jakarta" to "ID",
        "Kuala Lumpur" to "MY", "Manila" to "PH",
        "Hanoi" to "VN", "Ho Chi Minh" to "VN",
        "Shanghai" to "CN", "Beijing" to "CN", "Shenzhen" to "CN",
        "Sao Paulo" to "BR", "São Paulo" to "BR",
        "Buenos Aires" to "AR", "Santiago" to "CL",
        "Bogota" to "CO", "Bogotá" to "CO",
        "Mexico City" to "MX", "Johannesburg" to "ZA",
        "Cape Town" to "ZA", "Lagos" to "NG", "Accra" to "GH",
        "Cairo" to "EG", "Almaty" to "KZ", "Tashkent" to "UZ",
        "Ulaanbaatar" to "MN", "Tbilisi" to "GE",
        "Yerevan" to "AM", "Baku" to "AZ", "Tel Aviv" to "IL",
        "Auckland" to "NZ", "Perth" to "AU",
        "Kabul" to "AF", "Tehran" to "IR", "Baghdad" to "IQ",
        "Minsk" to "BY", "Male" to "MV", "Suva" to "FJ",
    )
}
