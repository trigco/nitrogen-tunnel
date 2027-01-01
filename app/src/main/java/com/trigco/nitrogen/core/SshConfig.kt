package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.isValidPublicKey
import java.security.MessageDigest
import java.util.Base64

/**
 * SSH profile validation, payload expansion and import parsing.
 * Pure logic (no Android, no sockets) so unit tests cover it.
 * Payload placeholders match the OpenVPN relay exactly
 * (case-insensitive: [host] [port] [host_port] [ssh]
 * [proxy_host] [proxy_port] [proxy_host_port] [sni]
 * [protocol] [version] [method] [ua] [uri] [referer]
 * [auth] [raw] [netData] [crlf] [crlf*2] [lf] [cr] [lfcr]
 * [split] [instant_split] [delay_split]) plus
 * [ssh_host]/[ssh_port] aliases users bring from DarkTunnel.
 */
object SshConfig {

    class ConfigException(message: String) : Exception(message)

    /** Modes that dial an HTTP proxy first. */
    val proxyModes = setOf(
        SshMode.HTTP_PROXY, SshMode.HTTP_PROXY_PAYLOAD,
        SshMode.SOCKS5_PROXY, SshMode.SOCKS4_PROXY,
        SshMode.PROXY_SNI, SshMode.WS_PROXY,
    )

    /** Modes whose outer stream is TLS with an SNI. */
    val tlsModes = setOf(
        SshMode.SSL_SNI, SshMode.PROXY_SNI, SshMode.WS_TLS,
    )

    val wsModes = setOf(SshMode.WS, SshMode.WS_TLS, SshMode.WS_PROXY)

    fun modeLabel(mode: SshMode): String = when (mode) {
        SshMode.DIRECT -> "Direct"
        SshMode.DIRECT_PAYLOAD -> "Direct + payload"
        SshMode.HTTP_PROXY -> "HTTP proxy"
        SshMode.HTTP_PROXY_PAYLOAD -> "Proxy + payload"
        SshMode.SOCKS5_PROXY -> "SOCKS5 proxy"
        SshMode.SOCKS4_PROXY -> "SOCKS4 proxy"
        SshMode.SSL_SNI -> "SSL / SNI"
        SshMode.PROXY_SNI -> "Proxy + SSL/SNI"
        SshMode.WS -> "WebSocket"
        SshMode.WS_TLS -> "WebSocket TLS"
        SshMode.WS_PROXY -> "WebSocket via proxy"
        SshMode.SLOWDNS -> "SlowDNS (dnstt)"
    }

    /** Ready payload templates; [host] = SSH host. 101 first:
     *  the Switching Protocols style carriers accept. */
    val payloadPresets: List<Pair<String, String>> = listOf(
        "101 Switching Protocols" to
            "GET / HTTP/1.1[crlf]Host: [host][crlf]" +
            "Upgrade: websocket[crlf]Connection: Upgrade[crlf][crlf]",
        "CONNECT" to
            "CONNECT [host_port] HTTP/1.1[crlf]Host: [host_port]" +
            "[crlf][crlf]",
        "CONNECT + split" to
            "CONNECT [host_port] [protocol][crlf]Host: [host]" +
            "[crlf][split]Connection: Keep-Alive[crlf][crlf]",
        "GET + host" to
            "GET http://[host]/ HTTP/1.1[crlf]Host: [host][crlf]" +
            "Connection: Keep-Alive[crlf][crlf]",
        "HEAD + delay split" to
            "HEAD / HTTP/1.1[crlf]Host: [host][crlf][delay_split]" +
            "Connection: Keep-Alive[crlf][crlf]",
    )

    /** Expand the profile payload (split markers kept as the
     *  relay sentinels SshDialer sends in parts). Placeholder
     *  set and case-insensitivity live in
     *  [OpenVpnConfig.expandPayload]; proxy credentials feed
     *  [auth] and are never logged. */
    fun expandPayload(profile: TunnelProfile): String {
        val remote = OpenVpnConfig.Remote(
            profile.sshHost.trim(), profile.sshPort, "tcp",
        )
        return OpenVpnConfig.expandPayload(
            profile.sshPayload,
            remote,
            profile.sshProxyHost.trim(),
            profile.sshProxyPort,
            profile.sshSni.trim(),
            profile.sshProxyUsername,
            profile.sshProxyPassword,
        )
    }

