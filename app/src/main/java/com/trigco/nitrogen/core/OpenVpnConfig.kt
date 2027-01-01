package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.TunnelProfile

/**
 * Pure-JVM .ovpn parsing/validation/rewriting.
 *
 * The OpenVPN3 core does the real protocol work; this layer
 * answers what the UI/relay/client need before connect and
 * normalizes the config forms the core cannot take as shipped:
 *
 *  - auth: user/pass, `auth-user-pass [file]`, inline
 *    <auth-user-pass>, cert-only, cert+pass, PKCS#12,
 *    encrypted key / `askpass [file]` (passphrase goes to the
 *    core via ClientAPI_Config.privateKeyPassword, never into
 *    the config text), `auth-nocache`, `static-challenge`.
 *  - material: inline or external ca/cert/key/crl-verify/
 *    extra-certs/tls-auth/tls-crypt(-v2)/pkcs12. External
 *    references are collected with line numbers and can be
 *    inlined with [resolveExternalFiles] when the companion
 *    files are available; otherwise one error names every
 *    missing file instead of failing on the first.
 *  - crypto/transport directives are validated with the
 *    directive + line named: cipher / data-ciphers /
 *    data-ciphers-fallback (legacy BF-CBC & friends get an
 *    honest "core cannot do this" error, never a silent
 *    downgrade), auth digest, compress/comp-lzo, reneg-*,
 *    remote-cert-tls / ns-cert-type (converted), tls-remote
 *    (converted), verify-x509-name, tls-version-min/max,
 *    tls-cipher(suites), tls-cert-profile, key-direction.
 *
 * Errors never echo secret values (passwords, challenge text,
 * key material); filenames and cipher names are named because
 * the user needs them to fix the config.
 */
object OpenVpnConfig {

    /** [proto] is the effective "udp"/"tcp" for this remote
     *  (remote suffix wins over the global proto directive). */
    data class Remote(val host: String, val port: Int, val proto: String)

    /** One external file reference, e.g. `ca ca.crt` on line 5. */
    data class ExternalFile(
        val directive: String,
        val fileName: String,
        val line: Int,
    )

    enum class AuthKind {
        /** No auth-user-pass; client cert (or pkcs12) only. */
        CERT_ONLY,

        /** auth-user-pass, no client cert. */
        USER_PASS,

        /** Client cert + auth-user-pass. */
        CERT_AND_USER_PASS,

        /** PKCS#12 bundle, no auth-user-pass. */
        PKCS12,

        /** PKCS#12 bundle + auth-user-pass. */
        PKCS12_AND_USER_PASS,

        /** Neither cert nor auth-user-pass (server decides). */
        NONE,
    }

    data class Parsed(
        val remotes: List<Remote>,
        /** Effective proto of the first remote; default udp. */
        val proto: String,
        val needsAuthUserPass: Boolean,
        /** Inline username from auth-user-pass block, if any. */
        val inlineUsername: String,
        val inlinePassword: String = "",
        val hasInlineCa: Boolean,
        val devType: String,
        /** `auth-user-pass <file>` argument; "" when none. The
         *  file itself is never read here — credentials come
         *  from the profile fields / inline block. */
        val authUserPassFile: String = "",
        val hasInlineAuth: Boolean = false,
        /** Inline or [inline]-referenced client cert+key. */
        val hasClientCert: Boolean = false,
        val hasPkcs12: Boolean = false,
        /** cert present, no key: dropped, user/pass auth. */
        val certWithoutKey: Boolean = false,
        val keyWithoutCert: Boolean = false,
        /** Encrypted private key, or an askpass directive:
         *  a key passphrase must be supplied to the core. */
        val needsKeyPassword: Boolean = false,
        /** `askpass <file>` argument; "" when bare/absent. */
        val askpassFile: String = "",
        val hasAskpass: Boolean = false,
        val authNoCache: Boolean = false,
        /** static-challenge prompt text; "" when absent. The
         *  response is a one-time code, never the password. */
        val staticChallenge: String = "",
        val keyDirection: Int? = null,
        val externalFiles: List<ExternalFile> = emptyList(),
        /** Non-fatal normalizations (legacy directive converted,
         *  unsupported cipher dropped from a list, …). */
        val warnings: List<String> = emptyList(),
        /**
         * Control-channel protection: "none", "tls-auth",
         * "tls-crypt" or "tls-crypt-v2". All three are real
         * OpenVPN3-core features (libovpn3 in the tim06 AAR
         * carries tls-auth / tls-crypt / tls-crypt-v2); the
         * static-key `secret` mode is not (see parse()).
         */
        val tlsMode: String = "none",
        /**
         * Effective tls-auth key direction (0 or 1), or null
         * for bidirectional / no tls-auth. tls-crypt and
         * tls-crypt-v2 have no direction concept, so a stray
         * key-direction next to them reports null here and is
         * dropped by prepareForCore().
         */
        /**
         * Config carried auth-token / auth-token-user (or the
         * server-only auth-gen-token family). Those are
         * push-only in OpenVPN3 — fatal if left in the client
         * config — so prepareForCore() strips them and the
         * server pushes a fresh token after login, which the
         * core stores for renegotiation itself. The token
         * value is never kept here, logged or echoed.
         */
        val hasAuthToken: Boolean = false,
        val remoteRandom: Boolean = false,
        val remoteRandomHostname: Boolean = false,
        val configDns: List<String> = emptyList(),
        val searchDomains: List<String> = emptyList(),
        val blockOutsideDns: Boolean = false,
        /** Allowlisted setenv variable names kept for the core
         *  (names only — values are never surfaced/logged). */
        val setenvKept: List<String> = emptyList(),
        /** setenv names stripped before the core (PATH, script
         *  hooks, anything not allowlisted). Names only. */
        val setenvStripped: List<String> = emptyList(),
    ) {
        /** Relay dials a TCP socket upstream: UDP remotes
         *  in a mixed config must never reach it. */
        val relayRemotes: List<Remote>
            get() = remotes.filter { it.proto == "tcp" }
                .ifEmpty { remotes }
        /** Cert+key (or pkcs12) and NO auth-user-pass:
         *  certificate-only login (VPN Gate / OpenGW shape).
         *  No username/password may be injected for these —
         *  adding auth-user-pass converts them to cert+pass
         *  and the server rejects the foreign pair. */
        val isCertOnly: Boolean
            get() = authKind == AuthKind.CERT_ONLY ||
                authKind == AuthKind.PKCS12
        val primary: Remote? get() = remotes.firstOrNull()
        val isTcp: Boolean get() = proto.startsWith("tcp")
        val authKind: AuthKind
            get() = when {
                hasPkcs12 && needsAuthUserPass ->
                    AuthKind.PKCS12_AND_USER_PASS
                hasPkcs12 -> AuthKind.PKCS12
                hasClientCert && needsAuthUserPass ->
                    AuthKind.CERT_AND_USER_PASS
                hasClientCert -> AuthKind.CERT_ONLY
                needsAuthUserPass -> AuthKind.USER_PASS
                else -> AuthKind.NONE
            }

        /**
         * Auth auto-detection chips for import/panel/profile:
         * primary login type first, then extras. A config with
         * no cert and no auth-user-pass still defaults to
         * username/password at connect (server decides), so it
         * is labelled as such instead of showing nothing.
         */
        fun authBadges(): List<String> {
            val out = mutableListOf<String>()
            out += when (authKind) {
                AuthKind.PKCS12_AND_USER_PASS ->
                    "PKCS#12 + password"
                AuthKind.PKCS12 -> "PKCS#12"
                AuthKind.CERT_AND_USER_PASS ->
                    "Certificate + password"
                AuthKind.CERT_ONLY -> "Certificate + key"
                AuthKind.USER_PASS -> "Username/password"
                AuthKind.NONE -> "Username/password (default)"
            }
            if (hasInlineAuth && inlineUsername.isNotBlank()) {
                out += "Inline credentials"
            }
            if (hasClientCert &&
                authKind == AuthKind.CERT_AND_USER_PASS
            ) {
                out += "Certificate + key"
            }
            when (tlsMode) {
                "tls-auth" -> out += "tls-auth"
                "tls-crypt" -> out += "tls-crypt"
                "tls-crypt-v2" -> out += "tls-crypt-v2"
            }
            if (staticChallenge.isNotBlank()) {
                out += "OTP / static challenge"
            }
            if (needsKeyPassword) out += "Key passphrase"
            return out.distinct()
        }
    }

    class ConfigException(message: String) : Exception(message)

    /** Directives that execute code or load plugins: never allowed. */
    private val BLOCKED = setOf(
        "up", "down", "route-up", "route-pre-down", "ipchange",
        "plugin", "script-security", "learn-address",
        "auth-user-pass-verify", "client-connect",
        "client-disconnect", "tls-verify", "management",
        "management-client", "management-query-passwords",
        "down-pre", "config", "cd", "chroot", "daemon", "log",
        "log-append", "status", "writepid", "tmp-dir", "engine",
        "providers", "pkcs11-providers", "pkcs11-id",
        "pkcs11-pin-cache", "x509-track",
        "http-proxy-user-pass", "keying-material-exporter",
    )

    fun isBlockedDirective(head: String): Boolean =
        head in BLOCKED || head.startsWith("management")

    /**
     * `setenv` policy (v0.8.72): providers ship harmless
     * setenv lines (Proton `setenv CLIENT_CERT 0`, Access
     * Server `setenv UV_*` / FORWARD_COMPATIBLE) and blocking
     * the whole directive broke those imports. Only an
     * allowlist reaches the core; everything else — PATH,
     * LD_PRELOAD, script/plugin/up/down hook names, IV_*
     * spoofing, arbitrary vars — is stripped silently (name
     * recorded in [Parsed.setenvStripped], value never kept
     * or logged). Scripts/plugins themselves stay blocked.
     */
    /** True when this setenv may reach the core as-is. */
    fun isSafeSetenv(name: String, value: String): Boolean {
        val n = name.trim().uppercase()
        if (!Regex("[A-Z][A-Z0-9_]*").matches(n)) return false
        // Value: one short printable token/phrase, no shell
        // metacharacters, no path — it is data, never a hook.
        if (value.length > 128 ||
            value.any { it.isISOControl() } ||
            value.any { it in ";|&$`\\<>(){}\n\r" }
        ) {
            return false
        }
        return when {
            n == "CLIENT_CERT" -> value in setOf("0", "1")
            n == "FORWARD_COMPATIBLE" ->
                value in setOf("0", "1")
            // Access Server user variables (UV_ID, UV_NAME,
            // UV_ASCLI_VER, …): sent to the server as peer
            // info, execute nothing.
            n.startsWith("UV_") -> true
            else -> false
        }
    }

    /** Normalized `setenv NAME value` line, or null to strip. */
    private fun safeSetenvLine(parts: List<String>): String? {
        val name = parts.getOrNull(1)?.uppercase() ?: return null
        val value = parts.drop(2).joinToString(" ")
        if (!isSafeSetenv(name, value)) return null
        val rendered = if (value.contains(' ')) {
            "\"" + value.replace("\\", "\\\\")
                .replace("\"", "\\\"") + "\""
        } else {
            value
        }
        return "setenv $name $rendered".trimEnd()
    }

