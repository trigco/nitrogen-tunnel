package com.trigco.nitrogen.model

/**
 * DNS profile icon selection (owner-picked types):
 *  - [DEFAULT] "default-shield-flag": Shield N disc, Bangladesh
 *    flag badge bottom-right. Panel alias "shield-flag" (and
 *    "shield") is accepted and stored as the default.
 *  - "flag:XX": Shield N disc, flag badge for ISO alpha-2 XX
 *    (only countries PremiumFlag can draw; unknown -> default).
 *  - "operator:ID" (panel alias "op:ID"): operator brand disc
 *    (see [PROFILE_OPERATORS]), Bangladesh flag badge.
 *  - "resolver:ID": designed glyph disc for a public resolver
 *    (see [PROFILE_RESOLVERS]), small Shield N badge.
 *  - "record:TYPE": designed glyph disc for a DNS record type
 *    (see [PROFILE_RECORDS]), small Shield N badge.
 *  - "proto:ID": designed glyph disc for a DNS protocol
 *    (dns/doh/dot/doq/dnscrypt), small Shield N badge.
 *  - "custom:https://…" (a bare https URL, or panel form
 *    "url:https://…", is also accepted and normalised): remote
 *    image fills the disc edge-to-edge; shield+flag shows while
 *    loading and on any failure, so the row is never blank.
 *    HTTPS only, no credentials in the URL.
 *
 * Stored as one flat string on [TunnelProfile.icon] with a
 * migration-safe default, exactly like every other profile field:
 * old saved profiles and old .nit payloads decode as [DEFAULT].
 * Anything unrecognised sanitises to [DEFAULT] — a damaged or
 * hostile icon value can never break rendering or import.
 */
const val PROFILE_ICON_DEFAULT = "default-shield-flag"

sealed interface ProfileIconSpec {
    /** Shield N disc + flag badge for [countryName] (PremiumFlag key). */
    data class ShieldFlag(val countryName: String) : ProfileIconSpec

    /** Operator brand disc + Bangladesh flag badge. */
    data class Operator(val operator: ProfileOperator) : ProfileIconSpec

    /** Resolver glyph disc + small Shield N badge. */
    data class Resolver(val resolver: ProfileResolver) : ProfileIconSpec

    /** Record-type glyph disc + small Shield N badge. */
    data class Record(val record: ProfileRecord) : ProfileIconSpec

    /** Protocol glyph disc + small Shield N badge. */
    data class Proto(val proto: ProfileProto) : ProfileIconSpec

    /** Remote image disc; [url] is validated https. */
    data class Custom(val url: String) : ProfileIconSpec
}

/**
 * One selectable operator. [brandColorHex] is the operator's
 * public brand colour (approximate); [mark] is the short
 * wordmark drawn on the disc until real logo assets are bundled
 * — never presented as the operator's actual logo artwork.
 */
data class ProfileOperator(
    val id: String,
    val name: String,
    val mark: String,
    val brandColorHex: String,
    val onBrandColorHex: String = "#FFFFFF",
)

val PROFILE_OPERATORS: List<ProfileOperator> = listOf(
    ProfileOperator("robi", "Robi", "robi", "#E30613"),
    ProfileOperator("airtel", "Airtel", "airtel", "#ED1C24"),
    ProfileOperator("grameenphone", "Grameenphone", "GP", "#0091DA"),
    ProfileOperator("banglalink", "Banglalink", "bl", "#F26522"),
    ProfileOperator("teletalk", "Teletalk", "teletalk", "#006A4E"),
)

private val OPERATOR_ALIASES = mapOf(
    "gp" to "grameenphone",
    "grameen" to "grameenphone",
    "bl" to "banglalink",
)

/**
 * One selectable public resolver. [mark] is the monogram drawn
 * on the glyph disc and [brandColorHex] only tints that disc —
 * a designed glyph in the resolver's colour family, never
 * presented as the resolver's actual logo artwork.
 */
data class ProfileResolver(
    val id: String,
    val name: String,
    val mark: String,
    val brandColorHex: String,
)

