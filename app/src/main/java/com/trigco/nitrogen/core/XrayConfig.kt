package com.trigco.nitrogen.core


import com.trigco.nitrogen.model.TunnelProfile
import org.json.JSONArray
import org.json.JSONObject

/**
 * Xray share-link parsing + structured profile for Go StartXray.
 *
 * Protocols: VLESS, VMess (base64-JSON and URI forms), Trojan,
 * Shadowsocks (incl. 2022 methods via ss:// link), Hysteria2
 * (hysteria2:// / hy2://, Xray hysteria outbound) and plain
 * proxies as the single outbound: SOCKS5 (socks:// / socks5://
 * / socks5h://, core socks outbound), SOCKS4 (socks4:// /
 * socks4a:// — core has no SOCKS4 outbound, Go rides the combo
 * relay + freedom) and HTTP/HTTPS proxy (http:// / https://,
 * core http outbound; https = TLS to the proxy). Transports: tcp/raw, ws,
 * grpc, xhttp, httpupgrade, kcp, hysteria; security:
 * none/tls/reality. Full stream surface rides structured Go
 * fields (vaydns mobile/xray_stream.go): finalmask (fm= link
 * param / JSON streamSettings.finalmask; tcp header-custom/
 * fragment/sudoku, udp header-*, mkcp-*, noise, salamander,
 * sudoku, xdns; xicmp named unsupported, raw ICMP socket),
 * ECH, xhttp extra, kcp seed/header/settings, hysteria
 * salamander/port-hopping/brutal, mux, sniffing, safe sockopt
 * subset, ss UoT. Named unsupported: xicmp, ss obfs-local
 * plugin, Reality over non-RAW/XHTTP/gRPC, raw routing rules
 * (bypass would leak outside the TUN).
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
        val protocol: String, // vless|vmess|trojan|shadowsocks|hysteria|socks|socks4|http|wireguard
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
        /** Proxy username (socks/socks4/http; id holds password). */
        val username: String = "",
        /** VMess alterId; Xray is AEAD-only, kept for display. */
        val alterId: Int = 0,
        /** ECH config list (ech=), emitted to Go tlsSettings. */
        val echConfigList: String = "",
        /** XHTTP extra JSON (extra=), emitted as xhttpExtra. */
        val extra: String = "",
        /** Hysteria2 port-hopping range (mport / host:20000-30000);
         *  "" = single port. Emitted as quicParams.udpHop. */
        val portHopping: String = "",
        /** Raw finalmask JSON object (fm= / JSON finalmask),
         *  e.g. {"tcp":[{"type":"fragment",...}]}. Carried to
         *  Go, which validates + emits streamSettings.finalmask. */
        val finalMask: String = "",
        /** Fragment shorthand "packets,length,delay"
         *  (fragment=tlshello,100-200,10-20); Go expands it
         *  into a finalmask tcp fragment mask. */
        val fragment: String = "",
        val muxEnabled: Boolean = false,
        val muxConcurrency: Int = 0, // 0 = Xray default (8)
        /** Unknown query params, preserved verbatim so an
         *  edit round-trip (link -> fields -> link) is lossless
         *  even for params this build does not model. */
        val extraParams: Map<String, String> = emptyMap(),
        /** Custom transport headers as a JSON object string
         *  (WS/HTTPUpgrade/XHTTP, Host excluded — that is
         *  [hostHeader]). Link form: headers=<json>. */
        val headers: String = "",
        /** finalmask JSON object (fm= link param / JSON config
         *  streamSettings.finalmask), verbatim; Go validates
         *  mask types against the pinned core loaders. */
        val finalmask: String = "",
        /** mux / sniffing / sockopt JSON objects from a JSON
         *  config (or mux= link param), verbatim for Go. */
        val mux: String = "",
        val sniffing: String = "",
        val sockopt: String = "",
        val echForceQuery: String = "",
        /** Reality ML-DSA-65 verify key (pqv=). */
        val mldsa65Verify: String = "",
        val kcpMtu: Int = 0,
        val kcpTti: Int = 0,
        val kcpUplinkCapacity: Int = 0,
        val kcpDownlinkCapacity: Int = 0,
        val kcpReadBufferSize: Int = 0,
        val kcpWriteBufferSize: Int = 0,
        /** Hysteria2 brutal bandwidth / congestion. */
        val upMbps: Int = 0,
        val downMbps: Int = 0,
        val congestion: String = "",
        /** Shadowsocks UDP-over-TCP. */
        val uot: Boolean = false,
        /** WireGuard outbound (Xray proxy/wireguard, userspace):
         *  id holds the secret key; peer fields below. Secrets —
         *  never logged, masked like passwords. */
        val wgPeerPublicKey: String = "",
        val wgPreSharedKey: String = "",
        val wgLocalAddress: String = "", // comma list CIDR/IP
        val wgAllowedIPs: String = "", // comma list; "" = core default
        val wgReserved: String = "", // "1,2,3" (WARP) or ""
        val wgMtu: Int = 0,
        val wgKeepAlive: Int = 0,
    ) {
        val summary: String
            get() = buildString {
                append(
                    when (protocol) {
                        "socks" -> "SOCKS5"
                        "socks4" -> "SOCKS4"
                        "http" -> if (security == "tls") {
                            "HTTPS PROXY"
                        } else {
                            "HTTP PROXY"
                        }
                        else -> protocol.uppercase()
                    },
                )
                if (!isProxyProtocol(protocol)) {
                    append(" · ").append(network.uppercase())
                }
                if (security != "none") append(" · ").append(security.uppercase())
                if (finalmask.isNotBlank() || obfs.isNotBlank() ||
                    seed.isNotBlank()
                ) append(" · FINALMASK")
                if (echConfigList.isNotBlank()) append(" · ECH")
                if (mux.isNotBlank()) append(" · MUX")
            }
    }

    private val SCHEMES = listOf(
        "vless://", "vmess://", "trojan://", "ss://",
        "hysteria2://", "hy2://", "socks5h://", "socks5://",
        "socks4a://", "socks4://", "socks://",
        "socks4://", "socks://", "http-proxy://",
        "https-proxy://", "wireguard://",
    )

    /** Plain-proxy protocols: the proxy IS the server, so no
     *  transport/combo chain rides on top of it. */
    fun isProxyProtocol(protocol: String): Boolean =
        protocol.lowercase() in setOf("socks", "socks4", "http")

    /**
     * http(s):// as a proxy link, not a subscription/web URL:
     * userinfo present, or an explicit port with no path beyond
     * "/". A subscription URL (host + token path, no port) is
     * never a proxy link. Inside the Xray config field
     * [parseLink] is stricter still (path must be "/" or empty).
     */
    fun isHttpProxyLink(text: String): Boolean {
        val t = clean(text)
        val lower = t.lowercase()
        if (!lower.startsWith("http://") &&
            !lower.startsWith("https://")
        ) {
            return false
        }
        val rest = t.substring(t.indexOf("://") + 3)
            .substringBefore('#').substringBefore('?')
        val authority = rest.substringBefore('/')
        val path = rest.substringAfter('/', "")
        if (path.isNotEmpty()) return false
        if (authority.contains('@')) return true
        val hostPort = authority.substringAfterLast('@')
        val tail = if (hostPort.startsWith("[")) {
            hostPort.substringAfter("]:", "")
        } else {
            hostPort.substringAfterLast(':', "")
        }
        return tail.isNotEmpty() && tail.all { it.isDigit() }
    }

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
        return SCHEMES.any { l.startsWith(it) } ||
            isHttpProxyLink(text)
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
                lower.startsWith("socks4") ->
                    parseProxy(text, "socks4", 1080)
                lower.startsWith("socks") ->
                    parseProxy(text, "socks", 1080)
                lower.startsWith("https://") ->
                    parseProxy(text, "http", 443, tls = true)
                lower.startsWith("http://") ->
                    parseProxy(text, "http", 80)
                lower.startsWith("http-proxy://") ||
                    lower.startsWith("https-proxy://") ->
                    parseHttpProxy(text)
                lower.startsWith("wireguard://") ->
                    parseWireGuardLink(text)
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
                headers = p.first("headers"),
                finalMask = p.first("fm", "finalmask"),
                fragment = p.first("fragment"),
                muxEnabled = p.flag("mux") ||
                    p.first("mux").lowercase() in
                    setOf("enabled", "on"),
                muxConcurrency = p.first(
                    "muxconcurrency", "mux_concurrency",
                ).toIntOrNull() ?: 0,
                alterId = p.first("aid", "alterid")
                    .toIntOrNull() ?: 0,
                extraParams = p.filterKeys {
                    it !in KNOWN_PARAMS
                },
                finalmask = p.first("fm", "finalmask"),
                mux = p.first("mux"),
                echForceQuery = p.first("echforcequery"),
                mldsa65Verify = p.first(
                    "pqv", "mldsa65verify",
                ),
                kcpMtu = p.first("mtu").toIntOrNull() ?: 0,
                kcpTti = p.first("tti").toIntOrNull() ?: 0,
                kcpUplinkCapacity = p.first(
                    "uplinkcapacity",
                ).toIntOrNull() ?: 0,
                kcpDownlinkCapacity = p.first(
                    "downlinkcapacity",
                ).toIntOrNull() ?: 0,
                kcpReadBufferSize = p.first(
                    "readbuffersize",
                ).toIntOrNull() ?: 0,
                kcpWriteBufferSize = p.first(
                    "writebuffersize",
                ).toIntOrNull() ?: 0,
                upMbps = p.first("upmbps", "up")
                    .filter { it.isDigit() }
                    .toIntOrNull() ?: 0,
                downMbps = p.first("downmbps", "down")
                    .filter { it.isDigit() }
                    .toIntOrNull() ?: 0,
                congestion = p.first("congestion"),
                uot = p.flag("uot"),
            ),
        )
    }

    /** Every query key streamLink consumes (incl. aliases);
     *  anything else lands in [Link.extraParams]. */
    private val KNOWN_PARAMS = setOf(
        "type", "network", "transport", "net", "security",
        "tls", "sni", "peer", "servername", "tlsservername",
        "host", "authority", "wshost", "hostheader", "path",
        "wspath", "servicename", "service_name",
        "grpcservicename", "flow", "fp", "fingerprint",
        "utlsfingerprint", "pbk", "publickey", "sid",
        "shortid", "spx", "spiderx", "alpn", "headertype",
        "header_type", "seed", "mode", "pcs", "pinsha256",
        "pinnedpeercertsha256", "certpin", "pin", "vcn",
        "verifypeercertbyname", "allowinsecure", "insecure",
        "skip-cert-verify", "skipcertverify",
        "allow_insecure", "encryption", "scy", "cipher",
        "ech", "echconfiglist", "extra", "mport", "fm",
        "finalmask", "fragment", "mux", "muxconcurrency",
        "mux_concurrency", "aid", "alterid", "obfs", "headers",
        "obfs-password", "obfspassword",
    )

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
     * Plain-proxy link: socks[5|5h]:// / socks4[a]:// /
     * http:// / https://, each [user[:pass]@]host[:port]
     * [?sni=&pcs=&vcn=&fp=&alpn=][#name]. SOCKS userinfo may
     * also be base64(user:pass). https means TLS to the proxy
     * (security=tls, SNI defaults to the host); ?security=tls
     * does the same for socks/http. A path beyond "/" is not a
     * proxy link (that is a subscription/web URL) — null.
     * No-auth proxies are valid: username/password both blank.
     */
    private fun parseProxy(
        text: String,
        protocol: String,
        defaultPort: Int,
        tls: Boolean = false,
    ): Link? {
        val parts = splitLink(text, defaultPort) ?: return null
        if (parts.urlPath.isNotEmpty() && parts.urlPath != "/") {
            return null
        }
        var username = ""
        var password = ""
        val userInfo = parts.userInfo
        if (!userInfo.isNullOrBlank()) {
            val decoded = if (userInfo.contains(':')) {
                percentDecode(userInfo)
            } else if (protocol == "http") {
                percentDecode(userInfo)
            } else {
                base64Decode(percentDecode(userInfo))
                    ?: percentDecode(userInfo)
            }
            username = decoded.substringBefore(':')
            password = decoded.substringAfter(':', "")
        }
        val p = parts.params
        val security = when {
            protocol == "socks4" -> "none"
            tls -> "tls"
            else -> normalizeSecurity(p.first("security"), "none")
        }
        return withDefaults(
            Link(
                protocol = protocol, host = parts.host,
                port = parts.port, id = password,
                network = "tcp", security = security,
                sni = p.first(
                    "sni", "peer", "servername", "tlsservername",
                ),
                fingerprint = p.first(
                    "fp", "fingerprint", "utlsfingerprint",
                ),
                alpn = p.first("alpn"),
                name = parts.name, username = username,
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
                echConfigList = p.first("ech", "echconfiglist"),
                finalMask = p.first("fm", "finalmask"),
                fragment = p.first("fragment"),
                muxEnabled = p.flag("mux"),
                muxConcurrency = p.first(
                    "muxconcurrency", "mux_concurrency",
                ).toIntOrNull() ?: 0,
                extraParams = p.filterKeys {
                    it !in KNOWN_PARAMS
                },
                finalmask = p.first("fm", "finalmask"),
                mux = p.first("mux"),
            ),
        )
    }

    /**
     * http-proxy://[user:pass@]host:port#name and
     * https-proxy://… (TLS to the proxy). Plain http:// is
     * deliberately NOT a proxy link here — it is a subscription
     * URL / payload host in this app, so Clash type:http and
     * panel entries convert to this explicit scheme.
     */
    private fun parseHttpProxy(text: String): Link? {
        val tls = text.lowercase().startsWith("https-proxy://")
        val parts = splitLink(text, if (tls) 443 else 8080)
            ?: return null
        var username = ""
        var password = ""
        val userInfo = parts.userInfo
        if (!userInfo.isNullOrBlank()) {
            val decoded = percentDecode(userInfo)
            username = decoded.substringBefore(':')
            password = decoded.substringAfter(':', "")
        }
        return withDefaults(
            Link(
                protocol = "http", host = parts.host,
                port = parts.port, id = password,
                network = "tcp",
                security = if (tls) "tls" else "none",
                sni = parts.params.first("sni"),
                name = parts.name, username = username,
                headers = parts.params.first("headers"),
                pinnedPeerCertSha256 =
                    parts.params.first("pcs", "pinsha256"),
                allowInsecureLegacy =
                    parts.params.first("insecure") == "1",
            ),
        )
    }

    /**
     * wireguard://<secretKey>@host:port?publickey=&
     * presharedkey=&address=172.16.0.2/32&allowedips=&mtu=&
     * reserved=1,2,3&keepalive=25#name — Xray WireGuard
     * outbound (userspace, noKernelTun in Go). Distinct from
     * the native WireGuard profile type (.conf import).
     */
    private fun parseWireGuardLink(text: String): Link? {
        val parts = splitLink(text, 51820) ?: return null
        val secret = percentDecode(parts.userInfo ?: return null)
            .trim()
        if (secret.isBlank()) return null
        val q = parts.params
        return Link(
            protocol = "wireguard", host = parts.host,
            port = parts.port, id = secret,
            network = "tcp", security = "none",
            name = parts.name,
            wgPeerPublicKey = q.first(
                "publickey", "peerpublickey",
            ),
            wgPreSharedKey = q.first(
                "presharedkey", "psk",
            ),
            wgLocalAddress = q.first("address", "localaddress"),
            wgAllowedIPs = q.first("allowedips"),
            wgReserved = q.first("reserved"),
            wgMtu = q.first("mtu").toIntOrNull() ?: 0,
            wgKeepAlive = q.first(
                "keepalive",
            ).toIntOrNull() ?: 0,
        )
    }

    private val FRAGMENT_RE = Regex(
        "^[A-Za-z0-9_-]+,\\d+(-\\d+)?,\\d+(-\\d+)?$",
    )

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
     * structured schema cannot express (salamander obfs,
     * kcp seed/header, tcp http header,
     * hysteria2 port hopping, unknown transport/security) fail
     * here plainly instead of connecting with 0 B/s.
     */
    /** Named finalmask errors (xicmp / unknown mask / bad
     *  JSON), mirroring Go's pinned-core mask loaders. */
    fun finalmaskError(raw: String): String? {
        if (raw.isBlank()) return null
        val fm = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return "finalmask is not valid JSON."
        }
        val tcpKnown = setOf("header-custom", "fragment", "sudoku")
        val udpKnown = setOf(
            "header-custom", "header-dns", "header-dtls",
            "header-srtp", "header-utp", "header-wechat",
            "header-wireguard", "mkcp-original",
            "mkcp-aes128gcm", "noise", "salamander", "sudoku",
            "xdns",
        )
        for ((side, known) in listOf(
            "tcp" to tcpKnown, "udp" to udpKnown,
        )) {
            val masks = fm.optJSONArray(side) ?: continue
            for (i in 0 until masks.length()) {
                val type = masks.optJSONObject(i)
                    ?.optString("type")?.lowercase().orEmpty()
                if (type == "xicmp") {
                    return "finalmask xicmp is not supported: " +
                        "raw ICMP socket unavailable on Android."
                }
                if (type !in known) {
                    return "finalmask $side mask '$type' is " +
                        "not supported by the Xray engine."
                }
            }
        }
        return null
    }

    fun validate(profile: TunnelProfile): String? {
        val cfg = profile.xrayConfig.trim()
        if (cfg.isBlank()) return "Paste an Xray link (vless://, vmess://, trojan://, ss://, hysteria2://, socks5://, socks4://, http://) or JSON config."
        val link = parseAny(cfg)
            ?: return if (looksLikeJson(cfg)) {
                "JSON config has no supported outbound " +
                    "(vless/vmess/trojan/shadowsocks/hysteria/socks/http)."
            } else {
                "Link could not be parsed — check protocol, host and port."
            }
        if (link.port !in 1..65535) return "Port must be 1–65535."
        if (isProxyProtocol(link.protocol)) {
            val label = when (link.protocol) {
                "socks" -> "SOCKS5"
                "socks4" -> "SOCKS4"
                else -> "HTTP proxy"
            }
            if (link.network != "tcp")
                return "$label proxy has no transport — " +
                    "remove type=${link.network}."
            if (link.security == "reality")
                return "$label proxy cannot use Reality — " +
                    "use none or TLS."
            if (link.protocol == "socks4" &&
                link.security != "none"
            )
                return "SOCKS4 proxy cannot use TLS."
            if (link.protocol == "socks4" && link.id.isNotBlank())
                return "SOCKS4 has no password — keep only " +
                    "the username (user ID)."
            if (link.id.isNotBlank() && link.username.isBlank())
                return "$label password needs a username."
            if (link.headerType.isNotBlank() &&
                link.headerType != "none"
            )
                return "$label proxy has no TCP header."
            if (link.protocol == "socks4" &&
                (link.fragment.isNotBlank() ||
                    link.finalmask.isNotBlank() ||
                    link.muxEnabled || link.mux.isNotBlank())
            )
                return "SOCKS4 proxy does not support " +
                    "fragment/finalmask/mux."
            if (profile.xrayOverDns ||
                (profile.xrayCombo.trim().lowercase()
                    .let { it.isNotEmpty() && it != "direct" })
            )
                return "$label is already the proxy — " +
                    "combination / Xray over DNS cannot " +
                    "chain on it. Set combination to Direct."
        }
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
        if (link.obfs.isNotEmpty() &&
            link.obfs != "salamander"
        )
            return "Hysteria2 obfs '${link.obfs}' is not supported " +
                "by the generated-config engine yet."
        if (link.obfs == "salamander" &&
            link.obfsPassword.isBlank()
        )
            return "Hysteria2 salamander obfs needs a password."
        if (link.finalMask.isNotBlank() &&
            runCatching { JSONObject(link.finalMask) }
                .isFailure
        )
            return "FinalMask must be a JSON object."
        if (link.fragment.isNotBlank() &&
            !FRAGMENT_RE.matches(link.fragment.trim())
        )
            return "Fragment must be packets,length,delay " +
                "(e.g. tlshello,100-200,10-20)."
        if (link.fragment.isNotBlank() &&
            link.network in setOf("hysteria", "kcp", "grpc")
        )
            return "Fragment needs a TCP transport " +
                "(tcp/ws/xhttp/httpupgrade)."
        if (link.muxConcurrency !in 0..1024)
            return "Mux concurrency must be 0–1024."
        if (link.headerType.isNotBlank() &&
            link.headerType != "none" &&
            link.network == "tcp" &&
            link.headerType != "http"
        ) {
            return "TCP header '${link.headerType}' is not " +
                "supported — use none or http."
        }
        if (link.headerType.isNotBlank() &&
            link.network == "kcp" &&
            link.headerType !in setOf(
                "none", "srtp", "utp", "wechat-video",
                "dtls", "wireguard",
            )
        ) {
            return "mKCP header '${link.headerType}' is not " +
                "supported."
        }
        if (link.headers.isNotBlank() &&
            runCatching { JSONObject(link.headers) }.isFailure
        ) {
            return "Headers must be a JSON object."
        }
        if (link.extra.isNotBlank() &&
            runCatching { JSONObject(link.extra) }.isFailure
        ) {
            return "XHTTP extra must be a JSON object."
        }
        if (link.obfs.isNotEmpty() && link.obfs != "salamander")
            return "Hysteria2 obfs '${link.obfs}' is not " +
                "supported (salamander only)."
        // ss plugin obfs-local etc: no core equivalent.
        if (link.headerType.startsWith("obfs-") ||
            (link.headerType.isNotBlank() &&
                link.headerType != "none" &&
                link.network == "tcp" &&
                link.headerType != "http") ||
            (link.headerType.isNotBlank() &&
                link.headerType != "none" &&
                link.network == "kcp" &&
                link.headerType !in setOf(
                    "srtp", "utp", "dtls", "wireguard", "dns",
                    "wechat", "wechat-video",
                ))
        ) {
            return "Transport header '${link.headerType}' is " +
                "not supported by the Xray engine."
        }
        // Core rule: REALITY only over RAW/XHTTP/gRPC.
        if (link.security == "reality" &&
            link.network !in setOf("tcp", "xhttp", "grpc")
        ) {
            return "Reality only supports RAW, XHTTP and gRPC " +
                "transports (not ${link.network.uppercase()})."
        }
        finalmaskError(link.finalmask)?.let { return it }
        if (link.protocol == "http" && link.id.isNotBlank() &&
            link.username.isBlank()
        )
            return "HTTP proxy password needs a username."
        if (link.protocol == "wireguard") {
            if (link.wgPeerPublicKey.isBlank())
                return "WireGuard outbound needs the peer " +
                    "public key (publickey=)."
            if (link.wgReserved.isNotBlank() &&
                link.wgReserved.split(",").map { it.trim() }
                    .let { parts ->
                        parts.size != 3 || parts.any {
                            (it.toIntOrNull() ?: -1) !in 0..255
                        }
                    }
            )
                return "WireGuard reserved must be 3 bytes " +
                    "(e.g. 1,2,3)."
            if (link.wgMtu != 0 && link.wgMtu !in 576..9000)
                return "WireGuard MTU must be 576–9000."
        }
        val combo = profile.xrayCombo.trim().lowercase()
        val hasCombo = combo.isNotEmpty() && combo != "direct"
        if (hasCombo && profile.xrayOverDns)
            return "Choose either a combination or Xray over " +
                "DNS — both cannot chain at once."
        if ((hasCombo || profile.xrayOverDns) &&
            (link.network in setOf("hysteria", "kcp") ||
                link.protocol == "wireguard")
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
        if (profile.xrayOverDns) {
            // Underlay identity: explicit xrayDns* fields win,
            // legacy domain/publicKey are the fallback. WS (and
            // every TCP transport) then dials only through the
            // DNS SOCKS pre-dialer — comboObject below.
            val engine = profile.xrayDnsEngineNorm
            if (engine !in setOf("nitrogen", "dnstt")) {
                return "Unknown Xray DNS engine — choose " +
                    "Nitrogen DNS or DNSTT."
            }
            val dnstt = engine == "dnstt"
            val label = if (dnstt) "DNSTT" else "Nitrogen DNS"
            if (profile.xrayDnsTransportNorm !in
                setOf("udp", "doh", "dot")
            ) {
                return "Xray DNS resolver transport must be " +
                    "UDP, DoH or DoT."
            }
            if (!dnstt &&
                profile.xrayDnsRecordNorm != "auto" &&
                profile.xrayDnsRecordNorm.uppercase() !in
                com.trigco.nitrogen.model.RecordTypes.all
                    .map { it.name }
            ) {
                return "Unknown Xray DNS record type."
            }
            val dnsDomain = profile.effectiveXrayDnsDomain
            if (dnsDomain.isBlank() ||
                dnsDomain.any { it.isWhitespace() }
            ) {
                return "Xray over $label needs the $label " +
                    "domain."
            }
            if (!com.trigco.nitrogen.model.isValidPublicKey(
                    profile.effectiveXrayDnsPublicKey,
                )
            ) {
                return "Xray over $label needs the $label " +
                    "public key (64 hex)."
            }
            val upstream = profile.xrayDnsUpstreamNorm
            if (dnstt && upstream !in
                setOf("raw", "socks5", "ssh")
            ) {
                return "Unknown DNSTT upstream — choose Raw, " +
                    "SOCKS5 or SSH."
            }
            if (upstream == "ssh") {
                if (!dnstt) {
                    return "SSH upstream needs the DNSTT " +
                        "engine — Nitrogen DNS already " +
                        "carries the Xray stream."
                }
                if (profile.xrayDnsSshUsername.isBlank() ||
                    profile.xrayDnsSshPassword.isEmpty()
                ) {
                    return "SSH upstream needs the SlowDNS " +
                        "account username and password."
                }
            }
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
        val base = parseAny(cfg)?.summary
            ?: if (looksLikeJson(cfg)) "XRAY · JSON" else "XRAY"
        // Underlay label only; domain/key never summarised,
        // and locked profiles keep even the engine hidden.
        if (!profile.xrayOverDns || profile.locked) return base
        return base + when (profile.xrayDnsEngineNorm) {
            "dnstt" -> " · DNSTT"
            "nitrogen" -> " · Nitrogen DNS"
            else -> " · DNS"
        }
    }

    /** Link name (#fragment / JSON tag) for import naming. */
    fun linkName(text: String): String =
        parseAny(text.trim())?.name?.trim().orEmpty()

    /** DNS engine SOCKS for Xray-over-DNS (distinct from the
     *  app SOCKS 1080 and the combo relay 1082). The service
     *  starts the DNS transport on this port first. */
    const val DNS_TRANSPORT_SOCKS_PORT = 1081

    /** Local SOCKS the SSH-upstream phase serves (DNSTT raw
     *  1081 -> SSH auth -> this SOCKS -> Xray pre-dialer). */
    const val SSH_UPSTREAM_SOCKS_PORT = 1082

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
        val o = JSONObject()
        o.put("protocol", link.protocol)
        // Pre-resolve hostname in Kotlin (system resolver, app
        // bypasses TUN): Go/Xray dialer DNS can fail on Android
        // for plain-proxy hosts, killing every probe leg.
        // SNI/hostHeader keep the original hostname below.
        // Xray-over-DNS is the exception: the hostname must
        // reach the DNS SOCKS pre-dialer unresolved (SOCKS5
        // domain form, resolved at the tunnel far end) — a
        // system-resolver lookup here would leak the server
        // name outside the DNSTT/Nitrogen underlay, and the
        // pre-dialer match is on this exact address string.
        val dialHost = runCatching {
            val h = canonicalDialHost(link.host)
            if (profile.xrayOverDns ||
                h.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) ||
                h.contains(':')
            ) {
                h
            } else {
                java.net.InetAddress.getAllByName(h)
                    .firstOrNull { it is java.net.Inet4Address }
                    ?.hostAddress ?: h
            }
        }.getOrDefault(link.host)
        o.put("address", dialHost)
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
            "socks", "socks4", "http" -> {
                if (link.username.isNotBlank()) {
                    o.put("username", link.username)
                }
                if (link.id.isNotBlank()) {
                    o.put("password", link.id)
                }
            }
            "wireguard" -> {
                o.put("wgSecretKey", link.id)
                o.put("wgPeerPublicKey", link.wgPeerPublicKey)
                if (link.wgPreSharedKey.isNotBlank()) {
                    o.put("wgPreSharedKey", link.wgPreSharedKey)
                }
                fun csv(key: String, raw: String) {
                    val items = raw.split(",")
                        .map { it.trim() }.filter { it.isNotEmpty() }
                    if (items.isNotEmpty()) {
                        o.put(key, org.json.JSONArray(items))
                    }
                }
                csv("wgLocalAddress", link.wgLocalAddress)
                csv("wgAllowedIPs", link.wgAllowedIPs)
                if (link.wgReserved.isNotBlank()) {
                    o.put(
                        "wgReserved",
                        org.json.JSONArray(
                            link.wgReserved.split(",")
                                .map { it.trim().toInt() },
                        ),
                    )
                }
                if (link.wgMtu > 0) o.put("wgMtu", link.wgMtu)
                if (link.wgKeepAlive > 0) {
                    o.put("wgKeepAlive", link.wgKeepAlive)
                }
            }
        }
        if (link.protocol == "shadowsocks" && link.uot) {
            o.put("uot", true)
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
        if (isProxyProtocol(link.protocol)) {
            // Proxy outbound: TLS-to-proxy name only; WS host /
            // path overrides have no meaning here.
            if (link.security == "tls" && sni.isNotBlank()) {
                o.put("serverName", sni)
            }
        } else {
            if (sni.isNotBlank()) o.put("serverName", sni)
            if (host.isNotBlank()) o.put("host", host)
            if (path.isNotBlank()) o.put("path", path)
        }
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

        // Full stream surface (Go xray_stream.go): finalmask,
        // mux/sniffing/sockopt, headers, ECH, kcp, hysteria
        // obfs/hopping/brutal. JSON-object fields pass verbatim;
        // Go validates types/keys against the pinned core.
        fun putJson(key: String, raw: String) {
            if (raw.isBlank()) return
            try {
                o.put(key, JSONObject(raw))
            } catch (e: Exception) {
                throw IllegalArgumentException(
                    "$key is not valid JSON",
                )
            }
        }
        putJson("finalmask", link.finalmask)
        if (link.mux.trimStart().startsWith("{")) putJson("mux", link.mux)
        putJson("sniffing", link.sniffing)
        // Pre-dialer fail-closed (v0.8.92): with a combo /
        // over-DNS chain the Go pre-dialer matches the exact
        // address:port. A sockopt domainStrategy of UseIP /
        // IPIfNonMatch resolves the name first, the dial
        // address becomes an IP, the match misses and Xray
        // dials DIRECT with no log. Force AsIs so the name
        // reaches the pre-dialer unresolved, always.
        if (comboObject(profile) != null) {
            val sockopt = try {
                if (link.sockopt.isBlank()) {
                    JSONObject()
                } else {
                    JSONObject(link.sockopt)
                }
            } catch (e: Exception) {
                throw IllegalArgumentException(
                    "sockopt is not valid JSON",
                )
            }
            sockopt.put("domainStrategy", "AsIs")
            o.put("sockopt", sockopt)
        } else {
            putJson("sockopt", link.sockopt)
        }
        putJson("headers", link.headers)
        if (link.extra.isNotBlank() && link.network == "xhttp") {
            putJson("xhttpExtra", link.extra)
        }
        if (link.echConfigList.isNotBlank()) {
            o.put("echConfigList", link.echConfigList)
        }
        if (link.extra.isNotBlank()) o.put("extra", link.extra)
        if (link.headerType.isNotBlank() &&
            link.headerType != "none"
        ) {
            o.put("headerType", link.headerType)
        }
        if (link.seed.isNotBlank()) o.put("seed", link.seed)
        if (link.finalMask.isNotBlank()) {
            o.put("finalMask", link.finalMask)
        }
        if (link.fragment.isNotBlank()) {
            o.put("fragment", link.fragment.trim())
        }
        if (link.muxEnabled) {
            o.put("mux", true)
            if (link.muxConcurrency > 0) {
                o.put("muxConcurrency", link.muxConcurrency)
            }
        }
        if (link.obfs.isNotBlank()) {
            o.put("obfs", link.obfs)
            o.put("obfsPassword", link.obfsPassword)
        }
        if (link.echForceQuery.isNotBlank()) {
            o.put("echForceQuery", link.echForceQuery)
        }
        if (link.mldsa65Verify.isNotBlank()) {
            o.put("mldsa65Verify", link.mldsa65Verify)
        }
        if (link.headerType.isNotBlank() &&
            link.headerType != "none" &&
            link.network in setOf("tcp", "kcp")
        ) {
            o.put("headerType", link.headerType)
        }
        if (link.network == "kcp") {
            if (link.seed.isNotBlank()) o.put("seed", link.seed)
            if (link.kcpMtu > 0) o.put("kcpMtu", link.kcpMtu)
            if (link.kcpTti > 0) o.put("kcpTti", link.kcpTti)
            if (link.kcpUplinkCapacity > 0) {
                o.put("kcpUplinkCapacity", link.kcpUplinkCapacity)
            }
            if (link.kcpDownlinkCapacity > 0) {
                o.put(
                    "kcpDownlinkCapacity",
                    link.kcpDownlinkCapacity,
                )
            }
            if (link.kcpReadBufferSize > 0) {
                o.put("kcpReadBufferSize", link.kcpReadBufferSize)
            }
            if (link.kcpWriteBufferSize > 0) {
                o.put(
                    "kcpWriteBufferSize",
                    link.kcpWriteBufferSize,
                )
            }
            // kcp congestion is a bool in link dialects.
            when (link.congestion.lowercase()) {
                "true", "1" -> o.put("kcpCongestion", true)
                "false", "0" -> o.put("kcpCongestion", false)
            }
        }
        if (link.network == "hysteria") {
            if (link.obfs.isNotBlank()) o.put("obfs", link.obfs)
            if (link.obfsPassword.isNotBlank()) {
                o.put("obfsPassword", link.obfsPassword)
            }
            if (link.portHopping.isNotBlank()) {
                o.put("portHopping", link.portHopping)
            }
            if (link.upMbps > 0) o.put("upMbps", link.upMbps)
            if (link.downMbps > 0) {
                o.put("downMbps", link.downMbps)
            }
            if (link.congestion.isNotBlank() &&
                link.congestion.lowercase() !in
                setOf("true", "false", "1", "0")
            ) {
                o.put("congestion", link.congestion.lowercase())
            }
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
     * Canonical dial address for the pre-dialer exact match:
     * hostname lowercased, trailing dot stripped; IPv6 in
     * compressed canonical form without brackets/zone. A
     * non-canonical spelling (EXAMPLE.com., [0:0::1]) used to
     * miss the Go match and dial direct silently.
     */
    fun canonicalDialHost(raw: String): String {
        val h = raw.trim().trim('[', ']')
            .substringBefore('%')
        if (h.contains(':')) {
            return try {
                java.net.InetAddress.getByName(h)
                    .hostAddress?.lowercase() ?: h.lowercase()
            } catch (_: Exception) {
                h.lowercase()
            }
        }
        return h.lowercase().trimEnd('.')
    }

    /**
     * Embedded combo object (Go comboConfig), or null for
     * direct. Xray-over-DNS maps to socks5 via the DNS engine
     * SOCKS — the same pre-dialer shape, no Go field needed.
     */
    fun comboObject(profile: TunnelProfile): JSONObject? {
        if (profile.xrayOverDns) {
            // DNSTT is a raw fixed-upstream forwarder: the
            // stream lands on the provider's Xray listener,
            // so no SOCKS greeting may be spoken into it
            // (that was why Xray over SlowDNS never worked).
            // Only an explicit socks5 upstream (own server
            // -> microsocks) and the Nitrogen engine (its
            // balancer re-speaks SOCKS) use socks5 mode.
            val sshUpstream =
                profile.xrayDnsEngineNorm == "dnstt" &&
                    profile.xrayDnsUpstreamNorm == "ssh"
            val mode = if (
                profile.xrayDnsEngineNorm == "dnstt" &&
                profile.xrayDnsUpstreamNorm == "raw"
            ) "raw" else "socks5"
            return JSONObject()
                .put("mode", mode)
                .put("proxyHost", "127.0.0.1")
                .put(
                    "proxyPort",
                    if (sshUpstream) {
                        SSH_UPSTREAM_SOCKS_PORT
                    } else {
                        DNS_TRANSPORT_SOCKS_PORT
                    },
                )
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
                    "hysteria", "socks", "socks4", "http",
                    "hysteria", "socks", "http", "wireguard",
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
            var wgPeerPublicKey = ""
            var wgPreSharedKey = ""
            var wgLocalAddress = ""
            var wgAllowedIPs = ""
            var wgReserved = ""
            var wgMtu = 0
            var wgKeepAlive = 0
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
                "trojan", "shadowsocks", "socks", "socks4", "http" -> {
                    val server = settings.optJSONArray("servers")
                        ?.optJSONObject(0)
                    if (server != null) {
                        host = server.optString("address")
                        port = server.optInt("port", 443)
                        id = server.optString("password")
                            .ifBlank { server.optString("pass") }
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
                            .ifBlank { settings.optString("pass") }
                        flow = settings.optString("flow")
                        method = settings.optString("method")
                        username = settings.str("user", "username")
                    }
                }
                "wireguard" -> {
                    id = settings.optString("secretKey")
                    wgLocalAddress = settings.str("address")
                    wgMtu = settings.optInt("mtu", 0)
                    val peer = settings.optJSONArray("peers")
                        ?.optJSONObject(0) ?: continue
                    wgPeerPublicKey = peer.optString("publicKey")
                    wgPreSharedKey =
                        peer.optString("preSharedKey")
                    wgAllowedIPs = peer.str("allowedIPs")
                    wgKeepAlive = peer.optInt("keepAlive", 0)
                    val endpoint = peer.optString("endpoint")
                    val hp = splitHostPort(endpoint, 51820)
                        ?: continue
                    host = hp.component1(); port = hp.component2()
                    val res = settings.optJSONArray("reserved")
                    if (res != null && res.length() == 3) {
                        wgReserved = (0 until 3).joinToString(",") {
                            res.optInt(it).toString()
                        }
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
            val uot = settings.optBoolean("uot", false) ||
                settings.optJSONArray("servers")
                    ?.optJSONObject(0)
                    ?.optBoolean("uot", false) == true
            if (host.isBlank() || port !in 1..65535) continue
            if (id.isBlank() && !isProxyProtocol(protocol)) continue
            if (id.isBlank() &&
                protocol !in setOf("socks", "http")
            ) continue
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
                    network = when {
                        protocol == "hysteria" -> "hysteria"
                        isProxyProtocol(protocol) -> "tcp"
                        else -> network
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
                    wgPeerPublicKey = wgPeerPublicKey,
                    wgPreSharedKey = wgPreSharedKey,
                    wgLocalAddress = wgLocalAddress,
                    wgAllowedIPs = wgAllowedIPs,
                    wgReserved = wgReserved,
                    wgMtu = wgMtu,
                    wgKeepAlive = wgKeepAlive,
                    headers = run {
                        val h = settings.optJSONObject("headers")
                            ?: ws?.optJSONObject("headers")
                            ?: httpupgrade
                                ?.optJSONObject("headers")
                            ?: xhttp?.optJSONObject("headers")
                        if (h == null) {
                            ""
                        } else {
                            val copy = JSONObject(h.toString())
                            copy.keys().asSequence()
                                .filter {
                                    it.equals(
                                        "host", ignoreCase = true,
                                    )
                                }.toList()
                                .forEach { copy.remove(it) }
                            if (copy.length() == 0) {
                                ""
                            } else {
                                copy.toString()
                            }
                        }
                    },
                    finalMask = stream
                        ?.optJSONObject("finalmask")
                        ?.takeIf { obfs.isBlank() }
                        ?.toString().orEmpty(),
                    muxEnabled = o.optJSONObject("mux")
                        ?.optBoolean("enabled", false) ?: false,
                    muxConcurrency = o.optJSONObject("mux")
                        ?.optInt("concurrency", 0) ?: 0,
                    echConfigList =
                        tls?.optString("echConfigList").orEmpty(),
                    extra = xhttp?.optJSONObject("extra")
                        ?.toString().orEmpty(),
                    // Full stream surface, verbatim for Go
                    // validation (xray_stream.go).
                    finalmask = stream
                        ?.optJSONObject("finalmask")
                        ?.toString().orEmpty(),
                    mux = o.optJSONObject("mux")
                        ?.toString().orEmpty(),
                    sniffing = root.optJSONArray("inbounds")
                        ?.optJSONObject(0)
                        ?.optJSONObject("sniffing")
                        ?.toString().orEmpty(),
                    sockopt = stream?.optJSONObject("sockopt")
                        ?.let { so ->
                            // Safe subset only; dialerProxy/
                            // tproxy/interface/mark are dropped
                            // (combo owns chaining).
                            val keep = JSONObject()
                            for (k in listOf(
                                "tcpFastOpen",
                                "tcpKeepAliveInterval",
                                "tcpKeepAliveIdle",
                                "tcpCongestion",
                                "tcpWindowClamp", "tcpMaxSeg",
                                "tcpUserTimeout",
                                "domainStrategy",
                                "happyEyeballs",
                            )) {
                                so.opt(k)?.let { keep.put(k, it) }
                            }
                            keep.takeIf { it.length() > 0 }
                                ?.toString()
                        }.orEmpty(),
                    echForceQuery = tls
                        ?.optString("echForceQuery").orEmpty(),
                    mldsa65Verify = reality
                        ?.optString("mldsa65Verify").orEmpty(),
                    kcpMtu = kcp?.optInt("mtu", 0) ?: 0,
                    kcpTti = kcp?.optInt("tti", 0) ?: 0,
                    kcpUplinkCapacity = kcp
                        ?.optInt("uplinkCapacity", 0) ?: 0,
                    kcpDownlinkCapacity = kcp
                        ?.optInt("downlinkCapacity", 0) ?: 0,
                    kcpReadBufferSize = kcp
                        ?.optInt("readBufferSize", 0) ?: 0,
                    kcpWriteBufferSize = kcp
                        ?.optInt("writeBufferSize", 0) ?: 0,
                    uot = uot,
                ),
            )
        }
        return null
    }

    // ---- link generation (manual form -> share link) --------

    private fun percentEncode(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt().toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' ||
                c in '0'..'9' || c in "-._~"
            ) {
                sb.append(c)
            } else {
                sb.append("%%%02X".format(b.toInt() and 0xFF))
            }
        }
        return sb.toString()
    }

    private fun base64Url(s: String): String =
        java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(s.toByteArray(Charsets.UTF_8))

    /**
     * Canonical share link for a (manual-form) [Link]. Inverse
     * of [parseLink]: parseLink(toLink(link)) == withDefaults
     * (link) for every protocol, including unknown params via
     * [Link.extraParams]. VMess is emitted in URI form (the
     * base64-JSON form cannot carry Reality/finalmask/mux);
     * Shadowsocks in SIP002 form. Defaults are materialised
     * (sni/host/path) exactly as the parser fills them, so the
     * generated link dials identically in other clients.
     */
    /**
     * Full Xray JSON config (single outbound) for preview /
     * copy / import into other clients. Preview only — the
     * engine still runs the generated structured profile.
     * Inverse of [parseJsonLink] for modelled fields.
     */
    fun fullJsonConfig(raw: Link): String {
        val link = withDefaults(raw)
        val settings = JSONObject()
        when (link.protocol) {
            "vless", "vmess" -> {
                val user = JSONObject().put("id", link.id)
                if (link.protocol == "vless") {
                    user.put(
                        "encryption",
                        link.encryption.ifBlank { "none" },
                    )
                    if (link.flow.isNotBlank()) {
                        user.put("flow", link.flow)
                    }
                } else {
                    user.put(
                        "security",
                        link.method.ifBlank { "auto" },
                    )
                    user.put("alterId", link.alterId)
                }
                settings.put(
                    "vnext",
                    JSONArray().put(
                        JSONObject()
                            .put("address", link.host)
                            .put("port", link.port)
                            .put(
                                "users",
                                JSONArray().put(user),
                            ),
                    ),
                )
            }
            "trojan", "shadowsocks" -> {
                val server = JSONObject()
                    .put("address", link.host)
                    .put("port", link.port)
                    .put("password", link.id)
                if (link.protocol == "shadowsocks") {
                    server.put("method", link.method)
                }
                if (link.flow.isNotBlank()) {
                    server.put("flow", link.flow)
                }
                settings.put(
                    "servers", JSONArray().put(server),
                )
            }
            "hysteria" -> settings
                .put("version", 2)
                .put("address", link.host)
                .put("port", link.port)
            "socks", "socks4", "http" -> {
                // Classic servers/users shape (core also takes
                // flat address/port/user/pass). socks4 is our
                // dialect: core has no SOCKS4 outbound, Go
                // rides the combo relay for it.
                val server = JSONObject()
                    .put("address", link.host)
                    .put("port", link.port)
                if (link.username.isNotBlank()) {
                    server.put(
                        "users",
                        JSONArray().put(
                            JSONObject()
                                .put("user", link.username)
                                .put("pass", link.id),
                        ),
                    )
                }
                settings.put(
                    "servers", JSONArray().put(server),
                )
            }
            else -> settings
                .put("address", link.host)
                .put("port", link.port)
        }
        val stream = JSONObject()
            .put("network", link.network)
            .put("security", link.security)
        when (link.network) {
            "ws" -> stream.put(
                "wsSettings",
                JSONObject()
                    .put("path", link.path.ifBlank { "/" })
                    .put(
                        "headers",
                        JSONObject(link.headers.ifBlank { "{}" })
                            .put("Host", link.hostHeader),
                    ),
            )
            "httpupgrade" -> stream.put(
                "httpupgradeSettings",
                JSONObject()
                    .put("path", link.path.ifBlank { "/" })
                    .put("host", link.hostHeader),
            )
            "grpc" -> stream.put(
                "grpcSettings",
                JSONObject()
                    .put("serviceName", link.serviceName)
                    .put("authority", link.hostHeader)
                    .put("multiMode", link.mode == "multi"),
            )
            "xhttp" -> {
                val xh = JSONObject()
                    .put("path", link.path.ifBlank { "/" })
                    .put("host", link.hostHeader)
                if (link.mode.isNotBlank()) {
                    xh.put("mode", link.mode)
                }
                if (link.extra.isNotBlank()) {
                    xh.put("extra", JSONObject(link.extra))
                }
                stream.put("xhttpSettings", xh)
            }
            "tcp" -> if (link.headerType == "http") {
                stream.put(
                    "tcpSettings",
                    JSONObject().put(
                        "header",
                        JSONObject()
                            .put("type", "http")
                            .put(
                                "request",
                                JSONObject()
                                    .put("version", "1.1")
                                    .put("method", "GET")
                                    .put(
                                        "path",
                                        JSONArray().put(
                                            link.path
                                                .ifBlank { "/" },
                                        ),
                                    )
                                    .put(
                                        "headers",
                                        JSONObject().put(
                                            "Host",
                                            JSONArray().put(
                                                link.hostHeader,
                                            ),
                                        ),
                                    ),
                            ),
                    ),
                )
            }
            "kcp" -> {
                val kcp = JSONObject()
                if (link.headerType.isNotBlank() &&
                    link.headerType != "none"
                ) {
                    kcp.put(
                        "header",
                        JSONObject()
                            .put("type", link.headerType),
                    )
                }
                if (link.seed.isNotBlank()) {
                    kcp.put("seed", link.seed)
                }
                stream.put("kcpSettings", kcp)
            }
            "hysteria" -> stream.put(
                "hysteriaSettings",
                JSONObject().put("version", 2)
                    .put("auth", link.id),
            )
        }
        when (link.security) {
            "tls" -> {
                val tls = JSONObject()
                    .put("serverName", link.sni)
                if (link.alpn.isNotBlank()) {
                    tls.put(
                        "alpn",
                        JSONArray(
                            link.alpn.split(","),
                        ),
                    )
                }
                if (link.fingerprint.isNotBlank()) {
                    tls.put("fingerprint", link.fingerprint)
                }
                if (link.pinnedPeerCertSha256.isNotBlank()) {
                    tls.put(
                        "pinnedPeerCertSha256",
                        link.pinnedPeerCertSha256,
                    )
                }
                if (link.verifyPeerCertByName.isNotBlank()) {
                    tls.put(
                        "verifyPeerCertByName",
                        link.verifyPeerCertByName,
                    )
                }
                if (link.echConfigList.isNotBlank()) {
                    tls.put("echConfigList", link.echConfigList)
                }
                stream.put("tlsSettings", tls)
            }
            "reality" -> stream.put(
                "realitySettings",
                JSONObject()
                    .put("serverName", link.sni)
                    .put("fingerprint", link.fingerprint
                        .ifBlank { "chrome" })
                    .put("publicKey", link.publicKey)
                    .put("shortId", link.shortId)
                    .put("spiderX", link.spiderX),
            )
        }
        if (link.finalMask.isNotBlank() ||
            link.fragment.isNotBlank() ||
            link.obfs == "salamander"
        ) {
            val fm = if (link.finalMask.isNotBlank()) {
                JSONObject(link.finalMask)
            } else {
                JSONObject()
            }
            if (link.fragment.isNotBlank()) {
                val parts = link.fragment.split(",")
                if (parts.size == 3) {
                    val tcp = fm.optJSONArray("tcp")
                        ?: JSONArray()
                    tcp.put(
                        JSONObject()
                            .put("type", "fragment")
                            .put(
                                "settings",
                                JSONObject()
                                    .put("packets", parts[0])
                                    .put("length", parts[1])
                                    .put("delay", parts[2]),
                            ),
                    )
                    fm.put("tcp", tcp)
                }
            }
            if (link.obfs == "salamander") {
                val udp = fm.optJSONArray("udp")
                    ?: JSONArray()
                udp.put(
                    JSONObject()
                        .put("type", "salamander")
                        .put(
                            "settings",
                            JSONObject().put(
                                "password", link.obfsPassword,
                            ),
                        ),
                )
                fm.put("udp", udp)
            }
            stream.put("finalmask", fm)
        }
        val outbound = JSONObject()
            .put("tag", "proxy")
            .put("protocol", link.protocol)
            .put("settings", settings)
            .put("streamSettings", stream)
        if (link.muxEnabled) {
            outbound.put(
                "mux",
                JSONObject().put("enabled", true)
                    .put(
                        "concurrency",
                        if (link.muxConcurrency > 0) {
                            link.muxConcurrency
                        } else {
                            8
                        },
                    ),
            )
        }
        return JSONObject()
            .put("outbounds", JSONArray().put(outbound))
            .toString(2)
    }

    /** Canonical plain-proxy link. Inverse of parseProxy:
     *  socks5:// / socks4:// / http:// / https:// (TLS),
     *  user[:pass]@ only when a username exists, TLS params
     *  only when TLS, unknown params preserved. */
    private fun proxyToLink(link: Link): String {
        val q = linkedMapOf<String, String>()
        fun put(k: String, v: String) {
            if (v.isNotBlank()) q[k] = v
        }
        if (link.security == "tls") {
            put("sni", link.sni)
            put("fp", link.fingerprint)
            put("alpn", link.alpn)
            put("pcs", link.pinnedPeerCertSha256)
            put("vcn", link.verifyPeerCertByName)
            put("ech", link.echConfigList)
            if (link.allowInsecureLegacy) {
                q["allowInsecure"] = "1"
            }
        }
        put("fm", link.finalMask)
        put("fragment", link.fragment)
        if (link.muxEnabled) {
            q["mux"] = "1"
            if (link.muxConcurrency > 0) {
                q["muxConcurrency"] =
                    link.muxConcurrency.toString()
            }
        }
        for ((k, v) in link.extraParams) {
            if (k !in q && k.lowercase() !in KNOWN_PARAMS) {
                q[k] = v
            }
        }
        val scheme = when {
            link.protocol == "socks" -> "socks5"
            link.protocol == "http" &&
                link.security == "tls" -> "https"
            else -> link.protocol
        }
        val hostPart = if (link.host.contains(':') &&
            !link.host.startsWith("[")
        ) {
            "[${link.host}]"
        } else {
            link.host
        }
        val cred = if (link.username.isNotBlank()) {
            percentEncode(link.username) +
                if (link.id.isNotBlank()) {
                    ":" + percentEncode(link.id)
                } else {
                    ""
                } + "@"
        } else {
            ""
        }
        val query = if (q.isEmpty()) {
            ""
        } else {
            "?" + q.entries.joinToString("&") { (k, v) ->
                "${percentEncode(k)}=${percentEncode(v)}"
            }
        }
        val frag = if (link.name.isBlank()) {
            ""
        } else {
            "#" + percentEncode(link.name)
        }
        return "$scheme://$cred$hostPart:${link.port}$query$frag"
    }

    fun toLink(raw: Link): String {
        val link = withDefaults(raw)
        if (isProxyProtocol(link.protocol)) {
            return proxyToLink(link)
        }
        val q = linkedMapOf<String, String>()
        fun put(k: String, v: String) {
            if (v.isNotBlank()) q[k] = v
        }
        val proto = link.protocol.lowercase()
        if (proto != "hysteria") {
            put("type", link.network)
            put("security", link.security)
        }
        put("sni", link.sni)
        if (link.network in setOf(
                "ws", "httpupgrade", "xhttp", "grpc",
            )
        ) {
            put("host", link.hostHeader)
        }
        when (link.network) {
            "ws", "httpupgrade", "xhttp" -> put("path", link.path)
            "grpc" -> {
                put("serviceName", link.serviceName)
                put("mode", link.mode)
            }
        }
        if (link.network == "xhttp") put("mode", link.mode)
        put("flow", link.flow)
        put("fp", link.fingerprint)
        put("alpn", link.alpn)
        if (link.security == "reality") {
            put("pbk", link.publicKey)
            put("sid", link.shortId)
            put("spx", link.spiderX)
        }
        put("headers", link.headers)
        if (link.network == "tcp" &&
            link.headerType == "http"
        ) {
            put("host", link.hostHeader)
            put("path", link.path)
        }
        put("headerType", link.headerType)
        put("seed", link.seed)
        put("pcs", link.pinnedPeerCertSha256)
        put("vcn", link.verifyPeerCertByName)
        if (link.allowInsecureLegacy) q["allowInsecure"] = "1"
        put("ech", link.echConfigList)
        put("extra", link.extra)
        put("fm", link.finalMask)
        put("fragment", link.fragment)
        if (link.muxEnabled) {
            q["mux"] = "1"
            if (link.muxConcurrency > 0) {
                q["muxConcurrency"] =
                    link.muxConcurrency.toString()
            }
        }
        when (proto) {
            "vless" -> put(
                "encryption",
                link.encryption.ifBlank { "none" },
            )
            "vmess" -> {
                put(
                    "encryption",
                    link.method.ifBlank { "auto" },
                )
                if (link.alterId > 0) {
                    q["aid"] = link.alterId.toString()
                }
            }
            "hysteria" -> {
                put("obfs", link.obfs)
                put("obfs-password", link.obfsPassword)
                put("mport", link.portHopping)
            }
            "wireguard" -> {
                put("publickey", link.wgPeerPublicKey)
                put("presharedkey", link.wgPreSharedKey)
                put("address", link.wgLocalAddress)
                put("allowedips", link.wgAllowedIPs)
                put("reserved", link.wgReserved)
                if (link.wgMtu > 0) {
                    put("mtu", link.wgMtu.toString())
                }
                if (link.wgKeepAlive > 0) {
                    put("keepalive", link.wgKeepAlive.toString())
                }
            }
            "http" -> {
                put("sni", link.sni)
                put("headers", link.headers)
            }
        }
        // Unknown params last, never overriding modelled ones.
        for ((k, v) in link.extraParams) {
            if (k !in q && k.lowercase() !in KNOWN_PARAMS) {
                q[k] = v
            }
        }
        val hostPart = if (link.host.contains(':') &&
            !link.host.startsWith("[")
        ) {
            "[${link.host}]"
        } else {
            link.host
        }
        val authority = when (proto) {
            "shadowsocks" ->
                base64Url("${link.method}:${link.id}") +
                    "@$hostPart:${link.port}"
            "socks", "http" -> {
                val cred = if (link.username.isNotBlank()) {
                    percentEncode(link.username) + ":" +
                        percentEncode(link.id) + "@"
                } else {
                    ""
                }
                "$cred$hostPart:${link.port}"
            }
            else -> percentEncode(link.id) +
                "@$hostPart:${link.port}"
        }
        val scheme = when (proto) {
            "shadowsocks" -> "ss"
            "hysteria" -> "hysteria2"
            "http" -> if (link.security == "tls") {
                "https-proxy"
            } else {
                "http-proxy"
            }
            else -> proto
        }
        val query = if (q.isEmpty()) {
            ""
        } else {
            "?" + q.entries.joinToString("&") { (k, v) ->
                "${percentEncode(k)}=${percentEncode(v)}"
            }
        }
        val frag = if (link.name.isBlank()) {
            ""
        } else {
            "#" + percentEncode(link.name)
        }
        return "$scheme://$authority/$query$frag"
            .replace("/?", "?")
            .removeSuffix("/")
            .let { if (frag.isEmpty()) it else it }
    }
    private fun enc(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20")

    fun buildLink(profile: TunnelProfile): String? {
        val link = parseAny(profile.xrayConfig.trim()) ?: return null
        val sni = profile.xraySni.trim().ifBlank { link.sni }
        val host = profile.xrayWsHost.trim()
            .ifBlank { link.hostHeader }
        val path = profile.xrayWsPath.trim().ifBlank { link.path }
        val pin = profile.xrayPinnedPeerCertSha256.trim()
            .ifBlank { link.pinnedPeerCertSha256 }
        val verify = profile.xrayVerifyPeerCertByName.trim()
            .ifBlank { link.verifyPeerCertByName }
        val name = profile.name.trim().ifBlank { link.name }
        val hostPort = if (link.host.contains(':') &&
            !link.host.startsWith("[")
        ) {
            "[${link.host}]:${link.port}"
        } else {
            "${link.host}:${link.port}"
        }
        if (isProxyProtocol(link.protocol)) {
            return toLink(
                link.copy(
                    name = name,
                    sni = sni,
                    pinnedPeerCertSha256 = pin,
                    verifyPeerCertByName = verify,
                ),
            )
        }
        if (link.protocol == "vmess") {
            val o = JSONObject()
                .put("v", "2")
                .put("ps", name)
                .put("add", link.host)
                .put("port", link.port.toString())
                .put("id", link.id)
                .put("aid", link.alterId.toString())
                .put("scy", link.method.ifBlank { "auto" })
                .put("net", link.network)
                .put("type", link.headerType.ifBlank { "none" })
                .put("host", host)
                .put("path", path)
                .put("tls", if (link.security == "tls") {
                    "tls"
                } else {
                    ""
                })
                .put("sni", sni)
                .put("alpn", link.alpn)
                .put("fp", link.fingerprint)
            val b64 = java.util.Base64.getEncoder()
                .encodeToString(o.toString().toByteArray())
            return "vmess://$b64"
        }
        val params = linkedMapOf<String, String>()
        fun put(key: String, value: String) {
            if (value.isNotBlank()) params[key] = value
        }
        if (link.protocol == "hysteria") {
            put("sni", sni)
            put("pinSHA256", pin)
            if (link.obfs.isNotBlank()) {
                put("obfs", link.obfs)
                put("obfs-password", link.obfsPassword)
            }
            val q = params.entries.joinToString("&") {
                "${it.key}=${enc(it.value)}"
            }
            return "hysteria2://${enc(link.id)}@$hostPort/" +
                (if (q.isEmpty()) "" else "?$q") +
                (if (name.isBlank()) "" else "#${enc(name)}")
        }
        put("type", link.network)
        put("security", link.security)
        if (link.security in setOf("tls", "reality")) {
            put("sni", sni)
            put("fp", link.fingerprint)
            put("alpn", link.alpn)
        }
        if (link.security == "reality") {
            put("pbk", link.publicKey)
            put("sid", link.shortId)
            put("spx", link.spiderX)
        }
        if (link.security == "tls") {
            put("pcs", pin)
            put("vcn", verify)
        }
        when (link.network) {
            "ws", "httpupgrade", "xhttp" -> {
                put("host", host)
                put("path", path.ifBlank { "/" })
                if (link.network == "xhttp") {
                    put("mode", link.mode)
                    put("extra", link.extra)
                }
            }
            "grpc" -> {
                put("authority", host)
                put(
                    "serviceName",
                    path.trim('/').ifBlank { link.serviceName },
                )
                put("mode", link.mode)
            }
            "tcp" -> {
                put("flow", link.flow)
                put("headerType", link.headerType)
            }
            "kcp" -> {
                put("headerType", link.headerType)
                put("seed", link.seed)
            }
        }
        if (link.protocol == "vless") {
            put("encryption", link.encryption.ifBlank { "none" })
            if (link.network == "tcp") put("flow", link.flow)
        }
        val q = params.entries.joinToString("&") {
            "${it.key}=${enc(it.value)}"
        }
        val userInfo = when (link.protocol) {
            "shadowsocks" -> java.util.Base64.getUrlEncoder()
                .withoutPadding().encodeToString(
                    "${link.method}:${link.id}".toByteArray(),
                )
            else -> enc(link.id)
        }
        val scheme = when (link.protocol) {
            "shadowsocks" -> "ss"
            else -> link.protocol
        }
        return "$scheme://$userInfo@$hostPort" +
            (if (q.isEmpty()) "" else "?$q") +
            (if (name.isBlank()) "" else "#${enc(name)}")
    }
    fun maskedStructuredJson(profile: TunnelProfile): String? =
        try {
            val o = JSONObject(structuredProfileJson(profile))
            for (key in listOf("id", "password", "auth", "wgSecretKey", "wgPreSharedKey")) {
                if (o.has(key)) o.put(key, "••••••••")
            }
            o.optJSONObject("combo")?.let { combo ->
                if (combo.has("proxyPass")) {
                    combo.put("proxyPass", "••••••••")
                }
            }
            o.toString(2)
        } catch (e: Exception) {
            null
        }

}
