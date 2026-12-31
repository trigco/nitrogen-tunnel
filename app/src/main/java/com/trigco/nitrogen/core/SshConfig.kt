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
 * ([host] [port] [host_port] [proxy_host] [proxy_port]
 * [proxy_host_port] [sni] [protocol] [method] [ua] [crlf]
 * [lf] [cr] [split] [instant_split] [delay_split]) plus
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

    /** Expand [template] for this profile (split markers kept
     *  as the relay sentinels SshDialer sends in parts). */
    fun expandPayload(profile: TunnelProfile): String {
        val remote = OpenVpnConfig.Remote(
            profile.sshHost.trim(), profile.sshPort, "tcp",
        )
        return OpenVpnConfig.expandPayload(
            profile.sshPayload
                .replace("[ssh_host_port]", "[host_port]")
                .replace("[ssh_host]", "[host]")
                .replace("[ssh_port]", "[port]"),
            remote,
            profile.sshProxyHost.trim(),
            profile.sshProxyPort,
            profile.sshSni.trim(),
        )
    }

    /** True when an expanded payload opens with an HTTP verb,
     *  so a proxy response (200/101) should be read. Raw
     *  payloads splice straight into the SSH banner. */
    fun payloadLooksHttp(expanded: String): Boolean {
        val head = expanded.trimStart()
        return listOf(
            "CONNECT ", "GET ", "POST ", "HEAD ", "PUT ",
            "OPTIONS ", "PATCH ",
        ).any { head.startsWith(it) }
    }

    /** Validate a profile before any permission prompt.
     *  Returns a plain error, or null when connectable. */
    fun validate(profile: TunnelProfile): String? {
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

    /** Normalize a user/panel fingerprint for comparison:
     *  strips "SHA256:", padding, colons, case. */
    fun normalizeFingerprint(raw: String): String =
        raw.trim()
            .removePrefix("SHA256:")
            .removePrefix("sha256:")
            .replace(":", "")
            .trimEnd('=')
            .lowercase()

    /** True when [pinned] (any accepted spelling) matches the
     *  presented host key. Empty pin = not pinned. */
    fun fingerprintMatches(
        pinned: String,
        hostKeyBlob: ByteArray,
    ): Boolean {
        val want = normalizeFingerprint(pinned)
        if (want.isEmpty()) return false
        return want == normalizeFingerprint(
            fingerprintSha256(hostKeyBlob),
        ) || want == normalizeFingerprint(
            fingerprintMd5Hex(hostKeyBlob),
        )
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
            "http-proxy", "proxy" -> SshMode.HTTP_PROXY
            "proxy-payload" -> SshMode.HTTP_PROXY_PAYLOAD
            "socks5" -> SshMode.SOCKS5_PROXY
            "socks4" -> SshMode.SOCKS4_PROXY
            "ssl", "ssl-sni", "sni", "tls" -> SshMode.SSL_SNI
            "proxy-ssl", "proxy-sni" -> SshMode.PROXY_SNI
            "ws", "websocket" -> SshMode.WS
            "ws-tls", "wss" -> SshMode.WS_TLS
            "ws-proxy" -> SshMode.WS_PROXY
            "slowdns", "dns" -> SshMode.SLOWDNS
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