val PROFILE_RESOLVERS: List<ProfileResolver> = listOf(
    ProfileResolver("cloudflare", "Cloudflare", "CF", "#F6821F"),
    ProfileResolver("google", "Google", "G", "#4285F4"),
    ProfileResolver("quad9", "Quad9", "9", "#6C3FA0"),
    ProfileResolver("adguard", "AdGuard", "AG", "#67B279"),
    ProfileResolver("opendns", "OpenDNS", "OD", "#0B6FA4"),
    ProfileResolver("nextdns", "NextDNS", "ND", "#007BFF"),
    ProfileResolver("controld", "Control D", "CD", "#7C4DFF"),
    ProfileResolver("cleanbrowsing", "CleanBrowsing", "CB", "#00897B"),
    ProfileResolver("mullvad", "Mullvad", "M", "#294D73"),
    ProfileResolver("dnssb", "DNS.SB", "SB", "#1565C0"),
)

private val RESOLVER_ALIASES = mapOf(
    "cf" to "cloudflare",
    "googledns" to "google",
    "quadnine" to "quad9",
    "sb" to "dnssb",
)

/**
 * One selectable DNS record type. [family] picks the tonal
 * container family of its glyph disc (address/name/text/raw/
 * security/service/mail/info); the type code itself is the
 * identity drawn on the disc.
 */
data class ProfileRecord(
    val type: String,
    val family: String,
)

val PROFILE_RECORDS: List<ProfileRecord> = listOf(
    ProfileRecord("TXT", "text"),
    ProfileRecord("NULL", "raw"),
    ProfileRecord("A", "address"),
    ProfileRecord("AAAA", "address"),
    ProfileRecord("CNAME", "name"),
    ProfileRecord("MX", "mail"),
    ProfileRecord("SRV", "service"),
    ProfileRecord("HTTPS", "service"),
    ProfileRecord("SVCB", "service"),
    ProfileRecord("NS", "name"),
    ProfileRecord("SOA", "name"),
    ProfileRecord("PTR", "name"),
    ProfileRecord("CAA", "security"),
    ProfileRecord("DNSKEY", "security"),
    ProfileRecord("DS", "security"),
    ProfileRecord("RRSIG", "security"),
    ProfileRecord("NAPTR", "name"),
    ProfileRecord("TLSA", "security"),
    ProfileRecord("SSHFP", "security"),
    ProfileRecord("CERT", "security"),
    ProfileRecord("DNAME", "name"),
    ProfileRecord("HINFO", "info"),
    ProfileRecord("LOC", "info"),
    ProfileRecord("SPF", "text"),
)

/** One selectable DNS protocol; [label] is drawn on the disc. */
data class ProfileProto(
    val id: String,
    val name: String,
    val label: String,
)

val PROFILE_PROTOS: List<ProfileProto> = listOf(
    ProfileProto("dns", "DNS", "DNS"),
    ProfileProto("doh", "DNS over HTTPS", "DoH"),
    ProfileProto("dot", "DNS over TLS", "DoT"),
    ProfileProto("doq", "DNS over QUIC", "DoQ"),
    ProfileProto("dnscrypt", "DNSCrypt", "Crypt"),
)

private val PROTO_ALIASES = mapOf(
    "plain" to "dns",
    "dnsoverhttps" to "doh",
    "https" to "doh",
    "dnsovertls" to "dot",
    "tls" to "dot",
    "dnsoverquic" to "doq",
    "quic" to "doq",
    "crypt" to "dnscrypt",
)