    /** True when an expanded payload opens with an HTTP
     *  request line, so a proxy response (200/101) should be
     *  read. Raw payloads splice into the SSH banner. */
    fun payloadLooksHttp(expanded: String): Boolean =
        OpenVpnConfig.payloadLooksHttp(expanded)

    /** Validate a profile before any permission prompt.
     *  Returns a plain error, or null when connectable. */
    fun validate(profile: TunnelProfile): String? {
        if (profile.configError.isNotEmpty()) {
            return "This profile uses a mode or transport " +
                "this version does not know, so it cannot " +
                "connect. Edit it and pick a known mode."
        }
        if (!isValidFingerprint(profile.sshHostKeyFingerprint)) {
            return "That host key fingerprint is not valid " +
                "(SHA256:… base64, or MD5 hex)."
        }
        if (profile.sshMode == SshMode.SOCKS4_PROXY &&
            profile.sshSocks4UserId.any {
                it == '\u0000' || it.isWhitespace()
            }
        ) {
            return "SOCKS4 userid cannot contain spaces."
        }
        val host = profile.sshHost.trim()
        if (host.isEmpty() || host.any { it.isWhitespace() }) {
            return "Enter the SSH host."
        }
        if (profile.sshPort !in 1..65535) {
            return "SSH port must be 1-65535 (any port works)."
        }
        if (profile.sshUsername.isBlank()) {
            return "Enter the SSH username."
        }
        if (profile.sshPassword.isEmpty() &&
            profile.sshPrivateKey.isBlank()
        ) {
            return "Enter the SSH password or a private key."
        }
        if (profile.sshPrivateKey.isNotBlank() &&
            !looksLikePrivateKey(profile.sshPrivateKey)
        ) {
            return "That does not look like a private key " +
                "(OpenSSH or PEM, RSA/ECDSA/Ed25519)."
        }
        when (profile.sshMode) {
            in proxyModes -> {
                if (profile.sshProxyHost.isBlank() ||
                    profile.sshProxyPort !in 1..65535
                ) {
                    return "Enter the proxy host and port " +
                        "for this mode."
                }
            }
            SshMode.SSL_SNI -> {
                if (profile.sshSni.isBlank() &&
                    profile.sshProxyHost.isBlank()
                ) {
                    return "Enter the SNI hostname for SSL mode " +
                        "(or a proxy host to wrap to)."
                }
                if (profile.sshProxyHost.isNotBlank() &&
                    profile.sshProxyPort !in 1..65535
                ) {
                    return "Enter the SSL proxy port, or clear " +
                        "the proxy host to wrap straight to " +
                        "the SSH server."
                }
            }
            SshMode.SLOWDNS -> {
                if (profile.sshDnsDomain.isBlank() ||
                    !isValidPublicKey(profile.sshDnsPublicKey.trim())
                ) {
                    return "SlowDNS needs the provider NS " +
                        "domain (exactly as given) and its " +
                        "64-hex public key."
                }
                if (profile.sshDnsTransport == Transport.TCP) {
                    return "SlowDNS resolver transport must " +
                        "be UDP, DoH or DoT."
                }
            }
            else -> Unit
        }
        // SNI validated at profile time, not only dial time:
        // invalid SNI, or empty SNI with only an IP fallback,
        // can never connect in an SSL mode. Same rule the
        // dialer enforces (OpenVpnConfig.requireSni), with
        // the same per-mode fallback host.
        val sniFallback = when (profile.sshMode) {
            SshMode.SSL_SNI ->
                profile.sshProxyHost.ifBlank { host }
            SshMode.PROXY_SNI -> host
            SshMode.WS_TLS ->
                profile.sshWsHost.ifBlank { host }
            SshMode.WS_PROXY ->
                if (profile.sshSni.isBlank()) null else host
            else -> null
        }
        if (sniFallback != null) {
            try {
                OpenVpnConfig.requireSni(
                    profile.sshSni, sniFallback,
                )
            } catch (e: IllegalStateException) {
                return e.message
            }
        }
        if (profile.sshMode == SshMode.HTTP_PROXY_PAYLOAD &&
            profile.sshPayload.isBlank()
        ) {
            return "Enter a payload, or pick HTTP proxy mode."
        }
        if (profile.sshMode == SshMode.DIRECT_PAYLOAD &&
            profile.sshPayload.isBlank()
        ) {
            return "Enter a payload, or pick Direct mode."
        }
        if (profile.sshUdpgwPort !in 0..65535) {
            return "udpgw port must be 0 (off) or 1-65535."
        }
        return null
    }

