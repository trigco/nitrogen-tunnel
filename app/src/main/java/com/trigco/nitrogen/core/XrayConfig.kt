package com.trigco.nitrogen.core


import com.trigco.nitrogen.model.TunnelProfile
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/**
 * Xray share-link parsing + structured profile for Go StartXray.
 *
 * Protocols: VLESS, VMess, Trojan, Shadowsocks (incl. 2022 methods via
 * ss:// link), Hysteria2 (hysteria2:// / hy2://, Xray hysteria
 * outbound). Transports: tcp/raw, ws, grpc, xhttp, httpupgrade, kcp,
 * quic-legacy mapped to xhttp where possible; security: none/tls/reality.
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
        val protocol: String, // vless|vmess|trojan|shadowsocks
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
        val mode: String = "", // xhttp mode
        val name: String = "",
        /** TLS cert pin from link/JSON; "" = system verify. */
        val pinnedPeerCertSha256: String = "",
        val verifyPeerCertByName: String = "",
        /** Legacy insecure=1 / allowInsecure:true from the
         *  source link/JSON. Never a UI toggle: Go translates
         *  it to pin/verify (see structuredProfileJson). */
        val allowInsecureLegacy: Boolean = false,
        /** Hysteria2 obfs: "" or "salamander" only. */
        val obfs: String = "",
        val obfsPassword: String = "",
    ) {
        val summary: String
            get() = buildString {
                append(protocol.uppercase())
                append(" · ").append(network.uppercase())
                if (security != "none") append(" · ").append(security.uppercase())
            }
    }

    fun looksLikeLink(text: String): Boolean {
        val t = text.trim()
        val l = t.lowercase()
        return l.startsWith("vless://") || l.startsWith("vmess://") ||
            l.startsWith("trojan://") || l.startsWith("ss://") ||
            l.startsWith("hysteria2://") || l.startsWith("hy2://")
    }

    fun looksLikeJson(text: String): Boolean {
        val t = text.trim()
        return t.startsWith("{") && t.contains("\"outbounds\"")
    }

    /** Parse a share link; null when malformed (never guess). */
    fun parseLink(raw: String): Link? {
        val text = raw.trim()
        return try {
            when {
                text.startsWith("vless://") -> parseVlessTrojan(text, "vless")
                text.startsWith("trojan://") -> parseVlessTrojan(text, "trojan")
                text.startsWith("vmess://") -> parseVmess(text)
                text.startsWith("ss://") -> parseShadowsocks(text)
                text.lowercase().startsWith("hysteria2://") ||
                    text.lowercase().startsWith("hy2://") ->
                    parseHysteria2(text)
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun q(uri: URI): Map<String, String> {
        val out = mutableMapOf<String, String>()
        uri.rawQuery?.split("&")?.forEach { part ->
            val i = part.indexOf('=')
            if (i > 0) out[part.substring(0, i)] =
                URLDecoder.decode(part.substring(i + 1), "UTF-8")
        }
        return out
    }

    private fun parseVlessTrojan(text: String, protocol: String): Link? {
        val uri = URI(text)
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val id = URLDecoder.decode(uri.rawUserInfo ?: return null, "UTF-8")
        if (id.isBlank()) return null
        val p = q(uri)
        val network = normalizeNetwork(p["type"] ?: "tcp")
        return Link(
            protocol = protocol, host = host, port = port, id = id,
            network = network,
            security = (p["security"] ?: if (protocol == "trojan") "tls" else "none").lowercase(),
            sni = p["sni"] ?: "",
            hostHeader = p["host"] ?: "",
            path = p["path"] ?: "",
            serviceName = p["serviceName"] ?: "",
            flow = p["flow"] ?: "",
            fingerprint = p["fp"] ?: "",
            publicKey = p["pbk"] ?: "",
            shortId = p["sid"] ?: "",
            spiderX = p["spx"] ?: "",
            alpn = p["alpn"] ?: "",
            headerType = p["headerType"] ?: "",
            seed = p["seed"] ?: "",
            mode = p["mode"] ?: "",
            pinnedPeerCertSha256 = p["pinnedPeerCertSha256"]
                ?: p["pinSHA256"] ?: p["pcs"] ?: "",
            verifyPeerCertByName = p["verifyPeerCertByName"]
                ?: p["vcn"] ?: "",
            allowInsecureLegacy = p["allowInsecure"] == "1" ||
                p["allowInsecure"]?.equals("true", true) == true ||
                p["insecure"] == "1",
            name = uri.rawFragment?.let { URLDecoder.decode(it, "UTF-8") } ?: "",
        )
    }

    private fun parseVmess(text: String): Link? {
        val b64 = text.removePrefix("vmess://").trim()
        val json = String(java.util.Base64.getDecoder().decode(b64), Charsets.UTF_8)
        val o = JSONObject(json)
        val host = o.optString("add").ifBlank { return null }
        val id = o.optString("id").ifBlank { return null }
        val tls = o.optString("tls")
        return Link(
            protocol = "vmess", host = host,
            port = o.optString("port").toIntOrNull() ?: 443,
            id = id,
            method = o.optString("scy", "auto"),
            network = normalizeNetwork(o.optString("net", "tcp")),
            security = if (tls == "tls") "tls" else "none",
            sni = o.optString("sni"),
            hostHeader = o.optString("host"),
            path = o.optString("path"),
            serviceName = o.optString("path").takeIf {
                normalizeNetwork(o.optString("net", "tcp")) == "grpc"
            } ?: "",
            fingerprint = o.optString("fp"),
            alpn = o.optString("alpn"),
            headerType = o.optString("type"),
            name = o.optString("ps"),
        )
    }

    private fun parseShadowsocks(text: String): Link? {
        var rest = text.removePrefix("ss://").trim()
        var name = ""
        rest.indexOf('#').let { if (it >= 0) { name = URLDecoder.decode(rest.substring(it + 1), "UTF-8"); rest = rest.substring(0, it) } }
        var query = ""
        rest.indexOf('?').let { if (it >= 0) { query = rest.substring(it + 1); rest = rest.substring(0, it) } }
        // SIP002: base64(method:password)@host:port ; legacy: base64(method:password@host:port)
        val decoded: String
        val hostPort: String
        if (rest.contains("@")) {
            val userInfo = rest.substringBeforeLast("@")
            hostPort = rest.substringAfterLast("@")
            decoded = try {
                String(java.util.Base64.getUrlDecoder().decode(userInfo), Charsets.UTF_8)
            } catch (e: Exception) {
                URLDecoder.decode(userInfo, "UTF-8")
            }
        } else {
            val all = String(java.util.Base64.getDecoder().decode(rest), Charsets.UTF_8)
            decoded = all.substringBeforeLast("@")
            hostPort = all.substringAfterLast("@")
        }
        val method = decoded.substringBefore(":").ifBlank { return null }
        val password = decoded.substringAfter(":", "").ifBlank { return null }
        val host = hostPort.substringBeforeLast(":").trim('[', ']').ifBlank { return null }
        val port = hostPort.substringAfterLast(":").toIntOrNull() ?: return null
        // plugin= obfs/v2ray-plugin etc: keep ws path/host when present.
        var network = "tcp"; var path = ""; var hostHeader = ""; var security = "none"
        if (query.isNotBlank()) {
            val params = query.split("&").mapNotNull {
                val i = it.indexOf('='); if (i > 0) it.substring(0, i) to URLDecoder.decode(it.substring(i + 1), "UTF-8") else null
            }.toMap()
            params["plugin"]?.let { plugin ->
                if (plugin.contains("v2ray-plugin") || plugin.contains("xray-plugin")) {
                    network = "ws"
                    plugin.split(";").forEach { kv ->
                        when {
                            kv.startsWith("path=") -> path = kv.removePrefix("path=")
                            kv.startsWith("host=") -> hostHeader = kv.removePrefix("host=")
                            kv == "tls" -> security = "tls"
                        }
                    }
                }
            }
        }
        return Link(
            protocol = "shadowsocks", host = host, port = port, id = password,
            method = method, network = network, security = security,
            hostHeader = hostHeader, path = path, name = name,
        )
    }

    fun normalizeNetwork(n: String): String = when (n.lowercase()) {
        "raw", "tcp" -> "tcp"
        "ws", "websocket" -> "ws"
        "grpc" -> "grpc"
        "xhttp", "splithttp" -> "xhttp"
        "httpupgrade" -> "httpupgrade"
        "kcp", "mkcp" -> "kcp"
        "h2", "http" -> "xhttp" // legacy h2 transport removed upstream
        else -> n.lowercase()
    }

    /**
     * Validation error or null. Locked profiles validate the same.
     * Generated-config only: a pasted JSON config is never
     * passed through — its first supported outbound is extracted
     * into the structured Go profile and Go generates the
     * runtime config (SOCKS 1080, TLS verification always on).
     * Legacy allowInsecure / insecure=1 is translated by Go to
     * pin/verify, never honoured as insecure. Fields the Go
     * structured schema cannot express (salamander obfs, kcp
     * seed/header, tcp http header) fail here plainly instead
     * of being silently dropped.
     */
    fun validate(profile: TunnelProfile): String? {
        val cfg = profile.xrayConfig.trim()
        if (cfg.isBlank()) return "Paste an Xray link (vless://, vmess://, trojan://, ss://, hysteria2://) or JSON config."
        val link = (if (looksLikeJson(cfg)) parseJsonLink(cfg)
            else parseLink(cfg))
            ?: return if (looksLikeJson(cfg)) {
                "JSON config has no supported outbound " +
                    "(vless/vmess/trojan/shadowsocks/hysteria)."
            } else {
                "Link could not be parsed — check protocol, host and port."
            }
        if (link.port !in 1..65535) return "Port must be 1–65535."
        if (link.security == "reality" && link.publicKey.isBlank())
            return "Reality needs a public key (pbk)."
        if (link.obfs.isNotEmpty())
            return "Hysteria2 obfs '${link.obfs}' is not supported " +
                "by the generated-config engine yet."
        if (link.seed.isNotBlank() ||
            (link.headerType.isNotBlank() &&
                link.headerType != "none")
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

    /** Pin as lowercase hex, or null when malformed. Accepts
     *  colon/space grouped hex and base64 (link pinSHA256). */
    /** Comma-separated pins (Go schema) as hex list, or null. */
    fun normalizePins(raw: String): String? {
        val parts = raw.split(",").map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val normalized = parts.map { normalizePin(it) ?: return null }
        return normalized.joinToString(",")
    }

    fun normalizePin(raw: String): String? {
        val t = raw.trim()
        val hex = t.replace(":", "").replace(" ", "").lowercase()
        if (hex.length == 64 && hex.all { it in "0123456789abcdef" }) {
            return hex
        }
        return try {
            val bytes = java.util.Base64.getDecoder().decode(t)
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
        parseLink(cfg)?.let { return it.summary }
        if (looksLikeJson(cfg)) {
            return parseJsonLink(cfg)?.summary ?: "XRAY · JSON"
        }
        return "XRAY"
    }

    /** Link name (#fragment / JSON tag) for import naming. */
    fun linkName(text: String): String {
        val cfg = text.trim()
        return (if (looksLikeJson(cfg)) parseJsonLink(cfg)
            else parseLink(cfg))?.name?.trim().orEmpty()
    }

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
     */
    fun structuredProfileJson(profile: TunnelProfile): String {
        val raw = profile.xrayConfig.trim()
        val link = (if (looksLikeJson(raw)) parseJsonLink(raw)
            else parseLink(raw))
            ?: throw IllegalArgumentException(
                "unparseable xray link",
            )
        val o = JSONObject()
        o.put("protocol", link.protocol)
        o.put("address", link.host)
        o.put("port", link.port)
        when (link.protocol) {
            "vless" -> {
                o.put("id", link.id)
                if (link.flow.isNotBlank()) o.put("flow", link.flow)
                o.put("encryption", "none")
            }
            "vmess" -> {
                o.put("id", link.id)
                o.put("cipher", link.method.ifBlank { "auto" })
            }
            "trojan" -> {
                o.put("password", link.id)
                if (link.flow.isNotBlank()) o.put("flow", link.flow)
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
        val sni = profile.xraySni.ifBlank { link.sni }
        val host = profile.xrayWsHost.ifBlank { link.hostHeader }
        val path = profile.xrayWsPath.ifBlank { link.path }
        if (sni.isNotBlank()) o.put("serverName", sni)
        if (host.isNotBlank()) o.put("host", host)
        if (path.isNotBlank()) o.put("path", path)
        if (link.serviceName.isNotBlank()) {
            o.put("serviceName", link.serviceName)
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
        val pin = normalizePins(
            profile.xrayPinnedPeerCertSha256
                .ifBlank { link.pinnedPeerCertSha256 },
        )
        if (pin != null) o.put("pinnedPeerCertSha256", pin)
        val verifyName = profile.xrayVerifyPeerCertByName
            .ifBlank { link.verifyPeerCertByName }
        if (verifyName.isNotBlank()) {
            o.put("verifyPeerCertByName", verifyName)
        } else if (pin == null && link.allowInsecureLegacy) {
            // Legacy translation happens in Go: verify against
            // roots for serverName/host, never skip verification.
            o.put("allowInsecure", true)
        }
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
        val comboSni = profile.xraySni.ifBlank {
            val raw = profile.xrayConfig.trim()
            (if (looksLikeJson(raw)) parseJsonLink(raw)
            else parseLink(raw))?.sni.orEmpty()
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

    /**
     * hysteria2://auth@host[:port]/?sni=&pinSHA256=&obfs=
     * salamander&obfs-password=#name (hy2:// alias). insecure=1
     * is deliberately unread — verification stays on, pinSHA256
     * is the self-signed path. Multi-port / realm forms reject.
     */
    private fun parseHysteria2(text: String): Link? {
        val uri = URI(text)
        val host = uri.host ?: return null
        if (host.contains(',')) return null // multi-port form
        val auth = URLDecoder.decode(uri.rawUserInfo ?: return null, "UTF-8")
        if (auth.isBlank()) return null
        val p = q(uri)
        return Link(
            protocol = "hysteria", host = host,
            port = if (uri.port > 0) uri.port else 443,
            id = auth, network = "hysteria", security = "tls",
            sni = p["sni"] ?: p["peer"] ?: "",
            fingerprint = p["fp"] ?: "",
            alpn = p["alpn"] ?: "",
            pinnedPeerCertSha256 = p["pinSHA256"]
                ?: p["pinnedPeerCertSha256"] ?: "",
            verifyPeerCertByName = p["verifyPeerCertByName"] ?: "",
            allowInsecureLegacy = p["insecure"] == "1" ||
                p["allowInsecure"] == "1",
            obfs = (p["obfs"] ?: "").lowercase(),
            obfsPassword = p["obfs-password"] ?: p["obfsPassword"] ?: "",
            name = uri.rawFragment?.let {
                URLDecoder.decode(it, "UTF-8")
            } ?: "",
        )
    }

    /**
     * Extract the first supported outbound from a pasted Xray
     * JSON config as a [Link]; the runtime config is then
     * regenerated from it (generated-config only). Unsupported
     * protocols/transports and allowInsecure never carry over.
     */
    fun parseJsonLink(raw: String): Link? {
        val root = try {
            JSONObject(raw.trim())
        } catch (e: Exception) {
            return null
        }
        val outbounds = root.optJSONArray("outbounds") ?: return null
        for (i in 0 until outbounds.length()) {
            val o = outbounds.optJSONObject(i) ?: continue
            val protocol = o.optString("protocol").lowercase()
            if (protocol !in setOf(
                    "vless", "vmess", "trojan", "shadowsocks", "hysteria",
                )
            ) {
                continue
            }
            val settings = o.optJSONObject("settings") ?: continue
            val stream = o.optJSONObject("streamSettings")
            val network = normalizeNetwork(
                stream?.optString("network", "tcp") ?: "tcp",
            )
            val security = (stream?.optString("security", "none")
                ?: "none").lowercase()
            val tls = stream?.optJSONObject("tlsSettings")
            val reality = stream?.optJSONObject("realitySettings")
            val ws = stream?.optJSONObject("wsSettings")
            val grpc = stream?.optJSONObject("grpcSettings")
            val xhttp = stream?.optJSONObject("xhttpSettings")
            val hysteria = stream?.optJSONObject("hysteriaSettings")
            var host = ""
            var port = 0
            var id = ""
            var method = ""
            var flow = ""
            when (protocol) {
                "vless", "vmess" -> {
                    val vnext = settings.optJSONArray("vnext")
                        ?.optJSONObject(0) ?: continue
                    host = vnext.optString("address")
                    port = vnext.optInt("port", 443)
                    val user = vnext.optJSONArray("users")
                        ?.optJSONObject(0) ?: continue
                    id = user.optString("id")
                    flow = user.optString("flow")
                    method = user.optString("security", "auto")
                }
                "trojan", "shadowsocks" -> {
                    val server = settings.optJSONArray("servers")
                        ?.optJSONObject(0) ?: continue
                    host = server.optString("address")
                    port = server.optInt("port", 443)
                    id = server.optString("password")
                    flow = server.optString("flow")
                    method = server.optString("method")
                }
                "hysteria" -> {
                    if (settings.optInt("version", 2) != 2) continue
                    host = settings.optString("address")
                    port = settings.optInt("port", 443)
                    id = hysteria?.optString("auth").orEmpty()
                }
            }
            if (host.isBlank() || id.isBlank() || port !in 1..65535) {
                continue
            }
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
            return Link(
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
                    .ifBlank { reality?.optString("serverName").orEmpty() },
                hostHeader = ws?.optJSONObject("headers")
                    ?.optString("Host").orEmpty()
                    .ifBlank { xhttp?.optString("host").orEmpty() },
                path = ws?.optString("path").orEmpty()
                    .ifBlank { xhttp?.optString("path").orEmpty() },
                serviceName = grpc?.optString("serviceName").orEmpty(),
                flow = flow,
                fingerprint = tls?.optString("fingerprint").orEmpty()
                    .ifBlank { reality?.optString("fingerprint").orEmpty() },
                publicKey = reality?.optString("publicKey").orEmpty(),
                shortId = reality?.optString("shortId").orEmpty(),
                spiderX = reality?.optString("spiderX").orEmpty(),
                pinnedPeerCertSha256 = tls
                    ?.optString("pinnedPeerCertSha256").orEmpty(),
                verifyPeerCertByName = tls
                    ?.optString("verifyPeerCertByName").orEmpty(),
                allowInsecureLegacy = tls
                    ?.optBoolean("allowInsecure", false) ?: false,
                obfs = obfs, obfsPassword = obfsPassword,
                name = o.optString("tag")
                    .takeIf { it != "proxy" }.orEmpty(),
            )
        }
        return null
    }
}
