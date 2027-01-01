package com.trigco.nitrogen.core

import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * Xray subscription (v0.8.70 slice): paste a subscription URL,
 * fetch a base64 or plain share-link list, parse
 * vless/vmess/trojan/ss/hysteria2/socks5/socks4/http-proxy
 * servers, ping /
 * favourite / auto-fastest, manual + interval refresh, custom
 * User-Agent/headers, and `subscription-userinfo` traffic +
 * expiry. Panel-pushed subscriptions (`xraySubscriptions[]` in
 * the DefaultServers payload) ride the same model with
 * [Source.PANEL] and locked=true: their URL, headers and server
 * links/hosts are connect-only secrets, never shown, copied or
 * logged. User subscriptions are the user's own: host:port may
 * show, but the URL (it carries the token) is still masked in
 * UI, redacted in every message, and stored Keystore-encrypted
 * (see XraySubscriptionStore). Nothing in this file logs.
 */
object XraySubscription {

    enum class Source { USER, PANEL }

    /** Auto-refresh cadence. MANUAL = refresh button only. */
    enum class RefreshInterval(
        val hours: Long,
        val label: String,
        /** Chip label: whole at any width/font scale. */
        val shortLabel: String,
    ) {
        MANUAL(0, "Manual", "Manual"),
        H1(1, "1 hour", "1h"),
        H3(3, "3 hours", "3h"),
        H6(6, "6 hours", "6h"),
        H12(12, "12 hours", "12h"),
        H24(24, "Daily", "1d"),
        D3(72, "3 days", "3d"),
        ;

        companion object {
            fun fromHours(hours: Long): RefreshInterval =
                entries.filter { it.hours > 0 }
                    .firstOrNull { it.hours >= hours } ?: D3
        }
    }