    /** Exact Go-core config for provider SlowDNS. Pure so the
     *  JSON contract is unit-tested: dnsttCompat wire format,
     *  TXT only, adaptive MTU, no inherited DNS-profile
     *  MTU/workers/records, resolver user value or 8.8.8.8. */
    data class SlowDnsTransport(
        val domain: String,
        val publicKey: String,
        val resolver: String,
        val transport: String,
        val recordTypes: List<String>,
        val mtu: Int,
        val bufferSizeKB: Int,
        val dnsWorkers: Int,
        val dnsttCompat: Boolean,
        val connectTimeoutSeconds: Int,
    )

    fun slowDnsTransport(profile: TunnelProfile): SlowDnsTransport {
        require(profile.sshDnsTransport != Transport.TCP) {
            "SlowDNS resolver transport must be UDP, DoH or DoT."
        }
        return SlowDnsTransport(
            domain = profile.sshDnsDomain.trim(),
            publicKey = profile.sshDnsPublicKey.trim(),
            resolver = profile.sshDnsResolver.trim()
                .ifEmpty { "8.8.8.8" },
            transport = profile.sshDnsTransport.name.lowercase(),
            recordTypes = listOf("txt"),
            mtu = 0,
            bufferSizeKB = 0,
            dnsWorkers = 0,
            dnsttCompat = true,
            connectTimeoutSeconds = 20,
        )
    }

    /** Parse a SlowDNS resolver transport; null = unknown
     *  (callers reject, never silently fall back). */
    fun parseDnsTransport(raw: String): Transport? =
        when (raw.trim().uppercase()) {
            "", "UDP" -> Transport.UDP
            "DOH" -> Transport.DOH
            "DOT" -> Transport.DOT
            else -> null
        }

    fun looksLikePrivateKey(text: String): Boolean {
        val t = text.trim()
        return t.contains("PRIVATE KEY-----") &&
            t.startsWith("-----BEGIN")
    }

    /** Key algorithm named by an OpenSSH/PEM private key
     *  header, for UI copy only ("" when unknown). */
    fun privateKeyKind(text: String): String = when {
        text.contains("OPENSSH PRIVATE KEY") -> "OpenSSH"
        text.contains("RSA PRIVATE KEY") -> "RSA"
        text.contains("EC PRIVATE KEY") -> "ECDSA"
        text.contains("DSA PRIVATE KEY") -> "DSA"
        text.contains("PRIVATE KEY") -> "PKCS#8"
        else -> ""
    }

    // ---- host key fingerprint --------------------------------------
    /** OpenSSH-style "SHA256:base64" fingerprint of a host key
     *  blob (the raw SSH wire key JSch hands the repository). */
    fun fingerprintSha256(hostKeyBlob: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(hostKeyBlob)
        return "SHA256:" + Base64.getEncoder()
            .withoutPadding().encodeToString(digest)
    }

    fun fingerprintMd5Hex(hostKeyBlob: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(hostKeyBlob)
            .joinToString(":") { "%02x".format(it) }

    /**
     * Normalize a user/panel fingerprint to a canonical
     * comparable form. SHA256 base64 is CASE-SENSITIVE and
     * is preserved exactly (lowercasing it, as before,
     * could make a different key compare equal in the
     * folded space and rejected the real spelling's
     * identity); only the "SHA256:" prefix case and
     * padding are canonicalised. MD5 hex is case-insensitive
     * and canonicalises to lowercase without colons. A bare
     * 43-char base64 body is read as SHA256; 32 hex chars
     * (colon pairs or not) as MD5. Anything else is
     * returned trimmed-but-unmatched (never equal to a real
     * fingerprint) and [isValidFingerprint] rejects it.
     */
    fun normalizeFingerprint(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        val body = when {
            t.startsWith("SHA256:", ignoreCase = true) ->
                t.substring(7).trim()
            else -> null
        }
        if (body != null) {
            return "SHA256:" + body.trimEnd('=')
        }
        val noColons = t.replace(":", "")
        if (noColons.length == 32 &&
            noColons.all {
                it in '0'..'9' || it in 'a'..'f' ||
                    it in 'A'..'F'
            }
        ) {
            return noColons.lowercase()
        }
        val bare = t.trimEnd('=')
        if (bare.length == 43 && isBase64(bare)) {
            return "SHA256:$bare"
        }
        return t
    }

    private fun isBase64(s: String): Boolean = s.all {
        it in 'A'..'Z' || it in 'a'..'z' ||
            it in '0'..'9' || it == '+' || it == '/'
    }

    /**
     * True for "" (unpinned) or a well-formed pin: SHA256
     * base64 decoding to exactly 32 bytes (43 chars, or 44
     * with one "=" pad), or MD5 32-hex / colon pairs.
     */
    fun isValidFingerprint(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty()) return true
        val canonical = normalizeFingerprint(t)
        if (canonical.startsWith("SHA256:")) {
            val body = canonical.substring(7)
            if (body.length != 43 || !isBase64(body)) {
                return false
            }
            return try {
                Base64.getDecoder().decode("$body=").size == 32
            } catch (_: Exception) {
                false
            }
        }
        return canonical.length == 32 && canonical.all {
            it in '0'..'9' || it in 'a'..'f'
        }
    }

