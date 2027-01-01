package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.TunnelProfile
import java.util.Base64

/**
 * Interactive OpenVPN authentication (slice C): OTP/2FA
 * challenge-response, auth-token renegotiation support and the
 * connect-time prompts for anything the profile does not already
 * carry. Pure JVM so every rule is unit-tested off-device; the
 * OpenVPN3 core does the wire encoding (SCRV1/CRV1) when we hand
 * it ProvideCreds.response / dynamicChallengeCookie.
 *
 * Protocol recap (OpenVPN challenge/response):
 * - Static: config carries `static-challenge "text" echo`; the
 *   password field on the wire is SCRV1:b64(password):b64(otp).
 *   EvalConfig.staticChallenge surfaces the text before connect.
 * - Dynamic: server answers AUTH_FAILED with info
 *   `CRV1:<flags>:<state-id>:<username-b64>:<challenge text>`
 *   (flags: R = response required, E = echo the response).
 *   The client reconnects with the same username and password
 *   `CRV1::<state-id>::<response>`; the core builds that from
 *   ProvideCreds.dynamicChallengeCookie + response.
 * - Auth token / session id: after a successful OTP login the
 *   server pushes an auth-token (handled inside the core) and/or
 *   a session id. With replacePasswordWithSessionID the core
 *   renegotiates with the token instead of replaying the
 *   consumed one-time code, so renegotiation never re-prompts.
 *
 * Secrets rule: a challenge response (OTP) is NEVER persisted,
 * logged or exported. Username/password/key passphrase persist
 * only when the user picks "save encrypted" (CredentialCipher
 * at rest in ProfileStore); session-only keeps them in memory
 * for this connect and clears them from the stored profile.
 */
object OpenVpnAuth {

    /** Bounded dynamic-challenge rounds per connect. */
    const val MAX_DYNAMIC_ROUNDS = 3

    data class StaticChallenge(val text: String, val echo: Boolean)

    data class DynamicChallenge(
        /** Full CRV1 string, handed back as the cookie. */
        val cookie: String,
        val challenge: String,
        val echo: Boolean,
        val responseRequired: Boolean,
        val stateId: String,
        /** Username the server bound the challenge to (may be ""). */
        val username: String,
    )

    enum class Field {
        USERNAME, PASSWORD, CHALLENGE_RESPONSE, KEY_PASSPHRASE,
    }

    /**
     * What one prompt sheet must collect. [challengeText] is the
     * static-challenge text or the server's dynamic challenge;
     * [challengeEcho] true means the response may be shown while
     * typing (typical for OTP), false means mask it.
     */
    data class PromptPlan(
        val fields: List<Field>,
        val challengeText: String = "",
        val challengeEcho: Boolean = false,
        val dynamic: Boolean = false,
        val usernamePrefill: String = "",
        /** Save-encrypted checkbox applies (not for pure OTP). */
        val allowSave: Boolean = false,
        val saveDefault: Boolean = true,
        /** Why we ask again (wrong passphrase / rejected code). */
        val note: String = "",
    ) {
        val isEmpty: Boolean get() = fields.isEmpty()
    }

    data class PromptResult(
        val username: String = "",
        val password: String = "",
        val response: String = "",
        val keyPassphrase: String = "",
        val saveEncrypted: Boolean = true,
    )

    // ---- config inspection -------------------------------------------

    /**
     * `static-challenge` directive from the raw config, or null.
     * Accepts quoted/unquoted text and echo as 1/0/true/false/echo.
     * The core's EvalConfig is authoritative at connect; this lets
     * the form warn before connect and covers configs the core
     * evaluates without a challenge for autologin profiles.
     */
    fun parseStaticChallenge(config: String): StaticChallenge? {
        var inBlock: String? = null
        for (raw in config.lineSequence()) {
            val line = raw.trim()
            if (inBlock != null) {
                if (line.equals("</$inBlock>", true)) inBlock = null
                continue
            }
            if (line.startsWith("<") && line.endsWith(">") &&
                !line.startsWith("</")
            ) {
                inBlock = line.drop(1).dropLast(1).trim().lowercase()
                continue
            }
            if (line.isEmpty() || line.startsWith("#") ||
                line.startsWith(";")
            ) {
                continue
            }
            val head = line.substringBefore(' ')
                .substringBefore('\t').lowercase()
            if (head != "static-challenge") continue
            val rest = line.substring(head.length).trim()
            if (rest.isEmpty()) return StaticChallenge("", false)
            val (text, tail) = when (rest.first()) {
                '"', '\'' -> {
                    val end = rest.indexOf(rest.first(), 1)
                    if (end < 0) {
                        rest.drop(1) to ""
                    } else {
                        rest.substring(1, end) to
                            rest.substring(end + 1).trim()
                    }
                }
                else -> {
                    val parts = rest.split(Regex("\\s+"))
                    if (parts.size > 1 && isEchoToken(parts.last())) {
                        parts.dropLast(1).joinToString(" ") to
                            parts.last()
                    } else {
                        rest to ""
                    }
                }
            }
            return StaticChallenge(text.trim(), isEchoToken(tail))
        }
        return null
    }