/** ISO alpha-2 -> PremiumFlag country key (its drawn flags). */
val PROFILE_FLAG_COUNTRIES: Map<String, String> = mapOf(
    "AL" to "Albania", "DZ" to "Algeria", "AD" to "Andorra",
    "AR" to "Argentina", "AM" to "Armenia", "AU" to "Australia",
    "AT" to "Austria", "AZ" to "Azerbaijan", "BS" to "Bahamas",
    "AF" to "Afghanistan", "BD" to "Bangladesh",
    "BY" to "Belarus", "BE" to "Belgium", "BZ" to "Belize",
    "BT" to "Bhutan", "BO" to "Bolivia",
    "BA" to "Bosnia and Herzegovina", "BR" to "Brazil",
    "BN" to "Brunei", "BG" to "Bulgaria", "KH" to "Cambodia",
    "CA" to "Canada", "CL" to "Chile", "CN" to "China",
    "CO" to "Colombia", "CR" to "Costa Rica", "HR" to "Croatia",
    "CY" to "Cyprus", "CZ" to "Czech Republic", "DK" to "Denmark",
    "EC" to "Ecuador", "EG" to "Egypt", "EE" to "Estonia",
    "FI" to "Finland", "FJ" to "Fiji", "FR" to "France", "GE" to "Georgia",
    "DE" to "Germany", "GH" to "Ghana", "GR" to "Greece",
    "GL" to "Greenland", "GT" to "Guatemala", "HK" to "Hong Kong",
    "HU" to "Hungary", "IS" to "Iceland", "IN" to "India",
    "ID" to "Indonesia", "IR" to "Iran", "IQ" to "Iraq", "IE" to "Ireland", "IM" to "Isle of Man",
    "IL" to "Israel", "IT" to "Italy", "JP" to "Japan",
    "KZ" to "Kazakhstan", "LA" to "Laos", "LV" to "Latvia",
    "LI" to "Liechtenstein", "LT" to "Lithuania",
    "LU" to "Luxembourg", "MO" to "Macau", "MY" to "Malaysia",
    "MV" to "Maldives", "MT" to "Malta", "MX" to "Mexico", "MD" to "Moldova",
    "MC" to "Monaco", "MN" to "Mongolia", "ME" to "Montenegro",
    "MA" to "Morocco", "MM" to "Myanmar", "NP" to "Nepal",
    "NL" to "Netherlands", "NZ" to "New Zealand", "NG" to "Nigeria",
    "MK" to "North Macedonia", "NO" to "Norway", "PK" to "Pakistan",
    "PA" to "Panama", "PY" to "Paraguay", "PE" to "Peru",
    "PH" to "Philippines", "PL" to "Poland", "PT" to "Portugal",
    "PR" to "Puerto Rico", "QA" to "Qatar", "RO" to "Romania",
    "RU" to "Russia", "SA" to "Saudi Arabia", "RS" to "Serbia", "SG" to "Singapore",
    "SK" to "Slovakia", "SI" to "Slovenia", "ZA" to "South Africa",
    "KR" to "South Korea", "ES" to "Spain", "LK" to "Sri Lanka",
    "SE" to "Sweden", "CH" to "Switzerland", "TW" to "Taiwan",
    "TH" to "Thailand", "TR" to "Turkey", "AE" to "UAE",
    "UA" to "Ukraine", "GB" to "United Kingdom",
    "UK" to "United Kingdom", "US" to "United States",
    "UY" to "Uruguay", "UZ" to "Uzbekistan", "VE" to "Venezuela",
    "VN" to "Vietnam",
)

object ProfileIcons {
    private fun defaultSpec() = ProfileIconSpec.ShieldFlag("Bangladesh")

    /**
     * Id normalisation shared by every catalog: case, spaces and
     * -, _, . separators are presentation, not identity, so panel
     * spellings like "clean-browsing", "control-d", "dns.sb" and
     * "dns-over-https" resolve to the canonical id.
     */
    private fun normalizeId(raw: String): String =
        raw.trim().lowercase()
            .filter { it.isLetterOrDigit() }

    /** Value after a "prefix:" head, or null if [value] lacks it. */
    private fun afterPrefix(value: String, vararg prefixes: String): String? {
        for (prefix in prefixes) {
            if (value.startsWith("$prefix:", ignoreCase = true)) {
                return value.substring(prefix.length + 1).trim()
            }
        }
        return null
    }

