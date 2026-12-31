package com.trigco.nitrogen.core


import com.trigco.nitrogen.model.TunnelProfile
import org.json.JSONArray
import org.json.JSONObject

/**
 * Xray share-link parsing + structured profile for Go StartXray.
 *
 * Protocols: VLESS, VMess (base64-JSON and URI forms), Trojan,
 * Shadowsocks (incl. 2022 methods via ss:// link), Hysteria2
 * (hysteria2:// / hy2://, Xray hysteria outbound) and SOCKS
 * (socks:// / socks5:// — parsed into structured fields, but
 * rejected by [validate]: the Go generated-config schema has no
 * socks outbound yet, and mapping it onto freedom+combo would
 * leak UDP direct). Transports: tcp/raw, ws, grpc, xhttp,
 * httpupgrade, kcp; security: none/tls/reality.
 *
 * Parsing is deliberately tolerant because panels emit many
 * dialects of the same link and a strict java.net.URI parse
 * silently dropped whole links (underscore hostnames, unencoded
 * spaces in the #name, uppercase scheme/keys, &amp; separators,
 * query after the fragment, invalid % sequences). Authority,
 * query and fragment are therefore split by hand, keys are
 * matched case-insensitively with their known aliases
 * (sni/peer/serverName, host/authority, fp/fingerprint,
 * pbk/publicKey, pcs/pinSHA256/pinnedPeerCertSha256,
 * vcn/verifyPeerCertByName, serviceName, mode, encryption…),
 * and percent-decoding never throws and keeps '+' literal.
 *
 * Defaults are filled into the returned [Link] itself so the UI
 * override fields (SNI / WS Host / WS Path / cert pin) show the
 * effective values, not blanks: WS-family host defaults to the
 * SNI then the address, TLS/Reality SNI defaults to the WS host
 * then a hostname address, WS-family path defaults to "/",
 * gRPC serviceName/path mirror each other, and a parseable cert
 * pin is stored as canonical lowercase hex. Without the host/SNI
 * defaults a CDN-fronted WS link dialled with the address as
 * Host/SNI and connected with 0 B/s.
 *
 * GENERATED CONFIG ONLY (Go Option A, vaydns-xwg/mobile/xray.go):
 * StartXray takes the structured profile built by
 * [structuredProfileJson], never raw Xray JSON — Go rejects
 * inbounds/outbounds/routing/... and unknown fields, generates
 * the config itself (SOCKS inbound 127.0.0.1:1080), and
 * translates legacy allowInsecure to pin/verify. A pasted JSON
 * config here contributes only its first supported outbound's
 * fields. Combo rides the Go pre-dialer (comboVia predialer,
 * no 1082 relay listener); Xray-over-DNS is a combo socks5
 * pre-dialer to the DNS engine's distinct SOCKS 127.0.0.1:1081
 * (service starts that transport first). TLS/WS/Reality stay
 * end-to-end inside Xray.
 *
 * Secrets (UUID/password) never reach logs: summaries expose only
 * protocol + transport + security.
 */
object XrayConfig {

    data class Link(
        val protocol: String, // vless|vmess|trojan|shadowsocks|hysteria|socks
        val host: String,
        val port: Int,
        val id: String = "", // uuid or password
        val method: String = "", // shadowsocks cipher / vmess security
        val network: String = "tcp",
        val security: String = "none", // none|tls|reality
        val sni: String = "",
        val hostHeader: String = "",
        val path: String = "",
        val serviceName: String = "",
        val flow: String = "",
        val fingerprint: String = "",
        val publicKey: String = "", // reality pbk
        val shortId: String = "",
        val spiderX: String = "",
        val alpn: String = "",
        val headerType: String = "",
        val seed: String = "",
        val mode: String = "", // xhttp mode / grpc mode
        val name: String = "",
        /** TLS cert pin from link/JSON, canonical lowercase hex
         *  (comma-separated for several) when parseable;
         *  "" = system verify. A malformed pin is kept raw so
         *  [validate] can reject it plainly instead of the pin
         *  being silently dropped at connect time. */
        val pinnedPeerCertSha256: String = "",
        val verifyPeerCertByName: String = "",
        /** Legacy insecure=1 / allowInsecure:true from the
         *  source link/JSON. Never a UI toggle: Go translates
         *  it to pin/verify (see structuredProfileJson). */
        val allowInsecureLegacy: Boolean = false,
        /** Hysteria2 obfs: "" or "salamander" only. */
        val obfs: String = "",
        val obfsPassword: String = "",
        /** VLESS encryption ("none" or an ML-KEM value); for
         *  VMess URI links this mirrors the cipher. Carried
         *  into the structured profile — hardcoding "none"
         *  broke servers that require VLESS encryption. */
        val encryption: String = "",
        /** SOCKS username (id holds the password). */
        val username: String = "",
        /** VMess alterId; Xray is AEAD-only, kept for display. */
        val alterId: Int = 0,
        /** ECH config list (ech=). Parsed for display; the Go
         *  schema has no field for it yet, so it is not emitted
         *  (connection still works, SNI stays visible). */
        val echConfigList: String = "",
        /** XHTTP extra JSON (extra=). Parsed for display; the
         *  Go schema has no field for it yet, so it is not
         *  emitted. */
        val extra: String = "",
        /** Hysteria2 port-hopping range (mport / host:20000-30000);
         *  "" = single port. [validate] rejects it plainly —
         *  the Go schema carries one port only. */
        val portHopping: String = "",
    ) {
        val summary: String
            get() = buildString {
                append(protocol.uppercase())
                append(" · ").append(network.uppercase())
                if (security != "none") append(" · ").append(security.uppercase())
            }
    }

    private val SCHEMES = listOf(
        "vless://", "vmess://", "trojan://", "ss://",
        "hysteria2://", "hy2://", "socks5h://", "socks5://",
        "socks4://", "socks://",
    )

    /** First link token of pasted text: trims wrapping quotes /
     *  backticks and line-wrap whitespace, unescapes &amp;. */
    private fun clean(raw: String): String {
        var t = raw.trim()
            .trim('`', '"', '\'', '<', '>')
            .trim()
        // A link pasted with prose around it: start at the
        // scheme. Never when the text already starts with one —
        // "vless://"/"vmess://" contain "ss://" at index 3/4.
        val lower = t.lowercase()
        if (SCHEMES.none { lower.startsWith(it) }) {
            val at = SCHEMES.map { lower.indexOf(it) }
                .filter { it > 0 }.minOrNull()
            if (at != null) t = t.substring(at)
        }
        return t.replace("&amp;", "&", ignoreCase = true)
            .replace("\r", "").replace("\n", "")
            .replace("\t", "")
    }