    /** True when [pinned] (any accepted spelling) matches the
     *  presented host key. Empty pin = not pinned. SHA256
     *  comparison is case-sensitive. */
    fun fingerprintMatches(
        pinned: String,
        hostKeyBlob: ByteArray,
    ): Boolean {
        if (!isValidFingerprint(pinned)) return false
        val want = normalizeFingerprint(pinned)
        if (want.isEmpty()) return false
        return want == normalizeFingerprint(
            fingerprintSha256(hostKeyBlob),
        ) || want == normalizeFingerprint(
            fingerprintMd5Hex(hostKeyBlob),
        )
    }

    /**
     * Hostnames that may be resolved before the tunnel is
     * up, by mode — resolving anything else leaks the real
     * endpoint to the system resolver for no benefit:
     * SlowDNS resolves nothing (the provider NS domain is
     * reached through the DNS tunnel itself; the SSH host
     * is never dialed directly), proxy modes resolve only
     * the proxy (the target is resolved by the proxy), and
     * direct/SSL/WS resolve only the actual TCP target
     * (the front/proxy host when one is set, else the SSH
     * host — never both, never the SNI/WS-Host header).
     */
    fun preResolveHosts(profile: TunnelProfile): List<String> {
        val host = profile.sshHost.trim()
        val proxy = profile.sshProxyHost.trim()
        val target = when (profile.sshMode) {
            SshMode.SLOWDNS -> return emptyList()
            in proxyModes -> proxy
            SshMode.SSL_SNI, SshMode.WS, SshMode.WS_TLS ->
                proxy.ifEmpty { host }
            else -> host
        }
        return listOf(target).filter { it.isNotEmpty() }
    }

    // ---- import parsing ---------------------------------------------
    data class ParsedLink(
        val host: String,
        val port: Int,
        val username: String,
        val password: String,
        /** ?sni= / ?mode=ssl / ?name= query extras. */
        val sni: String = "",
        val mode: SshMode? = null,
        val name: String = "",
    )

