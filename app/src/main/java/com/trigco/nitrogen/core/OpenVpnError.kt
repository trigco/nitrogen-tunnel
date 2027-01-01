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
        "সার্টিফিকেট পাওয়া যাচ্ছে না",
        "Certificate missing",
        "এই প্রোফাইলে দরকারি সার্টিফিকেট (CA বা client cert) নেই, " +
            "তাই সার্ভার আপনার পরিচয় যাচাই করতে পারছে না।",
        "This profile is missing a required certificate " +
            "(CA or client cert), so the server cannot verify you.",
        "সম্পূর্ণ .ovpn ফাইল আবার import করুন — সার্টিফিকেটসহ।",
        "Re-import the complete .ovpn file, certificates included.",
        retryable = false, editProfile = true,
    ),
    CERT_VERIFY_FAILED(
        "CERT_VERIFY_FAILED", "Certificate verify",
        "সার্ভারের সার্টিফিকেট যাচাই হয়নি",
        "Server certificate not trusted",
        "সার্ভার যে সার্টিফিকেট দিয়েছে তা এই প্রোফাইলের CA দিয়ে " +
            "যাচাই করা যায়নি। মেয়াদ শেষ বা ভুল সার্ভার হতে পারে।",
        "The server certificate could not be verified against " +
            "this profile's CA. It may be expired or the wrong server.",
        "প্রোভাইডারের নতুন .ovpn নিন, অথবা অন্য সার্ভার চেষ্টা করুন।",
        "Get a fresh .ovpn from the provider, or try another server.",
        retryable = false, editProfile = true,
    ),
    KEY_PASSPHRASE_WRONG(
        "KEY_PASSPHRASE_WRONG", "Private key",
        "কী-এর পাসফ্রেজ ভুল",
        "Private-key passphrase wrong",
        "আপনার client key খুলতে যে পাসফ্রেজ লাগে, সেটা মেলেনি। " +
            "এটা লগইন পাসওয়ার্ডের থেকে আলাদা।",
        "The passphrase that unlocks your client key did not " +
            "match. This is separate from the login password.",
        "সঠিক key passphrase দিন, অথবা নতুন .ovpn import করুন।",
        "Enter the correct key passphrase, or re-import the .ovpn.",
        retryable = false, editProfile = true,
    ),
    OTP_REQUIRED(
        "OTP_REQUIRED", "One-time code",
        "ওয়ান-টাইম কোড (OTP) লাগবে",
        "One-time code (OTP) needed",
        "সার্ভার পাসওয়ার্ডের পাশাপাশি একবারের কোড চাইছে " +
            "(authenticator app-এর কোড)। শুধু পাসওয়ার্ডে হবে না।",
        "The server also wants a one-time code from your " +
            "authenticator app. The password alone is not enough.",
        "লগইনের সময় OTP ঘরে বর্তমান কোডটা দিন, তারপর আবার চেষ্টা করুন।",
        "Enter the current OTP at login, then try again.",
        retryable = true, editProfile = true,
    ),
    TLS_CRYPT_MISMATCH(
        "TLS_CRYPT_MISMATCH", "tls-crypt / tls-auth",
        "tls-crypt কী মেলেনি",
        "tls-crypt key mismatch",
        "কন্ট্রোল চ্যানেলের গোপন কী (tls-crypt/tls-auth) সার্ভারের " +
            "সাথে মেলেনি, তাই সার্ভার সাড়াই দিচ্ছে না।",
        "The control-channel secret key (tls-crypt/tls-auth) " +
            "does not match the server, so it stays silent.",
        "এই সার্ভারের হালনাগাদ .ovpn আবার import করুন।",
        "Re-import the current .ovpn for this server.",
        retryable = false, editProfile = true,
    ),
    CIPHER_UNSUPPORTED(
        "CIPHER_UNSUPPORTED", "Cipher",
        "এই সাইফার সাপোর্ট করে না",
        "Cipher not supported",
        "প্রোফাইল বা সার্ভার এমন encryption cipher চাইছে যা এই " +
            "ইঞ্জিনে নেই, তাই ডেটা চ্যানেল খুলছে না।",
        "The profile or server asks for an encryption cipher " +
            "this engine does not have, so the data channel cannot open.",
        "data-ciphers-এ AES-256-GCM রেখে নতুন .ovpn নিন।",
        "Get a fresh .ovpn with AES-256-GCM in data-ciphers.",
        retryable = false, editProfile = true,
    ),
    REMOTE_CERT_TLS(
        "REMOTE_CERT_TLS", "remote-cert-tls",
        "সার্ভার সার্টিফিকেটের ধরন মেলেনি",
        "Server certificate type mismatch",
        "প্রোফাইলে remote-cert-tls দিয়ে সার্ভার-ধরনের সার্টিফিকেট " +
            "চাওয়া হয়েছে, কিন্তু সার্ভারের সার্টিফিকেট সেই ধরনের নয়।",
        "The profile requires a server-type certificate " +
            "(remote-cert-tls), but the server presented another type.",
        "প্রোভাইডারের ঠিক .ovpn নিন — remote-cert-tls নিজে মুছবেন না, " +
            "ওটা নিরাপত্তার জন্য।",
        "Get the provider's correct .ovpn — do not just delete " +
            "remote-cert-tls; it is a security check.",
        retryable = false, editProfile = true,
    ),
    AUTH_REJECTED(
        "AUTH_REJECTED", "Login",
        "লগইন গ্রহণ হয়নি",
        "Login rejected",
        "সার্ভার username/password গ্রহণ করেনি। মেয়াদ শেষ, " +
            "সেশন লিমিট, বা ভুল পাসওয়ার্ড হতে পারে।",
        "The server rejected the username/password. It may be " +
            "expired, at its session limit, or simply wrong.",
        "পাসওয়ার্ড যাচাই করুন, অথবা অন্য শহর/সার্ভার চেষ্টা করুন।",
        "Check the password, or try another city/server.",
        retryable = true, editProfile = true,
    ),
    TLS_HANDSHAKE(
        "TLS_HANDSHAKE", "TLS handshake",
        "নিরাপদ হ্যান্ডশেক হয়নি",
        "TLS handshake failed",
        "সার্ভারের সাথে নিরাপদ সংযোগ (TLS) তৈরি হয়নি। নেটওয়ার্ক " +
            "বাধা বা সার্ভারের সমস্যা হতে পারে।",
        "The secure TLS connection to the server could not be " +
            "set up. The network may be interfering, or the server is faulty.",
        "TCP মোড বা অন্য সার্ভার চেষ্টা করুন।",
        "Try TCP mode or another server.",
        retryable = true, editProfile = false,
    ),
    CONFIG_INVALID(
        "CONFIG_INVALID", "Config",
        "কনফিগে সমস্যা আছে",
        "Config problem",
        "এই .ovpn কনফিগের কোনো লাইন ইঞ্জিন বুঝতে পারেনি।",
        "The engine could not understand a line in this .ovpn config.",
        "প্রোফাইল edit করে লাইনটা ঠিক করুন, অথবা আবার import করুন।",
        "Edit the profile to fix the line, or re-import it.",
        retryable = false, editProfile = true,
    ),
    TIMEOUT(
        "TIMEOUT", "No reply",
        "সার্ভার সাড়া দিচ্ছে না",
        "Server did not reply",
        "সময় শেষ, সার্ভার থেকে কোনো উত্তর আসেনি। ব্লক, বন্ধ, " +
            "বা নেটওয়ার্কের সমস্যা হতে পারে।",
        "No reply from the server before the timeout. It may be " +
            "blocked, down, or unreachable on this network.",
        "TCP মোড বা অন্য শহর চেষ্টা করুন।",
        "Try TCP mode or another city.",
        retryable = true, editProfile = false,
    ),
    NETWORK_UNREACHABLE(
        "NETWORK_UNREACHABLE", "Network",
        "নেটওয়ার্কে পৌঁছানো যাচ্ছে না",
        "Network unreachable",
        "সার্ভারের ঠিকানা খুঁজে পাওয়া বা সেখানে পৌঁছানো যাচ্ছে না।",
        "The server address could not be resolved or reached.",
        "ইন্টারনেট সংযোগ দেখুন, তারপর আবার চেষ্টা করুন।",
        "Check the internet connection, then try again.",
        retryable = true, editProfile = false,
    ),
    UNKNOWN(
        "UNKNOWN", "OpenVPN",
        "সংযোগ হয়নি",
        "Connection failed",
        "OpenVPN সংযোগ তৈরি হয়নি। Logs-এ stage কোডটা আছে।",
        "The OpenVPN connection could not be established. " +
            "The stage code is in Logs.",
        "আবার চেষ্টা করুন, অথবা অন্য সার্ভার নিন।",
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
