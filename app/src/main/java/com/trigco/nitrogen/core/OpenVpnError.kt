package com.trigco.nitrogen.core

/**
 * OpenVPN failure taxonomy (slice I): every auth/connect stage is
 * named in plain Bangla + English, and the raw core text is NEVER
 * shown or logged — it can carry host, username or key material.
 * The classifier only reads raw text in memory and emits a stage
 * code plus, at most, a whitelisted cipher/directive name.
 */
enum class OpenVpnErrorStage(
    val code: String,
    val stageEn: String,
    val titleBn: String,
    val titleEn: String,
    val bodyBn: String,
    val bodyEn: String,
    val actionBn: String,
    val actionEn: String,
    val retryable: Boolean,
    val editProfile: Boolean,
) {
    CERT_MISSING(
        "CERT_MISSING", "Certificate",
        "",
        "Certificate missing",
        "" ,
        "This profile is missing a required certificate " +
            "(CA or client cert), so the server cannot verify you.",
        "",
        "Re-import the complete .ovpn file, certificates included.",
        retryable = false, editProfile = true,
    ),
    CERT_VERIFY_FAILED(
        "CERT_VERIFY_FAILED", "Certificate verify",
        "",
        "Server certificate not trusted",
        "" ,
        "The server certificate could not be verified against " +
            "this profile's CA. It may be expired or the wrong server.",
        "",
        "Get a fresh .ovpn from the provider, or try another server.",
        retryable = false, editProfile = true,
    ),
    KEY_PASSPHRASE_WRONG(
        "KEY_PASSPHRASE_WRONG", "Private key",
        "",
        "Private-key passphrase wrong",
        "" ,
        "The passphrase that unlocks your client key did not " +
            "match. This is separate from the login password.",
        "",
        "Enter the correct key passphrase, or re-import the .ovpn.",
        retryable = false, editProfile = true,
    ),
    OTP_REQUIRED(
        "OTP_REQUIRED", "One-time code",
        "",
        "One-time code (OTP) needed",
        "" ,
        "The server also wants a one-time code from your " +
            "authenticator app. The password alone is not enough.",
        "",
        "Enter the current OTP at login, then try again.",
        retryable = true, editProfile = true,
    ),
    TLS_CRYPT_MISMATCH(
        "TLS_CRYPT_MISMATCH", "tls-crypt / tls-auth",
        "",
        "tls-crypt key mismatch",
        "" ,
        "The control-channel secret key (tls-crypt/tls-auth) " +
            "does not match the server, so it stays silent.",
        "",
        "Re-import the current .ovpn for this server.",
        retryable = false, editProfile = true,
    ),
    CIPHER_UNSUPPORTED(
        "CIPHER_UNSUPPORTED", "Cipher",
        "",
        "Cipher not supported",
        "" ,
        "The profile or server asks for an encryption cipher " +
            "this engine does not have, so the data channel cannot open.",
        "",
        "Get a fresh .ovpn with AES-256-GCM in data-ciphers.",
        retryable = false, editProfile = true,
    ),
    REMOTE_CERT_TLS(
        "REMOTE_CERT_TLS", "remote-cert-tls",
        "",
        "Server certificate type mismatch",
        "" ,
        "The profile requires a server-type certificate " +
            "(remote-cert-tls), but the server presented another type.",
        "" ,
        "Get the provider's correct .ovpn — do not just delete " +
            "remote-cert-tls; it is a security check.",
        retryable = false, editProfile = true,
    ),
    AUTH_REJECTED(
        "AUTH_REJECTED", "Login",
        "",
        "Login rejected",
        "" ,
        "The server rejected the username/password. It may be " +
            "expired, at its session limit, or simply wrong.",
        "",
        "Check the password, or try another city/server.",
        retryable = true, editProfile = true,
    ),
    TLS_HANDSHAKE(
        "TLS_HANDSHAKE", "TLS handshake",
        "",
        "TLS handshake failed",
        "" ,
        "The secure TLS connection to the server could not be " +
            "set up. The network may be interfering, or the server is faulty.",
        "",
        "Try TCP mode or another server.",
        retryable = true, editProfile = false,
    ),
    CONFIG_INVALID(
        "CONFIG_INVALID", "Config",
        "",
        "Config problem",
        "",
        "The engine could not understand a line in this .ovpn config.",
        "",
        "Edit the profile to fix the line, or re-import it.",
        retryable = false, editProfile = true,
    ),
    TIMEOUT(
        "TIMEOUT", "No reply",
        "",
        "Server did not reply",
        "" ,
        "No reply from the server before the timeout. It may be " +
            "blocked, down, or unreachable on this network.",
        "",
        "Try TCP mode or another city.",
        retryable = true, editProfile = false,
    ),
    NETWORK_UNREACHABLE(
        "NETWORK_UNREACHABLE", "Network",
        "",
        "Network unreachable",
        "",
        "The server address could not be resolved or reached.",
        "",
        "Check the internet connection, then try again.",
        retryable = true, editProfile = false,
    ),
    UNKNOWN(
        "UNKNOWN", "OpenVPN",
        "",
        "Connection failed",
        "",
        "The OpenVPN connection could not be established. " +
            "The stage code is in Logs.",
        "",
        "Try again, or pick another server.",
        retryable = true, editProfile = false,
    ),
}

