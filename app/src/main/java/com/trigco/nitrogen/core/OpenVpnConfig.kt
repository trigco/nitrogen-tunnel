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

    /** Expand payload placeholders for [remote] via [proxyHost]. */
    fun expandPayload(
        template: String,
        remote: Remote,
        proxyHost: String,
        proxyPort: Int,
        sni: String = "",
    ): String = template
        .replace("[host_port]", "${remote.host}:${remote.port}")
        .replace("[proxy_host_port]", "$proxyHost:$proxyPort")
        .replace("[host]", remote.host)
        .replace("[port]", remote.port.toString())
        .replace("[proxy_host]", proxyHost)
        .replace("[proxy_port]", proxyPort.toString())
        .replace("[sni]", sni.ifEmpty { remote.host })
        .replace("[crlf]", "\r\n")
        .replace("[lf]", "\n")
        .replace("[cr]", "\r")
        .replace("[protocol]", "HTTP/1.1")
        .replace("[method]", "CONNECT")
        .replace("[ua]", "Mozilla/5.0")
        .replace("[delay_split]", DELAY_SPLIT_MARKER)
        .replace("[instant_split]", SPLIT_MARKER)
        .replace("[split]", SPLIT_MARKER)
}