    fun directiveHead(line: String): String {
        val clean = line.trim().removePrefix("--")
        val token = clean.split(Regex("[\\s=]"), limit = 2)
            .firstOrNull().orEmpty()
        return token.replace('\\', '/').substringAfterLast('/')
            .lowercase()
    }

    /** Server-side directives: this is a client profile. */
    private val SERVER_ONLY = setOf(
        "server", "server-bridge", "tls-server", "ifconfig-pool",
        "client-config-dir", "ccd-exclusive", "duplicate-cn",
        "username-as-common-name", "client-to-client",
    )

    /** Directives whose argument is a file that must be inlined. */
    private val FILE_DIRECTIVES = setOf(
        "ca", "cert", "key", "tls-auth", "tls-crypt",
        "tls-crypt-v2", "pkcs12", "extra-certs", "crl-verify",
        "dh",
    )

    private val INLINE_BLOCKS = setOf(
        "ca", "cert", "key", "tls-auth", "tls-crypt",
        "tls-crypt-v2", "extra-certs", "auth-user-pass",
        "connection", "pkcs12", "secret", "dh", "crl-verify",
    )

    private val PROTOS = setOf(
        "udp", "udp4", "udp6", "tcp", "tcp-client",
        "tcp4-client", "tcp6-client",
    )

    /** Ciphers the OpenVPN3 core (mbedTLS/OpenSSL, legacy
     *  algorithms enabled) can actually negotiate. */
    private fun isSupportedCipher(name: String): Boolean {
        val c = name.uppercase()
        if (c == "NONE" || c == "CHACHA20-POLY1305" ||
            c == "DES-EDE3-CBC"
        ) {
            return true
        }
        return Regex(
            "(AES|CAMELLIA|ARIA|SM4)-(128|192|256)-" +
                "(CBC|GCM|CFB|OFB|CTR)",
        ).matches(c)
    }

    /** Known ciphers the core cannot do — honest error, and
     *  never silently replaced with a different cipher. */
    private val UNSUPPORTED_CIPHERS = setOf(
        "BF-CBC", "DES-CBC", "DES-EDE-CBC", "RC2-CBC",
        "RC2-64-CBC", "CAST5-CBC", "IDEA-CBC", "SEED-CBC",
        "BF-CFB", "DES-CFB", "RC2-CFB",
    )

    /** Numeric directives validated as `name <int>` in range. */
    private val NUMERIC_RANGES = mapOf(
        "reneg-sec" to (0..86400),
        "reneg-bytes" to (0..Int.MAX_VALUE),
        "reneg-pkts" to (0..Int.MAX_VALUE),
        "hand-window" to (0..3600),
        "tran-window" to (0..3600),
        "ping" to (0..86400),
        "ping-restart" to (0..86400),
        "ping-exit" to (0..86400),
        "connect-timeout" to (0..3600),
        "server-poll-timeout" to (0..3600),
        "inactive" to (0..Int.MAX_VALUE),
        "verb" to (0..11),
        "mute" to (0..1000),
        "tun-mtu" to (576..9000),
        "link-mtu" to (576..9000),
        "mssfix" to (0..9000),
        "fragment" to (0..9000),
        "sndbuf" to (0..Int.MAX_VALUE),
        "rcvbuf" to (0..Int.MAX_VALUE),
    )

    /** Control-channel protection modes the core really runs. */
    private val TLS_MODES = setOf("tls-auth", "tls-crypt", "tls-crypt-v2")

    /**
     * Push-only / server-only token directives. In a client
     * config OpenVPN3 treats auth-token + auth-token-user as
     * fatal ("allowed only to be pushed by the server") and
     * auth-gen-token* as server-only, so prepareForCore()
     * strips the whole family instead of letting the core die.
     */
    private val AUTH_TOKEN_DIRECTIVES = setOf(
        "auth-token", "auth-token-user",
        "auth-gen-token", "auth-gen-token-secret",
    )

    private const val STATIC_KEY_BEGIN =
        "-----BEGIN OpenVPN Static key V1-----"
    private const val STATIC_KEY_END =
        "-----END OpenVPN Static key V1-----"
    private const val TLS_CRYPT_V2_BEGIN =
        "-----BEGIN OpenVPN tls-crypt-v2 client key-----"
    private const val TLS_CRYPT_V2_END =
        "-----END OpenVPN tls-crypt-v2 client key-----"

    /** One clear message for every static-key spelling. */
    private fun secretUnsupported(where: String) = ConfigException(
        "$where: static-key (secret) mode is not supported " +
            "by the OpenVPN3 core (non-TLS shared-key tunnels " +
            "cannot run in Nitrogen) — ask the provider for a " +
            "TLS config (tls-auth / tls-crypt) instead.",
    )

    /**
     * Normalize a proto token to "udp"/"tcp", or null when it is
     * not a client proto. Legacy spellings: tcp (= tcp-client in
     * a client config), udp4/udp6/tcp4-client/tcp6-client (the
     * address-family constraint is dropped — Android picks the
     * family; callers warn). tcp-server is a server config.
     */
    fun normalizeProto(token: String): String? =
        when (token.trim().lowercase()) {
            "udp", "udp4", "udp6" -> "udp"
            "tcp", "tcp-client", "tcp4-client", "tcp6-client",
            "tcp4", "tcp6",
            -> "tcp"
            else -> null
        }

    private fun isFamilyProto(token: String): Boolean =
        token.trim().lowercase() in setOf(
            "udp4", "udp6", "tcp4", "tcp6",
            "tcp4-client", "tcp6-client",
        )

    /** Legacy cipher spellings -> canonical OpenVPN name. */
    private val CIPHER_ALIASES = mapOf(
        "BF" to "BF-CBC",
        "BLOWFISH" to "BF-CBC",
        "CAST" to "CAST5-CBC",
        "CAST5" to "CAST5-CBC",
        "DES" to "DES-CBC",
        "DES3" to "DES-EDE3-CBC",
        "3DES" to "DES-EDE3-CBC",
        "SEED" to "SEED-CBC",
        "CHACHA20POLY1305" to "CHACHA20-POLY1305",
    )

    /**
     * Canonical data-channel cipher name, or null when [token]
     * cannot be one. CBC + AEAD only: ECB/CFB/OFB/CTR names are
     * OpenSSL ciphers but never valid OpenVPN data ciphers, and
     * naming that beats a cryptic core error. Permissive about
     * the family (AES/CAMELLIA/SEED/BF/CAST5/DES/ARIA/SM4/…)
     * because the core's OpenSSL legacy provider decides.
     */
    fun canonicalCipher(token: String): String? {
        val upper = token.trim().uppercase()
        if (upper == "NONE") return "none"
        CIPHER_ALIASES[upper]?.let { return it }
        val ok = upper == "CHACHA20-POLY1305" ||
            Regex("[A-Z0-9]+(-[0-9]+)?-(CBC|GCM|CCM)")
                .matches(upper) ||
            upper == "DES-EDE3-CBC" || upper == "DES-EDE-CBC"
        return if (ok) upper else null
    }

    private val AUTH_DIGESTS = setOf(
        "MD5", "SHA1", "SHA224", "SHA256", "SHA384", "SHA512",
        "SHA3-224", "SHA3-256", "SHA3-384", "SHA3-512",
        "RIPEMD160", "WHIRLPOOL", "BLAKE2B512", "BLAKE2S256", "NONE",
    )

    /** Canonical auth digest ("none" or upper-case), or null. */
    fun canonicalAuth(token: String): String? {
        val upper = token.trim().uppercase()
        return when {
            upper == "NONE" -> "none"
            upper in AUTH_DIGESTS -> upper
            else -> null
        }
    }

    /** compress arguments the core frames (migrate = stub-v2). */
    private val COMPRESS_ARGS = setOf(
        "lz4", "lz4-v2", "lzo", "stub", "stub-v2", "migrate",
        "lzo-stub",
    )

    private val COMP_LZO_ARGS = setOf("yes", "no", "adaptive")

    /**
     * Single-value directives: when a config repeats one, the
     * LAST occurrence wins (OpenVPN2 semantics). The core's
     * option list does not guarantee that, so prepareForCore
     * drops earlier duplicates instead of gambling.
     */
    private val SINGLETONS = setOf(
        "cipher", "auth", "proto", "dev", "dev-type", "tun-mtu",
        "link-mtu", "mssfix", "data-ciphers",
        "data-ciphers-fallback", "ncp-ciphers", "ping",
        "ping-restart", "ping-exit", "inactive",
        "explicit-exit-notify", "resolv-retry", "connect-retry",
        "connect-timeout", "server-poll-timeout", "reneg-sec",
        "key-direction", "remote-cert-tls", "allow-compression",
        "keepalive", "tun-mtu-extra", "mtu-disc",
    )