    fun looksLikeLink(text: String): Boolean {
        val l = clean(text).lowercase()
        return SCHEMES.any { l.startsWith(it) }
    }

    fun looksLikeJson(text: String): Boolean {
        val t = text.trim()
        return t.startsWith("{") &&
            (t.contains("\"outbounds\"") ||
                (t.contains("\"protocol\"") &&
                    t.contains("\"settings\"")))
    }

    /** Parse a share link or a JSON config, whichever it is. */
    fun parseAny(raw: String): Link? =
        if (looksLikeJson(raw)) parseJsonLink(raw)
        else parseLink(raw)

    /** Parse a share link; null when malformed (never guess). */
    fun parseLink(raw: String): Link? {
        val text = clean(raw)
        val lower = text.lowercase()
        return try {
            when {
                lower.startsWith("vless://") ->
                    parseVlessTrojan(text, "vless")
                lower.startsWith("trojan://") ->
                    parseVlessTrojan(text, "trojan")
                lower.startsWith("vmess://") -> parseVmess(text)
                lower.startsWith("ss://") -> parseShadowsocks(text)
                lower.startsWith("hysteria2://") ||
                    lower.startsWith("hy2://") ->
                    parseHysteria2(text)
                lower.startsWith("socks") -> parseSocks(text)
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---- tolerant decoding helpers --------------------------------

    /** Percent-decode that never throws: valid %XX sequences
     *  decode as UTF-8, a stray '%' stays literal, and '+'
     *  stays '+' (URLDecoder would turn a path's '+' into a
     *  space and throw on "%zz", dropping the whole link). */
    fun percentDecode(s: String): String {
        if (!s.contains('%')) return s
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3)
                val v = hex.toIntOrNull(16)
                if (v != null) {
                    bytes.write(v)
                    i += 3
                    continue
                }
            }
            bytes.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    /** Base64 in any panel dialect: standard or URL-safe,
     *  padded or not, wrapped with whitespace. Null on failure. */
    private fun base64Decode(s: String): String? {
        val t = s.filter { !it.isWhitespace() }
            .replace('-', '+').replace('_', '/')
        if (t.isEmpty()) return null
        val padded = t + "=".repeat((4 - t.length % 4) % 4)
        return try {
            String(
                java.util.Base64.getDecoder().decode(padded),
                Charsets.UTF_8,
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Query params with lowercased, percent-decoded keys.
     *  First non-blank value wins for duplicated keys; a bare
     *  flag (no '=') is kept as "true". */
    private fun parseQuery(raw: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        raw.split("&").forEach { part ->
            if (part.isBlank()) return@forEach
            val i = part.indexOf('=')
            val key = percentDecode(
                if (i >= 0) part.substring(0, i) else part,
            ).trim().lowercase()
            if (key.isEmpty()) return@forEach
            val value = if (i >= 0) {
                percentDecode(part.substring(i + 1))
            } else {
                "true"
            }
            val existing = out[key]
            if (existing.isNullOrBlank() && value.isNotBlank()) {
                out[key] = value
            } else if (existing == null) {
                out[key] = value
            }
        }
        return out
    }

    /** Split a fragment into (name, query): "#name?k=v",
     *  "#name&k=v" (params appended after the name, a common
     *  panel/copy artefact) or a plain "#name". */
    private fun splitFragment(frag: String): Pair<String, String> {
        val fq = frag.indexOf('?')
        if (fq >= 0) {
            return frag.substring(0, fq) to frag.substring(fq + 1)
        }
        val amp = Regex("&[A-Za-z][A-Za-z0-9_-]*=")
            .find(frag)?.range?.first
        if (amp != null) {
            return frag.substring(0, amp) to
                frag.substring(amp + 1)
        }
        return frag to ""
    }

    private class Parts(
        val userInfo: String?,
        val host: String,
        val port: Int,
        val portHopping: String,
        /** URL path before '?' (some links put the WS path
         *  here instead of in path=). */
        val urlPath: String,
        val params: Map<String, String>,
        val name: String,
    )

    /**
     * Split scheme://[userinfo@]host[:port][/path][?query][#name]
     * by hand. Also recovers a query placed after the fragment
     * (#name?type=ws&security=tls&sni=…), which java.net.URI
     * hides inside the fragment so every param was lost.
     * Returns null when there is no usable host.
     */
    private fun splitLink(text: String, defaultPort: Int): Parts? {
        val schemeEnd = text.indexOf("://")
        if (schemeEnd < 0) return null
        var rest = text.substring(schemeEnd + 3)

        var name = ""
        var fragQuery = ""
        val hash = rest.indexOf('#')
        if (hash >= 0) {
            val frag = rest.substring(hash + 1)
            rest = rest.substring(0, hash)
            val (n, fq) = splitFragment(frag)
            name = n
            fragQuery = fq
        }
        var query = ""
        val qm = rest.indexOf('?')
        if (qm >= 0) {
            query = rest.substring(qm + 1)
            rest = rest.substring(0, qm)
        }
        // Explicit query wins; fragment query fills the gaps.
        val params = parseQuery(fragQuery).toMutableMap()
        params.putAll(parseQuery(query))

        var urlPath = ""
        val slash = rest.indexOf('/')
        if (slash >= 0) {
            urlPath = percentDecode(rest.substring(slash))
            rest = rest.substring(0, slash)
        }
        var userInfo: String? = null
        var hostPort = rest
        val at = rest.lastIndexOf('@')
        if (at >= 0) {
            userInfo = rest.substring(0, at)
            hostPort = rest.substring(at + 1)
        }
        val (host, port, hopping) =
            splitHostPort(hostPort, defaultPort) ?: return null
        return Parts(
            userInfo, host, port, hopping, urlPath, params,
            percentDecode(name).trim(),
        )
    }

    /** host[:port] with IPv6 brackets, underscore hostnames
     *  (java.net.URI returns a null host for those) and
     *  hysteria2 port ranges. Null when no host. */
    private fun splitHostPort(
        hostPort: String,
        defaultPort: Int,
    ): Triple<String, Int, String>? {
        val hp = hostPort.trim()
        if (hp.isEmpty()) return null
        var host: String
        var portPart = ""
        if (hp.startsWith("[")) {
            val close = hp.indexOf(']')
            if (close < 0) return null
            host = hp.substring(1, close)
            val tail = hp.substring(close + 1)
            if (tail.startsWith(":")) portPart = tail.substring(1)
        } else {
            val colon = hp.lastIndexOf(':')
            val tail = if (colon >= 0) hp.substring(colon + 1) else ""
            // A port tail is digits, optionally a range/list.
            if (colon > 0 && tail.isNotEmpty() &&
                tail.all { it.isDigit() || it == '-' || it == ',' }
            ) {
                host = hp.substring(0, colon)
                portPart = tail
            } else {
                host = hp // bare hostname or unbracketed IPv6
            }
        }
        host = percentDecode(host).trim().trimEnd('.')
        if (host.isBlank()) return null
        var hopping = ""
        var port = defaultPort
        if (portPart.isNotEmpty()) {
            if (portPart.contains('-') || portPart.contains(',')) {
                hopping = portPart
            }
            port = portPart.takeWhile { it.isDigit() }
                .toIntOrNull() ?: return null
        }
        if (port !in 1..65535) return null
        return Triple(host, port, hopping)
    }

    // ---- param aliases ---------------------------------------------

    private fun Map<String, String>.first(vararg keys: String): String {
        for (k in keys) {
            val v = this[k]
            if (!v.isNullOrBlank()) return v.trim()
        }
        return ""
    }

    private fun Map<String, String>.flag(vararg keys: String): Boolean =
        keys.any {
            val v = this[it]?.trim()?.lowercase()
            v == "1" || v == "true" || v == "yes"
        }

    private fun normalizeSecurity(raw: String, fallback: String): String =
        when (raw.trim().lowercase()) {
            "tls", "xtls" -> "tls"
            "reality" -> "reality"
            "none", "" -> fallback
            else -> raw.trim().lowercase()
        }

    /** First entry of a comma list (host/sni lists), with any
     *  scheme, path or port stripped for SNI use. */
    private fun firstHost(raw: String, stripPort: Boolean): String {
        var h = raw.substringBefore(',').trim()
        h = h.removePrefix("https://").removePrefix("http://")
        h = h.substringBefore('/')
        if (stripPort && !h.startsWith("[")) {
            val colon = h.lastIndexOf(':')
            if (colon > 0 &&
                h.substring(colon + 1).all { it.isDigit() }
            ) {
                h = h.substring(0, colon)
            }
        }
        return h.trim().trimEnd('.')
    }

    private fun isIp(host: String): Boolean =
        host.contains(':') ||
            host.all { it.isDigit() || it == '.' }

    /**
     * Fill effective defaults into a parsed link (see class
     * doc): SNI/WS-host/path/serviceName mirroring and pin
     * canonicalisation, so UI fields and the structured
     * profile carry the same values the server expects.
     */
    private fun withDefaults(link: Link): Link {
        var security = link.security.lowercase()
        if (security == "none" && link.publicKey.isNotBlank()) {
            security = "reality"
        }
        val network = normalizeNetwork(link.network)
        var sni = firstHost(link.sni, stripPort = true)
        var hostHeader = firstHost(link.hostHeader, stripPort = false)
        if (sni.isBlank() && security in setOf("tls", "reality")) {
            sni = when {
                hostHeader.isNotBlank() ->
                    firstHost(hostHeader, stripPort = true)
                !isIp(link.host) -> link.host
                else -> ""
            }
        }
        val wsFamily = network in setOf(
            "ws", "httpupgrade", "xhttp", "grpc",
        )
        if (hostHeader.isBlank() && wsFamily) {
            hostHeader = sni.ifBlank { link.host }
        }
        var path = link.path.trim()
        var serviceName = link.serviceName.trim().trim('/')
        if (network == "grpc") {
            if (serviceName.isBlank() && path.isNotBlank()) {
                serviceName = path.trim('/')
            }
            if (path.isBlank() && serviceName.isNotBlank()) {
                path = "/$serviceName"
            }
        } else if (network in setOf("ws", "httpupgrade", "xhttp")) {
            if (path.isBlank()) path = "/"
            if (!path.startsWith("/")) path = "/$path"
        }
        val pin = link.pinnedPeerCertSha256.trim()
        return link.copy(
            network = network,
            security = security,
            sni = sni,
            hostHeader = hostHeader,
            path = path,
            serviceName = serviceName,
            alpn = link.alpn.split(',', ' ', ';')
                .map { it.trim() }.filter { it.isNotEmpty() }
                .joinToString(","),
            fingerprint = link.fingerprint.trim().lowercase(),
            pinnedPeerCertSha256 =
                if (pin.isEmpty()) "" else normalizePins(pin) ?: pin,
            verifyPeerCertByName =
                firstHost(link.verifyPeerCertByName, stripPort = true),
        )
    }

    /** Shared stream params for vless/trojan/vmess-URI/ss/hy2. */
    private fun streamLink(
        protocol: String,
        parts: Parts,
        id: String,
        defaultSecurity: String,
        method: String = "",
        encryption: String = "",
        username: String = "",
    ): Link {
        val p = parts.params
        val network = normalizeNetwork(
            p.first("type", "network", "transport", "net")
                .ifBlank { "tcp" },
        )
        val security = normalizeSecurity(
            p.first("security").ifBlank {
                when {
                    p.flag("tls") -> "tls"
                    p.first("tls").lowercase() == "tls" -> "tls"
                    else -> ""
                }
            },
            defaultSecurity,
        )
        return withDefaults(
            Link(
                protocol = protocol,
                host = parts.host,
                port = parts.port,
                id = id,
                method = method,
                network = network,
                security = security,
                sni = p.first(
                    "sni", "peer", "servername", "tlsservername",
                ),
                hostHeader = p.first(
                    "host", "authority", "wshost", "hostheader",
                ),
                path = p.first("path", "wspath").ifBlank {
                    // WS path given as the URL path itself.
                    if (network in setOf(
                            "ws", "httpupgrade", "xhttp",
                        ) && parts.urlPath.length > 1
                    ) {
                        parts.urlPath
                    } else {
                        ""
                    }
                },
                serviceName = p.first(
                    "servicename", "service_name", "grpcservicename",
                ),
                flow = p.first("flow"),
                fingerprint = p.first(
                    "fp", "fingerprint", "utlsfingerprint",
                ),
                publicKey = p.first("pbk", "publickey"),
                shortId = p.first("sid", "shortid"),
                spiderX = p.first("spx", "spiderx"),
                alpn = p.first("alpn"),
                headerType = p.first("headertype", "header_type"),
                seed = p.first("seed"),
                mode = p.first("mode"),
                name = parts.name,
                pinnedPeerCertSha256 = p.first(
                    "pcs", "pinsha256", "pinnedpeercertsha256",
                    "certpin", "pin",
                ),
                verifyPeerCertByName = p.first(
                    "vcn", "verifypeercertbyname",
                ),
                allowInsecureLegacy = p.flag(
                    "allowinsecure", "insecure",
                    "skip-cert-verify", "skipcertverify",
                    "allow_insecure",
                ),
                encryption = encryption.ifBlank {
                    p.first("encryption")
                },
                username = username,
                echConfigList = p.first("ech", "echconfiglist"),
                extra = p.first("extra"),
                portHopping = parts.portHopping.ifBlank {
                    p.first("mport")
                },
            ),
        )
    }

    private fun parseVlessTrojan(text: String, protocol: String): Link? {
        val parts = splitLink(text, 443) ?: return null
        val id = percentDecode(parts.userInfo ?: return null).trim()
        if (id.isBlank()) return null
        return streamLink(
            protocol, parts, id,
            defaultSecurity = if (protocol == "trojan") {
                "tls"
            } else {
                "none"
            },
            encryption = if (protocol == "vless") {
                parts.params.first("encryption").ifBlank { "none" }
            } else {
                ""
            },
        )
    }

    private fun parseVmess(text: String): Link? {
        val rest = text.substring(text.indexOf("://") + 3)
        // URI form: vmess://uuid@host:port?params#name
        val authority = rest.substringBefore('?').substringBefore('#')
        if (authority.contains('@')) {
            val parts = splitLink(text, 443) ?: return null
            val id = percentDecode(parts.userInfo ?: return null)
                .trim()
            if (id.isBlank()) return null
            val cipher = parts.params.first(
                "encryption", "scy", "cipher",
            ).ifBlank { "auto" }
            return streamLink(
                "vmess", parts, id,
                defaultSecurity = "none",
                method = cipher,
                encryption = cipher,
            )
        }
        // Base64-JSON form, optionally with #name / ?query tail.
        val b64 = rest.substringBefore('#').substringBefore('?')
        val json = base64Decode(b64) ?: return null
        val o = try {
            JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        val host = o.optString("add").trim().ifBlank { return null }
        val id = o.optString("id").trim().ifBlank { return null }
        val port = when (val v = o.opt("port")) {
            is Number -> v.toInt()
            else -> o.optString("port").toIntOrNull() ?: 443
        }
        if (port !in 1..65535) return null
        val network = normalizeNetwork(o.optString("net", "tcp"))
        val tlsRaw = o.opt("tls")
        val tls = tlsRaw == true ||
            tlsRaw?.toString()?.lowercase() in setOf("tls", "1", "true")
        // "security" is the cipher in some dialects, TLS in others.
        val secField = o.optString("security").lowercase()
        val cipher = o.optString("scy").ifBlank {
            if (secField in setOf(
                    "auto", "aes-128-gcm", "chacha20-poly1305",
                    "none", "zero",
                )
            ) {
                secField
            } else {
                "auto"
            }
        }
        val name = o.optString("ps").ifBlank {
            percentDecode(
                rest.substringAfter('#', "")
                    .substringBefore('?'),
            ).trim()
        }
        return withDefaults(
            Link(
                protocol = "vmess", host = host, port = port,
                id = id,
                method = cipher,
                network = network,
                security = if (tls || secField == "tls") {
                    "tls"
                } else {
                    "none"
                },
                sni = o.optString("sni")
                    .ifBlank { o.optString("peer") },
                hostHeader = o.optString("host"),
                path = o.optString("path"),
                serviceName = if (network == "grpc") {
                    o.optString("path")
                } else {
                    ""
                },
                fingerprint = o.optString("fp")
                    .ifBlank { o.optString("fingerprint") },
                alpn = o.optString("alpn"),
                headerType = o.optString("type")
                    .takeIf { it != "none" } ?: "",
                name = name,
                pinnedPeerCertSha256 = o.optString("pcs")
                    .ifBlank { o.optString("pinSHA256") },
                allowInsecureLegacy =
                    o.optBoolean("allowInsecure", false) ||
                        o.optString("allowInsecure") == "1",
                encryption = cipher,
                alterId = when (val v = o.opt("aid")) {
                    is Number -> v.toInt()
                    else -> o.optString("aid").toIntOrNull() ?: 0
                },
            ),
        )
    }

    private fun parseShadowsocks(text: String): Link? {
        // Fragment/query first (incl. query after fragment),
        // then SIP002 vs legacy authority shapes.
        var rest = text.substring(text.indexOf("://") + 3)
        var name = ""
        var fragQuery = ""
        val hash = rest.indexOf('#')
        if (hash >= 0) {
            val frag = rest.substring(hash + 1)
            rest = rest.substring(0, hash)
            val (n, fq) = splitFragment(frag)
            name = n
            fragQuery = fq
        }
        var query = ""
        val qm = rest.indexOf('?')
        if (qm >= 0) {
            query = rest.substring(qm + 1)
            rest = rest.substring(0, qm)
        }
        val params = parseQuery(fragQuery).toMutableMap()
        params.putAll(parseQuery(query))

        val authority = rest.substringBefore('/')
        val urlPath = rest.substringAfter('/', "")
            .let { if (it.isEmpty()) "" else "/$it" }
        val method: String
        val password: String
        val host: String
        val port: Int
        if (authority.contains('@')) {
            // SIP002: base64(method:password)@host:port, or
            // plain method:percent-encoded-password@host:port
            // (2022 methods use the plain form).
            val userInfo = authority.substringBeforeLast('@')
            val hostPort = authority.substringAfterLast('@')
            val decoded = if (userInfo.contains(':')) {
                percentDecode(userInfo)
            } else {
                base64Decode(percentDecode(userInfo))
                    ?: return null
            }
            method = decoded.substringBefore(':').trim()
                .ifBlank { return null }
            password = decoded.substringAfter(':', "")
                .ifBlank { return null }
            val hp = splitHostPort(hostPort, 8388) ?: return null
            host = hp.first
            port = hp.second
        } else {
            // Legacy: base64(method:password@host:port)
            val all = base64Decode(percentDecode(authority))
                ?: return null
            val creds = all.substringBeforeLast('@')
            val hostPort = all.substringAfterLast('@')
            method = creds.substringBefore(':').trim()
                .ifBlank { return null }
            password = creds.substringAfter(':', "")
                .ifBlank { return null }
            val hp = splitHostPort(hostPort, 8388) ?: return null
            host = hp.first
            port = hp.second
        }

        // Generic stream params (ss over ws/tls panels) plus
        // the SIP003 plugin form (v2ray-plugin/xray-plugin).
        val parts = Parts(
            null, host, port, "", percentDecode(urlPath),
            params, percentDecode(name).trim(),
        )
        var link = streamLink(
            "shadowsocks", parts, password,
            defaultSecurity = "none", method = method,
        )
        params["plugin"]?.let { plugin ->
            val pluginParams = plugin.split(';')
                .map { it.trim() }
            val pluginName = pluginParams.firstOrNull()
                ?.lowercase().orEmpty()
            var network = link.network
            var path = link.path
            var hostHeader = link.hostHeader
            var security = link.security
            var headerType = link.headerType
            var sni = link.sni
            pluginParams.drop(1).forEach { kv ->
                val k = kv.substringBefore('=').lowercase()
                val v = kv.substringAfter('=', "")
                when (k) {
                    "path" -> if (v.isNotBlank()) path = v
                    "host", "obfs-host" ->
                        if (v.isNotBlank()) hostHeader = v
                    "tls" -> security = "tls"
                    "mode" -> if (v.lowercase() == "websocket") {
                        network = "ws"
                    }
                    "obfs" -> headerType = "obfs-$v"
                    "sni" -> if (v.isNotBlank()) sni = v
                }
            }
            if (pluginName.contains("v2ray-plugin") ||
                pluginName.contains("xray-plugin")
            ) {
                if (network == "tcp") network = "ws"
            } else if (pluginName.isNotBlank() &&
                headerType.isBlank()
            ) {
                // e.g. obfs-local: no Go schema field, so
                // validate() rejects it plainly via headerType.
                headerType = pluginName
            }
            link = withDefaults(
                link.copy(
                    network = network, path = path,
                    hostHeader = hostHeader, security = security,
                    headerType = headerType, sni = sni,
                ),
            )
        }
        return link
    }

    /**
     * hysteria2://auth@host[:port]/?sni=&pinSHA256=&obfs=
     * salamander&obfs-password=#name (hy2:// alias). insecure=1
     * is parsed as legacy (Go translates it to pin/verify,
     * verification stays on). Port-hopping ranges parse into
     * [Link.portHopping] and are rejected by [validate].
     */
    private fun parseHysteria2(text: String): Link? {
        val parts = splitLink(text, 443) ?: return null
        val auth = percentDecode(parts.userInfo ?: return null)
            .trim()
        if (auth.isBlank()) return null
        val link = streamLink(
            "hysteria", parts, auth, defaultSecurity = "tls",
        )
        return withDefaults(
            link.copy(
                network = "hysteria",
                security = "tls",
                obfs = parts.params.first("obfs").lowercase(),
                obfsPassword = parts.params.first(
                    "obfs-password", "obfspassword",
                ),
            ),
        )
    }

    /**
     * socks://[user:pass@]host:port#name (socks5/socks5h/socks4
     * aliases; userinfo may also be base64(user:pass)). Parsed
     * into structured fields; [validate] rejects it plainly
     * until the Go schema grows a socks outbound.
     */
    private fun parseSocks(text: String): Link? {
        val parts = splitLink(text, 1080) ?: return null
        var username = ""
        var password = ""
        val userInfo = parts.userInfo
        if (!userInfo.isNullOrBlank()) {
            val decoded = if (userInfo.contains(':')) {
                percentDecode(userInfo)
            } else {
                base64Decode(percentDecode(userInfo))
                    ?: percentDecode(userInfo)
            }
            username = decoded.substringBefore(':')
            password = decoded.substringAfter(':', "")
        }
        return Link(
            protocol = "socks", host = parts.host,
            port = parts.port, id = password,
            network = "tcp", security = "none",
            name = parts.name, username = username,
        )
    }

    fun normalizeNetwork(n: String): String = when (n.trim().lowercase()) {
        "raw", "tcp" -> "tcp"
        "ws", "websocket" -> "ws"
        "grpc" -> "grpc"
        "xhttp", "splithttp" -> "xhttp"
        "httpupgrade" -> "httpupgrade"
        "kcp", "mkcp" -> "kcp"
        "h2", "http" -> "xhttp" // legacy h2 transport removed upstream
        else -> n.trim().lowercase()
    }

    /**
     * Validation error or null. Locked profiles validate the same.
     * Generated-config only: a pasted JSON config is never
     * passed through — its first supported outbound is extracted
     * into the structured Go profile and Go generates the
     * runtime config (SOCKS 1080, TLS verification always on).
     * Legacy allowInsecure / insecure=1 is translated by Go to
     * pin/verify, never honoured as insecure. Fields the Go
     * structured schema cannot express (socks outbound,
     * salamander obfs, kcp seed/header, tcp http header,
     * hysteria2 port hopping, unknown transport/security) fail
     * here plainly instead of connecting with 0 B/s.
     */
    fun validate(profile: TunnelProfile): String? {
        val cfg = profile.xrayConfig.trim()
        if (cfg.isBlank()) return "Paste an Xray link (vless://, vmess://, trojan://, ss://, hysteria2://) or JSON config."
        val link = parseAny(cfg)
            ?: return if (looksLikeJson(cfg)) {
                "JSON config has no supported outbound " +
                    "(vless/vmess/trojan/shadowsocks/hysteria)."
            } else {
                "Link could not be parsed — check protocol, host and port."
            }
        if (link.port !in 1..65535) return "Port must be 1–65535."
        if (link.protocol == "socks")
            return "SOCKS links are not supported by the " +
                "generated-config engine yet."
        if (link.network !in setOf(
                "tcp", "ws", "grpc", "xhttp", "httpupgrade",
                "kcp", "hysteria",
            )
        ) {
            return "Transport '${link.network}' is not " +
                "supported by the generated-config engine yet."
        }
        if (link.security !in setOf("none", "tls", "reality"))
            return "Security '${link.security}' is not supported."
        if (link.security == "reality" && link.publicKey.isBlank())
            return "Reality needs a public key (pbk)."
        if (link.portHopping.isNotBlank())
            return "Hysteria2 port hopping (${link.portHopping}) " +
                "is not supported by the generated-config " +
                "engine yet — use a single port."
        if (link.obfs.isNotEmpty())
            return "Hysteria2 obfs '${link.obfs}' is not supported " +
                "by the generated-config engine yet."
        if (link.seed.isNotBlank() ||
            (link.headerType.isNotBlank() &&
                link.headerType != "none" &&
                link.network in setOf("tcp", "kcp"))
        ) {
            return "Transport header/seed options are not " +
                "supported by the generated-config engine yet."
        }
        val combo = profile.xrayCombo.trim().lowercase()
        val hasCombo = combo.isNotEmpty() && combo != "direct"
        if (hasCombo && profile.xrayOverDns)
            return "Choose either a combination or Xray over " +
                "DNS — both cannot chain at once."
        if ((hasCombo || profile.xrayOverDns) &&
            link.network in setOf("hysteria", "kcp")
        ) {
            return "Combination / Xray over DNS needs a TCP " +
                "transport (not ${link.network.uppercase()})."
        }
        if (hasCombo && combo != "ws-payload" &&
            combo != "payload" &&
            (profile.xrayProxyHost.isBlank() ||
                profile.xrayProxyPort !in 1..65535)
        ) {
            return "Combination needs a proxy host and port."
        }
        if (profile.xrayOverDns &&
            (profile.domain.isBlank() ||
                profile.publicKey.isBlank())
        ) {
            return "Xray over DNS needs the DNS tunnel domain " +
                "and public key in this profile (import a .nit " +
                "carrying both, or turn it off)."
        }
        val pin = profile.xrayPinnedPeerCertSha256
            .ifBlank { link.pinnedPeerCertSha256 }
        if (pin.isNotBlank() && normalizePins(pin) == null)
            return "Certificate pin must be a SHA-256 fingerprint (64 hex or base64)."
        return null
    }

    /** Comma/semicolon/pipe-separated pins (Go schema takes
     *  comma-separated hex) as a hex list, or null. */
    fun normalizePins(raw: String): String? {
        val parts = raw.split(',', ';', '|').map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val normalized = parts.map { normalizePin(it) ?: return null }
        return normalized.joinToString(",")
    }

    /** One pin as lowercase hex, or null when malformed.
     *  Accepts colon/space/dash-grouped hex, an optional
     *  "sha256/" or "sha256:" prefix, and base64 / base64url
     *  with or without padding (link pcs / pinSHA256 forms). */
    fun normalizePin(raw: String): String? {
        var t = raw.trim()
        t = t.removePrefix("sha256/").removePrefix("sha256:")
            .removePrefix("SHA256/").removePrefix("SHA256:")
            .trim()
        val hex = t.replace(":", "").replace(" ", "")
            .replace("-", "").lowercase()
        if (hex.length == 64 && hex.all { it in "0123456789abcdef" }) {
            return hex
        }
        val b64 = t.replace('-', '+').replace('_', '/')
            .filter { !it.isWhitespace() }
        val padded = b64 + "=".repeat((4 - b64.length % 4) % 4)
        return try {
            val bytes = java.util.Base64.getDecoder().decode(padded)
            if (bytes.size == 32) {
                bytes.joinToString("") { "%02x".format(it) }
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    fun summary(profile: TunnelProfile): String {
        val cfg = profile.xrayConfig.trim()
        parseAny(cfg)?.let { return it.summary }
        if (looksLikeJson(cfg)) return "XRAY · JSON"
        return "XRAY"
    }

    /** Link name (#fragment / JSON tag) for import naming. */
    fun linkName(text: String): String =
        parseAny(text.trim())?.name?.trim().orEmpty()

    /** DNS engine SOCKS for Xray-over-DNS (distinct from the
     *  app SOCKS 1080 and the combo relay 1082). The service
     *  starts the DNS transport on this port first. */
    const val DNS_TRANSPORT_SOCKS_PORT = 1081

    /**
     * Structured profile JSON for Go StartXray (schema in
     * vaydns-xwg/mobile/xray.go header). ONLY schema fields are
     * emitted — Go rejects raw keys and unknown fields. Combo
     * is the embedded combo object with comboVia predialer (no
     * relay listener); Xray-over-DNS is combo socks5 to the DNS
     * engine SOCKS. Legacy allowInsecure is forwarded only
     * when the source carried it and no pin/verify override is
     * set, so Go translates it to verifyPeerCertByName.
     *
     * SNI, WS host, path and cert pin always carry through:
     * profile overrides win, then the link's (default-filled)
     * values. A malformed pin throws instead of being silently
     * dropped, which previously left verification to fail (or
     * fall back) with no explanation.
     */
    fun structuredProfileJson(profile: TunnelProfile): String {
        val raw = profile.xrayConfig.trim()
        val link = parseAny(raw)
            ?: throw IllegalArgumentException(
                "unparseable xray link",
            )
        if (link.protocol == "socks") {
            throw IllegalArgumentException(
                "SOCKS links are not supported by the " +
                    "generated-config engine yet",
            )
        }
        val o = JSONObject()
        o.put("protocol", link.protocol)
        o.put("address", link.host)
        o.put("port", link.port)
        when (link.protocol) {
            "vless" -> {
                o.put("id", link.id)
                // Flow is a TCP/TLS feature; panels that staple
                // it onto WS links would otherwise break Xray.
                if (link.flow.isNotBlank() &&
                    link.network == "tcp"
                ) {
                    o.put("flow", link.flow)
                }
                o.put(
                    "encryption",
                    link.encryption.ifBlank { "none" },
                )
            }
            "vmess" -> {
                o.put("id", link.id)
                o.put("cipher", link.method.ifBlank { "auto" })
            }
            "trojan" -> {
                o.put("password", link.id)
                if (link.flow.isNotBlank() &&
                    link.network == "tcp"
                ) {
                    o.put("flow", link.flow)
                }
            }
            "shadowsocks" -> {
                o.put("method", link.method)
                o.put("password", link.id)
            }
            "hysteria" -> o.put("auth", link.id)
        }
        o.put("transport", link.network)
        o.put("security", link.security)
        // Locked non-secret overrides win over link values.
        val sni = profile.xraySni.trim().ifBlank { link.sni }
        val wsFamily = link.network in setOf(
            "ws", "httpupgrade", "xhttp", "grpc",
        )
        val host = profile.xrayWsHost.trim().ifBlank {
            link.hostHeader.ifBlank {
                if (wsFamily) sni.ifBlank { link.host } else ""
            }
        }
        var path = profile.xrayWsPath.trim().ifBlank { link.path }
        if (link.network in setOf("ws", "httpupgrade", "xhttp")) {
            if (path.isBlank()) path = "/"
            if (!path.startsWith("/")) path = "/$path"
        }
        if (sni.isNotBlank()) o.put("serverName", sni)
        if (host.isNotBlank()) o.put("host", host)
        if (path.isNotBlank()) o.put("path", path)
        val serviceName = link.serviceName.ifBlank {
            if (link.network == "grpc") {
                path.trim('/')
            } else {
                ""
            }
        }
        if (serviceName.isNotBlank()) {
            o.put("serviceName", serviceName)
        }
        if (link.mode.isNotBlank()) o.put("mode", link.mode)
        if (link.alpn.isNotBlank()) o.put("alpn", link.alpn)
        if (link.fingerprint.isNotBlank()) {
            o.put("fingerprint", link.fingerprint)
        }
        if (link.publicKey.isNotBlank()) {
            o.put("publicKey", link.publicKey)
        }
        if (link.shortId.isNotBlank()) o.put("shortId", link.shortId)
        if (link.spiderX.isNotBlank()) o.put("spiderX", link.spiderX)
        val pinRaw = profile.xrayPinnedPeerCertSha256.trim()
            .ifBlank { link.pinnedPeerCertSha256 }
        val pin = if (pinRaw.isBlank()) {
            null
        } else {
            normalizePins(pinRaw)
                ?: throw IllegalArgumentException(
                    "Certificate pin must be a SHA-256 " +
                        "fingerprint (64 hex or base64)",
                )
        }
        if (pin != null) o.put("pinnedPeerCertSha256", pin)
        val verifyName = profile.xrayVerifyPeerCertByName.trim()
            .ifBlank { link.verifyPeerCertByName }
        if (verifyName.isNotBlank()) {
            o.put("verifyPeerCertByName", verifyName)
        } else if (pin == null && link.allowInsecureLegacy) {
            // Legacy translation happens in Go: verify against
            // roots for serverName/host, never skip verification.
            o.put("allowInsecure", true)
        }
        // TUN DNS (Go generated config, mobile/xray.go):
        // inbound :53 routes to a dns outbound whose client
        // queries DNS-over-TCP through the proxy outbound
        // (DoH fallback when :53 egress is blocked). The
        // profile DNS override first IP becomes that resolver
        // so the override is real, not just a TUN label.
        profile.xrayDnsOverride.split(",")
            .map { it.trim() }
            .firstOrNull {
                it.matches(Regex("""^(\d{1,3}\.){3}\d{1,3}$""")) ||
                    (it.contains(':') &&
                        it.matches(Regex("""^[0-9a-fA-F:]+$""")))
            }
            ?.let { o.put("dnsServer", it) }
        comboObject(profile)?.let { combo ->
            o.put("combo", combo)
            o.put("comboVia", "predialer")
        }
        return o.toString()
    }

    /**
     * Embedded combo object (Go comboConfig), or null for
     * direct. Xray-over-DNS maps to socks5 via the DNS engine
     * SOCKS — the same pre-dialer shape, no Go field needed.
     */
    fun comboObject(profile: TunnelProfile): JSONObject? {
        if (profile.xrayOverDns) {
            return JSONObject()
                .put("mode", "socks5")
                .put("proxyHost", "127.0.0.1")
                .put("proxyPort", DNS_TRANSPORT_SOCKS_PORT)
        }
        val combo = profile.xrayCombo.trim().lowercase()
        if (combo.isEmpty() || combo == "direct") return null
        val mode = when (combo) {
            "ws-payload", "payload" -> "direct-payload"
            "proxy-connect", "ws-proxy" -> "http-connect"
            "proxy-payload", "ws-proxy-payload" ->
                "connect-payload"
            "socks5", "ws-socks5" -> "socks5"
            "socks4" -> "socks4"
            else -> combo
        }
        val o = JSONObject().put("mode", mode)
        if (profile.xrayProxyHost.isNotBlank()) {
            o.put("proxyHost", profile.xrayProxyHost.trim())
        }
        if (profile.xrayProxyPort > 0) {
            o.put("proxyPort", profile.xrayProxyPort)
        }
        if (profile.xrayProxyUsername.isNotEmpty()) {
            o.put("proxyUser", profile.xrayProxyUsername)
        }
        if (profile.xrayProxyPassword.isNotEmpty()) {
            o.put("proxyPass", profile.xrayProxyPassword)
        }
        if (profile.xrayProxyTls) o.put("proxyTls", true)
        // Combo SNI: explicit override, else the link SNI so
        // [sni] payload placeholders and proxy TLS have a name.
        val comboSni = profile.xraySni.trim().ifBlank {
            parseAny(profile.xrayConfig.trim())?.sni.orEmpty()
        }
        if (comboSni.isNotBlank()) o.put("sni", comboSni)
        if (profile.xrayPayload.isNotEmpty()) {
            o.put("payload", profile.xrayPayload)
        }
        if (profile.xrayExpectStatus != 0) {
            o.put("expectStatus", profile.xrayExpectStatus)
        }
        return o
    }

    // ---- JSON config extraction ------------------------------------

    private fun JSONObject.str(vararg keys: String): String {
        for (k in keys) {
            val v = opt(k) ?: continue
            val s = when (v) {
                is JSONArray -> (0 until v.length())
                    .joinToString(",") { v.optString(it) }
                else -> v.toString()
            }.trim()
            if (s.isNotBlank() && s != "null") return s
        }
        return ""
    }

    /** Case-insensitive header lookup (Host vs host). */
    private fun JSONObject.header(name: String): String {
        val keys = keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.equals(name, ignoreCase = true)) {
                return optString(k).trim()
            }
        }
        return ""
    }

    /**
     * Extract the first supported outbound from a pasted Xray
     * JSON config as a [Link]; the runtime config is then
     * regenerated from it (generated-config only). Accepts the
     * classic vnext/servers shapes and the newer flat settings
     * shape, a bare outbound object, and stream settings for
     * ws/httpupgrade/xhttp/grpc/tcp/kcp/hysteria. Unsupported
     * protocols are skipped; allowInsecure is carried only as
     * the legacy flag Go translates to pin/verify.
     */
    fun parseJsonLink(raw: String): Link? {
        val root = try {
            JSONObject(raw.trim())
        } catch (e: Exception) {
            return null
        }
        val outbounds = root.optJSONArray("outbounds")
            ?: JSONArray().put(root)
        for (i in 0 until outbounds.length()) {
            val o = outbounds.optJSONObject(i) ?: continue
            val protocol = o.optString("protocol").lowercase()
            if (protocol !in setOf(
                    "vless", "vmess", "trojan", "shadowsocks",
                    "hysteria", "socks",
                )
            ) {
                continue
            }
            val settings = o.optJSONObject("settings") ?: continue
            val stream = o.optJSONObject("streamSettings")
            val network = normalizeNetwork(
                stream?.optString("network", "tcp") ?: "tcp",
            )
            val tls = stream?.optJSONObject("tlsSettings")
            val reality = stream?.optJSONObject("realitySettings")
            val ws = stream?.optJSONObject("wsSettings")
            val httpupgrade =
                stream?.optJSONObject("httpupgradeSettings")
            val grpc = stream?.optJSONObject("grpcSettings")
            val xhttp = stream?.optJSONObject("xhttpSettings")
            val tcp = stream?.optJSONObject("tcpSettings")
            val kcp = stream?.optJSONObject("kcpSettings")
            val hysteria = stream?.optJSONObject("hysteriaSettings")
            val security = normalizeSecurity(
                stream?.optString("security").orEmpty(),
                when {
                    reality != null -> "reality"
                    tls != null -> "tls"
                    protocol in setOf("trojan", "hysteria") ->
                        "tls"
                    else -> "none"
                },
            )
            var host = ""
            var port = 0
            var id = ""
            var method = ""
            var flow = ""
            var encryption = ""
            var username = ""
            var alterId = 0
            when (protocol) {
                "vless", "vmess" -> {
                    val vnext = settings.optJSONArray("vnext")
                        ?.optJSONObject(0)
                    if (vnext != null) {
                        host = vnext.optString("address")
                        port = vnext.optInt("port", 443)
                        val user = vnext.optJSONArray("users")
                            ?.optJSONObject(0) ?: continue
                        id = user.optString("id")
                        flow = user.optString("flow")
                        method = user.str("security", "cipher")
                        encryption = user.optString("encryption")
                        alterId = user.optInt("alterId", 0)
                    } else {
                        // Flat shape: settings.address/port/id/…
                        host = settings.optString("address")
                        port = settings.optInt("port", 443)
                        id = settings.optString("id")
                        flow = settings.optString("flow")
                        method = settings.str("security", "cipher")
                        encryption =
                            settings.optString("encryption")
                    }
                    if (protocol == "vless") {
                        encryption = encryption.ifBlank { "none" }
                    } else {
                        method = method.ifBlank { "auto" }
                        encryption = method
                    }
                }
                "trojan", "shadowsocks", "socks" -> {
                    val server = settings.optJSONArray("servers")
                        ?.optJSONObject(0)
                    if (server != null) {
                        host = server.optString("address")
                        port = server.optInt("port", 443)
                        id = server.optString("password")
                        flow = server.optString("flow")
                        method = server.optString("method")
                        val user = server.optJSONArray("users")
                            ?.optJSONObject(0)
                        username = user?.optString("user").orEmpty()
                        if (id.isBlank()) {
                            id = user?.optString("pass").orEmpty()
                        }
                    } else {
                        host = settings.optString("address")
                        port = settings.optInt("port", 443)
                        id = settings.optString("password")
                        flow = settings.optString("flow")
                        method = settings.optString("method")
                        username = settings.str("user", "username")
                    }
                }
                "hysteria" -> {
                    if (settings.optInt("version", 2) != 2) continue
                    host = settings.optString("address")
                    port = settings.optInt("port", 443)
                    id = hysteria?.optString("auth").orEmpty()
                        .ifBlank { settings.optString("auth") }
                }
            }
            if (host.isBlank() || port !in 1..65535) continue
            if (id.isBlank() && protocol != "socks") continue
            // Salamander finalmask, when present.
            var obfs = ""
            var obfsPassword = ""
            val masks = stream?.optJSONObject("finalmask")
                ?.optJSONArray("udp")
            if (masks != null) {
                for (j in 0 until masks.length()) {
                    val mask = masks.optJSONObject(j) ?: continue
                    if (mask.optString("type") == "salamander") {
                        obfs = "salamander"
                        obfsPassword = mask.optJSONObject("settings")
                            ?.optString("password").orEmpty()
                    }
                }
            }
            val tcpHeader = tcp?.optJSONObject("header")
            val tcpRequest = tcpHeader?.optJSONObject("request")
            return withDefaults(
                Link(
                    protocol = protocol, host = host, port = port,
                    id = id, method = method,
                    network = if (protocol == "hysteria") {
                        "hysteria"
                    } else {
                        network
                    },
                    security = if (protocol == "hysteria") {
                        "tls"
                    } else {
                        security
                    },
                    sni = tls?.optString("serverName").orEmpty()
                        .ifBlank {
                            reality?.optString("serverName")
                                .orEmpty()
                        },
                    hostHeader = ws?.optJSONObject("headers")
                        ?.header("Host").orEmpty()
                        .ifBlank { ws?.optString("host").orEmpty() }
                        .ifBlank {
                            httpupgrade?.optString("host")
                                .orEmpty()
                        }
                        .ifBlank { xhttp?.optString("host").orEmpty() }
                        .ifBlank {
                            grpc?.optString("authority").orEmpty()
                        }
                        .ifBlank {
                            tcpRequest?.optJSONObject("headers")
                                ?.header("Host").orEmpty()
                        },
                    path = ws?.optString("path").orEmpty()
                        .ifBlank {
                            httpupgrade?.optString("path")
                                .orEmpty()
                        }
                        .ifBlank { xhttp?.optString("path").orEmpty() }
                        .ifBlank {
                            tcpRequest?.optJSONArray("path")
                                ?.optString(0).orEmpty()
                        },
                    serviceName =
                        grpc?.optString("serviceName").orEmpty(),
                    flow = flow,
                    fingerprint = tls?.optString("fingerprint")
                        .orEmpty()
                        .ifBlank {
                            reality?.optString("fingerprint")
                                .orEmpty()
                        },
                    publicKey =
                        reality?.optString("publicKey").orEmpty(),
                    shortId = reality?.optString("shortId").orEmpty(),
                    spiderX = reality?.optString("spiderX").orEmpty(),
                    alpn = tls?.str("alpn").orEmpty(),
                    headerType = tcpHeader?.optString("type")
                        .orEmpty()
                        .ifBlank {
                            kcp?.optJSONObject("header")
                                ?.optString("type").orEmpty()
                        }
                        .takeIf { it != "none" } ?: "",
                    seed = kcp?.optString("seed").orEmpty(),
                    mode = xhttp?.optString("mode").orEmpty()
                        .ifBlank {
                            if (grpc?.optBoolean(
                                    "multiMode", false,
                                ) == true
                            ) {
                                "multi"
                            } else {
                                ""
                            }
                        },
                    name = o.optString("tag")
                        .takeIf { it != "proxy" }.orEmpty(),
                    pinnedPeerCertSha256 =
                        tls?.str("pinnedPeerCertSha256").orEmpty(),
                    verifyPeerCertByName = tls
                        ?.optString("verifyPeerCertByName")
                        .orEmpty(),
                    allowInsecureLegacy = tls
                        ?.optBoolean("allowInsecure", false)
                        ?: false,
                    obfs = obfs, obfsPassword = obfsPassword,
                    encryption = encryption,
                    username = username,
                    alterId = alterId,
                    echConfigList =
                        tls?.optString("echConfigList").orEmpty(),
                    extra = xhttp?.optJSONObject("extra")
                        ?.toString().orEmpty(),
                ),
            )
        }
        return null
    }
}
