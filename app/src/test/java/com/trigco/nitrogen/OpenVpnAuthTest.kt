package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnAuth
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenVpnAuthTest {

    private val baseConfig = """
        client
        dev tun
        proto udp
        remote vpn.example.com 1194
        auth-user-pass
        <ca>
        -----BEGIN CERTIFICATE-----
        MIIB
        -----END CERTIFICATE-----
        </ca>
    """.trimIndent()

    private fun profile(
        config: String = baseConfig,
        username: String = "",
        password: String = "",
        passphrase: String = "",
        locked: Boolean = false,
        save: Boolean = true,
    ) = TunnelProfile(
        name = "Test",
        profileType = ProfileType.OPENVPN,
        ovpnConfig = config,
        ovpnUsername = username,
        ovpnPassword = password,
        ovpnKeyPassphrase = passphrase,
        ovpnSaveCredentials = save,
        locked = locked,
    )

    // ---- static challenge parsing -----------------------------------

    @Test
    fun staticChallengeQuotedEcho() {
        val parsed = OpenVpnAuth.parseStaticChallenge(
            baseConfig + "\nstatic-challenge \"Enter OTP\" 1\n",
        )
        assertEquals("Enter OTP", parsed?.text)
        assertEquals(true, parsed?.echo)
    }

    @Test
    fun staticChallengeUnquotedNoEcho() {
        val parsed = OpenVpnAuth.parseStaticChallenge(
            "static-challenge Enter your token 0\n" + baseConfig,
        )
        assertEquals("Enter your token", parsed?.text)
        assertEquals(false, parsed?.echo)
    }

    @Test
    fun staticChallengeAbsentAndInsideBlockIgnored() {
        assertNull(OpenVpnAuth.parseStaticChallenge(baseConfig))
        val inBlock = baseConfig.replace(
            "MIIB", "static-challenge \"x\" 1",
        )
        assertNull(OpenVpnAuth.parseStaticChallenge(inBlock))
    }

    // ---- dynamic challenge (CRV1) ------------------------------------

    private fun crv1(
        flags: String,
        state: String = "state42",
        user: String = "alice",
        text: String = "Enter the 6-digit code",
    ): String {
        val userB64 = Base64.getEncoder()
            .encodeToString(user.toByteArray(Charsets.UTF_8))
        return "CRV1:$flags:$state:$userB64:$text"
    }

    @Test
    fun dynamicChallengeParseEchoAndColonsInText() {
        val parsed = OpenVpnAuth.parseDynamicChallenge(
            crv1("R,E", text = "Code: from your app: now"),
        )
        assertEquals(true, parsed?.echo)
        assertEquals(true, parsed?.responseRequired)
        assertEquals("state42", parsed?.stateId)
        assertEquals("alice", parsed?.username)
        assertEquals("Code: from your app: now", parsed?.challenge)
    }

    @Test
    fun dynamicChallengeParseNoEcho() {
        val parsed = OpenVpnAuth.parseDynamicChallenge(crv1("R"))
        assertEquals(false, parsed?.echo)
        assertEquals(true, parsed?.responseRequired)
    }

    @Test
    fun plainAuthFailureIsNotAChallenge() {
        assertNull(OpenVpnAuth.parseDynamicChallenge("AUTH_FAILED"))
        assertNull(OpenVpnAuth.parseDynamicChallenge(""))
        assertNull(OpenVpnAuth.parseDynamicChallenge(null))
        assertNull(OpenVpnAuth.parseDynamicChallenge("CRV1:R::x"))
        assertNull(
            OpenVpnAuth.parseDynamicChallenge(
                "CRV1:R,E:state:not!!base64:text",
            ),
        )
    }

    @Test
    fun wireEncodings() {
        val enc = Base64.getEncoder()
        assertEquals(
            "SCRV1:" +
                enc.encodeToString("pw".toByteArray()) + ":" +
                enc.encodeToString("123456".toByteArray()),
            OpenVpnAuth.encodeStaticPassword("pw", "123456"),
        )
        assertEquals(
            "CRV1::state42::123456",
            OpenVpnAuth.encodeDynamicPassword("state42", "123456"),
        )
    }

    @Test
    fun dynamicRoundsBounded() {
        val challenge = OpenVpnAuth.parseDynamicChallenge(crv1("R,E"))
        assertTrue(OpenVpnAuth.shouldAnswerDynamic(0, challenge))
        assertTrue(
            OpenVpnAuth.shouldAnswerDynamic(
                OpenVpnAuth.MAX_DYNAMIC_ROUNDS - 1, challenge,
            ),
        )
        assertFalse(
            OpenVpnAuth.shouldAnswerDynamic(
                OpenVpnAuth.MAX_DYNAMIC_ROUNDS, challenge,
            ),
        )
        assertFalse(OpenVpnAuth.shouldAnswerDynamic(0, null))
        val noResponse =
            OpenVpnAuth.parseDynamicChallenge(crv1("E"))
        assertFalse(OpenVpnAuth.shouldAnswerDynamic(0, noResponse))
    }

    // ---- encrypted key detection -------------------------------------

    @Test
    fun encryptedKeyDetection() {
        assertTrue(
            OpenVpnAuth.hasEncryptedKey(
                "<key>\n-----BEGIN ENCRYPTED PRIVATE KEY-----\n" +
                    "x\n-----END ENCRYPTED PRIVATE KEY-----\n</key>",
            ),
        )
        assertTrue(
            OpenVpnAuth.hasEncryptedKey(
                "Proc-Type: 4,ENCRYPTED\nDEK-Info: AES-256-CBC,00",
            ),
        )
        assertFalse(
            OpenVpnAuth.hasEncryptedKey(
                "<key>\n-----BEGIN PRIVATE KEY-----\nx\n</key>",
            ),
        )
        assertTrue(OpenVpnAuth.hasPkcs12("<pkcs12>\nx\n</pkcs12>"))
        assertFalse(OpenVpnAuth.hasPkcs12(baseConfig))
    }

    // ---- prompt planning ---------------------------------------------

    @Test
    fun planAsksMissingUsernameAndPassword() {
        val plan = OpenVpnAuth.plan(
            profile(), needsAuthUserPass = true,
        )
        assertEquals(
            listOf(
                OpenVpnAuth.Field.USERNAME,
                OpenVpnAuth.Field.PASSWORD,
            ),
            plan.fields,
        )
        assertTrue(plan.allowSave)
    }

    @Test
    fun planAsksOnlyPasswordWhenUsernameSaved() {
        val plan = OpenVpnAuth.plan(
            profile(username = "alice"),
            needsAuthUserPass = true,
        )
        assertEquals(
            listOf(OpenVpnAuth.Field.PASSWORD), plan.fields,
        )
        assertEquals("alice", plan.usernamePrefill)
    }

    @Test
    fun planEmptyWhenCredsSavedAndNoChallenge() {
        val plan = OpenVpnAuth.plan(
            profile(username = "alice", password = "pw"),
            needsAuthUserPass = true,
        )
        assertTrue(plan.isEmpty)
    }

    @Test
    fun planAutologinAsksNothing() {
        val plan = OpenVpnAuth.plan(
            profile(), needsAuthUserPass = false,
        )
        assertTrue(plan.isEmpty)
    }

    @Test
    fun planInlineCredsCountAsPresent() {
        val plan = OpenVpnAuth.plan(
            profile(),
            needsAuthUserPass = true,
            inlineUsername = "alice",
            inlinePassword = "pw",
        )
        assertTrue(plan.isEmpty)
    }

    @Test
    fun planStaticChallengeFromConfigAndEval() {
        val config = baseConfig +
            "\nstatic-challenge \"Enter OTP\" 1\n"
        val fromConfig = OpenVpnAuth.plan(
            profile(config, "alice", "pw"),
            needsAuthUserPass = true,
        )
        assertEquals(
            listOf(OpenVpnAuth.Field.CHALLENGE_RESPONSE),
            fromConfig.fields,
        )
        assertEquals("Enter OTP", fromConfig.challengeText)
        assertTrue(fromConfig.challengeEcho)
        assertFalse(fromConfig.allowSave)

        // Eval is authoritative: empty eval challenge = no prompt
        // even if the config directive exists (autologin core).
        val fromEval = OpenVpnAuth.plan(
            profile(config, "alice", "pw"),
            needsAuthUserPass = true,
            evalStaticChallenge = "",
        )
        assertTrue(fromEval.isEmpty)
    }

    @Test
    fun planKeyPassphraseFromEvalAndHeuristic() {
        val encrypted = baseConfig +
            "\n<key>\n-----BEGIN ENCRYPTED PRIVATE KEY-----\n" +
            "x\n</key>\n"
        val heuristic = OpenVpnAuth.plan(
            profile(encrypted, "alice", "pw"),
            needsAuthUserPass = true,
        )
        assertEquals(
            listOf(OpenVpnAuth.Field.KEY_PASSPHRASE),
            heuristic.fields,
        )
        // Saved passphrase: no prompt.
        assertTrue(
            OpenVpnAuth.plan(
                profile(encrypted, "alice", "pw", "secret"),
                needsAuthUserPass = true,
            ).isEmpty,
        )
        // Eval says required (e.g. PKCS#12): prompt.
        assertEquals(
            listOf(OpenVpnAuth.Field.KEY_PASSPHRASE),
            OpenVpnAuth.plan(
                profile(baseConfig, "alice", "pw"),
                needsAuthUserPass = true,
                privateKeyPasswordRequired = true,
            ).fields,
        )
        // Eval says not required: heuristic overridden.
        assertTrue(
            OpenVpnAuth.plan(
                profile(encrypted, "alice", "pw"),
                needsAuthUserPass = true,
                privateKeyPasswordRequired = false,
            ).isEmpty,
        )
    }

    @Test
    fun planLockedNeverAsksStoredSecretsButAsksOtp() {
        val locked = profile(locked = true)
        assertTrue(
            OpenVpnAuth.plan(locked, needsAuthUserPass = true)
                .isEmpty,
        )
        val challenge =
            OpenVpnAuth.parseDynamicChallenge(crv1("R,E"))
        val otpPlan = OpenVpnAuth.plan(
            locked,
            needsAuthUserPass = true,
            dynamic = challenge,
        )
        assertEquals(
            listOf(OpenVpnAuth.Field.CHALLENGE_RESPONSE),
            otpPlan.fields,
        )
        assertFalse(otpPlan.allowSave)
    }

    @Test
    fun planDynamicOnlyAsksCode() {
        val challenge =
            OpenVpnAuth.parseDynamicChallenge(crv1("R"))
        val plan = OpenVpnAuth.plan(
            profile(username = "alice", password = "pw"),
            needsAuthUserPass = true,
            dynamic = challenge,
        )
        assertEquals(
            listOf(OpenVpnAuth.Field.CHALLENGE_RESPONSE),
            plan.fields,
        )
        assertTrue(plan.dynamic)
        assertEquals("alice", plan.usernamePrefill)
        assertFalse(plan.challengeEcho)
    }

    @Test
    fun planSaveDefaultFollowsProfileChoice() {
        assertFalse(
            OpenVpnAuth.plan(
                profile(save = false), needsAuthUserPass = true,
            ).saveDefault,
        )
        assertTrue(
            OpenVpnAuth.plan(
                profile(save = true), needsAuthUserPass = true,
            ).saveDefault,
        )
    }

    // ---- applying results: save vs session-only ----------------------

    @Test
    fun saveEncryptedStoresCredsNeverOtp() {
        val plan = OpenVpnAuth.plan(
            profile(
                baseConfig + "\nstatic-challenge \"OTP\" 1\n",
            ),
            needsAuthUserPass = true,
        )
        val result = OpenVpnAuth.PromptResult(
            username = "alice",
            password = "pw",
            response = "123456",
            saveEncrypted = true,
        )
        val stored = OpenVpnAuth.storedProfile(
            profile(), plan, result,
        )
        assertEquals("alice", stored?.ovpnUsername)
        assertEquals("pw", stored?.ovpnPassword)
        assertEquals(true, stored?.ovpnSaveCredentials)
        // OTP is nowhere in the stored profile.
        assertFalse(stored.toString().contains("123456"))
        val session = OpenVpnAuth.sessionProfile(
            profile(), plan, result,
        )
        assertFalse(session.toString().contains("123456"))
    }

    @Test
    fun sessionOnlyClearsStoredSecrets() {
        val existing = profile(
            username = "alice", password = "old",
            passphrase = "oldpass",
        )
        val plan = OpenVpnAuth.PromptPlan(
            fields = listOf(OpenVpnAuth.Field.PASSWORD),
            allowSave = true,
        )
        val stored = OpenVpnAuth.storedProfile(
            existing,
            plan,
            OpenVpnAuth.PromptResult(
                password = "new", saveEncrypted = false,
            ),
        )
        assertEquals("", stored?.ovpnPassword)
        assertEquals("", stored?.ovpnKeyPassphrase)
        assertEquals(false, stored?.ovpnSaveCredentials)
        // Username (not a secret) is kept for prefill.
        assertEquals("alice", stored?.ovpnUsername)
    }

    @Test
    fun pureOtpPlanStoresNothing() {
        val challenge =
            OpenVpnAuth.parseDynamicChallenge(crv1("R,E"))
        val plan = OpenVpnAuth.plan(
            profile(username = "alice", password = "pw"),
            needsAuthUserPass = true,
            dynamic = challenge,
        )
        assertNull(
            OpenVpnAuth.storedProfile(
                profile(username = "alice", password = "pw"),
                plan,
                OpenVpnAuth.PromptResult(response = "123456"),
            ),
        )
    }

    @Test
    fun keyPassphraseErrorDetection() {
        assertTrue(
            OpenVpnAuth.isKeyPassphraseError(
                "Missing or incorrect private key password",
            ),
        )
        assertTrue(
            OpenVpnAuth.isKeyPassphraseError("bad decrypt"),
        )
        assertFalse(
            OpenVpnAuth.isKeyPassphraseError("AUTH_FAILED"),
        )
        assertFalse(OpenVpnAuth.isKeyPassphraseError(null))
    }
}