    /** True if [text] looks like an OpenVPN client config. */
    fun looksLikeOvpn(text: String): Boolean {
        var score = 0
        for (raw in text.removePrefix("\uFEFF")
            .lineSequence().take(4000)) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") ||
                line.startsWith(";")
            ) {
                continue
            }
            val head = line.removePrefix("--")
                .substringBefore(' ').substringBefore('\t')
                .lowercase()
            when (head) {
                "remote" -> score += 3
                "client", "dev", "proto", "resolv-retry", "nobind",
                "persist-key", "persist-tun", "auth-user-pass",
                "remote-cert-tls", "cipher", "data-ciphers", "auth",
                "<ca>", "<cert>", "<key>", "<tls-auth>",
                "<tls-crypt>", "<pkcs12>",
                -> score += 1
            }
            if (score >= 4) return true
        }
        return false
    }

    /**
     * Parse + validate. Throws [ConfigException] naming the
     * directive and line. [mode] gates proxy/payload/SNI to TCP
     * configs. External file references throw one aggregated
     * error unless [allowExternalFiles] (used by
     * [resolveExternalFiles] and material detection).
     */
    fun parse(
        text: String,
        mode: OvpnMode = OvpnMode.DIRECT,
        allowExternalFiles: Boolean = false,
    ): Parsed {
        if (text.isBlank()) throw ConfigException("Config is empty.")
        if (text.length > 512 * 1024) {
            throw ConfigException("Config is too large (over 512 KB).")
        }
        if (text.contains('\u0000')) {
            throw ConfigException(
                "Config looks like a UTF-16/binary file — " +
                    "save it as plain UTF-8 text (.ovpn).",
            )
        }
        val remotes = mutableListOf<Remote>()
        val external = mutableListOf<ExternalFile>()
        val warnings = mutableListOf<String>()
        var proto = ""
        var needsAuth = false
        var inlineUser = ""
        var inlinePass = ""
        var hasInlineAuth = false
        var authFile = ""
        var hasCa = false
        var caPresent = false
        var certPresent = false
        var keyPresent = false
        var pkcs12Present = false
        var keyEncrypted = false
        var hasAskpass = false
        var askpassFile = ""
        var authNoCache = false
        var staticChallenge = ""
        var keyDirection: Int? = null
        var devType = "tun"
        var cipherName = ""
        var cipherLine = 0
        var hasDataCiphers = false
        var remoteCertTls = ""
        var tlsVersionMin = ""
        var tlsVersionMax = ""
        var sawSecretBlock = false
        var inBlock: String? = null
        var blockStart = 0
        var blockLines = mutableListOf<Pair<Int, String>>()
        // tls-auth / tls-crypt / tls-crypt-v2 bookkeeping.
        // A mode can be spelled as a bare inline block, as
        // "<mode> [inline] [direction]" + block, or (refused)
        // as "<mode> file [direction]".
        val tlsModeLines = linkedMapOf<String, Int>()
        val tlsBlockCounts = mutableMapOf<String, Int>()
        val tlsInlineDirectives = mutableSetOf<String>()
        var tlsDirectiveDirection: Int? = null
        var keyDirectionDirective: Int? = null
        var hasAuthToken = false
        var remoteRandom = false
        var remoteRandomHostname = false
        var blockOutsideDns = false
        val setenvKept = mutableListOf<String>()
        val setenvStripped = mutableListOf<String>()
        fun noteSetenv(parts: List<String>) {
            val name = parts.getOrNull(1)?.uppercase()
                ?.takeIf { it.isNotBlank() } ?: return
            val value = parts.drop(2).joinToString(" ")
            if (isSafeSetenv(name, value)) {
                if (name !in setenvKept) setenvKept += name
            } else if (name !in setenvStripped) {
                setenvStripped += name
            }
        }
        val configDns = mutableListOf<String>()
        val searchDomains = mutableListOf<String>()
        val rawRemotes = remotes
        fun warn(msg: String) { warnings += msg }

        fun err(lineNo: Int, msg: String): Nothing =
            throw ConfigException("Line $lineNo: $msg")

        fun checkCipherList(
            value: String,
            lineNo: Int,
            directive: String,
        ): List<String> {
            val names = value.split(":")
                .map { it.trim().uppercase() }
                .filter { it.isNotEmpty() }
            if (names.isEmpty()) {
                err(lineNo, "\"$directive\" needs a cipher name.")
            }
            for (name in names) {
                if (!isSupportedCipher(name) &&
                    name !in UNSUPPORTED_CIPHERS
                ) {
                    err(
                        lineNo,
                        "\"$directive $name\" is not a cipher " +
                            "the OpenVPN core knows.",
                    )
                }
            }
            val supported = names.filter { isSupportedCipher(it) }
            if (supported.isEmpty()) {
                err(
                    lineNo,
                    "\"$directive ${names.joinToString(":")}\" " +
                        "uses only legacy ciphers the OpenVPN3 " +
                        "core cannot do (Blowfish/DES/RC2 era). " +
                        "Ask the provider for an AES-GCM or " +
                        "AES-CBC config — Nitrogen will not " +
                        "silently swap ciphers.",
                )
            }
            val dropped = names.filter { !isSupportedCipher(it) }
            if (dropped.isNotEmpty()) {
                warnings += "Line $lineNo: dropped unsupported " +
                    "$directive cipher(s) " +
                    dropped.joinToString(",") + "."
            }
            return supported
        }

        fun validateBlock(tag: String, startLine: Int) {
            val body = blockLines.joinToString("\n")
            fun need(marker: String, what: String) {
                if (!body.contains(marker, ignoreCase = true)) {
                    err(
                        startLine,
                        "<$tag> block does not contain $what " +
                            "— the block is empty or truncated.",
                    )
                }
            }
            when (tag) {
                "ca", "extra-certs" -> {
                    need("BEGIN CERTIFICATE", "a PEM certificate")
                    caPresent = true
                    if (tag == "ca" || tag == "pkcs12") hasCa = true
                }
                "cert" -> {
                    if (!body.contains(
                            "BEGIN CERTIFICATE", true,
                        ) && !body.contains(
                            "BEGIN TRUSTED CERTIFICATE", true,
                        )
                    ) {
                        err(
                            startLine,
                            "<cert> block does not contain a " +
                                "PEM certificate.",
                        )
                    }
                    certPresent = true
                }
                "key" -> {
                    need("PRIVATE KEY-----", "a PEM private key")
                    keyPresent = true
                    if (body.contains(
                            "ENCRYPTED PRIVATE KEY", true,
                        ) || body.contains(
                            "Proc-Type: 4,ENCRYPTED", true,
                        ) || body.contains("DEK-Info:", true)
                    ) {
                        keyEncrypted = true
                    }
                }
                "tls-auth", "tls-crypt", "secret" -> {
                    if (tag == "secret") {
                        sawSecretBlock = true
                    } else {
                        // Bare <tls-auth> block (no directive
                        // line) is still the tls mode — auth
                        // detection and mixed-mode refusal
                        // must see it.
                        tlsModeLines.putIfAbsent(tag, startLine)
                        tlsBlockCounts[tag] =
                            (tlsBlockCounts[tag] ?: 0) + 1
                    }
                    if (!body.contains("BEGIN OpenVPN", true) &&
                        body.replace(Regex("[^0-9A-Fa-f]"), "")
                            .length < 64
                    ) {
                        err(
                            startLine,
                            "<$tag> block does not contain an " +
                                "OpenVPN static key.",
                        )
                    }
                }
                "tls-crypt-v2" -> {
                    tlsModeLines.putIfAbsent(tag, startLine)
                    tlsBlockCounts[tag] =
                        (tlsBlockCounts[tag] ?: 0) + 1
                    if (body.isBlank()) {
                        err(startLine, "<tls-crypt-v2> block is empty.")
                    }
                }
                "pkcs12" -> {
                    val compact = body.replace(
                        Regex("\\s"), "",
                    )
                    if (compact.isEmpty()) {
                        err(startLine, "<pkcs12> block is empty.")
                    }
                    try {
                        java.util.Base64.getMimeDecoder()
                            .decode(compact)
                    } catch (_: Exception) {
                        err(
                            startLine,
                            "<pkcs12> block is not valid " +
                                "base64 PKCS#12 data.",
                        )
                    }
                    pkcs12Present = true
                }
                "crl-verify" ->
                    need("BEGIN X509 CRL", "a PEM CRL")
                "dh" -> need(
                    "BEGIN DH PARAMETERS", "DH parameters",
                )
                "auth-user-pass" -> {
                    needsAuth = true
                    hasInlineAuth = true
                    val content = blockLines
                        .map { it.second.trimEnd('\r') }
                        .dropWhile { it.isBlank() }
                        .dropLastWhile { it.isBlank() }
                    inlineUser = content.firstOrNull()
                        ?.trim().orEmpty()
                    // Password verbatim (spaces can be real);
                    // only the line ending is stripped.
                    inlinePass = content.getOrNull(1).orEmpty()
                }
                "connection" -> {
                    // Per-connection proto applies to THIS
                    // block's remotes only — leaking it into
                    // the global proto mislabelled multi-
                    // connection configs (UDP block first,
                    // TCP block second read as all-UDP).
                    var blockProto = ""
                    val blockRemoteIdx = mutableListOf<Int>()
                    for ((innerNo, innerRaw) in blockLines) {
                        val inner = stripComment(
                            innerRaw.trim(),
                        ).trim()
                        if (inner.isEmpty() ||
                            inner.startsWith("#") ||
                            inner.startsWith(";")
                        ) {
                            continue
                        }
                        val parts = splitDirective(inner, innerNo)
                        val head = directiveHead(parts)
                        when {
                            head == "setenv" -> noteSetenv(parts)
                            isBlockedDirective(head) -> err(
                                innerNo,
                                "\"$head\" is not allowed " +
                                    "(scripts/plugins are " +
                                    "blocked for safety).",
                            )
                            head in FILE_DIRECTIVES -> {
                                val arg = parts.getOrNull(1)
                                if (!arg.isNullOrEmpty() &&
                                    arg != "[inline]"
                                ) {
                                    external += ExternalFile(
                                        head, arg, innerNo,
                                    )
                                }
                                if (head in TLS_MODES) {
                                    // Per-connection tls key: the
                                    // direction spelling is still
                                    // validated; mode accounting
                                    // stays with the top level.
                                    validateTlsDirectiveArgs(
                                        head, parts,
                                        "<connection>",
                                    )
                                }
                            }
                            head == "remote" -> {
                                blockRemoteIdx += remotes.size
                                remotes +=
                                    parseRemote(parts, innerNo)
                            }
                            head == "proto" -> {
                                val value = parts.getOrNull(1)
                                    ?.lowercase().orEmpty()
                                if (value !in PROTOS) {
                                    err(
                                        innerNo,
                                        "\"proto $value\" is " +
                                            "not a client " +
                                            "protocol (want " +
                                            "udp or tcp-client).",
                                    )
                                }
                                blockProto = value
                            }
                        }
                    }
                    if (blockProto.isNotEmpty()) {
                        for (idx in blockRemoteIdx) {
                            val r = remotes[idx]
                            if (r.proto.isEmpty()) {
                                remotes[idx] =
                                    r.copy(proto = blockProto)
                            }
                        }
                    }
                }
            }
        }

        val lines = text.removePrefix("\uFEFF").lines()
        for ((index, raw) in lines.withIndex()) {
            val lineNo = index + 1
            val line = raw.trim()
            if (inBlock != null) {
                if (line.equals("</$inBlock>", ignoreCase = true)) {
                    validateBlock(inBlock!!, blockStart)
                    inBlock = null
                    blockLines = mutableListOf()
                } else {
                    blockLines += lineNo to raw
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
                val tag = line.drop(1).dropLast(1).trim()
                    .lowercase()
                if (tag in INLINE_BLOCKS) {
                    inBlock = tag
                    blockStart = lineNo
                    blockLines = mutableListOf()
                    continue
                }
                err(
                    lineNo,
                    "unknown inline block <$tag> — not an " +
                        "OpenVPN unified-format block.",
                )
            }
            if (line.startsWith("</")) {
                err(lineNo, "closing tag without an opening block.")
            }
            val clean = stripComment(line).trim()
            if (clean.isEmpty()) continue
            val parts = splitDirective(clean, lineNo)
            val head = directiveHead(parts)
            val arg1 = parts.getOrNull(1).orEmpty()
            when {
                head == "setenv" -> noteSetenv(parts)
                isBlockedDirective(head) -> err(
                    lineNo,
                    "\"$head\" is not allowed (scripts/plugins " +
                        "are blocked for safety).",
                )
                head in SERVER_ONLY -> err(
                    lineNo,
                    "\"$head\" is a server directive — this " +
                        "looks like a server config, not a " +
                        "client .ovpn.",
                )
                head == "mode" && arg1.equals(
                    "server", ignoreCase = true,
                ) -> err(
                    lineNo,
                    "\"mode server\" — this is a server " +
                        "config, not a client .ovpn.",
                )
                head == "remote" ->
                    remotes += parseRemote(parts, lineNo)
                head == "proto" -> {
                    val value = arg1.lowercase()
                    if (value !in PROTOS) {
                        err(
                            lineNo,
                            "\"proto $arg1\" is not a client " +
                                "protocol (want udp, " +
                                "tcp-client, udp4/6 or " +
                                "tcp4/6-client).",
                        )
                    }
                    proto = value
                }
                head == "dev" || head == "dev-type" -> {
                    val value = arg1.lowercase()
                    when {
                        value.startsWith("tap") -> err(
                            lineNo,
                            "TAP mode is not supported on " +
                                "Android — use dev tun.",
                        )
                        value == "null" -> err(
                            lineNo,
                            "\"dev null\" has no tunnel " +
                                "device — use dev tun.",
                        )
                        value.isNotEmpty() -> devType = value
                    }
                }
                head == "auth-user-pass" -> {
                    needsAuth = true
                    if (parts.size > 2) {
                        err(
                            lineNo,
                            "\"auth-user-pass\" takes at most " +
                                "one file argument.",
                        )
                    }
                    if (arg1.isNotEmpty()) authFile = arg1
                }
                head == "askpass" -> {
                    hasAskpass = true
                    if (parts.size > 2) {
                        err(
                            lineNo,
                            "\"askpass\" takes at most one " +
                                "file argument.",
                        )
                    }
                    if (arg1.isNotEmpty()) askpassFile = arg1
                }
                head == "auth-nocache" -> authNoCache = true
                head == "auth-retry" -> {
                    if (arg1.lowercase() !in setOf(
                            "interact", "none", "nointeract",
                        )
                    ) {
                        err(
                            lineNo,
                            "\"auth-retry $arg1\" is invalid " +
                                "(want interact, none or " +
                                "nointeract).",
                        )
                    }
                }
                head == "static-challenge" -> {
                    if (arg1.isEmpty()) {
                        err(
                            lineNo,
                            "\"static-challenge\" needs a " +
                                "prompt text.",
                        )
                    }
                    val echo = parts.getOrNull(2)
                    if (echo != null && echo !in setOf("0", "1")) {
                        err(
                            lineNo,
                            "\"static-challenge\" echo flag " +
                                "must be 0 or 1.",
                        )
                    }
                    staticChallenge = arg1
                    needsAuth = true
                }
                head in TLS_MODES -> {
                    val direction = validateTlsDirectiveArgs(
                        head, parts, "Line $lineNo",
                    )
                    val arg = parts.getOrNull(1)
                    if (arg.isNullOrEmpty()) {
                        throw ConfigException(
                            "Line $lineNo: \"$head\" needs its " +
                                "key inline as <$head>…</$head> " +
                                "in the config.",
                        )
                    }
                    if (arg != "[inline]") {
                        // External key file: collected for
                        // multi-file import resolution;
                        // prepareForCore refuses unresolved.
                        external += ExternalFile(head, arg, lineNo)
                    }
                    if (false) {
                        throw ConfigException(
                            "Line $lineNo: \"$head\" points to " +
                                "an external key file — inline " +
                                "the key as <$head>…</$head>" +
                                ".",
                        )
                    }
                    if (!tlsInlineDirectives.add(head)) {
                        throw ConfigException(
                            "Line $lineNo: duplicate \"$head\" " +
                                "directive in config.",
                        )
                    }
                    tlsModeLines.putIfAbsent(head, lineNo)
                    if (direction != null) {
                        tlsDirectiveDirection = direction
                    }
                }
                head == "key-direction" -> {
                    val direction = parseKeyDirection(
                        parts.getOrNull(1),
                        "Line $lineNo: key-direction",
                    )
                    if (keyDirectionDirective != null &&
                        keyDirectionDirective != direction
                    ) {
                        throw ConfigException(
                            "Line $lineNo: conflicting " +
                                "key-direction values " +
                                "($keyDirectionDirective and " +
                                "$direction) in config.",
                        )
                    }
                    keyDirectionDirective = direction
                }
                head in AUTH_TOKEN_DIRECTIVES -> {
                    // Push-only/server-only: stripped before
                    // the core sees the config (see Parsed).
                    hasAuthToken = true
                }
                head == "tls-crypt-v2-verify" -> throw ConfigException(
                    "Line $lineNo: \"tls-crypt-v2-verify\" is a " +
                        "server-only directive — remove it from " +
                        "the client config.",
                )
                head == "remote-random" -> remoteRandom = true
                head == "remote-random-hostname" ->
                    remoteRandomHostname = true
                head == "block-outside-dns" -> {
                    blockOutsideDns = true
                    warn("block-outside-dns: Nitrogen forces " +
                        "system DNS through the tunnel, but " +
                        "Android cannot block apps that use " +
                        "their own hardcoded resolver.")
                }
                head == "dhcp-option" -> {
                    val type = arg1.uppercase()
                    val value = parts.getOrNull(2).orEmpty()
                    when (type) {
                        "DNS", "DNS6" -> if (value.isNotEmpty()) {
                            configDns += value
                        }
                        "DOMAIN", "DOMAIN-SEARCH" ->
                            if (value.isNotEmpty()) {
                                searchDomains += value
                            }
                        else -> Unit
                    }
                }
                head in FILE_DIRECTIVES -> {
                    if (arg1.isEmpty()) {
                        err(
                            lineNo,
                            "\"$head\" needs a file name or " +
                                "[inline] with a <$head> block.",
                        )
                    }
                    if (head == "tls-auth" ||
                        head == "secret"
                    ) {
                        val dir = parts.getOrNull(2)
                        if (dir != null && dir !in setOf("0", "1")) {
                            err(
                                lineNo,
                                "\"$head\" key direction " +
                                    "must be 0 or 1.",
                            )
                        }
                        if (dir != null) {
                            keyDirection = dir.toInt()
                        }
                    }
                    when (head) {
                        "ca" -> caPresent = true
                        "cert" -> certPresent = true
                        "key" -> keyPresent = true
                        "pkcs12" -> pkcs12Present = true
                    }
                    if (arg1 == "[inline]") {
                        if (head == "ca") hasCa = true
                    } else {
                        external += ExternalFile(
                            head, arg1, lineNo,
                        )
                    }
                }
                head == "capath" -> err(
                    lineNo,
                    "\"capath\" points to a certificate " +
                        "directory — inline the CA as " +
                        "<ca>…</ca> instead.",
                )
                head == "cryptoapicert" ||
                    head.startsWith("pkcs11") ||
                    head == "engine" -> err(
                    lineNo,
                    "\"$head\" (smart-card / OS certificate " +
                        "store) is not supported — export " +
                        "the cert+key or a .p12 bundle and " +
                        "inline it.",
                )
                head == "secret" -> err(
                    lineNo,
                    "static-key (secret) mode is not " +
                        "supported by the OpenVPN3 core — " +
                        "use a TLS client config.",
                )
                head == "cipher" -> {
                    if (arg1.isEmpty()) {
                        err(lineNo, "\"cipher\" needs a name.")
                    }
                    val name = arg1.uppercase()
                    if (!isSupportedCipher(name) &&
                        name !in UNSUPPORTED_CIPHERS
                    ) {
                        err(
                            lineNo,
                            "\"cipher $name\" is not a " +
                                "cipher the OpenVPN core " +
                                "knows.",
                        )
                    }
                    // Last cipher line wins, like OpenVPN.
                    cipherName = name
                    cipherLine = lineNo
                }
                head == "data-ciphers" -> {
                    checkCipherList(arg1, lineNo, head)
                    hasDataCiphers = true
                }
                head == "data-ciphers-fallback" -> {
                    if (arg1.isEmpty()) {
                        err(
                            lineNo,
                            "\"data-ciphers-fallback\" " +
                                "needs a cipher name.",
                        )
                    }
                    val name = arg1.uppercase()
                    when {
                        isSupportedCipher(name) -> Unit
                        name in UNSUPPORTED_CIPHERS ->
                            warnings += "Line $lineNo: " +
                                "dropped unsupported " +
                                "data-ciphers-fallback $name."
                        else -> err(
                            lineNo,
                            "\"data-ciphers-fallback " +
                                "$name\" is not a cipher " +
                                "the OpenVPN core knows.",
                        )
                    }
                }
                head == "auth" -> {
                    if (arg1.uppercase() !in AUTH_DIGESTS) {
                        err(
                            lineNo,
                            "\"auth $arg1\" is not a digest " +
                                "the core supports (want " +
                                "SHA1/SHA256/SHA512/MD5/none).",
                        )
                    }
                }
                head == "compress" -> {
                    if (arg1.isNotEmpty() &&
                        arg1.lowercase() !in setOf(
                            "lzo", "lz4", "lz4-v2", "stub",
                            "stub-v2", "migrate",
                        )
                    ) {
                        err(
                            lineNo,
                            "\"compress $arg1\" is invalid " +
                                "(want lzo, lz4, lz4-v2, " +
                                "stub or stub-v2).",
                        )
                    }
                }
                head == "comp-lzo" -> {
                    if (arg1.isNotEmpty() &&
                        arg1.lowercase() !in setOf(
                            "yes", "no", "adaptive",
                        )
                    ) {
                        err(
                            lineNo,
                            "\"comp-lzo $arg1\" is invalid " +
                                "(want yes, no or adaptive).",
                        )
                    }
                }
                head == "remote-cert-tls" -> {
                    val value = arg1.lowercase()
                    if (value !in setOf(
                            "server", "client", "none",
                        )
                    ) {
                        err(
                            lineNo,
                            "\"remote-cert-tls $arg1\" is " +
                                "invalid (want server, " +
                                "client or none).",
                        )
                    }
                    remoteCertTls = value
                }
                head == "ns-cert-type" -> {
                    val value = arg1.lowercase()
                    if (value !in setOf("server", "client")) {
                        err(
                            lineNo,
                            "\"ns-cert-type $arg1\" is " +
                                "invalid (want server or " +
                                "client).",
                        )
                    }
                    warnings += "Line $lineNo: legacy " +
                        "ns-cert-type converted to " +
                        "remote-cert-tls $value."
                }
                head == "tls-remote" -> {
                    if (arg1.isEmpty()) {
                        err(
                            lineNo,
                            "\"tls-remote\" needs a name.",
                        )
                    }
                    warnings += "Line $lineNo: legacy " +
                        "tls-remote converted to " +
                        "verify-x509-name."
                }
                head == "verify-x509-name" -> {
                    if (arg1.isEmpty()) {
                        err(
                            lineNo,
                            "\"verify-x509-name\" needs a " +
                                "name to verify.",
                        )
                    }
                    val type = parts.getOrNull(2)?.lowercase()
                    if (type != null && type !in setOf(
                            "subject", "name", "name-prefix",
                        )
                    ) {
                        err(
                            lineNo,
                            "\"verify-x509-name\" type " +
                                "\"$type\" is invalid (want " +
                                "subject, name or " +
                                "name-prefix).",
                        )
                    }
                }
                head == "verify-hash" -> {
                    val hex = arg1.replace(":", "")
                    if (hex.isEmpty() ||
                        hex.any {
                            it !in '0'..'9' &&
                                it.lowercaseChar() !in 'a'..'f'
                        }
                    ) {
                        err(
                            lineNo,
                            "\"verify-hash\" needs a hex " +
                                "certificate fingerprint.",
                        )
                    }
                }
                head == "tls-version-min" ||
                    head == "tls-version-max" -> {
                    val value = arg1.lowercase()
                        .removeSuffix("or-highest")
                        .trim()
                    if (value !in setOf(
                            "1.0", "1.1", "1.2", "1.3",
                        )
                    ) {
                        err(
                            lineNo,
                            "\"$head $arg1\" is invalid " +
                                "(want 1.0, 1.1, 1.2 or 1.3).",
                        )
                    }
                    if (head == "tls-version-min") {
                        tlsVersionMin = value
                    } else {
                        tlsVersionMax = value
                    }
                }
                head == "tls-cipher" ||
                    head == "tls-ciphersuites" -> {
                    if (arg1.isEmpty() ||
                        arg1.contains(' ') ||
                        arg1.split(":").any { it.isBlank() }
                    ) {
                        err(
                            lineNo,
                            "\"$head\" needs a colon-" +
                                "separated cipher list.",
                        )
                    }
                }
                head == "tls-cert-profile" -> {
                    if (arg1.lowercase() !in setOf(
                            "legacy", "preferred", "suiteb",
                        )
                    ) {
                        err(
                            lineNo,
                            "\"tls-cert-profile $arg1\" " +
                                "is invalid (want legacy, " +
                                "preferred or suiteb).",
                        )
                    }
                }
                head == "key-direction" -> {
                    if (arg1 !in setOf("0", "1")) {
                        err(
                            lineNo,
                            "\"key-direction $arg1\" must " +
                                "be 0 or 1.",
                        )
                    }
                    keyDirection = arg1.toInt()
                }
                head in NUMERIC_RANGES -> {
                    val range = NUMERIC_RANGES.getValue(head)
                    val value = arg1.toLongOrNull()
                    if (value == null ||
                        value !in range.first.toLong()..
                            range.last.toLong()
                    ) {
                        err(
                            lineNo,
                            "\"$head $arg1\" must be a " +
                                "number in " +
                                "${range.first}–${range.last}.",
                        )
                    }
                }
                head == "keepalive" -> {
                    val a = arg1.toIntOrNull()
                    val b = parts.getOrNull(2)?.toIntOrNull()
                    if (a == null || b == null ||
                        a < 0 || b < 0
                    ) {
                        err(
                            lineNo,
                            "\"keepalive\" wants two " +
                                "numbers (ping ping-restart).",
                        )
                    }
                }
                head == "connect-retry" -> {
                    if (arg1.toIntOrNull() == null) {
                        err(
                            lineNo,
                            "\"connect-retry $arg1\" must " +
                                "be a number of seconds.",
                        )
                    }
                }
                head == "resolv-retry" -> {
                    if (!arg1.equals(
                            "infinite", ignoreCase = true,
                        ) && arg1.toIntOrNull() == null
                    ) {
                        err(
                            lineNo,
                            "\"resolv-retry $arg1\" must " +
                                "be a number or infinite.",
                        )
                    }
                }
            }
        }
        if (inBlock != null) {
            throw ConfigException(
                "Line $blockStart: unclosed <$inBlock> block " +
                    "in config.",
            )
        }
        if (sawSecretBlock) {
            throw ConfigException(
                "Static-key (<secret>) mode is not supported " +
                    "by the OpenVPN3 core — use a TLS client " +
                    "config.",
            )
        }
        // Exactly one control-channel protection mode: the
        // core runs tls-auth XOR tls-crypt XOR tls-crypt-v2,
        // and a config naming two would fail there obscurely.
        if (tlsModeLines.size > 1) {
            val named = tlsModeLines.entries.joinToString(" and ") {
                "\"${it.key}\" (line ${it.value})"
            }
            throw ConfigException(
                "Config mixes $named — keep only one of " +
                    "tls-auth / tls-crypt / tls-crypt-v2.",
            )
        }
        val tlsMode = tlsModeLines.keys.firstOrNull() ?: "none"
        for ((mode, count) in tlsBlockCounts) {
            if (count > 1) {
                throw ConfigException(
                    "Config has $count <$mode> key blocks — " +
                        "keep only one.",
                )
            }
        }
        for (mode in tlsInlineDirectives) {
            if ((tlsBlockCounts[mode] ?: 0) == 0) {
                throw ConfigException(
                    "\"$mode [inline]\" has no matching " +
                        "<$mode>…</$mode> key block in config.",
                )
            }
        }
        if (tlsDirectiveDirection != null &&
            keyDirectionDirective != null &&
            tlsDirectiveDirection != keyDirectionDirective
        ) {
            throw ConfigException(
                "Conflicting key direction: \"tls-auth " +
                    "[inline] $tlsDirectiveDirection\" vs " +
                    "\"key-direction $keyDirectionDirective\" " +
                    "— keep one value (client is usually 1).",
            )
        }
        // Direction only means something for tls-auth; next
        // to tls-crypt(-v2) or no tls mode it is stray and
        // prepareForCore() drops it.
        val effectiveKeyDirection = if (tlsMode == "tls-auth") {
            tlsDirectiveDirection ?: keyDirectionDirective
        } else {
            null
        }
        if (rawRemotes.isEmpty()) {
            throw ConfigException(
                "No \"remote host port\" line found in config.",
            )
        }
        if (cipherName in UNSUPPORTED_CIPHERS &&
            !hasDataCiphers
        ) {
            throw ConfigException(
                "Line $cipherLine: \"cipher $cipherName\" is " +
                    "a legacy cipher the OpenVPN3 core cannot " +
                    "do (Blowfish/DES/RC2 era). Ask the " +
                    "provider for an AES-GCM or AES-CBC " +
                    "config — Nitrogen will not silently " +
                    "swap ciphers.",
            )
        }
        if (cipherName in UNSUPPORTED_CIPHERS &&
            hasDataCiphers
        ) {
            warnings += "Line $cipherLine: dropped legacy " +
                "cipher $cipherName (data-ciphers is used " +
                "instead)."
        }
        if (tlsVersionMin.isNotEmpty() &&
            tlsVersionMax.isNotEmpty() &&
            tlsVersionMin > tlsVersionMax
        ) {
            throw ConfigException(
                "\"tls-version-min $tlsVersionMin\" is above " +
                    "\"tls-version-max $tlsVersionMax\" — no " +
                    "TLS version can satisfy both.",
            )
        }
        if (certPresent && !keyPresent && !pkcs12Present) {
            if (needsAuth) {
                warnings += "Client certificate without a " +
                    "private key was dropped; connecting " +
                    "with username/password only."
            } else {
                throw ConfigException(
                    "Config has a client certificate (cert) " +
                        "but no private key (key) and no " +
                        "auth-user-pass — add the matching " +
                        "<key>…</key> block or username/password.",
                )
            }
        }
        if (keyPresent && !certPresent && !pkcs12Present) {
            if (needsAuth) {
                warnings += "Private key without a client " +
                    "certificate was dropped; connecting " +
                    "with username/password only."
            } else {
                throw ConfigException(
                    "Config has a private key (key) but no " +
                        "client certificate (cert) and no " +
                        "auth-user-pass.",
                )
            }
        }
        if (!caPresent && !pkcs12Present) {
            warnings += "No CA certificate (<ca>) in config " +
                "— the server certificate cannot be " +
                "verified properly."
        }
        if (remoteCertTls == "client") {
            warnings += "remote-cert-tls client is a " +
                "server-side setting; a client normally " +
                "wants remote-cert-tls server."
        }
        if (external.isNotEmpty() && !allowExternalFiles) {
            val list = external.joinToString("; ") {
                "line ${it.line}: \"${it.directive} " +
                    "${it.fileName}\""
            }
            throw ConfigException(
                "Config references file(s) that are not " +
                    "inside the .ovpn: $list. Import the " +
                    ".ovpn together with those files, or " +
                    "inline each as <directive>…</directive> " +
                    "in the config.",
            )
        }
        // Effective proto per remote: remote suffix wins,
        // then its <connection> proto (patched above), then
        // the global proto directive, else UDP. Normalized
        // to udp/tcp. BUG fixed: Parsed.proto used to be the
        // first remote's raw suffix — usually "" for the
        // common `proto tcp-client` + suffix-less remote
        // shape — so isTcp was false for TCP configs
        // (explicit-exit-notify kept on TCP, blank proto in
        // UI) and proxy-mode checks rejected them outright.
        val effectiveRemotes = remotes.map { r ->
            r.copy(
                proto = normalizeProto(r.proto)
                    ?: normalizeProto(proto)
                    ?: "udp",
            )
        }
        val effectiveProto = effectiveRemotes.first().proto

        if (mode != OvpnMode.DIRECT && effectiveProto != "tcp") {
            throw ConfigException(
                "Proxy / payload / SNI modes need an OpenVPN TCP " +
                    "config (proto tcp-client). This config is UDP — " +
                    "use Direct mode, or get the TCP version of " +
                    "the config from your provider.",
            )
        }
        if (mode != OvpnMode.DIRECT) {
            if (effectiveRemotes.none { it.proto == "tcp" }) {
                throw ConfigException(
                    "Proxy / payload / SNI modes need an OpenVPN " +
                        "TCP config (proto tcp-client). This " +
                        "config is UDP — use Direct mode, or get " +
                        "the TCP version of the config from your " +
                        "provider.",
                )
            }
            if (effectiveRemotes.any { it.proto != "tcp" }) {
                warn(
                    "UDP remotes are skipped in proxy/payload/" +
                        "SNI mode; only TCP remotes are tried.",
                )
            }
            if (remoteRandomHostname) {
                warn(
                    "remote-random-hostname is not applied in " +
                        "proxy mode (the proxy must resolve the " +
                        "real server name).",
                )
            }
        }
        if (setenvStripped.isNotEmpty()) {
            warnings += "Ignored setenv " +
                setenvStripped.joinToString(", ") +
                " (only CLIENT_CERT / UV_* variables are kept)."
        }
        return Parsed(
            remotes = effectiveRemotes,
            proto = effectiveProto,
            needsAuthUserPass = needsAuth,
            inlineUsername = inlineUser,
            inlinePassword = inlinePass,
            hasInlineCa = hasCa,
            devType = devType,
            authUserPassFile = authFile,
            hasInlineAuth = hasInlineAuth,
            hasClientCert = certPresent && keyPresent,
            hasPkcs12 = pkcs12Present,
            certWithoutKey = certPresent && !keyPresent &&
                !pkcs12Present,
            keyWithoutCert = keyPresent && !certPresent &&
                !pkcs12Present,
            needsKeyPassword = keyEncrypted || hasAskpass,
            askpassFile = askpassFile,
            hasAskpass = hasAskpass,
            authNoCache = authNoCache,
            staticChallenge = staticChallenge,
            keyDirection = effectiveKeyDirection,
            tlsMode = tlsMode,
            hasAuthToken = hasAuthToken,
            remoteRandom = remoteRandom,
            remoteRandomHostname = remoteRandomHostname,
            configDns = configDns,
            searchDomains = searchDomains,
            blockOutsideDns = blockOutsideDns,
            externalFiles = external,
            warnings = warnings,
            setenvKept = setenvKept,
            setenvStripped = setenvStripped,
        )
    }

    /** Result of inlining companion files into a config. The
     *  key passphrase is returned separately — it must go to
     *  the core API / encrypted profile field, never into
     *  config text or logs. */
    data class Resolved(
        val config: String,
        val keyPassword: String = "",
    )

    /**
     * Inline external file references using companion file
     * contents keyed by file name (exact, path, or basename,
     * case-insensitive basename as a last resort — providers
     * ship `CA.crt` referenced as `ca.crt` on Windows).
     * Handles ca/cert/key/extra-certs/crl-verify/dh,
     * tls-auth (+direction), tls-crypt(-v2), pkcs12 (binary
     * DER becomes base64), auth-user-pass file (becomes an
     * inline block) and askpass file (passphrase returned in
     * [Resolved.keyPassword], directive removed).
     * Throws one error naming every missing file.
     */
    fun resolveExternalFiles(
        text: String,
        files: Map<String, ByteArray>,
    ): Resolved {
        fun lookup(name: String): ByteArray? {
            files[name]?.let { return it }
            val base = name.replace('\\', '/')
                .substringAfterLast('/')
            for ((key, value) in files) {
                val keyBase = key.replace('\\', '/')
                    .substringAfterLast('/')
                if (keyBase == base) return value
            }
            for ((key, value) in files) {
                val keyBase = key.replace('\\', '/')
                    .substringAfterLast('/')
                if (keyBase.equals(base, ignoreCase = true)) {
                    return value
                }
            }
            return null
        }

        val missing = mutableListOf<ExternalFile>()
        var keyPassword = ""
        val out = StringBuilder()
        var inBlock: String? = null
        var hasKeyDirection = false
        val cleanText = text.removePrefix("\uFEFF")
        // A tls-auth direction becomes key-direction; do not
        // emit a second one if the config already sets it.
        hasKeyDirection = cleanText.lineSequence().any {
            val t = it.trim().removePrefix("--").lowercase()
            t.startsWith("key-direction ") ||
                t.startsWith("key-direction\t")
        }
        for ((index, raw) in cleanText.lines().withIndex()) {
            val lineNo = index + 1
            val line = raw.trim()
            if (inBlock != null) {
                out.appendLine(raw)
                if (line.equals(
                        "</$inBlock>", ignoreCase = true,
                    )
                ) {
                    inBlock = null
                }
                continue
            }
            if (line.startsWith("<") && line.endsWith(">") &&
                !line.startsWith("</")
            ) {
                val tag = line.drop(1).dropLast(1).trim()
                    .lowercase()
                if (tag in INLINE_BLOCKS) inBlock = tag
                out.appendLine(raw)
                continue
            }
            val clean = stripComment(line).trim()
            if (clean.isEmpty() || clean.startsWith("#") ||
                clean.startsWith(";")
            ) {
                out.appendLine(raw)
                continue
            }
            val parts = splitDirective(clean, lineNo)
            val head = directiveHead(parts)
            val arg1 = parts.getOrNull(1).orEmpty()
            val isFileRef = (head in FILE_DIRECTIVES ||
                head == "auth-user-pass" || head == "askpass") &&
                arg1.isNotEmpty() && arg1 != "[inline]"
            if (!isFileRef) {
                out.appendLine(raw)
                continue
            }
            val content = lookup(arg1)
            if (content == null) {
                if (head == "auth-user-pass" ||
                    head == "askpass"
                ) {
                    // Credentials/passphrase can be typed in
                    // the app instead; keep the bare directive
                    // form the parser already accepts.
                    out.appendLine(
                        if (head == "auth-user-pass") {
                            "auth-user-pass"
                        } else {
                            raw
                        },
                    )
                } else {
                    missing += ExternalFile(head, arg1, lineNo)
                    out.appendLine(raw)
                }
                continue
            }
            when (head) {
                "auth-user-pass" -> {
                    val credLines = content
                        .toString(Charsets.UTF_8)
                        .lines()
                        .map { it.trimEnd('\r') }
                        .dropLastWhile { it.isBlank() }
                    out.appendLine("<auth-user-pass>")
                    credLines.take(2).forEach {
                        out.appendLine(it)
                    }
                    out.appendLine("</auth-user-pass>")
                }
                "askpass" -> {
                    keyPassword = content
                        .toString(Charsets.UTF_8)
                        .lineSequence().firstOrNull()
                        ?.trimEnd('\r').orEmpty()
                    // Directive dropped: passphrase travels
                    // via the core API, not the config.
                }
                "pkcs12" -> {
                    val asText = content
                        .toString(Charsets.UTF_8).trim()
                    val compact = asText.replace(
                        Regex("\\s"), "",
                    )
                    val looksBase64 = compact.length >= 64 &&
                        compact.all {
                            it.isLetterOrDigit() ||
                                it in "+/="
                        } && runCatching {
                            java.util.Base64.getMimeDecoder()
                                .decode(compact)
                        }.isSuccess
                    val encoded = if (looksBase64) {
                        compact
                    } else {
                        java.util.Base64.getMimeEncoder(
                            64, "\n".toByteArray(),
                        ).encodeToString(content)
                    }
                    out.appendLine("<pkcs12>")
                    out.appendLine(encoded)
                    out.appendLine("</pkcs12>")
                }
                else -> {
                    val body = content
                        .toString(Charsets.UTF_8).trim()
                    out.appendLine("<$head>")
                    out.appendLine(body)
                    out.appendLine("</$head>")
                    if (head == "tls-auth") {
                        val dir = parts.getOrNull(2)
                        if (dir in setOf("0", "1") &&
                            !hasKeyDirection
                        ) {
                            out.appendLine("key-direction $dir")
                            hasKeyDirection = true
                        }
                    }
                }
            }
        }
        if (missing.isNotEmpty()) {
            val list = missing.joinToString("; ") {
                "line ${it.line}: \"${it.directive} " +
                    "${it.fileName}\""
            }
            throw ConfigException(
                "Missing companion file(s) for this config: " +
                    "$list. Import them together with the " +
                    ".ovpn.",
            )
        }
        val resolved = out.toString()
        // Validate the merged result before anyone saves it.
        parse(resolved)
        return Resolved(resolved, keyPassword)
    }

    private fun directiveHead(parts: List<String>): String =
        parts.firstOrNull()?.removePrefix("--")
            ?.lowercase().orEmpty()

    private fun parseRemote(
        parts: List<String>,
        lineNo: Int,
    ): Remote {
        fun err(msg: String): Nothing =
            throw ConfigException("Line $lineNo: $msg")
        val host = parts.getOrNull(1)
            ?: err(
                "\"remote\" needs a host (want: remote " +
                    "host port [proto]).",
            )
        val portText = parts.getOrNull(2)
        val port = when {
            portText == null -> 1194
            portText.toIntOrNull() != null ->
                portText.toInt()
            else -> err(
                "\"remote $host $portText\" — port must " +
                    "be a number.",
            )
        }
        if (port !in 1..65535) {
            err("\"remote\" port $port is out of range.")
        }
        val proto = parts.getOrNull(3)?.lowercase().orEmpty()
        if (proto.isNotEmpty() && proto !in PROTOS) {
            err(
                "\"remote\" protocol \"$proto\" is invalid " +
                    "(want udp or tcp-client).",
            )
        }
        if (parts.size > 4) {
            err(
                "\"remote\" has extra arguments (want: " +
                    "remote host port [proto]).",
            )
        }
        return Remote(host, port, proto)
    }

    /** Cut a trailing ` #…` / ` ;…` comment outside quotes.
     *  OpenVPN only allows whole-line comments, but provider
     *  configs carry trailing ones and the core rejects them. */
    private fun stripComment(line: String): String {
        var quote: Char? = null
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quote != null -> {
                    if (c == '\\' && quote == '"') i++
                    else if (c == quote) quote = null
                }
                c == '"' || c == '\'' -> quote = c
                (c == '#' || c == ';') && i > 0 &&
                    (line[i - 1] == ' ' || line[i - 1] == '\t') ->
                    return line.substring(0, i)
            }
            i++
        }
        return line
    }

    /** Split honoring quotes and backslash escapes, like
     *  OpenVPN's own parser. Windows paths keep their
     *  backslashes unless they escape a quote/backslash. */
    private fun splitDirective(
        line: String,
        lineNo: Int = 0,
    ): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quote != null -> when {
                    c == '\\' && i + 1 < line.length &&
                        (line[i + 1] == quote ||
                            line[i + 1] == '\\') -> {
                        current.append(line[i + 1]); i++
                    }
                    c == quote -> quote = null
                    else -> current.append(c)
                }
                c == '"' || c == '\'' -> quote = c
                c == '\\' && i + 1 < line.length &&
                    (line[i + 1] == ' ' || line[i + 1] == '\t') -> {
                    current.append(line[i + 1]); i++
                }
                c == ' ' || c == '\t' -> {
                    if (current.isNotEmpty()) {
                        out += current.toString(); current.clear()
                    }
                }
                else -> current.append(c)
            }
            i++
        }
        if (quote != null && lineNo > 0) {
            throw ConfigException(
                "Line $lineNo: unclosed quote in directive.",
            )
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    /** key-direction value: only 0 or 1 exist. */
    private fun parseKeyDirection(
        value: String?,
        where: String,
    ): Int {
        val direction = value?.toIntOrNull()
        if (direction != 0 && direction != 1) {
            throw ConfigException(
                "$where must be 0 or 1 (client is usually 1, " +
                    "server 0).",
            )
        }
        return direction
    }

    /**
     * Validate the argument tail of a tls-auth / tls-crypt /
     * tls-crypt-v2 directive and return its key direction.
     * Only tls-auth takes a direction ("tls-auth key 1");
     * tls-crypt and tls-crypt-v2 keys are directionless, so
     * a direction there is a config error, not a hint.
     */
    private fun validateTlsDirectiveArgs(
        head: String,
        parts: List<String>,
        where: String,
    ): Int? {
        if (parts.size > 3) {
            throw ConfigException(
                "$where: too many arguments for \"$head\".",
            )
        }
        val directionArg = parts.getOrNull(2) ?: return null
        if (head != "tls-auth") {
            throw ConfigException(
                "$where: \"$head\" takes no key-direction " +
                    "(only tls-auth does) — remove the " +
                    "direction value.",
            )
        }
        return parseKeyDirection(
            directionArg, "$where: tls-auth key direction",
        )
    }

    /**
     * Shape-check an inline tls key block so a truncated or
     * wrong-kind key fails at import with a named fix instead
     * of inside the core. tls-auth / tls-crypt keys are
     * OpenVPN static keys: 2048 bits = 512 hex digits,
     * usually wrapped in BEGIN/END Static key V1 lines.
     * tls-crypt-v2 client keys are wrapped keys: base64
     * under a tls-crypt-v2 client key header. A missing
     * header is accepted here and added by prepareForCore().
     * Key material itself is never echoed in an error.
     */
    private fun validateTlsKeyBlock(
        tag: String,
        blockLines: List<String>,
        startLine: Int,
    ) {
        val lines = blockLines.map { it.trim() }.filter {
            it.isNotEmpty() && !it.startsWith("#") &&
                !it.startsWith(";")
        }
        if (lines.isEmpty()) {
            throw ConfigException(
                "Line $startLine: <$tag> key block is empty.",
            )
        }
        val hasStaticHeader = lines.any {
            it.equals(STATIC_KEY_BEGIN, ignoreCase = true)
        }
        val hasV2Header = lines.any {
            it.equals(TLS_CRYPT_V2_BEGIN, ignoreCase = true)
        }
        val body = lines.filter {
            !it.startsWith("-----BEGIN") &&
                !it.startsWith("-----END")
        }
        if (tag == "tls-crypt-v2") {
            if (hasStaticHeader) {
                throw ConfigException(
                    "Line $startLine: <tls-crypt-v2> holds a " +
                        "static key (tls-auth / tls-crypt " +
                        "format), not a tls-crypt-v2 client " +
                        "key — check which mode the server " +
                        "expects.",
                )
            }
            val base64 = body.joinToString("")
            if (base64.length < 64 ||
                !base64.all {
                    it.isLetterOrDigit() || it == '+' ||
                        it == '/' || it == '='
                }
            ) {
                throw ConfigException(
                    "Line $startLine: <tls-crypt-v2> client " +
                        "key looks truncated or corrupt — " +
                        "re-export the config from the provider.",
                )
            }
            return
        }
        if (hasV2Header) {
            throw ConfigException(
                "Line $startLine: <$tag> holds a tls-crypt-v2 " +
                    "client key, not a static key — use " +
                    "<tls-crypt-v2>…</tls-crypt-v2> if the " +
                    "server expects tls-crypt-v2.",
            )
        }
        val hex = body.joinToString("")
        if (!hex.all {
                it.isDigit() || it.lowercaseChar() in 'a'..'f'
            }
        ) {
            throw ConfigException(
                "Line $startLine: <$tag> key is not a valid " +
                    "OpenVPN static key (expected hex) — " +
                    "re-export the config from the provider.",
            )
        }
        if (hex.length != 512) {
            throw ConfigException(
                "Line $startLine: <$tag> static key has " +
                    "${hex.length} hex digits, expected 512 " +
                    "(2048-bit key) — it looks truncated.",
            )
        }
    }


    /** Platform/file directives the Android core cannot use;
     *  dropping them is safe and stops "unknown option"
     *  eval failures on Windows/desktop provider configs. */
    private val DROP_FOR_CORE = setOf(
        "http-proxy", "http-proxy-option", "socks-proxy",
        "http-proxy-retry", "persist-tun", "persist-key",
        "disable-occ", "fast-io", "block-outside-dns",
        "register-dns", "tap-sleep", "route-method",
        "ip-win32", "win-sys", "dhcp-renew", "dhcp-release",
        "pause-exit", "exit-event-name", "allow-nonadmin",
        "user", "group", "chroot", "cd", "daemon", "log",
        "log-append", "status", "writepid", "nice", "renice",
        "service", "show-net-up", "show-valid-subnets",
        "show-gateway", "show-dhcp-options", "show-adapters",
        "show-tls", "up-delay", "local", "lport", "topology",
        "push", "auth-user-pass-optional",
    )

    /**
     * Config text handed to the core. Direct mode: user config
     * with proxy/platform directives stripped (the relay owns
     * proxying) and auth normalized. Relay modes: single
     * loopback remote over TCP, <connection> blocks removed.
     * Legacy ns-cert-type/tls-remote are converted, unsupported
     * ciphers are dropped from lists (parse already refused a
     * config whose only cipher is legacy), askpass is removed
     * (passphrase goes via the core API). Throws
     * [ConfigException] with the same clear errors as [parse],
     * so a config that bypassed UI validation still fails
     * plainly instead of inside the core.
     */
    /** One credential attempt for a connect. [forceAuthUserPass]
     *  appends the directive to a cert-only config for this
     *  attempt only (per-server pair, VPN Gate public pair). */
    data class CredAttempt(
        val username: String,
        val password: String,
        val forceAuthUserPass: Boolean = false,
    )

    /**
     * VPN Gate / SoftEther shape: opengw.net or vpngate host,
     * or the SoftEther auto-generated header (Md's Vladivostok
     * file dials a bare IP, so hostname alone misses it).
     * These servers usually REQUIRE username/password (the
     * public vpn/vpn pair) despite cert+key and no
     * auth-user-pass line in the config.
     */
    fun isVpnGateLike(config: String, parsed: Parsed): Boolean {
        val hostHit = parsed.remotes.any { r ->
            val h = r.host.lowercase()
            h == "opengw.net" || h.endsWith(".opengw.net") ||
                h.contains("vpngate")
        }
        return hostHit ||
            config.contains(
                "AUTO-GENERATED BY SOFTETHER", ignoreCase = true,
            ) ||
            config.contains(
                "PacketiX VPN / SoftEther", ignoreCase = true,
            )
    }

    /**
     * Ordered credential attempts for one connect.
     * Cert-only config: (a) per-server pair already on the
     * profile (panel inline/per-server or typed — never the
     * panel shared pair, which profile creation no longer
     * injects), (b) certificate-only no-auth, (c) VPN Gate
     * public vpn/vpn pair for opengw/SoftEther shapes.
     * Auth configs: primary pair, then the alt pair —
     * exactly the pre-existing fallback.
     */
    fun credentialAttempts(
        profile: TunnelProfile,
    ): List<CredAttempt> {
        val parsed = runCatching {
            parse(profile.ovpnConfig, profile.ovpnMode)
        }.getOrNull() ?: return listOf(
            CredAttempt(profile.ovpnUsername, profile.ovpnPassword),
        )
        if (!parsed.isCertOnly) {
            // Inline/per-server pair is primary when the
            // config carries inline auth; shared pairs are
            // fallback only. Every distinct pair is kept —
            // inline, primary, alt, alt2, alt3 — none is
            // dropped from the chain (v0.8.82).
            val pairs = mutableListOf<Pair<String, String>>()
            if (parsed.inlineUsername.isNotBlank() &&
                parsed.inlinePassword.isNotBlank()
            ) {
                pairs += parsed.inlineUsername to
                    parsed.inlinePassword
            }
            pairs += profile.ovpnUsername to profile.ovpnPassword
            pairs += profile.ovpnAltUsername to
                profile.ovpnAltPassword
            pairs += profile.ovpnAlt2Username to
                profile.ovpnAlt2Password
            pairs += profile.ovpnAlt3Username to
                profile.ovpnAlt3Password
            return pairs
                .filter { it.first.isNotBlank() &&
                    it.second.isNotBlank() }
                .distinct()
                .map { CredAttempt(it.first, it.second) }
                .ifEmpty {
                    listOf(
                        CredAttempt(
                            profile.ovpnUsername,
                            profile.ovpnPassword,
                        ),
                    )
                }
        }
        val out = mutableListOf<CredAttempt>()
        if (profile.ovpnUsername.isNotBlank() &&
            profile.ovpnPassword.isNotBlank()
        ) {
            out += CredAttempt(
                profile.ovpnUsername, profile.ovpnPassword,
                forceAuthUserPass = true,
            )
        }
        out += CredAttempt("", "")
        if (isVpnGateLike(profile.ovpnConfig, parsed)) {
            out += CredAttempt(
                "vpn", "vpn", forceAuthUserPass = true,
            )
        }
        return out.distinctBy { it.username to it.password }
    }

    fun prepareForCore(
        profile: TunnelProfile,
        relayPort: Int?,
        forceAuthUserPass: Boolean = false,
    ): String {
        val parsed = parse(profile.ovpnConfig)
        // Defense in depth: parse() gates import/connect, but
        // the core must never receive a config shape it dies
        // on obscurely (secret static-key mode, mixed tls
        // modes, external tls key file) even if a caller
        // skipped parse(). Light top-level scan only; full
        // validation stays in parse().
        var scanBlock: String? = null
        val scanTlsModes = linkedSetOf<String>()
        var scanDirectiveDirection: Int? = null
        for (raw in profile.ovpnConfig.lines()) {
            val line = raw.trim()
            if (scanBlock != null) {
                if (line.equals(
                        "</$scanBlock>", ignoreCase = true,
                    )
                ) {
                    scanBlock = null
                } else if (scanBlock == "connection") {
                    val innerHead = splitDirective(line)
                        .firstOrNull()?.lowercase().orEmpty()
                    if (innerHead == "secret") {
                        throw secretUnsupported("<connection>")
                    }
                }
                continue
            }
            if (line.startsWith("<") && line.endsWith(">") &&
                !line.startsWith("</")
            ) {
                val tag = line.drop(1).dropLast(1)
                    .trim().lowercase()
                if (tag == "secret") {
                    throw secretUnsupported("Config")
                }
                if (tag in INLINE_BLOCKS) {
                    scanBlock = tag
                    if (tag in TLS_MODES) scanTlsModes += tag
                    continue
                }
            }
            val parts = splitDirective(line)
            val head = parts.firstOrNull()?.lowercase().orEmpty()
            when {
                head == "secret" ->
                    throw secretUnsupported("Config")
                head == "tls-crypt-v2-verify" ->
                    throw ConfigException(
                        "\"tls-crypt-v2-verify\" is a " +
                            "server-only directive — remove " +
                            "it from the client config.",
                    )
                head in TLS_MODES -> {
                    scanTlsModes += head
                    val arg = parts.getOrNull(1)
                    if (arg != "[inline]") {
                        throw ConfigException(
                            "\"$head\" points to an " +
                                "external key file — inline " +
                                "the key as <$head>…</$head>.",
                        )
                    }
                    if (head == "tls-auth") {
                        scanDirectiveDirection =
                            parts.getOrNull(2)?.toIntOrNull()
                    }
                }
            }
        }
        if (scanTlsModes.size > 1) {
            throw ConfigException(
                "Config mixes " +
                    scanTlsModes.joinToString(" and ") {
                        "\"$it\""
                    } +
                    " — keep only one of tls-auth / " +
                    "tls-crypt / tls-crypt-v2.",
            )
        }
        val tlsMode = scanTlsModes.firstOrNull() ?: "none"

        val out = StringBuilder()
        var inBlock: String? = null
        var skipBlock = false
        var blockOpenRaw = ""
        var blockBuffer = mutableListOf<String>()
        var sawClientCertZero = false
        var sawAuthDirective = false
        var sawInlineAuth = false
        var sawRemoteCertTls = false
        // Pre-scan: conversions must not duplicate a directive
        // the config already carries in modern form.
        val heads = profile.ovpnConfig.lineSequence()
            .map { it.trim().removePrefix("--").lowercase() }
            .map {
                it.substringBefore(' ').substringBefore('\t')
            }
            .toSet()
        val hasRemoteCertTls = "remote-cert-tls" in heads
        val hasVerifyX509 = "verify-x509-name" in heads
        // Singleton directives: last occurrence wins
        // (OpenVPN2 semantics; the core's option list does
        // not guarantee it). A merged config carrying an
        // early `proto udp` above `proto tcp-client` could
        // dial UDP at a TCP port and die as a generic
        // timeout — drop every earlier duplicate.
        val lastSingletonIdx = mutableMapOf<String, Int>()
        var scanBlock2: String? = null
        profile.ovpnConfig.removePrefix("\uFEFF").lines()
            .forEachIndexed { idx, rawLine ->
                val t = rawLine.trim()
                if (scanBlock2 != null) {
                    if (t.equals("</$scanBlock2>", true)) {
                        scanBlock2 = null
                    }
                    return@forEachIndexed
                }
                if (t.startsWith("<") && t.endsWith(">") &&
                    !t.startsWith("</")
                ) {
                    val tag = t.drop(1).dropLast(1).trim()
                        .lowercase()
                    if (tag in INLINE_BLOCKS) scanBlock2 = tag
                    return@forEachIndexed
                }
                val h = directiveHead(
                    splitDirective(stripComment(t).trim()),
                )
                if (h in SINGLETONS) lastSingletonIdx[h] = idx
            }
        for ((lineIdx, raw) in profile.ovpnConfig
            .removePrefix("\uFEFF").lines().withIndex()) {
            val line = raw.trim()
            if (inBlock != null) {
                if (line.equals("</$inBlock>", ignoreCase = true)) {
                    if (!skipBlock) {
                        out.appendLine(blockOpenRaw)
                        // A headerless inline tls key (bare
                        // hex / base64) is wrapped in the
                        // header the core's key parser wants;
                        // a key that already carries its
                        // header passes through byte-identical.
                        val needsWrap = inBlock in TLS_MODES &&
                            blockBuffer.none {
                                it.trim().startsWith(
                                    "-----BEGIN",
                                    ignoreCase = true,
                                )
                            }
                        if (needsWrap) {
                            out.appendLine(
                                if (inBlock == "tls-crypt-v2") {
                                    TLS_CRYPT_V2_BEGIN
                                } else {
                                    STATIC_KEY_BEGIN
                                },
                            )
                        }
                        for (buffered in blockBuffer) {
                            // auth-token inside a kept
                            // <connection> is push-only too.
                            if (inBlock == "connection" &&
                                splitDirective(buffered.trim())
                                    .firstOrNull()
                                    ?.lowercase() in
                                    AUTH_TOKEN_DIRECTIVES
                            ) {
                                continue
                            }
                            if (inBlock == "connection") {
                                val bp = splitDirective(
                                    stripComment(
                                        buffered.trim(),
                                    ).trim(),
                                )
                                if (directiveHead(bp) ==
                                    "setenv"
                                ) {
                                    // Same allowlist as the
                                    // top level; the rest is
                                    // stripped, never fatal.
                                    safeSetenvLine(bp)?.let {
                                        out.appendLine(it)
                                    }
                                    continue
                                }
                            }
                            out.appendLine(buffered)
                        }
                        if (needsWrap) {
                            out.appendLine(
                                if (inBlock == "tls-crypt-v2") {
                                    TLS_CRYPT_V2_END
                                } else {
                                    STATIC_KEY_END
                                },
                            )
                        }
                        out.appendLine(raw)
                    }
                    inBlock = null
                    skipBlock = false
                    blockBuffer = mutableListOf()
                } else {
                    blockBuffer += raw
                }
                continue
            }
            if (line.startsWith("<") && line.endsWith(">") &&
                !line.startsWith("</")
            ) {
                val tag = line.drop(1).dropLast(1).trim()
                    .lowercase()
                if (tag in INLINE_BLOCKS) {
                    inBlock = tag
                    // Opening tag must be re-emitted with the
                    // buffered body — without it the core sees
                    // orphan PEM + closing tag and dies with
                    // "CA not defined" (Md PIA file, v0.8.74).
                    blockOpenRaw = raw
                    // Relay pins one remote; connection blocks
                    // and inline creds (provided via API) go.
                    if (tag == "auth-user-pass") {
                        sawInlineAuth = true
                    }
                    skipBlock = relayPort != null &&
                        tag == "connection" ||
                        tag == "auth-user-pass" ||
                        (parsed.certWithoutKey && tag == "cert") ||
                        (parsed.keyWithoutCert && tag == "key")
                    continue
                }
            }
            if (line.isEmpty() || line.startsWith("#") ||
                line.startsWith(";")
            ) {
                out.appendLine(raw)
                continue
            }
            val clean = stripComment(line).trim()
            val parts = splitDirective(clean)
            val head = directiveHead(parts)
            val arg1 = parts.getOrNull(1).orEmpty()
            when {
                head in SINGLETONS &&
                    lastSingletonIdx[head] != lineIdx -> Unit
                head == "setenv" -> {
                    val kept = safeSetenvLine(parts)
                    if (kept != null) {
                        if (kept == "setenv CLIENT_CERT 0") {
                            sawClientCertZero = true
                        }
                        out.appendLine(kept)
                    }
                }
                head in DROP_FOR_CORE -> Unit
                head in AUTH_TOKEN_DIRECTIVES -> Unit
                parsed.certWithoutKey && head == "cert" -> Unit
                parsed.keyWithoutCert && head == "key" -> Unit
                head == "askpass" -> Unit // via core API
                relayPort != null && (head == "remote" ||
                    head == "proto" || head == "remote-random" ||
                    head == "remote-random-hostname") -> Unit
                // Proven path: the config's own compress/
                // comp-lzo and supported cipher stay exactly
                // as shipped — stripping compression broke
                // servers that frame with it.
                head == "explicit-exit-notify" &&
                    (relayPort != null || parsed.isTcp) -> Unit
                head == "auth-user-pass" -> {
                    sawAuthDirective = true
                    out.appendLine("auth-user-pass")
                }
                head == "ns-cert-type" -> {
                    if (!hasRemoteCertTls &&
                        !sawRemoteCertTls
                    ) {
                        sawRemoteCertTls = true
                        out.appendLine(
                            "remote-cert-tls " +
                                arg1.lowercase(),
                        )
                    }
                }
                head == "tls-remote" -> {
                    if (!hasVerifyX509) {
                        val escaped = arg1
                            .replace("\\", "\\\\")
                            .replace("\"", "\\\"")
                        out.appendLine(
                            "verify-x509-name " +
                                "\"$escaped\" name",
                        )
                    }
                }
                head == "cipher" &&
                    arg1.uppercase() in UNSUPPORTED_CIPHERS ->
                    Unit // parse warned; data-ciphers carries
                head == "data-ciphers" -> {
                    val kept = arg1.split(":")
                        .map { it.trim().uppercase() }
                        .filter { isSupportedCipher(it) }
                    // Never emit a bare "data-ciphers" line
                    // (core config error, generic on screen):
                    // parse() refuses all-legacy lists, this
                    // is defense if a caller skipped it.
                    out.appendLine(
                        "data-ciphers " + kept.ifEmpty {
                            listOf(
                                "AES-256-GCM", "AES-128-GCM",
                                "AES-256-CBC", "AES-128-CBC",
                            )
                        }.joinToString(":"),
                    )
                }
                head == "data-ciphers-fallback" &&
                    !isSupportedCipher(arg1) -> Unit
                else -> out.appendLine(
                    // Normalize a leading -- so the core sees
                    // the plain directive form.
                    if (line.startsWith("--")) {
                        line.removePrefix("--")
                    } else {
                        raw
                    },
                )
            }
        }
        // Unclosed block (parse() refuses it earlier): emit
        // what was buffered so the core error names the real
        // config instead of a silently truncated one.
        if (inBlock != null && !skipBlock) {
            out.appendLine(blockOpenRaw)
            for (buffered in blockBuffer) out.appendLine(buffered)
        }
        if (relayPort != null) {
            out.appendLine("proto tcp-client")
            out.appendLine("remote 127.0.0.1 $relayPort")
        }
        // Inline <auth-user-pass> creds are provided through
        // the API instead; the directive itself must remain or
        // the core treats the profile as certificate-only
        // autologin. Same when the user typed credentials for
        // a config that omitted the directive.
        // EXCEPTION (v0.8.82, Md OpenGW files): a cert-only
        // config (cert+key, no auth-user-pass anywhere) must
        // stay cert-only even when the profile carries panel
        // shared credentials — appending the directive here
        // was the connect failure. Config shape wins over
        // whatever credential fields happen to be populated.
        if (!sawAuthDirective &&
            (!parsed.isCertOnly || forceAuthUserPass) &&
            (sawInlineAuth || profile.ovpnUsername.isNotEmpty() ||
                profile.ovpnPassword.isNotEmpty())
        ) {
            out.appendLine("auth-user-pass")
        }
        // Cipher proven path: a config that names data-ciphers
        // is left with its own list (sanitized above). A legacy
        // `cipher X` config gets X first in data-ciphers + as
        // fallback, so NCP negotiation can never strand it on
        // a cipher the server rejects. `cipher none` is left
        // alone — appending AES would break a no-encryption
        // server. No cipher at all: GCM first, CBC tail.
        var configCipher: String? = null
        var hasDataCiphers = false
        var cipherScanBlock: String? = null
        for (raw in profile.ovpnConfig.lines()) {
            val t = raw.trim()
            if (cipherScanBlock != null) {
                if (t.equals("</$cipherScanBlock>", true)) {
                    cipherScanBlock = null
                }
                continue
            }
            if (t.startsWith("<") && t.endsWith(">") &&
                !t.startsWith("</")
            ) {
                val tag = t.drop(1).dropLast(1).trim()
                    .lowercase()
                if (tag in INLINE_BLOCKS) cipherScanBlock = tag
                continue
            }
            val p = splitDirective(stripComment(t).trim())
            when (directiveHead(p)) {
                // Last cipher line wins, like OpenVPN.
                "cipher" -> configCipher =
                    p.getOrNull(1)?.uppercase()
                "data-ciphers" -> hasDataCiphers = true
            }
        }
        if (!hasDataCiphers && configCipher != "NONE") {
            val usable = configCipher
                ?.takeIf { isSupportedCipher(it) }
            if (usable != null) {
                val rest = listOf(
                    "AES-256-GCM", "AES-128-GCM",
                    "AES-256-CBC", "AES-128-CBC",
                ).filter { it != usable }
                out.appendLine(
                    "data-ciphers " +
                        (listOf(usable) + rest)
                            .joinToString(":"),
                )
                out.appendLine(
                    "data-ciphers-fallback $usable",
                )
            } else {
                out.appendLine(
                    "data-ciphers AES-256-GCM:AES-128-GCM:AES-256-CBC:AES-128-CBC",
                )
                out.appendLine("data-ciphers-fallback AES-128-CBC")
            }
        }
        // Android TUN is always tun; keep the core from asking
        // for tap.
        if ("dev" !in heads) {
            out.appendLine("dev tun")
        }
        // Auth-only config (no client cert/pkcs12): without
        // this the core assumes External PKI and fails with
        // "Missing External PKI alias" (Md device test
        // v0.8.48). A pkcs12 bundle IS a client cert — it
        // must not be disabled here.
        if (!parsed.hasClientCert && !parsed.hasPkcs12 &&
            !sawClientCertZero
        ) {
            out.appendLine("setenv CLIENT_CERT 0")
        }
        if (profile.ovpnMtu > 0) {
            out.appendLine("tun-mtu ${profile.ovpnMtu}")
        }
        return out.toString()
    }

    /** True when config itself asks for compression framing.
     *  `comp-lzo no` is explicitly no framing. */
    fun hasCompression(text: String): Boolean {
        var inBlock: String? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            if (inBlock != null) {
                if (line.equals("</$inBlock>", true)) {
                    inBlock = null
                }
                continue
            }
            if (line.startsWith("<") && line.endsWith(">") &&
                !line.startsWith("</")
            ) {
                val tag = line.drop(1).dropLast(1).trim()
                    .lowercase()
                if (tag in INLINE_BLOCKS) inBlock = tag
                continue
            }
            val parts = splitDirective(
                stripComment(line).trim(),
            )
            when (directiveHead(parts)) {
                "compress" -> return true
                "comp-lzo" -> {
                    val arg = parts.getOrNull(1)
                        ?.lowercase().orEmpty()
                    if (arg != "no") return true
                }
            }
        }
        return false
    }

    /** True when config carries a client cert+key or a
     *  PKCS#12 bundle (inline or [inline]-referenced). */
    fun compressionMode(text: String): String =
        if (hasCompression(text)) "yes" else "asym"

    fun hasClientCert(text: String): Boolean =
        runCatching {
            val parsed = parse(
                text, allowExternalFiles = true,
            )
            parsed.hasClientCert || parsed.hasPkcs12
        }.getOrElse {
            (text.contains("<cert>", ignoreCase = true) &&
                text.contains("<key>", ignoreCase = true)) ||
                text.contains("<pkcs12>", ignoreCase = true)
        }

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