    /** Parse a stored value; never throws, unknown -> default. */
    fun parse(raw: String?): ProfileIconSpec {
        val value = raw?.trim().orEmpty()
        val flag = afterPrefix(value, "flag")
        val operator = afterPrefix(value, "operator", "op")
        val resolver = afterPrefix(value, "resolver")
        val record = afterPrefix(value, "record")
        val proto = afterPrefix(value, "proto", "protocol")
        return when {
            value.isEmpty() ||
                value.equals(PROFILE_ICON_DEFAULT, ignoreCase = true) ||
                value.equals("shield-flag", ignoreCase = true) ||
                value.equals("shield", ignoreCase = true) ->
                defaultSpec()
            flag != null -> {
                PROFILE_FLAG_COUNTRIES[flag.uppercase()]
                    ?.let { ProfileIconSpec.ShieldFlag(it) }
                    ?: defaultSpec()
            }
            operator != null -> {
                val id = normalizeId(operator)
                val canonical = OPERATOR_ALIASES[id] ?: id
                PROFILE_OPERATORS.firstOrNull { it.id == canonical }
                    ?.let { ProfileIconSpec.Operator(it) }
                    ?: defaultSpec()
            }
            resolver != null -> {
                val id = normalizeId(resolver)
                val canonical = RESOLVER_ALIASES[id] ?: id
                PROFILE_RESOLVERS.firstOrNull { it.id == canonical }
                    ?.let { ProfileIconSpec.Resolver(it) }
                    ?: defaultSpec()
            }
            record != null -> {
                val type = record.trim().uppercase()
                PROFILE_RECORDS.firstOrNull { it.type == type }
                    ?.let { ProfileIconSpec.Record(it) }
                    ?: defaultSpec()
            }
            proto != null -> {
                val id = normalizeId(proto)
                val canonical = PROTO_ALIASES[id] ?: id
                PROFILE_PROTOS.firstOrNull { it.id == canonical }
                    ?.let { ProfileIconSpec.Proto(it) }
                    ?: defaultSpec()
            }
            else -> {
                val url = afterPrefix(value, "custom", "url")
                    ?: value.takeIf {
                        it.startsWith("https://", ignoreCase = true)
                    }
                    ?: ""
                if (isValidCustomIconUrl(url)) {
                    ProfileIconSpec.Custom(url)
                } else {
                    defaultSpec()
                }
            }
        }
    }

    /**
     * Canonical stored form of [raw]: aliases/case normalised,
     * unknown values collapse to [PROFILE_ICON_DEFAULT]. Applied
     * on every write path (store, .nit, ViewModel) so what is
     * persisted is always a value [parse] understands.
     */
    fun sanitize(raw: String?): String = when (val spec = parse(raw)) {
        is ProfileIconSpec.ShieldFlag ->
            if (spec.countryName == "Bangladesh") {
                PROFILE_ICON_DEFAULT
            } else {
                val code = PROFILE_FLAG_COUNTRIES.entries
                    .firstOrNull { it.value == spec.countryName }?.key
                if (code == null) PROFILE_ICON_DEFAULT else "flag:$code"
            }
        is ProfileIconSpec.Operator -> "operator:${spec.operator.id}"
        is ProfileIconSpec.Resolver -> "resolver:${spec.resolver.id}"
        is ProfileIconSpec.Record -> "record:${spec.record.type}"
        is ProfileIconSpec.Proto -> "proto:${spec.proto.id}"
        is ProfileIconSpec.Custom -> "custom:${spec.url}"
    }

    /**
     * Custom icon URL gate: https only (no cleartext fetch, no
     * file/content scheme), a real host, no embedded credentials,
     * bounded length, no whitespace/control characters.
     */
    fun isValidCustomIconUrl(url: String): Boolean {
        if (url.length !in 12..512) return false
        if (url.any { it.isWhitespace() || it.isISOControl() }) {
            return false
        }
        if (!url.startsWith("https://", ignoreCase = true)) return false
        val authority = url.substring(8)
            .substringBefore('/').substringBefore('?')
            .substringBefore('#')
        if (authority.isEmpty() || '@' in authority) return false
        val host = authority.substringBefore(':')
        return host.contains('.') &&
            host.all { it.isLetterOrDigit() || it == '-' || it == '.' } &&
            !host.startsWith('.') && !host.endsWith('.')
    }
}