    /**
     * Parse `ssh://user:pass@host:port`, `user@host:port` or
     * `host:port@user:pass` (injector order). Null when the
     * text is not one of those shapes.
     */
    fun parseLink(text: String): ParsedLink? {
        var t = text.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        val hadScheme = t.startsWith("ssh://", ignoreCase = true)
        if (hadScheme) t = t.substring(6)
        // Query extras: ?sni=www.youtube.com&mode=ssl&name=BD
        var querySni = ""
        var queryMode: SshMode? = null
        var queryName = ""
        val q = t.indexOf('?')
        if (q >= 0) {
            val query = t.substring(q + 1)
            t = t.substring(0, q)
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = pair.substring(0, eq).lowercase()
                val value = urlDecode(pair.substring(eq + 1))
                when (key) {
                    "sni" -> querySni = value
                    "name" -> queryName = value
                    "mode" -> queryMode = modeFromName(value)
                }
            }
        }
        t = t.removeSuffix("/")
        // Injector order host:port@user:pass has no scheme and
        // the @ part carries no dot-less username ambiguity we
        // can resolve safely; only accept it when the left side
        // ends in :digits and right side has a colon.
        val at = t.lastIndexOf('@')
        if (at <= 0 || at == t.lastIndex) return null
        val left = t.substring(0, at)
        val right = t.substring(at + 1)
        fun hostPort(s: String): Pair<String, Int>? {
            val colon = s.lastIndexOf(':')
            if (colon <= 0) return s to 22
            val port = s.substring(colon + 1).toIntOrNull()
                ?: return null
            if (port !in 1..65535) return null
            return s.substring(0, colon) to port
        }
        fun userPass(s: String): Pair<String, String> {
            val colon = s.indexOf(':')
            return if (colon < 0) {
                urlDecode(s) to ""
            } else {
                urlDecode(s.substring(0, colon)) to
                    urlDecode(s.substring(colon + 1))
            }
        }
        val leftHp = hostPort(left)
        val rightHp = hostPort(right)
        return when {
            // user[:pass]@host[:port] (standard / ssh://)
            rightHp != null && rightHp.first.contains('.') ||
                hadScheme && rightHp != null -> {
                val (user, pass) = userPass(left)
                if (user.isEmpty()) {
                    null
                } else {
                    ParsedLink(
                        rightHp!!.first, rightHp.second, user, pass,
                        querySni, queryMode, queryName,
                    )
                }
            }
            // host:port@user:pass (injector order)
            leftHp != null && left.contains(':') &&
                right.contains(':') -> {
                val (user, pass) = userPass(right)
                if (user.isEmpty()) {
                    null
                } else {
                    ParsedLink(
                        leftHp.first, leftHp.second, user, pass,
                        querySni, queryMode, queryName,
                    )
                }
            }
            else -> null
        }
    }

    /** Mode from a link/panel spelling (ssl, ws-tls, …). */
    fun modeFromName(raw: String): SshMode? =
        when (raw.trim().lowercase().replace('_', '-')) {
            "direct" -> SshMode.DIRECT
            "direct-payload", "payload" -> SshMode.DIRECT_PAYLOAD
            "http-proxy", "proxy", "http" -> SshMode.HTTP_PROXY
            "proxy-payload", "http-proxy-payload" ->
                SshMode.HTTP_PROXY_PAYLOAD
            "socks5", "socks5-proxy" -> SshMode.SOCKS5_PROXY
            "socks4", "socks4-proxy", "socks4a" ->
                SshMode.SOCKS4_PROXY
            "ssl", "ssl-sni", "sni", "tls" -> SshMode.SSL_SNI
            "proxy-ssl", "proxy-sni", "ssl-proxy" ->
                SshMode.PROXY_SNI
            "ws", "websocket" -> SshMode.WS
            "ws-tls", "wss" -> SshMode.WS_TLS
            "ws-proxy", "websocket-proxy" -> SshMode.WS_PROXY
            "slowdns", "slow-dns", "dns", "dnstt" ->
                SshMode.SLOWDNS
            else -> SshMode.entries.firstOrNull {
                it.name.equals(raw.trim(), ignoreCase = true)
            }
        }

    private fun urlDecode(s: String): String = try {
        java.net.URLDecoder.decode(s, "UTF-8")
    } catch (_: Exception) {
        s
    }

    /** Parallel connections clamped to the offered 1/2/4. */
    fun connections(profile: TunnelProfile): Int =
        when (profile.sshConnections) {
            2 -> 2
            4 -> 4
            else -> 1
        }
}

/**
 * Error/message sanitiser for SSH surfaces (status, logs,
 * crash trail, notification). Locked profiles: class +
 * stage ONLY — the raw message may embed the hidden host,
 * proxy, SNI, username, password or payload and must never
 * reach any surface. Unlocked profiles: the message is
 * kept useful but every profile secret/endpoint value and
 * any IP:port / host:port shape is stripped, because
 * exception text from sockets/proxies routinely embeds
 * them and logs get shared for support.
 */
object Redact {

    private fun safeStage(stage: String): String {
        val cleaned = stage.trim().lowercase()
            .filter { it.isLetterOrDigit() || it == ' ' ||
                it == '-' }
            .trim()
        return cleaned.ifEmpty { "connect" }
            .take(40)
    }

    private fun safeClass(error: Throwable?): String {
        val name = error?.javaClass?.simpleName.orEmpty()
            .filter { it.isLetterOrDigit() || it == '_' }
        return name.ifEmpty { "Error" }
    }

    /** Locked: "SSH failed (stage, ClassName)" and nothing
     *  else. Unlocked: sanitised message (see [safeMessage]). */
    fun safeError(
        profile: TunnelProfile,
        error: Throwable?,
        stage: String,
    ): String {
        val st = safeStage(stage)
        if (profile.locked) {
            return "Connection failed ($st, " +
                "${safeClass(error)}). " +
                "Locked profile details are hidden."
        }
        val message = error?.message?.takeIf {
            it.isNotBlank()
        } ?: return "SSH failed ($st, ${safeClass(error)})."
        return safeMessage(profile, message, stage)
    }