    /** `subscription-userinfo` + profile headers, when sent. */
    data class UserInfo(
        val uploadBytes: Long = 0,
        val downloadBytes: Long = 0,
        val totalBytes: Long = 0, // 0 = unlimited / not sent
        val expireEpochSec: Long = 0, // 0 = no expiry sent
        val title: String = "",
        val updateIntervalHours: Long = 0,
    ) {
        val usedBytes: Long get() = uploadBytes + downloadBytes
        val usedFraction: Float?
            get() = if (totalBytes > 0) {
                (usedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            } else {
                null
            }

        fun isExpired(nowEpochSec: Long): Boolean =
            expireEpochSec > 0 && expireEpochSec <= nowEpochSec
    }

    /**
     * One server from a subscription. [link] is the secret share
     * link; [id] is a truncated SHA-256 of it (stable across
     * refreshes so favourites/pings survive, not reversible).
     * [pingMs]: null = not measured, -1 = measured dead (shown
     * "— ms", never a fake number), >0 = real TCP RTT.
     */
    data class Server(
        val id: String,
        val name: String,
        val protocol: String, // vless|vmess|trojan|shadowsocks|hysteria|socks|socks4|http
        val host: String,
        val port: Int,
        val link: String,
        val favourite: Boolean = false,
        val pingMs: Int? = null,
    ) {
        /** Row subtitle. Locked (panel) rows never leak host. */
        fun subtitle(locked: Boolean): String {
            val proto = when (protocol) {
                "shadowsocks" -> "Shadowsocks"
                "hysteria" -> "Hysteria2"
                "socks" -> "SOCKS5"
                "socks4" -> "SOCKS4"
                "http" -> "HTTP proxy"
                "socks" -> "SOCKS"
                "wireguard" -> "WireGuard"
                else -> protocol.uppercase()
            }
            return if (locked) proto else "$proto · $host:$port"
        }
    }

    data class Subscription(
        val id: String,
        val name: String,
        val source: Source,
        val locked: Boolean,
        /** Secret: carries the token. Keystore-encrypted at rest. */
        val url: String,
        val userAgent: String = "",
        /** Secret-ish (may carry auth): encrypted at rest. */
        val customHeaders: String = "",
        val interval: RefreshInterval = RefreshInterval.H24,
        val lastRefreshMs: Long = 0,
        val userInfo: UserInfo = UserInfo(),
        val servers: List<Server> = emptyList(),
        /**
         * Panel icon override (`icon` on a panel
         * `xraySubscriptions[]` entry): same contract as
         * profile icons — "flag:XX", "shield",
         * "operator:ID", "resolver:ID", "record:TYPE",
         * "proto:ID", "custom:https://…". Blank or
         * unrecognised = auto-detect from each server name.
         * User subscriptions always leave this blank.
         */
        val icon: String = "",
        /**
         * Panel description (`description` on a panel
         * `xraySubscriptions[]` entry), shown under the
         * subscription name in the app. User subs: blank.
         */
        val description: String = "",
        /** Unsupported/malformed lines skipped on last fetch. */
        val skippedCount: Int = 0,
        val etag: String = "",
        /**
         * Expected server count from panel metadata (inline
         * subs); -1 unknown until fetched. Lets the card show
         * the real count/loading instead of a fake "0 servers"
         * while the first fetch is still running.
         */
        val expectedCount: Int = -1,
    ) {
        /** Display-safe origin only: scheme + host, no token/path. */
        val redactedOrigin: String get() = redactUrl(url)

        fun isDue(nowMs: Long): Boolean =
            interval != RefreshInterval.MANUAL &&
                (lastRefreshMs == 0L ||
                    nowMs - lastRefreshMs >= interval.hours * 3_600_000L)
    }

    const val MAX_SERVERS = 500
    const val MAX_BODY_BYTES = 2 * 1024 * 1024
    const val DEFAULT_USER_AGENT = "NitrogenTunnel/0.8.70 (Android)"

    private val SCHEMES = listOf(
        "vless://", "vmess://", "trojan://", "ss://",
        "hysteria2://", "hy2://", "socks://", "socks5://",
        "socks5h://", "socks4://", "socks4a://",
        // http(s) proxy lines; parseServerLine still gates
        // them through isHttpProxyLink so a stray web URL in
        // a body is skipped, never a fake server.
        "http://", "https://",
        "socks4://", "http-proxy://", "https-proxy://",
        "wireguard://",
    )

    fun looksLikeSubscriptionUrl(text: String): Boolean {
        val t = text.trim().lowercase()
        return (t.startsWith("https://") || t.startsWith("http://")) &&
            !XrayConfig.isHttpProxyLink(text)
    }

    /**
     * URL policy: https everywhere; plain http only for
     * loopback/LAN self-hosted panels (the token would otherwise
     * cross the carrier in clear). Returns an error or null.
     */
    fun validateUrl(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return "Paste a subscription URL."
        val uri = try {
            URI(t)
        } catch (_: Exception) {
            return "That subscription URL is not valid."
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return "Subscription URL must start with https://"
        }
        val host = uri.host?.lowercase()
            ?: return "That subscription URL has no host."
        if (scheme == "http" && !isLocalHost(host)) {
            return "Use https:// — a plain http subscription " +
                "would expose its token."
        }
        if (scheme == "https" && isLocalHost(host)) {
            return "That subscription URL points to a private " +
                "address — refused."
        }
        return null
    }

    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1") return true
        val parts = h.split(".").map { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it == null }) return false
        val a = parts[0]!!; val b = parts[1]!!
        return a == 127 || a == 10 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31)
    }

    /** scheme://host only — safe for UI, errors and logs. */
    fun redactUrl(raw: String): String = try {
        val uri = URI(raw.trim())
        val scheme = uri.scheme?.lowercase() ?: "https"
        val host = uri.host ?: return "subscription"
        if (uri.port > 0) "$scheme://$host:${uri.port}"
        else "$scheme://$host"
    } catch (_: Exception) {
        "subscription"
    }

    data class ParseResult(
        val servers: List<Server>,
        val skipped: Int,
    )

    /**
     * Parse a subscription body: plain link lines, or the whole
     * body base64/base64url (the common panel format), possibly
     * wrapped/whitespace-padded. Blank lines and `#` comments
     * are ignored; unknown schemes (tuic://, clash YAML, …) and
     * malformed links are counted in [ParseResult.skipped],
     * never guessed. Duplicates collapse by link.
     */
    fun parseBody(body: String): ParseResult {
        val text = decodeBody(body)
        val trimmed = text.trim()
        // 3x-ui JSON / SIP008 / Clash YAML bodies convert to
        // canonical links first (XraySubscriptionFormats).
        val converted = when {
            trimmed.startsWith("{") || trimmed.startsWith("[") ->
                XraySubscriptionFormats.parseJsonBody(trimmed)
            trimmed.lineSequence().any {
                it.trim().startsWith("proxies:")
            } -> XraySubscriptionFormats.parseClashYaml(trimmed)
            else -> null
        }
        if (converted != null) {
            val (rows, formatSkipped) = converted
            val servers = ArrayList<Server>()
            val seen = HashSet<String>()
            var skipped = formatSkipped
            for (row in rows) {
                if (servers.size >= MAX_SERVERS) {
                    skipped++; continue
                }
                val server = if (row.link.startsWith("{")) {
                    Server(
                        // Name-free canonical key (remarks/tag/
                        // tuning excluded), never a hash of the
                        // raw JSON — renamed/reordered JSON
                        // duplicates collapse like link ones.
                        id = canonicalIdOfLink(row.link)
                            ?: stableId(row.link),
                        name = row.name.ifBlank {
                            "${row.protocol.uppercase()} server"
                        }.take(80),
                        protocol = row.protocol,
                        host = row.host, port = row.port,
                        link = row.link,
                    )
                } else {
                    parseServerLine(row.link)
                }
                if (server == null) {
                    skipped++
                } else if (seen.add(server.id)) {
                    servers += server
                }
            }
            return ParseResult(dedupeServers(servers), skipped)
        }
        val servers = ArrayList<Server>()
        val seen = HashSet<String>()
        var skipped = 0
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim().trim('﻿')
            if (line.isEmpty() || line.startsWith("#")) continue
            if (servers.size >= MAX_SERVERS) {
                skipped++
                continue
            }
            val server = parseServerLine(line)
            if (server == null) {
                skipped++
            } else if (seen.add(server.id)) {
                servers += server
            }
        }
        return ParseResult(dedupeServers(servers), skipped)
    }

    /** Whole-body base64 when it decodes to link lines. */
    internal fun decodeBody(body: String): String {
        val trimmed = body.trim()
        if (SCHEMES.any { trimmed.lowercase().contains(it) }) {
            return trimmed
        }
        val compact = trimmed.replace(Regex("\\s+"), "")
        if (compact.length < 16) return trimmed
        val padded = compact + "=".repeat((4 - compact.length % 4) % 4)
        for (decoder in listOf(
            Base64.getUrlDecoder(), Base64.getDecoder(),
        )) {
            try {
                val decoded = String(
                    decoder.decode(padded), Charsets.UTF_8,
                )
                val d = decoded.trim()
                if (SCHEMES.any {
                        decoded.lowercase().contains(it)
                    } || d.startsWith("{") || d.startsWith("[") ||
                    d.lineSequence().any {
                        it.trim().startsWith("proxies:")
                    }
                ) {
                    return decoded
                }
            } catch (_: Exception) {
                // try next decoder / fall through to plain
            }
        }
        return trimmed
    }

    fun parseServerLine(line: String): Server? {
        val text = line.trim()
        val lower = text.lowercase()
        if (!SCHEMES.any { lower.startsWith(it) }) return null
        if ((lower.startsWith("http://") ||
                lower.startsWith("https://")) &&
            !XrayConfig.isHttpProxyLink(text)
        ) {
            return null
        }
        val link = XrayConfig.parseLink(text) ?: parseVmessFallback(text)
            ?: return null
        if (link.host.isBlank() || link.port !in 1..65535) return null
        val name = link.name.trim().ifBlank {
            "${link.protocol.uppercase()} server"
        }
        return Server(
            id = canonicalId(link),
            name = name.take(80),
            protocol = link.protocol,
            host = link.host,
            port = link.port,
            link = text,
        )
    }

    /**
     * VMess fallback: XrayConfig.parseVmess needs org.json,
     * which is a stub in JVM unit tests. This field extractor
     * keeps subscription parsing identical on device and in
     * tests; on device parseLink normally wins first.
     */
    private fun parseVmessFallback(text: String): XrayConfig.Link? {
        if (!text.lowercase().startsWith("vmess://")) return null
        val b64 = text.substring(8).trim()
        val padded = b64 + "=".repeat((4 - b64.length % 4) % 4)
        val json = try {
            String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        } catch (_: Exception) {
            try {
                String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
            } catch (_: Exception) {
                return null
            }
        }
        fun field(key: String): String =
            Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"")
                .find(json)?.groupValues?.get(1).orEmpty()
        fun numField(key: String): String =
            Regex("\"$key\"\\s*:\\s*\"?(\\d+)\"?")
                .find(json)?.groupValues?.get(1).orEmpty()
        val host = field("add").ifBlank { return null }
        val id = field("id").ifBlank { return null }
        val net = XrayConfig.normalizeNetwork(
            field("net").ifBlank { "tcp" },
        )
        return XrayConfig.Link(
            protocol = "vmess", host = host,
            port = numField("port").toIntOrNull() ?: 443,
            id = id,
            method = field("scy").ifBlank { "auto" },
            network = net,
            security = if (field("tls") == "tls") "tls" else "none",
            sni = field("sni"),
            hostHeader = field("host"),
            path = field("path"),
            serviceName = if (net == "grpc") field("path") else "",
            fingerprint = field("fp"),
            alpn = field("alpn"),
            headerType = field("type"),
            name = field("ps"),
        )
    }

    fun stableId(link: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(link.trim().toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    /**
     * Canonical server identity (v0.8.73 shrink): protocol +
     * normalised host/port + credential + transport
     * essentials only (network, security, flow, Reality
     * pbk/sid, unified SNI/Host, decoded path, serviceName,
     * headerType/seed/obfs/alterId where relevant). Tuning
     * and presentation fields — fingerprint, ALPN, ECH,
     * finalmask/fragment, mux, xhttp extra, unknown extra
     * params, headers, sniffing/sockopt, kcp/hysteria
     * bandwidth tuning, cert pin/verify-name, spiderX,
     * port-hopping, UoT — are NOT identity: the same server
     * listed twice differing only in those (Md screenshot
     * AE-01/AE-02 twice) collapses to one row, keeping the
     * first copy's full link for connect. A genuinely
     * different credential/endpoint/transport/SNI/path
     * stays distinct even under the same name (UI adds a
     * "·2" label suffix, never a host leak on locked rows).
     * Normalisation: blank/none/raw network+security,
     * UUID case, host/SNI case + trailing dot, path percent
     * encoding, blank-vs-default SNI/Host. This is also the
     * stable id, so favourites/pings survive a refresh that
     * merely reorders, renames or retunes links.
     */
    fun canonicalId(link: XrayConfig.Link): String {
        fun hostNorm(v: String): String = v.trim()
            .trim('[', ']')
            .substringBefore(',')
            .trim().lowercase().trimEnd('.')
            .let { stripDefaultPort(it) }
        val protocol = when (link.protocol.trim().lowercase()) {
            "ss" -> "shadowsocks"
            "hy2" -> "hysteria"
            else -> link.protocol.trim().lowercase()
        }
        val network = when {
            protocol == "hysteria" -> "hysteria"
            XrayConfig.isProxyProtocol(protocol) -> "tcp"
            else -> XrayConfig.normalizeNetwork(link.network)
                .ifBlank { "tcp" }
        }
        val security = when (
            link.security.trim().lowercase()
        ) {
            "", "none" -> "none"
            else -> link.security.trim().lowercase()
        }
        val host = hostNorm(link.host)
        val isIp = host.matches(
            Regex("[0-9.]+"),
        ) || host.contains(':')
        // Unified SNI/Host: only where each is actually used,
        // each defaulting from the other then the address, so
        // sni-only, host-only and both-set spellings of the
        // same routing collapse, while sni=X/host=Y stays
        // distinct from sni=X/host=X.
        val needSni = security in setOf("tls", "reality")
        val needHost = network in setOf(
            "ws", "httpupgrade", "xhttp", "grpc",
        )
        val sniRaw = hostNorm(link.sni)
        val hostRaw = hostNorm(link.hostHeader)
        val sni = if (needSni) {
            sniRaw.ifBlank { hostRaw }
                .ifBlank { if (isIp) "" else host }
        } else {
            ""
        }
        val hostHeader = if (needHost) {
            hostRaw.ifBlank { sniRaw }.ifBlank { host }
        } else {
            ""
        }
        val path = if (network in setOf(
                "ws", "httpupgrade", "xhttp",
            )
        ) {
            decodePath(link.path).ifBlank { "/" }
                .let { if (it.startsWith("/")) it else "/$it" }
        } else {
            ""
        }
        val serviceName = if (network == "grpc") {
            decodePath(link.serviceName)
                .ifBlank { decodePath(link.path) }
                .trim('/')
        } else {
            ""
        }
        val credential = normalizeCredential(link.id)
        val method = when (protocol) {
            "shadowsocks" -> link.method.trim().lowercase()
            "vmess" -> link.method.trim().lowercase()
                .ifBlank { "auto" }
            else -> ""
        }
        // VLESS ML-KEM encryption is a credential-grade
        // requirement, not tuning; blank == "none".
        val encryption = if (protocol == "vless") {
            link.encryption.trim().let {
                if (it.equals("none", true)) "" else it
            }
        } else {
            ""
        }
        val headerType = if (network in setOf("tcp", "kcp")) {
            link.headerType.trim().lowercase()
                .takeIf { it != "none" }.orEmpty()
        } else {
            ""
        }
        val seed = if (network == "kcp") link.seed.trim() else ""
        val obfs = if (protocol == "hysteria") {
            link.obfs.trim().lowercase()
                .takeIf { it != "none" }.orEmpty()
        } else {
            ""
        }
        val parts = listOf(
            protocol, host, link.port.toString(),
            credential, method, encryption,
            link.username.trim(),
            network, security,
            link.flow.trim().lowercase(),
            if (security == "reality") {
                link.publicKey.trim()
            } else {
                ""
            },
            if (security == "reality") {
                link.shortId.trim().lowercase()
            } else {
                ""
            },
            sni, hostHeader, path, serviceName,
            headerType, seed, obfs,
            if (obfs.isNotBlank()) link.obfsPassword else "",
            if (protocol == "vmess") {
                link.alterId.toString()
            } else {
                ""
            },
            // WireGuard peer identity is credential-grade.
            if (protocol == "wireguard") {
                link.wgPeerPublicKey.trim()
            } else {
                ""
            },
            if (protocol == "wireguard") {
                link.wgPreSharedKey.trim()
            } else {
                ""
            },
        )
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("\u0000")
                .toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    /** Host-header ":443"/":80" is the default, not identity. */
    private fun stripDefaultPort(v: String): String = when {
        v.endsWith(":443") -> v.dropLast(4)
        v.endsWith(":80") -> v.dropLast(3)
        else -> v
    }

    /** UUIDs are case-insensitive; passwords are not. */
    private fun normalizeCredential(raw: String): String {
        val v = raw.trim()
        return if (v.matches(
                Regex(
                    "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-" +
                        "[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-" +
                        "[0-9a-fA-F]{12}",
                ),
            )
        ) {
            v.lowercase()
        } else {
            v
        }
    }

    /** Percent-decode a path (never throws, '+' stays '+'). */
    private fun decodePath(raw: String): String {
        var v = raw.trim()
        // Double-encoded paths (%252Fws) spell the same route.
        repeat(2) {
            val decoded = XrayConfig.percentDecode(v)
            if (decoded == v) return v
            v = decoded
        }
        return v
    }

    /** Canonical id of a stored share link / JSON row, or null. */
    fun canonicalIdOfLink(raw: String): String? {
        val text = raw.trim()
        if (text.startsWith("{")) return canonicalIdOfJson(text)
        return (XrayConfig.parseLink(text)
            ?: parseVmessFallback(text))
            ?.let { canonicalId(it) }
    }

    /**
     * Name-free canonical key for an Xray-JSON row (3x-ui
     * JSON subscription): extract only the first supported
     * outbound's identity essentials with the bounded
     * no-org.json parser, so remarks/tag/key order/tuning
     * never split one server into two rows — and JVM unit
     * tests (org.json stub) see the same identity as device.
     */
    fun canonicalIdOfJson(raw: String): String? {
        val root = try {
            XraySubscriptionFormats.JsonParser(raw).parse()
        } catch (_: Exception) {
            null
        } as? Map<*, *> ?: return null
        @Suppress("UNCHECKED_CAST")
        val rootMap = root as Map<String, Any?>
        val outbounds = (rootMap["outbounds"] as? List<*>)
            ?.mapNotNull { it as? Map<*, *> }
            ?: listOf(rootMap)
        for (entry in outbounds) {
            @Suppress("UNCHECKED_CAST")
            val o = entry as Map<String, Any?>
            val protocol = o.str("protocol").lowercase()
            if (protocol !in setOf(
                    "vless", "vmess", "trojan", "shadowsocks",
                    "hysteria", "socks", "socks4", "http",
                    "wireguard",
                )
            ) {
                continue
            }
            val settings = o.map("settings") ?: continue
            val stream = o.map("streamSettings")
            val network = XrayConfig.normalizeNetwork(
                stream?.str("network").orEmpty()
                    .ifBlank { "tcp" },
            )
            val tls = stream?.map("tlsSettings")
            val reality = stream?.map("realitySettings")
            val security = stream?.str("security")
                ?.lowercase()?.ifBlank { null }
                ?: when {
                    reality != null -> "reality"
                    tls != null -> "tls"
                    protocol in setOf("trojan", "hysteria") ->
                        "tls"
                    else -> "none"
                }
            var host = ""
            var port = 0
            var id = ""
            var method = ""
            var flow = ""
            var encryption = ""
            var username = ""
            var alterId = 0
            var wgPeer = ""
            var wgPsk = ""
            when (protocol) {
                "vless", "vmess" -> {
                    val vnext = settings.listMap("vnext")
                    val src = vnext ?: settings
                    host = src.str("address")
                    port = src.int("port", 443)
                    val user = vnext?.listMap("users")
                    id = user?.str("id") ?: src.str("id")
                    flow = user?.str("flow") ?: src.str("flow")
                    method = user?.str("security", "cipher")
                        ?: src.str("security", "cipher")
                    encryption = user?.str("encryption")
                        ?: src.str("encryption")
                    alterId = user?.int("alterId", 0)
                        ?: src.int("alterId", 0)
                }
                "trojan", "shadowsocks", "socks", "socks4",
                "http" -> {
                    val server = settings.listMap("servers")
                    val src = server ?: settings
                    host = src.str("address")
                    port = src.int("port", 443)
                    id = src.str("password", "pass")
                    flow = src.str("flow")
                    method = src.str("method")
                    val user = server?.listMap("users")
                    username = user?.str("user")
                        ?: src.str("user", "username")
                    if (id.isBlank()) {
                        id = user?.str("pass").orEmpty()
                    }
                }
                "wireguard" -> {
                    id = settings.str("secretKey")
                    val peer = settings.listMap("peers")
                        ?: continue
                    wgPeer = peer.str("publicKey")
                    wgPsk = peer.str("preSharedKey")
                    val endpoint = peer.str("endpoint")
                    val colon = endpoint.lastIndexOf(':')
                    if (colon <= 0) continue
                    host = endpoint.substring(0, colon)
                        .trim('[', ']')
                    port = endpoint.substring(colon + 1)
                        .toIntOrNull() ?: continue
                }
                "hysteria" -> {
                    host = settings.str("address")
                    port = settings.int("port", 443)
                    id = stream?.map("hysteriaSettings")
                        ?.str("auth").orEmpty()
                        .ifBlank { settings.str("auth") }
                }
            }
            if (host.isBlank() || port !in 1..65535) continue
            // Salamander obfs rides finalmask.udp in JSON;
            // it is identity, the rest of finalmask is not.
            var obfs = ""
            var obfsPassword = ""
            val masks = stream?.map("finalmask")
                ?.get("udp") as? List<*>
            masks?.forEach { mask ->
                val m = mask as? Map<*, *> ?: return@forEach
                @Suppress("UNCHECKED_CAST")
                val mm = m as Map<String, Any?>
                if (mm.str("type") == "salamander") {
                    obfs = "salamander"
                    obfsPassword = mm.map("settings")
                        ?.str("password").orEmpty()
                }
            }
            val ws = stream?.map("wsSettings")
            val wsHeaders = ws?.map("headers")
            val hostHeader = wsHeaders?.entries
                ?.firstOrNull {
                    it.key.equals("host", true)
                }?.value?.toString()?.trim().orEmpty()
                .ifBlank { ws?.str("host").orEmpty() }
                .ifBlank {
                    stream?.map("httpupgradeSettings")
                        ?.str("host").orEmpty()
                }
                .ifBlank {
                    stream?.map("xhttpSettings")
                        ?.str("host").orEmpty()
                }
                .ifBlank {
                    stream?.map("grpcSettings")
                        ?.str("authority").orEmpty()
                }
            val grpc = stream?.map("grpcSettings")
            val kcp = stream?.map("kcpSettings")
            return canonicalId(
                XrayConfig.Link(
                    protocol = protocol,
                    host = host, port = port, id = id,
                    method = method,
                    network = network,
                    security = security,
                    sni = tls?.str("serverName").orEmpty()
                        .ifBlank {
                            reality?.str("serverName")
                                .orEmpty()
                        },
                    hostHeader = hostHeader,
                    path = ws?.str("path").orEmpty()
                        .ifBlank {
                            stream
                                ?.map("httpupgradeSettings")
                                ?.str("path").orEmpty()
                        }
                        .ifBlank {
                            stream?.map("xhttpSettings")
                                ?.str("path").orEmpty()
                        },
                    serviceName = grpc
                        ?.str("serviceName").orEmpty(),
                    flow = flow,
                    publicKey = reality
                        ?.str("publicKey").orEmpty(),
                    shortId = reality
                        ?.str("shortId").orEmpty(),
                    headerType = stream?.map("tcpSettings")
                        ?.map("header")?.str("type")
                        .orEmpty()
                        .ifBlank {
                            kcp?.map("header")
                                ?.str("type").orEmpty()
                        },
                    seed = kcp?.str("seed").orEmpty(),
                    obfs = obfs,
                    obfsPassword = obfsPassword,
                    encryption = encryption,
                    username = username,
                    alterId = alterId,
                    wgPeerPublicKey = wgPeer,
                    wgPreSharedKey = wgPsk,
                ),
            )
        }
        return null
    }

    private fun Map<String, Any?>.str(
        vararg keys: String,
    ): String {
        for (k in keys) {
            val v = this[k] ?: continue
            val text = when (v) {
                is List<*> -> v.joinToString(",") {
                    it.toString()
                }
                is Double -> if (v == v.toLong().toDouble()) {
                    v.toLong().toString()
                } else {
                    v.toString()
                }
                else -> v.toString()
            }.trim()
            if (text.isNotEmpty() && text != "null") return text
        }
        return ""
    }

    private fun Map<String, Any?>.int(
        key: String,
        default: Int,
    ): Int = str(key).toDoubleOrNull()?.toInt() ?: default

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.map(
        key: String,
    ): Map<String, Any?>? = this[key] as? Map<String, Any?>

    private fun Map<String, Any?>.listMap(
        key: String,
    ): Map<String, Any?>? =
        (this[key] as? List<*>)?.firstOrNull()
            ?.let { it as? Map<*, *> }
            ?.let {
                @Suppress("UNCHECKED_CAST")
                it as Map<String, Any?>
            }

    /**
     * Display labels for a server list: distinct servers
     * sharing one display name stay, suffixed "·2", "·3" in
     * list order (first keeps the plain name). Suffix only —
     * never host/credential, so locked rows leak nothing.
     * Keyed by server id.
     */
    fun displayLabels(servers: List<Server>): Map<String, String> {
        val counts = HashMap<String, Int>()
        val out = LinkedHashMap<String, String>()
        for (server in servers) {
            val base = ServerIdentityParser
                .parse(server.name).displayName
            val key = base.lowercase()
            val n = (counts[key] ?: 0) + 1
            counts[key] = n
            out[server.id] = if (n == 1) base else "$base ·$n"
        }
        return out
    }

    /**
     * Auto-ping decision (pure, unit-tested): ping a
     * subscription on section entry only when it has servers,
     * is not already pinging, and has not auto-pinged yet
     * this section visit. Expand/refresh/add call launchPing
     * directly (fresh values on demand), guarded by the same
     * pinging set.
     */
    fun shouldAutoPing(
        hasServers: Boolean,
        isPinging: Boolean,
        alreadyAutoPinged: Boolean,
    ): Boolean = hasServers && !isPinging && !alreadyAutoPinged

    fun autoPingIds(
        subscriptions: List<Subscription>,
        pingingIds: Set<String>,
        autoPingedIds: Set<String>,
    ): List<String> = subscriptions.filter {
        shouldAutoPing(
            hasServers = it.servers.isNotEmpty(),
            isPinging = it.id in pingingIds,
            alreadyAutoPinged = it.id in autoPingedIds,
        )
    }.map { it.id }

    /**
     * Collapse identical servers (same canonical identity),
     * keeping first-seen order/name, favourite if any copy was
     * favourited, and the best real ping any copy measured.
     * Unparseable stored links fall back to their stored id.
     */
    fun dedupeServers(servers: List<Server>): List<Server> {
        val byKey = LinkedHashMap<String, Server>()
        for (server in servers) {
            val key = canonicalIdOfLink(server.link) ?: server.id
            val kept = byKey[key]
            if (kept == null) {
                byKey[key] = server.copy(id = key)
            } else {
                val pings = listOfNotNull(kept.pingMs, server.pingMs)
                byKey[key] = kept.copy(
                    favourite = kept.favourite || server.favourite,
                    pingMs = pings.filter { it > 0 }.minOrNull()
                        ?: pings.firstOrNull(),
                )
            }
        }
        return byKey.values.toList()
    }

    /** Servers sharing an endpoint share one ping probe. */
    fun pingEndpointKey(server: Server): String =
        if (server.protocol == "hysteria") {
            "${server.host.lowercase()}:443/udp-host"
        } else {
            "${server.host.lowercase()}:${server.port}"
        }

    /**
     * Parse response headers (case-insensitive keys):
     * `subscription-userinfo: upload=…; download=…; total=…;
     * expire=…`, `profile-title` (plain or `base64:…`),
     * `profile-update-interval` (hours).
     */
    fun parseUserInfo(headers: Map<String, String>): UserInfo {
        val lower = headers.entries.associate {
            it.key.lowercase() to it.value
        }
        var upload = 0L; var download = 0L
        var total = 0L; var expire = 0L
        lower["subscription-userinfo"]?.split(";")?.forEach { part ->
            val kv = part.split("=", limit = 2)
            if (kv.size != 2) return@forEach
            val value = kv[1].trim().toLongOrNull() ?: return@forEach
            when (kv[0].trim().lowercase()) {
                "upload" -> upload = value
                "download" -> download = value
                "total" -> total = value
                "expire" -> expire = value
            }
        }
        var title = lower["profile-title"]?.trim().orEmpty()
        if (title.lowercase().startsWith("base64:")) {
            title = try {
                String(
                    Base64.getDecoder().decode(title.substring(7).trim()),
                    Charsets.UTF_8,
                ).trim()
            } catch (_: Exception) {
                ""
            }
        }
        return UserInfo(
            uploadBytes = upload,
            downloadBytes = download,
            totalBytes = total,
            expireEpochSec = expire,
            title = title.take(80),
            updateIntervalHours =
                lower["profile-update-interval"]?.trim()
                    ?.toLongOrNull()?.coerceIn(0, 24 * 30) ?: 0,
        )
    }

    private val BLOCKED_HEADERS = setOf(
        "host", "content-length", "connection", "transfer-encoding",
        "accept-encoding",
    )

    /**
     * Custom headers, one `Name: value` per line. Returns
     * (headers, error). Hop-by-hop / framing headers are
     * rejected so a pasted block cannot corrupt the request.
     */
    fun parseCustomHeaders(
        raw: String,
    ): Pair<Map<String, String>, String?> {
        val out = LinkedHashMap<String, String>()
        for (line in raw.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            val i = t.indexOf(':')
            if (i <= 0) return out to "Header line needs \"Name: value\"."
            val name = t.substring(0, i).trim()
            val value = t.substring(i + 1).trim()
            if (!name.matches(Regex("[A-Za-z0-9-]+"))) {
                return out to "Invalid header name."
            }
            if (name.lowercase() in BLOCKED_HEADERS) {
                return out to "Header \"$name\" is not allowed."
            }
            if (value.any { it == '\r' || it == '\n' }) {
                return out to "Invalid header value."
            }
            out[name] = value
        }
        return out to null
    }

    /** Favourites first, then fastest real ping, dead last. */
    fun sorted(servers: List<Server>): List<Server> =
        servers.sortedWith(
            compareByDescending<Server> { it.favourite }
                .thenBy { pingRank(it.pingMs) }
                .thenBy { it.name.lowercase() },
        )

    private fun pingRank(pingMs: Int?): Int = when {
        pingMs == null -> Int.MAX_VALUE - 1 // unmeasured
        pingMs <= 0 -> Int.MAX_VALUE // measured dead
        else -> pingMs
    }

    /** Lowest real ping; null when nothing measured alive. */
    fun autoFastest(servers: List<Server>): Server? =
        servers.filter { (it.pingMs ?: 0) > 0 }
            .minWithOrNull(
                compareBy<Server> { it.pingMs }
                    .thenByDescending { it.favourite },
            )

    /**
     * Client fallback order (3x-ui balancer/observatory
     * analogue, client-side): favourites with a real ping
     * first (fastest first), then other measured-alive,
     * then unmeasured, dead last. The connect path tries
     * [autoFastest] first; a mid-session failover walks this
     * list — see spec in XRAY-3XUI-AUDIT.md.
     */
    fun fallbackOrder(servers: List<Server>): List<Server> =
        servers.sortedWith(
            compareBy<Server> {
                when {
                    (it.pingMs ?: 0) > 0 && it.favourite -> 0
                    (it.pingMs ?: 0) > 0 -> 1
                    it.pingMs == null -> 2
                    else -> 3
                }
            }.thenBy { pingRank(it.pingMs) }
                .thenBy { it.name.lowercase() },
        )

    /**
     * Merge a fresh fetch into the stored subscription:
     * favourites and last pings survive by stable id, a
     * profile-title names an unnamed subscription, and a
     * profile-update-interval only fills a Manual default the
     * user never changed (explicit choice wins — caller passes
     * [keepInterval] when the user picked one).
     */
    fun merged(
        old: Subscription,
        fetched: FetchResult,
        nowMs: Long,
        keepInterval: Boolean = true,
    ): Subscription {
        val previous = old.servers.associateBy { it.id } +
            old.servers.mapNotNull { prev ->
                canonicalIdOfLink(prev.link)?.let { it to prev }
            }.toMap()
        val servers = dedupeServers(fetched.servers).map { fresh ->
            val prev = previous[fresh.id]
            fresh.copy(
                favourite = prev?.favourite ?: false,
                pingMs = prev?.pingMs,
            )
        }
        val info = fetched.userInfo
        return old.copy(
            name = old.name.ifBlank { info.title }
                .ifBlank { "Subscription" },
            interval = if (!keepInterval &&
                info.updateIntervalHours > 0
            ) {
                RefreshInterval.fromHours(info.updateIntervalHours)
            } else {
                old.interval
            },
            lastRefreshMs = nowMs,
            userInfo = if (info == UserInfo()) old.userInfo else info,
            servers = servers,
            skippedCount = fetched.skipped,
            etag = fetched.etag,
        )
    }

    data class FetchResult(
        val servers: List<Server>,
        val skipped: Int,
        val userInfo: UserInfo,
        val etag: String = "",
        val notModified: Boolean = false,
    )

    sealed class FetchOutcome {
        data class Ok(val result: FetchResult) : FetchOutcome()
        /** Redacted, user-safe message (never contains the URL). */
        data class Failed(val message: String) : FetchOutcome()
    }

    /**
     * Fetch + parse. Blocking; call on IO. Redirects are
     * followed manually (max 3): https may not downgrade to
     * http (except loopback/LAN), and custom headers are
     * dropped on a cross-host redirect so a token header can
     * never leak to a third host. Body capped, gzip handled,
     * ETag revalidation supported. Errors name only the
     * redacted origin.
     */
    fun fetch(
        url: String,
        userAgent: String = "",
        customHeaders: String = "",
        etag: String = "",
    ): FetchOutcome {
        validateUrl(url)?.let { return FetchOutcome.Failed(it) }
        val (headers, headerError) = parseCustomHeaders(customHeaders)
        if (headerError != null) {
            return FetchOutcome.Failed(headerError)
        }
        var current = url.trim()
        var sendHeaders = headers
        repeat(4) { hop ->
            val conn = try {
                (URL(current).openConnection() as HttpURLConnection)
                    .apply {
                        connectTimeout = 10_000
                        readTimeout = 15_000
                        instanceFollowRedirects = false
                        setRequestProperty(
                            "User-Agent",
                            userAgent.trim().ifBlank {
                                DEFAULT_USER_AGENT
                            },
                        )
                        useCaches = false
                        setRequestProperty(
                            "Cache-Control", "no-cache",
                        )
                        setRequestProperty("Accept", "text/plain, */*")
                        setRequestProperty("Accept-Encoding", "gzip")
                        sendHeaders.forEach { (k, v) ->
                            setRequestProperty(k, v)
                        }
                        if (etag.isNotBlank() && hop == 0) {
                            setRequestProperty("If-None-Match", etag)
                        }
                    }
            } catch (_: Exception) {
                return FetchOutcome.Failed(
                    "Could not reach ${redactUrl(current)}.",
                )
            }
            try {
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return FetchOutcome.Ok(
                        FetchResult(
                            emptyList(), 0, UserInfo(),
                            etag = etag, notModified = true,
                        ),
                    )
                }
                if (code in 301..308) {
                    val location = conn.getHeaderField("Location")
                        ?: return FetchOutcome.Failed(
                            "Subscription redirect had no target.",
                        )
                    val next = URI(current).resolve(location).toString()
                    val curUri = URI(current)
                    val nextUri = URI(next)
                    if (curUri.scheme?.lowercase() == "https" &&
                        nextUri.scheme?.lowercase() != "https"
                    ) {
                        return FetchOutcome.Failed(
                            "Subscription redirect was refused " +
                                "(downgrade).",
                        )
                    }
                    if (nextUri.host != null &&
                        isLocalHost(nextUri.host) &&
                        !(curUri.host != null &&
                            isLocalHost(curUri.host))
                    ) {
                        return FetchOutcome.Failed(
                            "Subscription redirect was refused " +
                                "(private address).",
                        )
                    }
                    validateUrl(next)?.let {
                        return FetchOutcome.Failed(
                            "Subscription redirect was refused " +
                                "(not https).",
                        )
                    }
                    if (!sameHost(current, next)) {
                        // Never forward custom (token) headers.
                        sendHeaders = emptyMap()
                    }
                    current = next
                    return@repeat
                }
                if (code !in 200..299) {
                    return FetchOutcome.Failed(
                        "Subscription server answered HTTP $code " +
                            "(${redactUrl(current)}).",
                    )
                }
                val raw = readCapped(conn)
                    ?: return FetchOutcome.Failed(
                        "Subscription is too large.",
                    )
                val parsed = parseBody(String(raw, Charsets.UTF_8))
                if (parsed.servers.isEmpty()) {
                    return FetchOutcome.Failed(
                        "No supported servers in that " +
                            "subscription (${parsed.skipped} " +
                            "unsupported lines).",
                    )
                }
                val responseHeaders = HashMap<String, String>()
                conn.headerFields.forEach { (k, v) ->
                    if (k != null && v.isNotEmpty()) {
                        responseHeaders[k] = v.first()
                    }
                }
                return FetchOutcome.Ok(
                    FetchResult(
                        servers = parsed.servers,
                        skipped = parsed.skipped,
                        userInfo = parseUserInfo(responseHeaders),
                        etag = conn.getHeaderField("ETag").orEmpty(),
                    ),
                )
            } catch (_: SocketTimeoutException) {
                return FetchOutcome.Failed(
                    "Subscription timed out (${redactUrl(current)}).",
                )
            } catch (_: Exception) {
                return FetchOutcome.Failed(
                    "Could not fetch subscription " +
                        "(${redactUrl(current)}).",
                )
            } finally {
                conn.disconnect()
            }
        }
        return FetchOutcome.Failed("Too many subscription redirects.")
    }

    private fun sameHost(a: String, b: String): Boolean = try {
        URI(a).host?.lowercase() == URI(b).host?.lowercase()
    } catch (_: Exception) {
        false
    }

    private fun readCapped(conn: HttpURLConnection): ByteArray? {
        val stream = if (
            conn.contentEncoding?.contains("gzip", true) == true
        ) {
            GZIPInputStream(conn.inputStream)
        } else {
            conn.inputStream
        }
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > MAX_BODY_BYTES) return null
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }

    /**
     * Real TCP-connect RTT to the server port (median of up to
     * 2 samples), -1 when dead. Hysteria2 is UDP: probe TCP 443
     * on the same host and count a refusal as host RTT (tcping
     * semantics, same as DefaultServers UDP fallback) — the
     * value is labelled a host ping in UI, never invented.
     * Blocking; call on IO.
     */
    fun pingMs(server: Server): Int {
        val address = try {
            val all = InetAddress.getAllByName(server.host)
            all.firstOrNull { it is Inet4Address } ?: all.firstOrNull()
        } catch (_: Exception) {
            null
        } ?: return -1
        val udpOnly = server.protocol == "hysteria"
        val port = if (udpOnly) 443 else server.port
        val samples = ArrayList<Int>()
        repeat(2) { attempt ->
            val started = System.nanoTime()
            try {
                Socket().use {
                    it.connect(
                        InetSocketAddress(address, port),
                        if (attempt == 0) 1_500 else 1_000,
                    )
                }
                samples += elapsedMs(started)
            } catch (_: ConnectException) {
                if (udpOnly) {
                    samples += elapsedMs(started)
                } else if (samples.isEmpty()) {
                    return -1
                }
            } catch (_: Exception) {
                if (samples.isEmpty()) return -1
            }
        }
        return if (samples.isEmpty()) {
            -1
        } else {
            samples.sorted()[samples.size / 2]
        }
    }

    private fun elapsedMs(startedNanos: Long): Int =
        ((System.nanoTime() - startedNanos) / 1_000_000)
            .toInt().coerceAtLeast(1)

    /** Decode a fragment name safely (display only). */
    fun decodeName(raw: String): String = try {
        URLDecoder.decode(raw, "UTF-8")
    } catch (_: Exception) {
        raw
    }
}