    private fun isEchoToken(token: String): Boolean =
        token.equals("1", true) || token.equals("true", true) ||
            token.equals("echo", true)

    /**
     * True when the inline client key is passphrase-protected
     * (PKCS#8 encrypted or legacy PEM encryption headers).
     * PKCS#12 bundles are left to EvalConfig.privateKeyPassword-
     * Required: many carry an empty password and must not prompt.
     */
    fun hasEncryptedKey(config: String): Boolean {
        val upper = config.uppercase()
        return upper.contains("ENCRYPTED PRIVATE KEY") ||
            (upper.contains("PROC-TYPE:") &&
                upper.contains("ENCRYPTED")) ||
            upper.contains("DEK-INFO:")
    }

    /** True when the config carries an inline PKCS#12 bundle. */
    fun hasPkcs12(config: String): Boolean =
        config.lineSequence().any {
            val line = it.trim().lowercase()
            line == "<pkcs12>" || line.startsWith("pkcs12 ") ||
                line.startsWith("pkcs12\t")
        }

    // ---- dynamic challenge (CRV1) ------------------------------------

    /**
     * Parse an AUTH_FAILED info string as a dynamic challenge.
     * Mirrors the core's parse_dynamic_challenge; returns null for
     * a plain auth failure. Challenge text may contain colons.
     */
    fun parseDynamicChallenge(info: String?): DynamicChallenge? {
        val cookie = info?.trim().orEmpty()
        if (!cookie.startsWith("CRV1:")) return null
        // CRV1:flags:stateId:usernameB64:challenge...
        val parts = cookie.split(":", limit = 5)
        if (parts.size < 5) return null
        val flags = parts[1]
        val stateId = parts[2]
        if (stateId.isEmpty()) return null
        val username = try {
            if (parts[3].isEmpty()) {
                ""
            } else {
                String(
                    Base64.getDecoder().decode(parts[3]),
                    Charsets.UTF_8,
                )
            }
        } catch (_: Exception) {
            return null
        }
        return DynamicChallenge(
            cookie = cookie,
            challenge = parts[4],
            echo = flags.contains('E'),
            responseRequired = flags.contains('R'),
            stateId = stateId,
            username = username,
        )
    }

    /** Wire password for a static challenge (core encodes this). */
    fun encodeStaticPassword(password: String, response: String): String {
        val enc = Base64.getEncoder()
        return "SCRV1:" +
            enc.encodeToString(password.toByteArray(Charsets.UTF_8)) +
            ":" +
            enc.encodeToString(response.toByteArray(Charsets.UTF_8))
    }

    /** Wire password for a dynamic challenge (core encodes this). */
    fun encodeDynamicPassword(stateId: String, response: String): String =
        "CRV1::$stateId::$response"

    /** Another dynamic round is allowed (bounded, response needed). */
    fun shouldAnswerDynamic(
        round: Int,
        challenge: DynamicChallenge?,
    ): Boolean =
        challenge != null && challenge.responseRequired &&
            round < MAX_DYNAMIC_ROUNDS

    // ---- prompt planning ---------------------------------------------

