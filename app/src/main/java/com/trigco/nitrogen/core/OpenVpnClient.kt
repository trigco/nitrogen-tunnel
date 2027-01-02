package com.trigco.nitrogen.core

import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.util.Log
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.TunnelProfile
import net.openvpn.ovpn3.ClientAPI_Config
import net.openvpn.ovpn3.ClientAPI_Event
import net.openvpn.ovpn3.ClientAPI_ExternalPKICertRequest
import net.openvpn.ovpn3.ClientAPI_ExternalPKISignRequest
import net.openvpn.ovpn3.ClientAPI_LogInfo
import net.openvpn.ovpn3.ClientAPI_OpenVPNClient
import net.openvpn.ovpn3.ClientAPI_ProvideCreds
import net.openvpn.ovpn3.ClientAPI_RemoteOverride
import net.openvpn.ovpn3.ClientAPI_SessionToken

/**
 * OpenVPN3 core adapter (v0.8.48) hosted inside Nitrogen's single
 * [VpnService]. The core drives TUN setup through tun-builder
 * callbacks; we translate them into VpnService.Builder calls so
 * addresses/routes/DNS come from the user's config + server push,
 * never hardcoded. DNS override from the profile wins over pushed
 * DNS; with no pushed DNS and no override we add a public resolver
 * inside the tunnel so DNS cannot leak to the carrier.
 */
