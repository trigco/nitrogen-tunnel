package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.TunnelProfile

/**
 * Pure-JVM .ovpn parsing/validation/rewriting (v0.8.48).
 *
 * The OpenVPN3 core does the real protocol work; this layer only
 * answers the questions the UI and relay need before connect:
 * which remotes, which proto, is auth-user-pass present, are there
 * script/plugin directives (blocked), external file references
 * (must be inlined), and — for proxy/payload/SNI modes — rewrites
 * the config to dial the local relay over TCP instead.
 *
 * Every error names the line/directive so the user can fix their
 * config instead of staring at a generic failure.
 */
object OpenVpnConfig {

    data class Remote(val host: String, val port: Int, val proto: String)

    data class Parsed(
        val remotes: List<Remote>,
        /** "udp" or "tcp" from proto / remote suffix; default udp. */
        val proto: String,
        val needsAuthUserPass: Boolean,
        /** Inline username from auth-user-pass block, if any. */
        val inlineUsername: String,
        val inlinePassword: String = "",
        val hasInlineCa: Boolean,
        val devType: String,
    ) {
        val primary: Remote? get() = remotes.firstOrNull()
        val isTcp: Boolean get() = proto.startsWith("tcp")
    }

    class ConfigException(message: String) : Exception(message)

    /** Directives that execute code or load plugins: never allowed. */
    private val BLOCKED = setOf(
        "up", "down", "route-up", "route-pre-down", "ipchange",
        "plugin", "script-security", "learn-address", "auth-user-pass-verify",
        "client-connect", "client-disconnect", "tls-verify",
        "management", "management-client", "management-query-passwords",
    )

    /** Directives whose argument is a file that must be inlined. */
    private val FILE_DIRECTIVES = setOf(
        "ca", "cert", "key", "tls-auth", "tls-crypt", "tls-crypt-v2",
        "pkcs12", "extra-certs", "crl-verify", "dh",
    )

    private val INLINE_BLOCKS = setOf(
        "ca", "cert", "key", "tls-auth", "tls-crypt", "tls-crypt-v2",
        "extra-certs", "auth-user-pass", "connection", "pkcs12",
        "secret", "dh", "crl-verify",
    )

