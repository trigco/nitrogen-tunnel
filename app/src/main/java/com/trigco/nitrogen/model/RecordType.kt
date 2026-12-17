package com.trigco.nitrogen.model

/** How the downstream payload is carried in the DNS response RDATA. */
enum class Carrier(val label: String) {
    RAW("Raw binary · high capacity"),
    NAME("Name-based · medium capacity"),
    TEXT("Text · high capacity"),
    MULTI("Multi-record · low capacity"),
}

data class DnsRecordType(
    val name: String,
    val code: Int,
    val carrier: Carrier,
    val recommended: Boolean = false,
)

/**
 * All 36 record types supported by our VayDNS fork
 * (github.com/trigco/vaydns). The server dispatcher routes by QTYPE,
 * so every type works on the same tunnel domain.
 */
object RecordTypes {
    val all: List<DnsRecordType> = listOf(
        DnsRecordType("TXT", 16, Carrier.TEXT, recommended = true),
        DnsRecordType("NULL", 10, Carrier.RAW, recommended = true),
        DnsRecordType("CNAME", 5, Carrier.NAME, recommended = true),
        DnsRecordType("A", 1, Carrier.MULTI),
        DnsRecordType("AAAA", 28, Carrier.MULTI),
        DnsRecordType("MX", 15, Carrier.NAME),
        DnsRecordType("NS", 2, Carrier.NAME),
        DnsRecordType("SRV", 33, Carrier.NAME),
        DnsRecordType("CAA", 257, Carrier.RAW, recommended = true),
        DnsRecordType("PTR", 12, Carrier.NAME),
        DnsRecordType("DNAME", 39, Carrier.NAME),
        DnsRecordType("KX", 36, Carrier.NAME),
        DnsRecordType("AFSDB", 18, Carrier.NAME),
        DnsRecordType("RT", 21, Carrier.NAME),
        DnsRecordType("NAPTR", 35, Carrier.NAME),
        DnsRecordType("RP", 17, Carrier.NAME),
        DnsRecordType("MINFO", 14, Carrier.NAME),
        DnsRecordType("SOA", 6, Carrier.NAME),
        DnsRecordType("NSEC", 47, Carrier.NAME),
        DnsRecordType("RRSIG", 46, Carrier.NAME),
        DnsRecordType("TLSA", 52, Carrier.RAW, recommended = true),
        DnsRecordType("SMIMEA", 53, Carrier.RAW),
        DnsRecordType("SSHFP", 44, Carrier.RAW),
        DnsRecordType("CERT", 37, Carrier.RAW),
        DnsRecordType("DS", 43, Carrier.RAW),
        DnsRecordType("DNSKEY", 48, Carrier.RAW),
        DnsRecordType("OPENPGPKEY", 61, Carrier.RAW, recommended = true),
        DnsRecordType("DHCID", 49, Carrier.RAW),
        DnsRecordType("IPSECKEY", 45, Carrier.RAW),
        DnsRecordType("CSYNC", 62, Carrier.RAW),
        DnsRecordType("ZONEMD", 63, Carrier.RAW),
        DnsRecordType("SVCB", 64, Carrier.RAW),
        DnsRecordType("HTTPS", 65, Carrier.RAW, recommended = true),
        DnsRecordType("URI", 256, Carrier.TEXT),
        DnsRecordType("HINFO", 13, Carrier.TEXT),
        DnsRecordType("SPF", 99, Carrier.TEXT),
    )

    val recommended: Set<String> = all.filter { it.recommended }.map { it.name }.toSet()

    /**
     * Smart Transport carries one record type, picked on the main
     * Records page (owner direction v0.8.38). All single-RR types
     * work; A/AAAA are multi-RR and legacy-only for now.
     */
    val smartSupported: Set<String> =
        all.filter { it.carrier != Carrier.MULTI }.map { it.name }.toSet()

    fun normalizeSmartRecord(record: String): String =
        record.trim().uppercase().takeIf { it in smartSupported } ?: "TXT"

    /**
     * Order selected types for connecting: user favorites first, then
     * recommended / high-capacity types, then the rest in catalogue
     * order. Unknown names keep their relative order last.
     */
    fun orderedForConnect(
        selected: Set<String>,
        favorites: Set<String> = emptySet(),
    ): List<String> {
        val byName = all.associateBy { it.name }
        return selected.sortedWith(
            compareByDescending<String> { it in favorites }
                .thenByDescending { byName[it]?.recommended == true }
                .thenBy {
                    when (byName[it]?.carrier) {
                        Carrier.TEXT, Carrier.RAW -> 0
                        Carrier.NAME -> 1
                        Carrier.MULTI -> 2
                        null -> 3
                    }
                }
                .thenBy { type -> all.indexOfFirst { it.name == type } }
        )
    }
}
