package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnErrorStage
import com.trigco.nitrogen.core.OpenVpnErrors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenVpnErrorTest {

    private fun stage(vararg raw: String) =
        OpenVpnErrors.classify(*raw).stage

    @Test
    fun certMissingNamed() {
        assertEquals(
            OpenVpnErrorStage.CERT_MISSING,
            stage("Cannot load certificate file ca.crt"),
        )
        assertEquals(
            OpenVpnErrorStage.CERT_MISSING,
            stage("EVENT: CERT_MISSING"),
        )
    }

    @Test
    fun passphraseWrongBeatsGenericAuth() {
        assertEquals(
            OpenVpnErrorStage.KEY_PASSPHRASE_WRONG,
            stage(
                "AUTH_FAILED",
                "PKCS12 MAC verify failure - invalid password",
            ),
        )
        assertEquals(
            OpenVpnErrorStage.KEY_PASSPHRASE_WRONG,
            stage("error:0308010C:digital envelope routines::bad decrypt"),
        )
    }

    @Test
    fun otpNeededBeatsAuthFailed() {
        assertEquals(
            OpenVpnErrorStage.OTP_REQUIRED,
            stage(
                "AUTH_FAILED",
                "AUTH: Received control message: AUTH_FAILED," +
                    "CRV1:R,E:abc:Enter one-time code",
            ),
        )
        assertEquals(
            OpenVpnErrorStage.OTP_REQUIRED,
            stage("dynamic challenge required"),
        )
    }

    @Test
    fun tlsCryptMismatchNamed() {
        assertEquals(
            OpenVpnErrorStage.TLS_CRYPT_MISMATCH,
            stage("Authenticate/Decrypt packet error: packet HMAC authentication failed"),
        )
        val info = OpenVpnErrors.classify("tls-crypt unwrap error")
        assertEquals(OpenVpnErrorStage.TLS_CRYPT_MISMATCH, info.stage)
        assertEquals("tls-crypt", info.detail)
    }

    @Test
    fun cipherUnsupportedNamedWithSafeDetail() {
        val info = OpenVpnErrors.classify(
            "Unsupported cipher in --data-ciphers: BF-CBC",
        )
        assertEquals(OpenVpnErrorStage.CIPHER_UNSUPPORTED, info.stage)
        assertEquals("BF-CBC", info.detail)
    }

    @Test
    fun remoteCertTlsNamed() {
        assertEquals(
            OpenVpnErrorStage.REMOTE_CERT_TLS,
            stage("VERIFY KU ERROR: expected server certificate"),
        )
        val info = OpenVpnErrors.classify(
            "remote-cert-tls server check failed",
        )
        assertEquals(OpenVpnErrorStage.REMOTE_CERT_TLS, info.stage)
        assertEquals("remote-cert-tls", info.detail)
    }

    @Test
    fun plainAuthTimeoutNetworkUnknown() {
        assertEquals(
            OpenVpnErrorStage.AUTH_REJECTED, stage("AUTH_FAILED"),
        )
        assertEquals(
            OpenVpnErrorStage.TIMEOUT,
            stage("TLS key negotiation failed to occur within 60 seconds"),
        )
        assertEquals(
            OpenVpnErrorStage.NETWORK_UNREACHABLE,
            stage("Network is unreachable"),
        )
        assertEquals(
            OpenVpnErrorStage.UNKNOWN, stage("something odd"),
        )
    }

    @Test
    fun pureVirtualPauseCrashIsTimeout() {
        // Edermen v0.8.83: missing pause_on_connection_timeout
        // override threw this raw text onto Home.
        val info = OpenVpnErrors.classify(
            "Attempted to invoke pure virtual method " +
                "openvpn::ClientAPI::OpenVPNClient::" +
                "pause_on_connection_timeout()",
        )
        assertEquals(OpenVpnErrorStage.TIMEOUT, info.stage)
        assertFalse(info.statusLine.contains("pure virtual"))
    }

    @Test
    fun everyStageHasBanglaAndEnglish() {
        for (s in OpenVpnErrorStage.entries) {
            assertTrue(s.code, s.titleBn.any { it in '\u0980'..'\u09FF' })
            assertTrue(s.code, s.bodyBn.any { it in '\u0980'..'\u09FF' })
            assertTrue(s.code, s.actionBn.any { it in '\u0980'..'\u09FF' })
            assertTrue(s.code, s.titleEn.isNotBlank())
            assertTrue(s.code, s.bodyEn.isNotBlank())
            assertTrue(s.code, s.actionEn.isNotBlank())
        }
    }

    @Test
    fun noSecretInStatusOrLogLine() {
        val secret = "hunter2-secret"
        val info = OpenVpnErrors.classify(
            "AUTH_FAILED password=$secret host vpn.example.com",
        )
        assertFalse(info.statusLine.contains(secret))
        assertFalse(info.logLine.contains(secret))
        assertFalse(info.logLine.contains("vpn.example.com"))
    }

    @Test
    fun redactStripsSecretsPemAndBlobs() {
        val out = OpenVpnErrors.redact(
            "login password=hunter2-secret otp=123456 " +
                "-----BEGIN PRIVATE KEY-----\nABCDEF\n" +
                "-----END PRIVATE KEY----- " +
                "key " + "A".repeat(64) +
                " https://user:passw0rd@host.example/x",
            listOf("hunter2-secret"),
        )
        assertFalse(out.contains("hunter2-secret"))
        assertFalse(out.contains("123456"))
        assertFalse(out.contains("ABCDEF"))
        assertFalse(out.contains("A".repeat(64)))
        assertFalse(out.contains("passw0rd"))
    }
}