    /** True if [text] looks like an OpenVPN client config. */
    fun looksLikeOvpn(text: String): Boolean {
        var score = 0
        for (raw in text.lineSequence().take(400)) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") ||
                line.startsWith(";")
            ) {
                continue
            }
            val head = line.substringBefore(' ').substringBefore('\t')
                .lowercase()
            when (head) {
                "remote" -> score += 3
                "client", "dev", "proto", "resolv-retry", "nobind",
                "persist-key", "persist-tun", "auth-user-pass",
                "remote-cert-tls", "cipher", "data-ciphers", "auth",
                "<ca>", "<cert>", "<key>", "<tls-auth>", "<tls-crypt>",
                -> score += 1
            }
            if (score >= 4) return true
        }
        return false
    }

    /**
     * Parse + validate. Throws [ConfigException] naming the line.
     * [mode] gates proxy/payload/SNI to TCP configs.
     */
    fun parse(text: String, mode: OvpnMode = OvpnMode.DIRECT): Parsed {
        if (text.isBlank()) throw ConfigException("Config is empty.")
        if (text.length > 512 * 1024) {
            throw ConfigException("Config is too large (over 512 KB).")
        }
        val remotes = mutableListOf<Remote>()
        var proto = ""
        var needsAuth = false
        var inlineUser = ""
        var inlinePass = ""
        var hasCa = false
        var devType = "tun"
        var inBlock: String? = null
        var blockLines = mutableListOf<String>()

        val lines = text.lines()
        for ((index, raw) in lines.withIndex()) {
            val lineNo = index + 1
            val line = raw.trim()
            if (inBlock != null) {
                if (line.equals("</$inBlock>", ignoreCase = true)) {
                    if (inBlock == "ca") hasCa = true
                    if (inBlock == "auth-user-pass") {
                        needsAuth = true
                        inlineUser = blockLines.firstOrNull()
                            ?.trim().orEmpty()
                        inlinePass = blockLines.getOrNull(1)
                            ?.trim().orEmpty()
                    }
                    if (inBlock == "connection") {
                        // Remotes inside <connection> count too; the
                        // same safety rules apply inside the block.
                        for (inner in blockLines) {
                            val innerLine = inner.trim()
                            if (innerLine.isEmpty() ||
                                innerLine.startsWith("#") ||
                                innerLine.startsWith(";")
                            ) {
                                continue
                            }
                            val innerHead = splitDirective(innerLine)
                                .firstOrNull()?.lowercase().orEmpty()
                            if (innerHead in BLOCKED) {
                                throw ConfigException(
                                    "<connection>: \"$innerHead\" is " +
                                        "not allowed (scripts/plugins " +
                                        "are blocked for safety).",
                                )
                            }
                            if (innerHead in FILE_DIRECTIVES) {
                                val arg = splitDirective(innerLine)
                                    .getOrNull(1)
                                if (!arg.isNullOrEmpty() &&
                                    arg != "[inline]"
                                ) {
                                    throw ConfigException(
                                        "<connection>: \"$innerHead " +
                                            "$arg\" points to a file " +
                                            "— inline it in the config.",
                                    )
                                }
                            }
                            parseRemote(innerLine)?.let { remotes += it }
                        }
                    }
                    inBlock = null
                    blockLines = mutableListOf()
                } else {
                    blockLines += raw
                }
                continue
            }
            if (line.isEmpty() || line.startsWith("#") ||
                line.startsWith(";")
            ) {
                continue
            }
            if (line.startsWith("<") && line.endsWith(">") &&
                !line.startsWith("</")
            ) {
                val tag = line.drop(1).dropLast(1).trim().lowercase()
                if (tag in INLINE_BLOCKS) {
                    inBlock = tag
                    blockLines = mutableListOf()
                    continue
                }
            }
            val parts = splitDirective(line)
            val head = parts.firstOrNull()?.lowercase() ?: continue
            when {
                head in BLOCKED -> throw ConfigException(
                    "Line $lineNo: \"$head\" is not allowed " +
                        "(scripts/plugins are blocked for safety).",
                )
                head == "remote" -> {
                    val remote = parseRemote(line) ?: throw ConfigException(
                        "Line $lineNo: cannot read remote " +
                            "(want: remote host port [proto]).",
                    )
                    remotes += remote
                }
                head == "proto" -> {
                    proto = parts.getOrNull(1)?.lowercase().orEmpty()
                }
                head == "dev" || head == "dev-type" -> {
                    val value = parts.getOrNull(1)?.lowercase().orEmpty()
                    if (value.startsWith("tap")) {
                        throw ConfigException(
                            "Line $lineNo: TAP mode is not supported " +
                                "on Android — use dev tun.",
                        )
                    }
                    if (value.isNotEmpty()) devType = value
                }
                head == "auth-user-pass" -> {
                    needsAuth = true
                    val arg = parts.getOrNull(1)
                    if (!arg.isNullOrEmpty()) {
                        throw ConfigException(
                            "Line $lineNo: auth-user-pass reads a " +
                                "file (\"$arg\") — remove the file " +
                                "name and enter username/password " +
                                "in Nitrogen instead.",
                        )
                    }
                }
                head in FILE_DIRECTIVES -> {
                    val arg = parts.getOrNull(1)
                    if (!arg.isNullOrEmpty() && arg != "[inline]") {
                        throw ConfigException(
                            "Line $lineNo: \"$head $arg\" points to " +
                                "a file — inline it as " +
                                "<$head>…</$head> in the config.",
                        )
                    }
                    if (head == "ca") hasCa = true
                }
                head == "secret" -> throw ConfigException(
                    "Line $lineNo: static-key (secret) mode is " +
                        "not supported by the OpenVPN3 core.",
                )
            }
        }
        if (inBlock != null) {
            throw ConfigException("Unclosed <$inBlock> block in config.")
        }
        if (remotes.isEmpty()) {
            throw ConfigException(
                "No \"remote host port\" line found in config.",
            )
        }
        val effectiveProto = when {
            remotes.first().proto.isNotEmpty() -> remotes.first().proto
            proto.isNotEmpty() -> proto
            else -> "udp"
        }.let { if (it.startsWith("tcp")) "tcp" else "udp" }

        if (mode != OvpnMode.DIRECT && effectiveProto != "tcp") {
            throw ConfigException(
                "Proxy / payload / SNI modes need an OpenVPN TCP " +
                    "config (proto tcp-client). This config is UDP — " +
                    "use Direct mode, or get the TCP version of " +
                    "the config from your provider.",
            )
        }
        return Parsed(
            remotes = remotes,
            proto = effectiveProto,
            needsAuthUserPass = needsAuth,
            inlineUsername = inlineUser,
            inlinePassword = inlinePass,
            hasInlineCa = hasCa,
            devType = devType,
        )
    }

    private fun parseRemote(line: String): Remote? {
        val parts = splitDirective(line)
        if (parts.firstOrNull()?.lowercase() != "remote") return null
        val host = parts.getOrNull(1) ?: return null
        val port = parts.getOrNull(2)?.toIntOrNull() ?: 1194
        if (port !in 1..65535) return null
        val proto = parts.getOrNull(3)?.lowercase().orEmpty()
        return Remote(host, port, proto)
    }

    /** Split honoring simple quotes, like OpenVPN's own parser. */
    private fun splitDirective(line: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        for (c in line) {
            when {
                quote != null -> {
                    if (c == quote) quote = null else current.append(c)
                }
                c == '"' || c == '\'' -> quote = c
                c == ' ' || c == '\t' -> {
                    if (current.isNotEmpty()) {
                        out += current.toString()
                        current.clear()
                    }
                }
                else -> current.append(c)
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    /**
     * Config text handed to the core. Direct mode: user config with
     * proxy directives stripped (the relay owns proxying) and
     * auth-user-pass normalized. Relay modes: single loopback remote
     * over TCP, <connection> blocks removed.
     */
    fun prepareForCore(
        profile: TunnelProfile,
        relayPort: Int?,
    ): String {
        val out = StringBuilder()
        var inBlock: String? = null
        var skipBlock = false
        var sawAuthDirective = false
        var sawInlineAuth = false
        for (raw in profile.ovpnConfig.lines()) {
            val line = raw.trim()
            if (inBlock != null) {
                if (line.equals("</$inBlock>", ignoreCase = true)) {
                    if (!skipBlock) out.appendLine(raw)
                    inBlock = null
                    skipBlock = false
                } else if (!skipBlock) {
                    out.appendLine(raw)
                }
                continue
            }
            if (line.startsWith("<") && line.endsWith(">") &&
                !line.startsWith("</")
            ) {
                val tag = line.drop(1).dropLast(1).trim().lowercase()
                if (tag in INLINE_BLOCKS) {
                    inBlock = tag
                    // Relay pins one remote; connection blocks and
                    // inline creds (we provide creds via API) go.
                    if (tag == "auth-user-pass") sawInlineAuth = true
                    skipBlock = relayPort != null && tag == "connection" ||
                        tag == "auth-user-pass"
                    if (!skipBlock) out.appendLine(raw)
                    continue
                }
            }
            val head = splitDirective(line).firstOrNull()
                ?.lowercase().orEmpty()
            when {
                head == "http-proxy" || head == "http-proxy-option" ||
                    head == "socks-proxy" || head == "http-proxy-retry" ->
                    Unit // relay owns proxying; core dials loopback
                relayPort != null && (head == "remote" ||
                    head == "proto" || head == "remote-random" ||
                    head == "remote-random-hostname") -> Unit
                head == "persist-tun" -> Unit
                // Proven path: the config's own compress/comp-lzo
                // and cipher stay exactly as shipped — stripping
                // compression broke servers that frame with it.
                // Only directives the core rejects are dropped.
                head == "disable-occ" || head == "fast-io" ||
                    head == "persist-key" -> Unit
                relayPort != null && head == "explicit-exit-notify" -> Unit
                head == "auth-user-pass" -> {
                    sawAuthDirective = true
                    out.appendLine("auth-user-pass")
                }
                else -> out.appendLine(raw)
            }
        }
        if (relayPort != null) {
            out.appendLine("proto tcp-client")
            out.appendLine("remote 127.0.0.1 $relayPort")
        }
        // Inline <auth-user-pass> creds are provided through the API
        // instead; the directive itself must remain or the core
        // treats the profile as certificate-only autologin. Same
        // when the user typed credentials for a config that omitted
        // the directive.
        if (!sawAuthDirective &&
            (sawInlineAuth || profile.ovpnUsername.isNotEmpty() ||
                profile.ovpnPassword.isNotEmpty())
        ) {
            out.appendLine("auth-user-pass")
        }
        // Cipher proven path: a config that names data-ciphers
        // is left untouched. A legacy `cipher X` config gets X
        // first in data-ciphers + as fallback, so NCP negotiation
        // can never strand it on a cipher the server rejects.
        // No cipher at all: GCM first, CBC tail for old servers.
        val configCipher = profile.ovpnConfig.lineSequence()
            .map { it.trim() }
            .firstOrNull {
                it.lowercase().startsWith("cipher ") ||
                    it.lowercase().startsWith("cipher\t")
            }
            ?.let { splitDirective(it).getOrNull(1) }
            ?.uppercase()
            ?.takeIf { it.isNotEmpty() && it != "NONE" }
        val hasDataCiphers = profile.ovpnConfig.lineSequence().any {
            it.trim().lowercase().startsWith("data-ciphers")
        }
        if (!hasDataCiphers) {
            if (configCipher != null) {
                val rest = listOf(
                    "AES-256-GCM", "AES-128-GCM",
                    "AES-256-CBC", "AES-128-CBC",
                ).filter { it != configCipher }
                out.appendLine(
                    "data-ciphers " +
                        (listOf(configCipher) + rest)
                            .joinToString(":"),
                )
                out.appendLine(
                    "data-ciphers-fallback $configCipher",
                )
            } else {
                out.appendLine(
                    "data-ciphers AES-256-GCM:AES-128-GCM:" +
                        "AES-256-CBC:AES-128-CBC",
                )
                out.appendLine("data-ciphers-fallback AES-128-CBC")
            }
        }
        // Android TUN is always tun; keep the core from asking for tap.
        if (!profile.ovpnConfig.lineSequence().any {
                it.trim().lowercase().startsWith("dev ")
            }
        ) {
            out.appendLine("dev tun")
        }
        // Auth-only config (no client cert): without this the
        // core assumes External PKI and fails with "Missing
        // External PKI alias" (Md device test v0.8.48).
        if (!hasClientCert(profile.ovpnConfig)) {
            out.appendLine("setenv CLIENT_CERT 0")
        }
        if (profile.ovpnMtu in 576..1500) {
            out.appendLine("tun-mtu ${profile.ovpnMtu}")
        }
        return out.toString()
    }

    /** True when config itself asks for compression framing. */
    fun hasCompression(text: String): Boolean =
        text.lineSequence().any {
            val head = it.trim().lowercase()
                .substringBefore(' ').substringBefore('\t')
            head == "compress" || head == "comp-lzo"
        }

    /** True when config carries inline client cert+key. */
    fun hasClientCert(text: String): Boolean =
        text.contains("<cert>", ignoreCase = true) &&
            text.contains("<key>", ignoreCase = true)

    /** Split markers become sentinels the relay sends in parts. */
    const val SPLIT_MARKER = "\u0001"
    const val DELAY_SPLIT_MARKER = "\u0002"

    // ---- payload / HTTP splice helpers (shared SSH + OpenVPN) ------
    // Pure logic, no logging: an expanded payload can carry proxy
    // credentials ([auth]) and locked hosts, so it must never be
    // logged or echoed in an error message.

    /** Host without IPv6 brackets / zone, for dialing and SNI. */
    fun bareHost(host: String): String {
        var h = host.trim()
        if (h.startsWith("[") && h.endsWith("]") && h.length > 2) {
            h = h.substring(1, h.length - 1)
        }
        return h.substringBefore('%')
    }

    /** True for an IPv4/IPv6 literal (no DNS lookup). */
    fun isIpLiteral(host: String): Boolean =
        parseIpv4(host) != null || parseIpv6(host) != null

    /** Host as it must appear in a Host:/CONNECT/URI authority:
     *  IPv6 literals bracketed, everything else bare. */
    fun authorityHost(host: String): String {
        val bare = bareHost(host)
        return if (parseIpv6(bare) != null) "[$bare]" else bare
    }

    /** "host:port" authority with IPv6 brackets when needed. */
    fun hostPort(host: String, port: Int): String =
        "${authorityHost(host)}:$port"

    /** Dotted-quad bytes, or null when not an IPv4 literal. */
    fun parseIpv4(host: String): ByteArray? {
        val parts = bareHost(host).split(".")
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for ((i, part) in parts.withIndex()) {
            if (part.isEmpty() || part.length > 3 ||
                !part.all { it.isDigit() }
            ) {
                return null
            }
            // Leading zeros are octal in some parsers; refuse
            // the ambiguity instead of dialing a different host.
            if (part.length > 1 && part[0] == '0') return null
            val value = part.toInt()
            if (value > 255) return null
            out[i] = value.toByte()
        }
        return out
    }

    /** 16 address bytes for an IPv6 literal, or null. Handles
     *  "::" compression and an embedded dotted-quad tail. */
    fun parseIpv6(host: String): ByteArray? {
        var text = bareHost(host)
        if (!text.contains(':')) return null
        // Embedded IPv4 tail: ::ffff:1.2.3.4 -> two groups.
        if (text.contains('.')) {
            val colon = text.lastIndexOf(':')
            if (colon < 0) return null
            val v4 = parseIpv4(text.substring(colon + 1))
                ?: return null
            val hi = ((v4[0].toInt() and 0xFF) shl 8) or
                (v4[1].toInt() and 0xFF)
            val lo = ((v4[2].toInt() and 0xFF) shl 8) or
                (v4[3].toInt() and 0xFF)
            text = text.substring(0, colon + 1) +
                hi.toString(16) + ":" + lo.toString(16)
        }
        val halves = text.split("::")
        if (halves.size > 2) return null
        fun groups(part: String): List<Int>? {
            if (part.isEmpty()) return emptyList()
            val out = mutableListOf<Int>()
            for (piece in part.split(":")) {
                if (piece.isEmpty() || piece.length > 4 ||
                    !piece.all {
                        it.isDigit() ||
                            it.lowercaseChar() in 'a'..'f'
                    }
                ) {
                    return null
                }
                out += piece.toInt(16)
            }
            return out
        }
        val left = groups(halves[0]) ?: return null
        val right = if (halves.size == 2) {
            groups(halves[1]) ?: return null
        } else {
            emptyList()
        }
        val all = when {
            halves.size == 2 -> {
                val missing = 8 - left.size - right.size
                if (missing < 1) return null
                left + List(missing) { 0 } + right
            }
            left.size == 8 -> left
            else -> return null
        }
        val out = ByteArray(16)
        for ((i, group) in all.withIndex()) {
            out[i * 2] = (group ushr 8).toByte()
            out[i * 2 + 1] = group.toByte()
        }
        return out
    }

    /**
     * Effective SNI for an SSL mode, validated before dialing.
     * Empty [sni] falls back to [fallbackHost] when that is a
     * DNS hostname; an IP literal can never be SNI, and an
     * invalid/empty-with-SSL value fails with a plain message
     * (never echoing the value: it may be a locked profile's).
     */
    fun requireSni(sni: String, fallbackHost: String): String {
        val wanted = bareHost(sni).ifEmpty { bareHost(fallbackHost) }
        if (wanted.isEmpty()) {
            throw IllegalStateException(
                "SNI hostname is required for SSL mode: " +
                    "set the SNI field in the profile.",
            )
        }
        if (isIpLiteral(wanted)) {
            throw IllegalStateException(
                "SNI must be a hostname, not an IP address: " +
                    "set the SNI field in the profile.",
            )
        }
        val ascii = try {
            java.net.IDN.toASCII(wanted)
        } catch (_: Exception) {
            throw IllegalStateException(
                "SNI hostname is not valid: check the SNI " +
                    "field in the profile.",
            )
        }.trimEnd('.')
        val label = Regex("[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?")
        if (ascii.isEmpty() || ascii.length > 253 ||
            ascii.contains('_') ||
            ascii.split(".").any {
                it.isEmpty() || it.length > 63 ||
                    !label.matches(it)
            }
        ) {
            throw IllegalStateException(
                "SNI hostname is not valid: check the SNI " +
                    "field in the profile.",
            )
        }
        return ascii
    }

    /**
     * True when an expanded payload opens with an HTTP request
     * line, so a proxy response (200/101) should be read. Raw
     * payloads splice straight into the tunnel banner.
     * Case-insensitive verb, tab separators, leading split
     * markers / blank lines tolerated; a bare verb followed by
     * prose ("GET ready") is not an HTTP request line.
     */
    fun payloadLooksHttp(expanded: String): Boolean {
        val head = expanded
            .trimStart('\u0001', '\u0002', '\r', '\n', ' ', '\t', '\uFEFF')
        val line = head.lineSequence().firstOrNull()
            ?.trimEnd('\r')?.trim().orEmpty()
        val match = Regex(
            "(?i)^(CONNECT|GET|POST|HEAD|PUT|OPTIONS|PATCH|" +
                "DELETE|TRACE)[ \\t]+(\\S+)" +
                "(?:[ \\t]+HTTP/[0-9]+\\.[0-9]+)?[ \\t]*$",
        ).find(line) ?: return false
        val target = match.groupValues[2]
        val hasVersion = line.contains(
            Regex("(?i)[ \\t]HTTP/[0-9]+\\.[0-9]+[ \\t]*$"),
        )
        if (hasVersion) return true
        // Version-less injector lines: CONNECT host:port,
        // GET /path, GET http://host/ — not "GET ready".
        return target == "*" || target.startsWith("/") ||
            target.contains("://") ||
            Regex("^\\[[0-9A-Fa-f:]+\\]:[0-9]+$").matches(target) ||
            Regex("^[A-Za-z0-9._-]+:[0-9]+$").matches(target)
    }

    /** True when the template itself places proxy auth. */
    fun payloadHasAuthPlaceholder(template: String): Boolean =
        Regex("(?i)\\[auth\\]").containsMatchIn(template)

    /**
     * Insert a Proxy-Authorization header line after the
     * request line, keeping the payload's own line ending
     * (CRLF or LF). The old replaceFirst("\r\n", ...) glued
     * the next header onto the auth line and never fired at
     * all on LF-only payloads.
     */
    fun insertProxyAuth(
        expanded: String,
        authHeaderLine: String,
    ): String {
        if (authHeaderLine.isEmpty() ||
            expanded.contains("Proxy-Authorization", true)
        ) {
            return expanded
        }
        val crlf = expanded.indexOf("\r\n")
        val lf = expanded.indexOf('\n')
        return when {
            crlf >= 0 && (lf < 0 || crlf < lf) ->
                expanded.substring(0, crlf + 2) +
                    authHeaderLine + "\r\n" +
                    expanded.substring(crlf + 2)
            lf >= 0 ->
                expanded.substring(0, lf + 1) +
                    authHeaderLine + "\n" +
                    expanded.substring(lf + 1)
            expanded.isEmpty() -> authHeaderLine + "\r\n"
            else -> expanded + "\r\n" + authHeaderLine + "\r\n"
        }
    }

    /** Terminate an HTTP payload with a blank line, respecting
     *  an existing CRLF/LF/mixed terminator and split markers
     *  trailing the headers. */
    fun ensureHttpTerminated(expanded: String): String {
        val core = expanded.trimEnd('\u0001', '\u0002')
        val markers = expanded.substring(core.length)
        val terminated = core.endsWith("\r\n\r\n") ||
            core.endsWith("\n\n") || core.endsWith("\r\n\n") ||
            core.endsWith("\n\r\n")
        if (terminated) return expanded
        val ending = when {
            core.endsWith("\r\n") -> "\r\n"
            core.endsWith("\n") -> "\n"
            core.isEmpty() -> ""
            else -> "\r\n\r\n"
        }
        return core + ending + markers
    }

    /**
     * Expand payload placeholders for [remote] via [proxyHost].
     * Single case-insensitive pass ([CRLF], [Host], [NETDATA]
     * all work); unknown [tokens] are left untouched, and a
     * substituted value is never re-scanned, so a host or
     * credential containing "[crlf]" cannot inject headers.
     * Injector keywords: [raw] = full CONNECT request,
     * [netData] = CONNECT request line, [ssh] = host:port,
     * [uri]/[referer] = http://host/, [version] = HTTP/1.1,
     * [auth] = "Basic <base64 proxy credentials>" (empty when
     * no proxy credentials are set), [lfcr] = LF+CR,
     * [crlf*2] = double CRLF.
     */
    fun expandPayload(
        template: String,
        remote: Remote,
        proxyHost: String,
        proxyPort: Int,
        sni: String = "",
        proxyUsername: String = "",
        proxyPassword: String = "",
    ): String {
        val host = authorityHost(remote.host)
        val hostPort = hostPort(remote.host, remote.port)
        val proxyAuthority = authorityHost(proxyHost)
        val auth = if (proxyUsername.isEmpty()) {
            ""
        } else {
            "Basic " + java.util.Base64.getEncoder()
                .encodeToString(
                    "$proxyUsername:$proxyPassword"
                        .toByteArray(Charsets.UTF_8),
                )
        }
        val values = mapOf(
            "host" to host,
            "port" to remote.port.toString(),
            "host_port" to hostPort,
            "ssh" to hostPort,
            "ssh_host" to host,
            "ssh_port" to remote.port.toString(),
            "ssh_host_port" to hostPort,
            "proxy_host" to proxyAuthority,
            "proxy_port" to proxyPort.toString(),
            "proxy_host_port" to
                if (proxyHost.isBlank()) {
                    ""
                } else {
                    hostPort(proxyHost, proxyPort)
                },
            "sni" to bareHost(sni).ifEmpty { bareHost(remote.host) },
            "protocol" to "HTTP/1.1",
            "version" to "HTTP/1.1",
            "method" to "CONNECT",
            "ua" to "Mozilla/5.0",
            "uri" to "http://$host/",
            "referer" to "http://$host/",
            "referrer" to "http://$host/",
            "auth" to auth,
            "raw" to "CONNECT $hostPort HTTP/1.1\r\n\r\n",
            "real_raw" to "CONNECT $hostPort HTTP/1.1\r\n\r\n",
            "netdata" to "CONNECT $hostPort HTTP/1.1",
            "realdata" to "CONNECT $hostPort HTTP/1.1",
            "crlf" to "\r\n",
            "lf" to "\n",
            "cr" to "\r",
            "lfcr" to "\n\r",
            "delay_split" to DELAY_SPLIT_MARKER,
            "split_delay" to DELAY_SPLIT_MARKER,
            "instant_split" to SPLIT_MARKER,
            "split_instant" to SPLIT_MARKER,
            "split" to SPLIT_MARKER,
        )
        return Regex("\\[([A-Za-z0-9_*]+)\\]")
            .replace(template) { match ->
                val key = match.groupValues[1].lowercase()
                val repeated = Regex("crlf\\*([0-9]+)")
                    .matchEntire(key)
                when {
                    repeated != null -> {
                        val count = repeated.groupValues[1]
                            .toIntOrNull()?.coerceIn(1, 8) ?: 1
                        "\r\n".repeat(count)
                    }
                    else -> values[key] ?: match.value
                }
            }
    }
}