class OpenVpnClient(
    private val service: VpnService,
    private val profile: TunnelProfile,
    private val prompt: (
        OpenVpnAuth.PromptPlan,
    ) -> OpenVpnAuth.PromptResult? = { plan ->
        OpenVpnAuthPrompts.requestBlocking(profile.name, plan)
    },
    /** Persist a save-encrypted / session-only choice. */
    private val onStoreProfile: (TunnelProfile) -> Unit = {},
    /** Remaining credential attempts (fallback chain);
     *  null = derive from the profile. Child clients get
     *  the tail so cert-only -> vpn/vpn advances once each. */
    private val credAttempts:
        List<OpenVpnConfig.CredAttempt>? = null,
    private val credAttemptIndex: Int = 1,
    private val credAttemptTotal: Int = 0,
    private val onStatus: (TunnelStatus) -> Unit,
) : ClientAPI_OpenVPNClient() {

    private var builder: VpnService.Builder? = null
    private var dnsServers = mutableListOf<String>()
    private var searchDomains = mutableListOf<String>()

    /** Config-side dhcp-option DNS/search domains (fallback
     *  when the server pushes none). */
    private var configDns = emptyList<String>()
    private var configSearchDomains = emptyList<String>()
    private var mtu = 0
    private var sessionName = "Nitrogen Tunnel"
    private var tunRoutes = 0
    private var tunDefaultV4 = false
    private var tunDefaultV6 = false
    private var tunExcludedRoutes = 0
    private var tunAddresses = 0
    private var tunEstablishStartMs = 0L
    private var connectStartMs = 0L
    private var authStartMs = 0L
    private val seenEvents = mutableSetOf<String>()

    @Volatile
    private var connectedSinceMsInternal: Long = 0

    /** Connected-since of whichever attempt is live. */
    val connectedSinceMs: Long
        get() = activeChild?.connectedSinceMs
            ?: connectedSinceMsInternal

    @Volatile
    private var userStopped = false

    /** Second-attempt client (auth fallback), if running. */
    @Volatile
    private var activeChild: OpenVpnClient? = null

    @Volatile
    private var authFailed = false

    // ---- interactive auth state (slice C) ---------------------------
    // Effective profile grows entered credentials for this session;
    // the OTP response and CRV1 cookie live only in memory here,
    // never in the profile, storage, logs or exports.

    @Volatile
    private var effective: TunnelProfile = profile

    @Volatile
    private var challengeResponse: String = ""

    @Volatile
    private var dynamicCookie: String = ""

    /** CRV1 challenge captured from an AUTH_FAILED event. */
    @Volatile
    private var pendingDynamic: OpenVpnAuth.DynamicChallenge? = null

    /**
     * Session id / auth token from the server, memory only.
     * With replacePasswordWithSessionID the core renegotiates
     * with this instead of replaying a consumed OTP; we keep a
     * copy only to know renegotiation is token-backed.
     */
    @Volatile
    var hasSessionToken: Boolean = false
        private set

    /** Recent sanitized core lines, for stage classification only. */
    private val recentLog = ArrayDeque<String>()

    /** Stage already shown this attempt (fatal event + status dedupe). */
    @Volatile
    private var emittedStage: OpenVpnErrorStage? = null

    private val secrets: List<String>
        get() = listOf(
            profile.ovpnPassword, profile.ovpnAltPassword,
            profile.ovpnAlt2Password, profile.ovpnAlt3Password,
            profile.ovpnProxyPassword, profile.ovpnUsername,
            profile.ovpnAltUsername, profile.ovpnProxyUsername,
        ).filter { it.length >= 3 }

    /**
     * Emit one named, secret-free error: plain status line for Home,
     * stage info for the sheet, stage code only in the log. Raw core
     * text is classified in memory and never displayed or logged,
     * locked or not.
     */
    private fun emitError(
        vararg raw: String?,
        fallback: OpenVpnErrorStage? = null,
        messageOverride: String? = null,
    ) {
        val classified = OpenVpnErrors.classify(
            *raw, recentLog.joinToString("\n"),
        )
        val info = if (
            classified.stage == OpenVpnErrorStage.UNKNOWN &&
            fallback != null
        ) {
            OpenVpnErrorInfo(fallback)
        } else {
            classified
        }
        // A later generic result (connect() returning after
        // the fatal event already named the stage) must
        // never overwrite the specific stage — that chain
        // is exactly how Denver TCP ended as a bare
        // "Connection error" with no sheet.
        if (emittedStage == info.stage) return
        if (info.stage == OpenVpnErrorStage.UNKNOWN &&
            emittedStage != null &&
            emittedStage != OpenVpnErrorStage.UNKNOWN
        ) {
            return
        }
        emittedStage = info.stage
        AppLog.add("openvpn", info.logLine)
        Log.w(TAG, info.logLine)
        onStatus(
            TunnelStatus(
                TunnelState.ERROR,
                message = messageOverride ?: info.statusLine,
                ovpnError = info,
            ),
        )
    }

    /**
     * Alt-pair retry only helps a plain login rejection. OTP,
     * passphrase, cert or tls-crypt stages would fail identically
     * with the second pair, so name the stage at once instead.
     */
    private fun retryWillHelp(vararg raw: String?): Boolean =
        // The AUTH_FAILED event itself is the signal; the
        // classifier over recent core lines must not veto
        // the alt-pair retry (an option echo mentioning
        // tls-auth/data-ciphers used to mislabel it).
        hasAltPair && (authFailed ||
            OpenVpnErrors.classify(
                *raw, recentLog.joinToString("\n"),
            ).stage == OpenVpnErrorStage.AUTH_REJECTED)

    /** Ordered credential attempts (see
     *  OpenVpnConfig.credentialAttempts): auth configs get
     *  primary+alt as before; cert-only gets per-server
     *  pair (if any), then no-auth, then VPN Gate vpn/vpn
     *  for opengw/SoftEther shapes. The panel shared pair
     *  is never among them for a cert-only config. */
    private val attempts:
        List<OpenVpnConfig.CredAttempt> by lazy {
            credAttempts?.takeIf { it.isNotEmpty() }
                ?: OpenVpnConfig.credentialAttempts(profile)
        }

    private val hasAltPair: Boolean
        get() = attempts.size > 1

    /** This attempt forces auth-user-pass onto a cert-only
     *  config (per-server or vpn/vpn attempt). */
    @Volatile
    private var forceAuthUserPass: Boolean = false

    private enum class Outcome {
        DONE, AUTH_FAILED, DYNAMIC_CHALLENGE, CANCELLED,
        KEY_PASSPHRASE_ERROR,
    }

    /**
     * Blocking connect; run on a dedicated thread. Interactive
     * auth loops here: missing username/password, a static
     * challenge, an encrypted-key passphrase and dynamic CRV1
     * OTP challenges prompt through [prompt] (the UI sheet);
     * a plain auth failure with a second credential pair retries
     * ONCE with that pair before any error reaches the UI.
     */
    fun run(relayPort: Int?) {
        ConnectLog.credAttempt(
            "openvpn",
            credAttemptIndex,
            if (credAttemptTotal > 0) {
                credAttemptTotal
            } else {
                attempts.size
            },
        )
        attempts.firstOrNull()?.let { first ->
            forceAuthUserPass = first.forceAuthUserPass
            effective = profile.copy(
                ovpnUsername = first.username,
                ovpnPassword = first.password,
                ovpnAltUsername = "", ovpnAltPassword = "",
                ovpnAlt2Username = "", ovpnAlt2Password = "",
                ovpnAlt3Username = "", ovpnAlt3Password = "",
            )
        }
        var dynamicRound = 0
        var passphraseRetried = false
        while (true) {
            if (userStopped) {
                onStatus(TunnelStatus(message = "Disconnected"))
                return
            }
            when (attempt(relayPort)) {
                Outcome.DONE, Outcome.CANCELLED -> return
                Outcome.DYNAMIC_CHALLENGE -> {
                    val challenge = pendingDynamic
                    pendingDynamic = null
                    if (!OpenVpnAuth.shouldAnswerDynamic(
                            dynamicRound, challenge,
                        )
                    ) {
                        emitError(
                            "dynamic challenge",
                            messageOverride =
                                "Server asked for a " +
                                    "verification code too many " +
                                    "times. Try connecting again.",
                        )
                        return
                    }
                    dynamicRound += 1
                    val plan = OpenVpnAuth.plan(
                        effective,
                        needsAuthUserPass = true,
                        dynamic = challenge,
                        note = if (dynamicRound > 1) {
                            "That code was not accepted. " +
                                "Enter the new code."
                        } else {
                            ""
                        },
                    )
                    onStatus(
                        TunnelStatus(
                            TunnelState.CONNECTING,
                            message = "Verification required — " +
                                "open Nitrogen to enter the code",
                        ),
                    )
                    val result = prompt(plan)
                    if (result == null || userStopped) {
                        onStatus(
                            TunnelStatus(
                                message = "Sign-in cancelled",
                            ),
                        )
                        return
                    }
                    challengeResponse = result.response
                    dynamicCookie = challenge!!.cookie
                    authFailed = false
                }
                Outcome.KEY_PASSPHRASE_ERROR -> {
                    if (passphraseRetried || profile.locked) {
                        emitError(
                            "key passphrase",
                            messageOverride =
                                "Key passphrase was " +
                                    "not accepted. Check it and " +
                                    "try again.",
                        )
                        return
                    }
                    passphraseRetried = true
                    val plan = OpenVpnAuth.plan(
                        effective,
                        needsAuthUserPass = false,
                        privateKeyPasswordRequired = true,
                        forceKeyPassphrase = true,
                        note = "That passphrase did not unlock " +
                            "the client key.",
                    )
                    val result = prompt(plan)
                    if (result == null || userStopped) {
                        onStatus(
                            TunnelStatus(
                                message = "Sign-in cancelled",
                            ),
                        )
                        return
                    }
                    effective = OpenVpnAuth.sessionProfile(
                        effective, plan, result,
                    )
                    OpenVpnAuth.storedProfile(
                        profile, plan, result,
                    )?.let(onStoreProfile)
                }
                Outcome.AUTH_FAILED -> {
                    if (!hasAltPair ||
                        challengeResponse.isNotEmpty() ||
                        dynamicCookie.isNotEmpty()
                    ) {
                        // Error status already surfaced.
                        return
                    }
                    onStatus(
                        TunnelStatus(
                            TunnelState.CONNECTING,
                            message = connectingMessage(),
                        ),
                    )
                    val next = attempts[1]
                    val child = OpenVpnClient(
                        service,
                        profile.copy(
                            ovpnUsername = next.username,
                            ovpnPassword = next.password,
                            ovpnAltUsername = "", ovpnAltPassword = "",
                            ovpnAlt2Username = "", ovpnAlt2Password = "",
                            ovpnAlt3Username = "", ovpnAlt3Password = "",
                            ovpnKeyPassphrase =
                                effective.ovpnKeyPassphrase,
                        ),
                        prompt,
                        onStoreProfile,
                        credAttempts = attempts.drop(1),
                        credAttemptIndex = credAttemptIndex + 1,
                        credAttemptTotal = if (
                            credAttemptTotal > 0
                        ) {
                            credAttemptTotal
                        } else {
                            attempts.size
                        },
                        onStatus = onStatus,
                    )
                    activeChild = child
                    if (userStopped) {
                        child.stopClient()
                        onStatus(
                            TunnelStatus(message = "Disconnected"),
                        )
                        return
                    }
                    child.run(relayPort)
                    return
                }
            }
        }
    }

    /** One connect attempt, classified for the auth loop. */
    private fun attempt(relayPort: Int?): Outcome {
        authFailed = false
        pendingDynamic = null
        return try {
            attemptInternal(relayPort)
        } catch (t: Throwable) {
            when {
                userStopped -> {
                    onStatus(TunnelStatus(message = "Disconnected"))
                    Outcome.DONE
                }
                pendingDynamic != null ->
                    Outcome.DYNAMIC_CHALLENGE
                OpenVpnAuth.isKeyPassphraseError(t.message) ->
                    Outcome.KEY_PASSPHRASE_ERROR
                authFailed -> {
                    if (!hasAltPair) authErrorStatus()
                    Outcome.AUTH_FAILED
                }
                else -> {
                    // Stage-classified, secret-free: raw
                    // message is read in memory only, never
                    // logged (it can carry host/credential).
                    emitError(
                        t.message, t.javaClass.simpleName,
                        // Raw core text only when it is a
                        // readable reason; a director crash
                        // ("pure virtual method …") is named
                        // by its stage instead, never shown.
                        messageOverride = if (
                            profile.locked ||
                            t.message?.contains(
                                "pure virtual", true,
                            ) == true
                        ) {
                            null
                        } else {
                            t.message
                        },
                    )
                    Outcome.DONE
                }
            }
        }
    }

    private fun authErrorStatus() {
        emitError(
            if (challengeResponse.isNotEmpty()) {
                "dynamic challenge AUTH_FAILED"
            } else {
                "AUTH_FAILED"
            },
            messageOverride = if (
                challengeResponse.isNotEmpty()
            ) {
                "Verification code not accepted. " +
                    "Check the code and try again."
            } else {
                null
            },
        )
    }

    private fun buildConfig(relayPort: Int?): ClientAPI_Config {
        // Compat warnings + config-side DNS, parsed once.
        runCatching {
            OpenVpnConfig.parse(effective.ovpnConfig, effective.ovpnMode)
        }.getOrNull()?.let { parsed ->
            configDns = parsed.configDns
            configSearchDomains = parsed.searchDomains
            if (!profile.locked) {
                parsed.warnings.forEach {
                    AppLog.add(
                        "openvpn",
                        SafeError.redactIdentifiers(it),
                    )
                }
            }
        }
        return ClientAPI_Config().apply {
            content = OpenVpnConfig.prepareForCore(
                effective, relayPort, forceAuthUserPass,
            )
            guiVersion = "Nitrogen Tunnel"
            // Compression follows the config (proven path):
            // full when the config frames/allows it, refused
            // when allow-compression no, otherwise
            // decompress-only so a pushed compress cannot break
            // framing the config never negotiated.
            setCompressionMode(
                OpenVpnConfig.compressionMode(effective.ovpnConfig),
            )
            setEnableLegacyAlgorithms(true)
            setEnableNonPreferredDCAlgorithms(true)
            setAllowLocalLanAccess(true)
            setGoogleDnsFallback(false)
            setSynchronousDnsLookup(true)
            connTimeout = 30
            if (!OpenVpnConfig.hasClientCert(effective.ovpnConfig)) {
                setDisableClientCert(true)
            }
            val keyPass = effective.ovpnKeyPassphrase.ifBlank {
                effective.ovpnKeyPassword
            }
            if (keyPass.isNotEmpty()) {
                setPrivateKeyPassword(keyPass)
            }
        }
    }

    private fun attemptInternal(relayPort: Int?): Outcome {
        var eval = eval_config(buildConfig(relayPort))
        if (eval.error) {
            if (OpenVpnAuth.isKeyPassphraseError(eval.message)) {
                return Outcome.KEY_PASSPHRASE_ERROR
            }
            emitError(
                eval.message,
                fallback = OpenVpnErrorStage.CONFIG_INVALID,
                messageOverride = if (profile.locked) {
                    null
                } else {
                    "OpenVPN config error: ${eval.message}"
                },
            )
            return Outcome.DONE
        }
        val parsed = try {
            OpenVpnConfig.parse(
                effective.ovpnConfig, effective.ovpnMode,
            )
        } catch (_: Exception) {
            null
        }
        // Prompt once for everything missing (username/password,
        // static-challenge OTP, key passphrase). On a dynamic
        // retry the code is already collected, so no re-prompt.
        if (dynamicCookie.isEmpty()) {
            val plan = OpenVpnAuth.plan(
                effective,
                needsAuthUserPass = !eval.autologin,
                inlineUsername = parsed?.inlineUsername.orEmpty(),
                inlinePassword = parsed?.inlinePassword.orEmpty(),
                evalStaticChallenge = eval.staticChallenge,
                evalStaticEcho = eval.staticChallengeEcho,
                privateKeyPasswordRequired =
                    eval.privateKeyPasswordRequired,
            ).let { planned ->
                // A static code already entered (passphrase retry)
                // is not asked twice; OTPs are single-use but the
                // first attempt never reached the server.
                if (challengeResponse.isNotEmpty()) {
                    planned.copy(
                        fields = planned.fields -
                            OpenVpnAuth.Field.CHALLENGE_RESPONSE,
                    )
                } else {
                    planned
                }
            }
            if (!plan.isEmpty) {
                onStatus(
                    TunnelStatus(
                        TunnelState.CONNECTING,
                        message = "Waiting for sign-in — " +
                            "open Nitrogen to continue",
                    ),
                )
                val result = prompt(plan)
                if (result == null || userStopped) {
                    onStatus(
                        TunnelStatus(message = "Sign-in cancelled"),
                    )
                    return Outcome.CANCELLED
                }
                effective = OpenVpnAuth.sessionProfile(
                    effective, plan, result,
                )
                OpenVpnAuth.storedProfile(profile, plan, result)
                    ?.let(onStoreProfile)
                if (OpenVpnAuth.Field.CHALLENGE_RESPONSE in
                    plan.fields
                ) {
                    challengeResponse = result.response
                }
                if (OpenVpnAuth.Field.KEY_PASSPHRASE in plan.fields) {
                    // Passphrase must be in the config the core
                    // connects with: rebuild + re-evaluate.
                    eval = eval_config(buildConfig(relayPort))
                    if (eval.error) {
                        return if (OpenVpnAuth.isKeyPassphraseError(
                                eval.message,
                            )
                        ) {
                            Outcome.KEY_PASSPHRASE_ERROR
                        } else {
                            emitError(
                                eval.message,
                                fallback =
                                    OpenVpnErrorStage.CONFIG_INVALID,
                                messageOverride =
                                    if (profile.locked) {
                                        null
                                    } else {
                                        "OpenVPN config error: " +
                                            eval.message
                                    },
                            )
                            Outcome.DONE
                        }
                    }
                }
            }
        }
        if (!eval.autologin || dynamicCookie.isNotEmpty()) {
            val creds = ClientAPI_ProvideCreds().apply {
                username = effective.ovpnUsername.ifBlank {
                    parsed?.inlineUsername.orEmpty()
                }
                password = effective.ovpnPassword.ifEmpty {
                    parsed?.inlinePassword.orEmpty()
                }
                // Static OTP -> core sends SCRV1; dynamic OTP ->
                // core sends CRV1::<state>::<response>.
                response = challengeResponse
                dynamicChallengeCookie = dynamicCookie
                // Cache for reconnects, and let the server's
                // session id / auth token replace the password
                // on renegotiation so a consumed OTP is never
                // replayed and reneg never re-prompts.
                cachePassword = true
                replacePasswordWithSessionID = true
            }
            val status = provide_creds(creds)
            if (status.error) {
                if (OpenVpnAuth.isKeyPassphraseError(
                        status.message,
                    )
                ) {
                    return Outcome.KEY_PASSPHRASE_ERROR
                }
                emitError(
                    status.message,
                    fallback = OpenVpnErrorStage.AUTH_REJECTED,
                    messageOverride = if (profile.locked) {
                        null
                    } else {
                        "OpenVPN credentials error: " +
                            status.message
                    },
                )
                return Outcome.DONE
            }
        }
        onStatus(
            TunnelStatus(
                TunnelState.CONNECTING,
                message = connectingMessage(),
            ),
        )
        connectStartMs = System.currentTimeMillis()
        ConnectLog.mark(
            "openvpn", "first-packet",
            "relay=" + (if (relayPort != null) "yes" else "no") +
                " credAttempt=$credAttemptIndex/" +
                (if (credAttemptTotal > 0) {
                    credAttemptTotal
                } else {
                    attempts.size
                }),
        )
        val status = connect()
        if (userStopped) {
            onStatus(TunnelStatus(message = "Disconnected"))
            return Outcome.DONE
        }
        if (pendingDynamic != null) {
            return Outcome.DYNAMIC_CHALLENGE
        }
        val authError = authFailed ||
            status.status.contains("AUTH", true) ||
            status.message.contains("auth", true)
        if (status.error &&
            OpenVpnAuth.isKeyPassphraseError(status.message)
        ) {
            return Outcome.KEY_PASSPHRASE_ERROR
        }
        if (status.error && authError) {
            // Alt pair gets its chance with no error flash;
            // otherwise surface the rejection now.
            if (!hasAltPair || challengeResponse.isNotEmpty() ||
                dynamicCookie.isNotEmpty()
            ) {
                authErrorStatus()
            }
            return Outcome.AUTH_FAILED
        }
        if (status.error) {
            // Named stage, never the old locked-generic
            // line; emitError keeps an earlier fatal-event
            // stage if this result classifies as UNKNOWN.
            emitError(
                status.status, status.message,
                messageOverride = if (
                    !profile.locked &&
                    status.message.isNotBlank()
                ) {
                    "OpenVPN: ${status.message}"
                } else {
                    null
                },
            )
        } else {
            onStatus(TunnelStatus(message = "Disconnected"))
        }
        return Outcome.DONE
    }

    fun stopClient() {
        userStopped = true
        OpenVpnAuthPrompts.cancelPending()
        activeChild?.stopClient()
        try {
            stop()
        } catch (_: Exception) {
        }
    }

    private fun connectingMessage(): String {
        if (profile.locked) return "Connecting locked profile…"
        val mode = when (profile.ovpnMode) {
            OvpnMode.DIRECT -> "Direct"
            OvpnMode.HTTP_PROXY -> "HTTP proxy"
            OvpnMode.SOCKS5 -> "SOCKS5"
            OvpnMode.SSL_SNI -> "SSL/SNI"
        }
        return "Connecting OpenVPN ($mode)…"
    }

    private fun connectedMessage(): String {
        if (profile.locked) return "Connected"
        val info = try {
            connection_info()
        } catch (_: Exception) {
            null
        }
        val proto = info?.serverProto.orEmpty().uppercase()
        return buildString {
            append("Connected via OpenVPN")
            if (proto.isNotEmpty()) append(" · $proto")
        }
    }

    // ---- core callbacks ----------------------------------------------

    override fun event(event: ClientAPI_Event) {
        val name = event.name.orEmpty()
        val info = event.info.orEmpty()
        if (profile.locked || info.startsWith("CRV1:")) {
            // Locked profile / CRV1 cookie: event NAME only —
            // info can carry host, credential or challenge-state
            // detail and must never be logged.
            Log.i(TAG, "event=$name")
        } else {
            Log.i(
                TAG,
                Redact.safeMessage(
                    profile,
                    "event=$name info=$info " +
                        "error=${event.error}",
                    "openvpn event",
                ),
            )
        }
        // Dynamic OTP challenge: AUTH_FAILED whose info is a
        // CRV1 cookie. Capture it for the auth loop; the cookie
        // (state id + username) is never logged.
        val dynamic = if (name.contains("AUTH_FAILED", true) ||
            name.contains("DYNAMIC_CHALLENGE", true)
        ) {
            OpenVpnAuth.parseDynamicChallenge(info)
        } else {
            null
        }
        if (dynamic != null) {
            pendingDynamic = dynamic
            Log.i(TAG, "event=$name dynamic challenge")
            if (!userStopped) {
                onStatus(
                    TunnelStatus(
                        TunnelState.CONNECTING,
                        message = "Verification required — " +
                            "open Nitrogen to enter the code",
                    ),
                )
            }
            return
        }
        if (name.contains("AUTH_FAILED", true) ||
            (event.fatal && name.contains("AUTH", true))
        ) {
            authFailed = true
        }
        if (name in setOf(
                "WAIT", "AUTH", "GET_CONFIG", "ASSIGN_IP",
                "ADD_ROUTES", "CONNECTED",
            ) && seenEvents.add(name)
        ) {
            if (name == "AUTH") {
                authStartMs = System.currentTimeMillis()
            }
            ConnectLog.mark(
                "openvpn",
                name.lowercase().replace('_', '-'),
                "event=$name" +
                    (if (name == "CONNECTED" &&
                        authStartMs > 0
                    ) {
                        " authMs=" +
                            (System.currentTimeMillis() -
                                authStartMs)
                    } else {
                        ""
                    }) +
                    (if (connectStartMs > 0) {
                        " connectMs=" +
                            (System.currentTimeMillis() -
                                connectStartMs)
                    } else {
                        ""
                    }),
            )
        }
        when {
            name == "CONNECTED" -> {
                emittedStage = null
                if (connectedSinceMsInternal == 0L) {
                    connectedSinceMsInternal =
                        System.currentTimeMillis()
                }
                onStatus(
                    TunnelStatus(
                        TunnelState.CONNECTED,
                        message = connectedMessage(),
                    ),
                )
            }
            event.fatal -> {
                if (!userStopped && pendingDynamic == null &&
                    !(authFailed && retryWillHelp(name, info) &&
                        challengeResponse.isEmpty() &&
                        dynamicCookie.isEmpty())
                ) {
                    emitError(name, info)
                }
            }
            name == "RECONNECTING" || name == "CONNECTING" ||
                name == "WAIT" || name == "AUTH" ||
                name == "GET_CONFIG" || name == "ASSIGN_IP" ||
                name == "ADD_ROUTES" -> {
                if (!userStopped) {
                    onStatus(
                        TunnelStatus(
                            TunnelState.CONNECTING,
                            message = connectingMessage(),
                        ),
                    )
                }
            }
            name == "DISCONNECTED" -> {
                connectedSinceMsInternal = 0
                if (!userStopped) {
                    onStatus(TunnelStatus(message = "Disconnected"))
                }
            }
        }
    }

    override fun log(logInfo: ClientAPI_LogInfo) {
        val text = logInfo.text.orEmpty().trim()
        if (text.isEmpty()) return
        // Sanitized copy feeds stage classification (e.g. an OTP
        // challenge or tls-crypt HMAC line before AUTH_FAILED).
        val safe = OpenVpnErrors.redact(text, secrets)
        synchronized(recentLog) {
            recentLog.addLast(safe)
            while (recentLog.size > 12) recentLog.removeFirst()
        }
        if (profile.locked || text.contains("CRV1:") ||
            text.contains("SCRV1:")) {
            Log.i(TAG, "core log (locked profile, hidden)")
        } else {
            Log.i(TAG, safe)
            AppLog.add(
                "openvpn",
                SafeError.redactIdentifiers(safe),
            )
        }
    }

    /**
     * Server session id / auth token. The core uses it for
     * renegotiation (replacePasswordWithSessionID), so an OTP
     * login renegotiates without re-asking the code. Value is
     * never logged or persisted.
     */
    override fun session_token(
        token: ClientAPI_SessionToken,
    ): Boolean {
        hasSessionToken = token.session_id.orEmpty().isNotEmpty()
        if (hasSessionToken) {
            Log.i(TAG, "session token received")
            AppLog.add(
                "openvpn",
                "Session token received — renegotiation " +
                    "uses the token, no code re-prompt",
            )
        }
        return true
    }

    /**
     * Pure-virtual in the core: with connTimeout set, a server
     * that never replies makes the core call this before giving
     * up. Without the override the SWIG director throws
     * "pure virtual method pause_on_connection_timeout" and
     * that raw crash text reached Home (Edermen, v0.8.83).
     * False = disconnect with CONNECTION_TIMEOUT, which the
     * error sheet already names as "Server did not reply".
     * True would park the client in PAUSE with no resume path
     * in this app, so never return true.
     */
    override fun pause_on_connection_timeout(): Boolean = false

    // Remaining pure-virtual director callbacks: safe defaults
    // so none of them can throw the same pure-virtual crash.
    // External PKI (keystore alias signing) is not offered;
    // configs carry inline cert/key or username/password.
    override fun external_pki_cert_request(
        request: ClientAPI_ExternalPKICertRequest,
    ) {
        request.error = true
        request.errorText = "External PKI is not supported"
    }

    override fun external_pki_sign_request(
        request: ClientAPI_ExternalPKISignRequest,
    ) {
        request.error = true
        request.errorText = "External PKI is not supported"
    }

    override fun remote_override_enabled(): Boolean = false

    override fun remote_override(
        override: ClientAPI_RemoteOverride,
    ) {
        override.error = "Remote override is not supported"
    }

    override fun clock_tick() {
        // No periodic work; the core may call this on its
        // own thread while connect() runs.
    }

    override fun socket_protect(
        socket: Int,
        remote: String?,
        ipv6: Boolean,
    ): Boolean = service.protect(socket)

    // ---- tun builder --------------------------------------------------

    override fun tun_builder_new(): Boolean {
        builder = service.Builder()
        dnsServers = mutableListOf()
        searchDomains = mutableListOf()
        mtu = 0
        tunRoutes = 0
        tunDefaultV4 = false
        tunDefaultV6 = false
        tunExcludedRoutes = 0
        tunAddresses = 0
        tunEstablishStartMs = System.currentTimeMillis()
        return true
    }

    override fun tun_builder_set_layer(layer: Int): Boolean = layer == 3

    override fun tun_builder_set_remote_address(
        address: String?,
        ipv6: Boolean,
    ): Boolean = true

    override fun tun_builder_add_address(
        address: String?,
        prefixLength: Int,
        gateway: String?,
        ipv6: Boolean,
        net30: Boolean,
    ): Boolean {
        if (address.isNullOrEmpty()) return false
        return try {
            builder?.addAddress(address, prefixLength)
            tunAddresses += 1
            true
        } catch (e: Exception) {
            Log.w(TAG, "addAddress failed: ${e.javaClass.simpleName}")
            false
        }
    }

    override fun tun_builder_set_route_metric_default(
        metric: Int,
    ): Boolean = true

    override fun tun_builder_reroute_gw(
        ipv4: Boolean,
        ipv6: Boolean,
        flags: Long,
    ): Boolean {
        return try {
            if (ipv4) {
                builder?.addRoute("0.0.0.0", 0)
                tunDefaultV4 = true
                tunRoutes += 1
            }
            if (ipv6) {
                builder?.addRoute("::", 0)
                tunDefaultV6 = true
                tunRoutes += 1
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "reroute_gw: ${e.message}")
            false
        }
    }

    override fun tun_builder_add_route(
        address: String?,
        prefixLength: Int,
        metric: Int,
        ipv6: Boolean,
    ): Boolean {
        if (address.isNullOrEmpty()) return false
        return try {
            builder?.addRoute(address, prefixLength)
            tunRoutes += 1
            if (prefixLength == 0 && ipv6) tunDefaultV6 = true
            if (prefixLength == 0 && !ipv6) tunDefaultV4 = true
            true
        } catch (e: Exception) {
            Log.w(TAG, "addRoute failed: ${e.javaClass.simpleName}")
            false
        }
    }

    override fun tun_builder_exclude_route(
        address: String?,
        prefixLength: Int,
        metric: Int,
        ipv6: Boolean,
    ): Boolean {
        if (address.isNullOrEmpty()) return true
        if (Build.VERSION.SDK_INT < 33) return true
        return try {
            builder?.excludeRoute(
                android.net.IpPrefix(
                    java.net.InetAddress.getByName(address),
                    prefixLength,
                ),
            )
            tunExcludedRoutes += 1
            true
        } catch (e: Exception) {
            Log.w(TAG, "excludeRoute failed: ${e.javaClass.simpleName}")
            true
        }
    }

    override fun tun_builder_add_dns_server(
        address: String?,
        ipv6: Boolean,
    ): Boolean {
        if (!address.isNullOrEmpty()) dnsServers += address
        return true
    }

    override fun tun_builder_add_search_domain(
        domain: String?,
    ): Boolean {
        if (!domain.isNullOrEmpty()) searchDomains += domain
        return true
    }

    override fun tun_builder_set_mtu(mtu: Int): Boolean {
        this.mtu = mtu
        return true
    }

    override fun tun_builder_set_session_name(name: String?): Boolean {
        if (!name.isNullOrEmpty()) sessionName = name
        return true
    }

    override fun tun_builder_establish(): Int {
        val b = builder ?: return -1
        b.setSession(sessionName)
        b.setBlocking(false)
        // Profile MTU wins; else the core's tun-mtu (config or
        // pushed, incl. >1500 jumbo) is honoured as-is instead
        // of silently clamping to a size the server does not
        // expect; 1400 only when neither says anything.
        val effectiveMtu = when {
            profile.ovpnMtu in 576..1500 -> profile.ovpnMtu
            mtu in 256..9000 -> mtu
            else -> 1400
        }
        try {
            b.setMtu(effectiveMtu)
        } catch (_: Exception) {
        }
        // DNS: profile override wins; else server-pushed; else
        // config dhcp-option DNS; else a public resolver inside
        // the tunnel (never carrier DNS).
        val override = profile.ovpnDnsOverride.trim()
        val dnsSource = when {
            override.isNotEmpty() -> "override"
            dnsServers.isNotEmpty() -> "pushed"
            configDns.isNotEmpty() -> "config"
            else -> "public"
        }
        val dns = when {
            override.isNotEmpty() -> listOf(override)
            dnsServers.isNotEmpty() -> dnsServers
            configDns.isNotEmpty() -> configDns
            else -> listOf("8.8.8.8")
        }.distinct()
        for (server in dns) {
            try {
                b.addDnsServer(server)
            } catch (e: Exception) {
                Log.w(TAG, "addDnsServer failed: ${e.javaClass.simpleName}")
            }
            // Host route for the resolver itself: on a split
            // tunnel (route-only, no redirect-gateway) this is
            // what actually keeps system DNS inside the tunnel
            // — the honest Android equivalent of
            // block-outside-dns. Harmless when a default route
            // already covers it.
            try {
                when {
                    OpenVpnConfig.parseIpv4(server) != null -> {
                        b.addRoute(server, 32)
                        tunRoutes += 1
                    }
                    OpenVpnConfig.parseIpv6(server) != null -> {
                        b.addRoute(server, 128)
                        tunRoutes += 1
                    }
                }
            } catch (_: Exception) {
            }
        }
        for (domain in (searchDomains + configSearchDomains)
            .distinct()
        ) {
            try {
                b.addSearchDomain(domain)
            } catch (_: Exception) {
            }
        }
        try {
            b.addDisallowedApplication(service.packageName)
        } catch (_: PackageManager.NameNotFoundException) {
        }
        val tun = b.establish()
        if (tun == null) {
            ConnectLog.mark(
                "openvpn", "tun-establish",
                "established=no routes=$tunRoutes " +
                    "excludedRoutes=$tunExcludedRoutes",
            )
            return -1
        }
        ConnectLog.routeDns(
            tag = "openvpn",
            routes = tunRoutes,
            defaultRoute = tunDefaultV4,
            defaultRouteV6 = tunDefaultV6,
            endpointBypass = 1 + tunExcludedRoutes,
            mtu = effectiveMtu,
            dnsServers = dns,
            dnsSource = dnsSource,
            locked = profile.locked,
            userConfiguredDns =
                override.isNotEmpty() && !profile.locked,
            durationMs = if (tunEstablishStartMs > 0) {
                System.currentTimeMillis() -
                    tunEstablishStartMs
            } else {
                0L
            },
        )
        ConnectLog.mark(
            "openvpn", "tun-detail",
            "addresses=$tunAddresses " +
                "excludedRoutes=$tunExcludedRoutes " +
                "searchDomainCount=" +
                (searchDomains + configSearchDomains)
                    .distinct().size,
        )
        return tun.detachFd()
    }

    override fun tun_builder_persist(): Boolean = false

    override fun tun_builder_teardown(disconnect: Boolean) {
        builder = null
    }

    /** (bytesDown, bytesUp) from the TUN, for live speed. */
    fun byteTotals(): Pair<Long, Long>? =
        activeChild?.byteTotals() ?: ownByteTotals()

    private fun ownByteTotals(): Pair<Long, Long>? = try {
        val stats = tun_stats()
        // InterfaceStats in = received from TUN (upload from the
        // device), out = written to TUN (download to the device).
        stats.bytesOut to stats.bytesIn
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TAG = "OpenVpnClient"
    }
}