/** Safe, display-ready error: stage + optional whitelisted detail. */
data class OpenVpnErrorInfo(
    val stage: OpenVpnErrorStage,
    /** Whitelisted cipher/directive name only — never raw text. */
    val detail: String? = null,
) {
    /** One plain English line for Home/status. No secret, no host. */
    val statusLine: String
        get() = stage.titleEn + " — " + stage.actionEn

    /** Redacted log line: stage code only. Safe for locked profiles. */
    val logLine: String
        get() = "openvpn error stage=${stage.code}" +
            (detail?.let { " detail=$it" } ?: "") +
            " retryable=${stage.retryable}"
}

object OpenVpnErrors {

    // Real cipher names look like BF-CBC / AES-256-GCM; a loose
    // "cipher <word>" match would capture filler like "in".
    private val cipherName =
        Regex("""\b([A-Z]{2,}(?:-[A-Z0-9]+)+)\b""")
    private val directiveName = Regex(
        """(?i)(remote-cert-tls|tls-crypt-v2|tls-crypt|tls-auth|""" +
            """data-ciphers|data-ciphers-fallback|auth-user-pass|""" +
            """key-direction|verify-x509-name|ns-cert-type)""",
    )

    /**
     * Classify from any mix of event name/info, connect status and
     * recent core log lines. Specific stages win over generic AUTH:
     * an OTP challenge also surfaces as AUTH_FAILED.
     */
    fun classify(vararg raw: String?): OpenVpnErrorInfo {
        val text = raw.filterNotNull().joinToString("\n")
        val t = text.lowercase()
        fun has(vararg needles: String) = needles.any { it in t }
        val stage = when {
            has(
                "dynamic challenge", "static challenge", "crv1",
                "one-time", "one time password", "otp",
                "two-factor", "two factor", "2fa",
                "authenticator code", "challenge response",
            ) -> OpenVpnErrorStage.OTP_REQUIRED
            has(
                "bad decrypt", "private key password",
                "key passphrase", "passphrase", "pkcs12",
                "mac verify failure", "unable to load private key",
                "evp_decrypt", "bad password read",
                "cannot load private key",
            ) -> OpenVpnErrorStage.KEY_PASSPHRASE_WRONG
            has(
                "remote-cert-tls", "verify ku error",
                "verify eku error", "expected server certificate",
                "ns-cert-type", "nscerttype",
                "certificate does not have key usage",
                "key usage", "extended key usage",
                "not a server certificate",
            ) -> OpenVpnErrorStage.REMOTE_CERT_TLS
            has(
                "hmac authentication failed", "packet hmac",
                "control channel authentication",
                "tls-crypt unwrap", "tls-crypt error",
                "tls-auth error", "tls-auth hmac",
                "static key mismatch", "key-direction mismatch",
                "key direction mismatch", "authenticate/decrypt",
            ) -> OpenVpnErrorStage.TLS_CRYPT_MISMATCH
            has(
                "unsupported cipher", "cipher not supported",
                "cipher not found", "unsupported data channel cipher",
                "cipher negotiation failed", "cipher is not allowed",
                "unknown cipher", "bad cipher", "no shared cipher",
                "unsupported_feature",
            ) -> OpenVpnErrorStage.CIPHER_UNSUPPORTED
            has(
                "cannot load certificate", "unable to load certificate",
                "no certificate", "missing certificate",
                "certificate file", "ca certificate not found",
                "missing ca", "cert_missing", "no ca certificate",
                "cannot open certificate", "missing external pki",
                "cert_missing", "no client certificate",
            ) -> OpenVpnErrorStage.CERT_MISSING
            has(
                "verify error", "certificate verify failed",
                "unable to verify", "self-signed certificate",
                "certificate has expired", "certificate expired",
                "verify_x509", "x509 verification",
                "cert_verify_fail", "no server certificate verification",
            ) -> OpenVpnErrorStage.CERT_VERIFY_FAILED
            has(
                "auth_failed", "auth failed", "authentication failed",
                "login failed", "credentials error",
                "credentials are invalid", "login incorrect",
                "auth-retry", "invalid username or password",
            ) -> OpenVpnErrorStage.AUTH_REJECTED
            has(
                "timeout", "timed out", "tls key negotiation failed",
                "no reply", "inactivity timeout",
                "connection_timeout", "server poll timeout",
                // Director crash on the timeout callback
                // (pre-v0.8.84): the server never replied.
                "pause_on_connection_timeout", "pure virtual",
            ) -> OpenVpnErrorStage.TIMEOUT
            has(
                "network is unreachable", "no route to host",
                "connection refused", "name or service not known",
                "cannot resolve", "dns resolution", "host not found",
                "network unreachable", "connection reset",
                "tcp connect error", "transport_error",
                "network_recv_error", "econnrefused", "econnreset",
            ) -> OpenVpnErrorStage.NETWORK_UNREACHABLE
            has(
                "handshake failure", "ssl routines", "tls handshake",
                "ssl_connect", "certificate routines",
                "wrong version number", "record layer failure",
                "tls_error", "tls error",
            ) -> OpenVpnErrorStage.TLS_HANDSHAKE
            has(
                "config error", "options error", "unrecognized option",
                "parse error", "eval_config", "unknown option",
                "bad option", "option error", "missing option",
            ) -> OpenVpnErrorStage.CONFIG_INVALID
            else -> OpenVpnErrorStage.UNKNOWN
        }
        val detail = when (stage) {
            OpenVpnErrorStage.CIPHER_UNSUPPORTED ->
                cipherName.find(text)?.groupValues?.get(1)
                    ?.uppercase()?.takeIf { it.length in 3..30 }
            OpenVpnErrorStage.REMOTE_CERT_TLS,
            OpenVpnErrorStage.TLS_CRYPT_MISMATCH,
            OpenVpnErrorStage.CONFIG_INVALID ->
                directiveName.find(text)?.groupValues?.get(1)
                    ?.lowercase()
            else -> null
        }
        return OpenVpnErrorInfo(stage, detail)
    }

    private val pemBlock = Regex(
        "-----BEGIN [^-]+-----.*?-----END [^-]+-----",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val keyValue = Regex(
        """(?i)\b(password|passphrase|otp|token|secret|auth)\b\s*[:=]\s*\S+""",
    )
    private val urlCreds = Regex("""://[^/\s:@]+:[^/\s@]+@""")
    private val longBlob = Regex("""[A-Za-z0-9+/=_-]{40,}""")

    /**
     * Redact a core log line before it reaches Logcat/AppLog:
     * exact known secrets, PEM blocks, password=/otp= values,
     * URL credentials and long key-like blobs.
     */
    fun redact(text: String, secrets: Collection<String>): String {
        var out = pemBlock.replace(text, "[key hidden]")
        for (secret in secrets) {
            if (secret.length >= 3) out = out.replace(secret, "•••")
        }
        out = keyValue.replace(out) { "${it.groupValues[1]}=•••" }
        out = urlCreds.replace(out, "://•••@")
        out = longBlob.replace(out, "[hidden]")
        return out
    }
}