    /**
     * Decide what to ask before/within a connect attempt.
     *
     * [evalStaticChallenge]/[evalStaticEcho] come from
     * EvalConfig when available (authoritative); pass null before
     * eval to fall back to the config directive.
     * [privateKeyPasswordRequired] likewise from EvalConfig; null
     * falls back to the encrypted-key heuristic.
     * [dynamic] is a parsed CRV1 challenge for a retry attempt.
     * [forceKeyPassphrase] re-asks after a decrypt failure.
     *
     * Locked profiles never prompt for username/password/key
     * passphrase: those secrets are hidden by design and a missing
     * one is a profile error, not a user question. A server OTP
     * challenge on a locked profile still prompts for the code
     * only — that reveals nothing stored.
     */
    fun plan(
        profile: TunnelProfile,
        needsAuthUserPass: Boolean,
        inlineUsername: String = "",
        inlinePassword: String = "",
        evalStaticChallenge: String? = null,
        evalStaticEcho: Boolean = false,
        privateKeyPasswordRequired: Boolean? = null,
        dynamic: DynamicChallenge? = null,
        forceKeyPassphrase: Boolean = false,
        note: String = "",
    ): PromptPlan {
        if (dynamic != null) {
            return PromptPlan(
                fields = listOf(Field.CHALLENGE_RESPONSE),
                challengeText = dynamic.challenge,
                challengeEcho = dynamic.echo,
                dynamic = true,
                usernamePrefill = dynamic.username
                    .ifEmpty { profile.ovpnUsername },
                allowSave = false,
                saveDefault = false,
                note = note,
            )
        }
        val fields = mutableListOf<Field>()
        val haveUsername = profile.ovpnUsername.isNotBlank() ||
            inlineUsername.isNotBlank()
        val havePassword = profile.ovpnPassword.isNotEmpty() ||
            inlinePassword.isNotEmpty()
        if (!profile.locked && needsAuthUserPass) {
            if (!haveUsername) fields += Field.USERNAME
            if (!havePassword) fields += Field.PASSWORD
        }
        val static = when {
            evalStaticChallenge != null ->
                evalStaticChallenge.takeIf { it.isNotEmpty() }
                    ?.let { StaticChallenge(it, evalStaticEcho) }
            else -> parseStaticChallenge(profile.ovpnConfig)
        }
        // A static challenge only makes sense with auth-user-pass;
        // the core ignores it for autologin profiles.
        if (static != null && needsAuthUserPass) {
            fields += Field.CHALLENGE_RESPONSE
        }
        val keyRequired = privateKeyPasswordRequired
            ?: hasEncryptedKey(profile.ovpnConfig)
        if (!profile.locked && (forceKeyPassphrase ||
                (keyRequired &&
                    profile.ovpnKeyPassphrase.isEmpty()))
        ) {
            fields += Field.KEY_PASSPHRASE
        }
        val allowSave = fields.any {
            it == Field.USERNAME || it == Field.PASSWORD ||
                it == Field.KEY_PASSPHRASE
        }
        return PromptPlan(
            fields = fields,
            challengeText = static?.text.orEmpty(),
            challengeEcho = static?.echo ?: false,
            usernamePrefill = profile.ovpnUsername
                .ifEmpty { inlineUsername },
            allowSave = allowSave,
            saveDefault = profile.ovpnSaveCredentials,
            note = note,
        )
    }

    // ---- applying a prompt result ------------------------------------

    /**
     * Session copy for this connect: entered values win, the OTP
     * response travels separately (never into the profile).
     */
    fun sessionProfile(
        profile: TunnelProfile,
        plan: PromptPlan,
        result: PromptResult,
    ): TunnelProfile = profile.copy(
        ovpnUsername = if (Field.USERNAME in plan.fields) {
            result.username.trim()
        } else {
            profile.ovpnUsername
        },
        ovpnPassword = if (Field.PASSWORD in plan.fields) {
            result.password
        } else {
            profile.ovpnPassword
        },
        ovpnKeyPassphrase = if (Field.KEY_PASSPHRASE in plan.fields) {
            result.keyPassphrase
        } else {
            profile.ovpnKeyPassphrase
        },
    )

    /**
     * What may be written back to storage after a prompt, or null
     * when nothing should change. Save-encrypted stores the
     * entered username/password/passphrase (ProfileStore encrypts
     * the secrets) and remembers the choice; session-only clears
     * stored password/passphrase so a later connect asks again,
     * and remembers that choice too. The OTP response is never
     * part of either copy.
     */
    fun storedProfile(
        profile: TunnelProfile,
        plan: PromptPlan,
        result: PromptResult,
    ): TunnelProfile? {
        if (!plan.allowSave || profile.locked) return null
        return if (result.saveEncrypted) {
            sessionProfile(profile, plan, result)
                .copy(ovpnSaveCredentials = true)
        } else {
            profile.copy(
                ovpnUsername = if (Field.USERNAME in plan.fields) {
                    result.username.trim()
                } else {
                    profile.ovpnUsername
                },
                ovpnPassword = "",
                ovpnKeyPassphrase = "",
                ovpnSaveCredentials = false,
            )
        }
    }

    /** True when an error text means the key passphrase was wrong. */
    fun isKeyPassphraseError(message: String?): Boolean {
        val text = message?.lowercase().orEmpty()
        return text.contains("private key password") ||
            text.contains("pkcs12") && text.contains("password") ||
            text.contains("bad decrypt") ||
            text.contains("cannot decrypt") ||
            text.contains("key password")
    }
}