    /** Sanitise a free-form SSH message for display/log. */
    fun safeMessage(
        profile: TunnelProfile,
        message: String?,
        stage: String,
    ): String {
        val st = safeStage(stage)
        if (profile.locked) {
            return "Connection failed ($st). " +
                "Locked profile details are hidden."
        }
        var out = message?.trim().orEmpty()
        if (out.isEmpty()) return "SSH failed ($st)."
        // Exact profile values first, longest first so a
        // host:port or payload fragment cannot survive via
        // a shorter overlapping value. Case-insensitive:
        // resolvers/proxies echo hosts in either case.
        val secrets = buildList {
            add(profile.sshHost)
            add(profile.sshProxyHost)
            add(profile.sshSni)
            add(profile.sshWsHost)
            add(profile.sshUsername)
            add(profile.sshPassword)
            add(profile.sshProxyUsername)
            add(profile.sshProxyPassword)
            add(profile.sshSocks4UserId)
            add(profile.sshKeyPassphrase)
            add(profile.sshHostKeyFingerprint)
            add(profile.sshDnsDomain)
            add(profile.sshDnsPublicKey)
            add(profile.sshPayload)
            add(profile.sshPrivateKey)
            // Payload as actually sent (expanded) and its
            // line fragments, in case a proxy echoes it back.
            runCatching { add(SshConfig.expandPayload(profile)) }
            profile.sshPayload
                .split(Regex("\\[[a-z_]+]"))
                .forEach { add(it) }
            profile.sshPrivateKey.lines().forEach { add(it) }
            // Every other engine too: this sanitiser now guards
            // OpenVPN/Xray/WireGuard/DNS error surfaces, whose
            // exceptions embed the same class of secret.
            add(profile.domain)
            add(profile.publicKey)
            add(profile.ovpnUsername)
            add(profile.ovpnPassword)
            add(profile.ovpnAltUsername)
            add(profile.ovpnAltPassword)
            add(profile.ovpnProxyHost)
            add(profile.ovpnProxyUsername)
            add(profile.ovpnProxyPassword)
            add(profile.ovpnPayload)
            add(profile.ovpnSni)
            // Remote hosts + inline auth from the .ovpn config.
            profile.ovpnConfig.lines().forEach { line ->
                val t = line.trim()
                if (t.lowercase().startsWith("remote ")) {
                    add(t.split(Regex("\\s+")).getOrNull(1)
                        .orEmpty())
                }
            }
            runCatching {
                val parsed = OpenVpnConfig.parse(
                    profile.ovpnConfig,
                )
                add(parsed.inlineUsername)
                add(parsed.inlinePassword)
            }
            add(profile.xrayConfig)
            add(profile.xrayProxyHost)
            add(profile.xrayProxyUsername)
            add(profile.xrayProxyPassword)
            add(profile.xrayPayload)
            add(profile.xraySni)
            add(profile.xrayWsHost)
            add(profile.xrayDnsDomain)
            add(profile.xrayDnsPublicKey)
            // WireGuard private/preshared keys + endpoint host.
            profile.wgConfig.lines().forEach { line ->
                val t = line.trim()
                val lower = t.lowercase()
                if (lower.startsWith("privatekey") ||
                    lower.startsWith("presharedkey") ||
                    lower.startsWith("endpoint")
                ) {
                    add(t.substringAfter('=', "").trim()
                        .substringBeforeLast(':'))
                }
            }
        }.map { it.trim() }
            .filter { it.length >= 3 }
            .distinct()
            .sortedByDescending { it.length }
        for (secret in secrets) {
            out = out.replace(secret, "[hidden]", ignoreCase = true)
        }
        // Endpoint shapes that are not literal profile values
        // (resolved IPs, front hosts): [v6]:port, ipv4:port,
        // ipv4, hostname:port, user:pass@ authority.
        out = out.replace(
            Regex("\\[[0-9A-Fa-f:]+](:\\d{1,5})?"), "[hidden]",
        )
        out = out.replace(
            Regex(
                "\\b(?:\\d{1,3}\\.){3}\\d{1,3}" +
                    "(?::\\d{1,5})?\\b",
            ),
            "[hidden]",
        )
        out = out.replace(
            Regex(
                "\\b[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+:\\d{1,5}\\b",
            ),
            "[hidden]",
        )
        out = out.replace(
            Regex("[^\\s/@:]+:[^\\s/@]+@"), "[hidden]@",
        )
        out = out.replace(Regex("\\s+"), " ").trim()
        if (out.isEmpty() || out == "[hidden]") {
            return "SSH failed ($st)."
        }
        return out.take(300)
    }
}
