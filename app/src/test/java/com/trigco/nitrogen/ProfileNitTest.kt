package com.trigco.nitrogen

import com.trigco.nitrogen.core.EngineDiagnostics
import com.trigco.nitrogen.core.SessionStatus
import com.trigco.nitrogen.core.UpdateInfo
import com.trigco.nitrogen.core.Updater
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProfileNitTest {
    private val profile = TunnelProfile(
        name = "Test \"quoted\" profile",
        domain = "v.example.bond",
        publicKey = "a".repeat(64),
        resolver = "8.8.8.8",
        resolvers = listOf(
            ResolverEntry("Google", "8.8.8.8"),
            ResolverEntry("Mine", "203.0.113.53", custom = true),
        ),
        selectedResolvers = setOf("8.8.8.8", "203.0.113.53"),
        transport = Transport.TCP,
        mode = TunnelMode.SOCKS,
        recordTypes = setOf("TXT", "HTTPS"),
        favoriteRecordTypes = setOf("TXT"),
        mtu = 1232,
    )

    @Test
    fun plainRoundTrip() {
        val bytes = ProfileNit.encode(profile, locked = false)
        assertEquals(ProfileNit.Kind.PLAIN, ProfileNit.peekKind(bytes))
        // Plain is readable JSON.
        assertTrue(bytes.toString(Charsets.UTF_8).contains("v.example.bond"))
        val decoded = ProfileNit.decode(bytes)
        assertFalse(decoded.locked)
        assertEquals(profile, decoded)
    }

    @Test
    fun lockedAppKeyRoundTripHidesInfo() {
        val bytes = ProfileNit.encode(profile, locked = true)
        assertEquals(ProfileNit.Kind.LOCKED_APPKEY, ProfileNit.peekKind(bytes))
        val text = bytes.toString(Charsets.UTF_8)
        assertFalse(text.contains("v.example.bond"))
        assertFalse(text.contains("203.0.113.53"))
        assertFalse(text.contains("Test"))
        val decoded = ProfileNit.decode(bytes)
        assertTrue(decoded.locked)
        assertEquals("Locked profile", decoded.name)
        // Everything needed to connect survives.
        assertEquals(profile.domain, decoded.domain)
        assertEquals(profile.publicKey, decoded.publicKey)
        assertEquals(profile.resolvers, decoded.resolvers)
        assertEquals(profile.selectedResolvers, decoded.selectedResolvers)
        assertEquals(profile.recordTypes, decoded.recordTypes)
        assertEquals(profile.transport, decoded.transport)
        assertEquals(profile.mode, decoded.mode)
        assertEquals(profile.mtu, decoded.mtu)
    }

    @Test
    fun lockedPasswordRoundTrip() {
        val bytes = ProfileNit.encode(profile, locked = true, password = "s3cret pass")
        assertEquals(ProfileNit.Kind.LOCKED_PASSWORD, ProfileNit.peekKind(bytes))
        assertFalse(bytes.toString(Charsets.UTF_8).contains("v.example.bond"))
        val decoded = ProfileNit.decode(bytes, password = "s3cret pass")
        assertTrue(decoded.locked)
        assertEquals(profile.domain, decoded.domain)
        assertEquals(profile.recordTypes, decoded.recordTypes)
    }

    @Test
    fun lockedPasswordRequiresPassword() {
        val bytes = ProfileNit.encode(profile, locked = true, password = "pw123456")
        try {
            ProfileNit.decode(bytes)
            fail("expected PasswordRequiredException")
        } catch (_: ProfileNit.PasswordRequiredException) {
            // expected
        }
    }

    @Test
    fun wrongPasswordRejected() {
        val bytes = ProfileNit.encode(profile, locked = true, password = "right-password")
        try {
            ProfileNit.decode(bytes, password = "wrong-password")
            fail("expected WrongPasswordException")
        } catch (_: ProfileNit.WrongPasswordException) {
            // expected: GCM authentication failure
        }
    }

    @Test
    fun tamperedLockedFileRejected() {
        val bytes = ProfileNit.encode(profile, locked = true)
        // Binary v4: flip a ciphertext byte (last byte = GCM tag).
        val tampered = bytes.copyOf()
        tampered[tampered.lastIndex] =
            (tampered[tampered.lastIndex].toInt() xor 1).toByte()
        try {
            ProfileNit.decode(tampered)
            fail("expected NitException for tampered ciphertext")
        } catch (_: ProfileNit.NitException) {
            // expected
        }
        // Flipping a header/padding byte also fails: the whole
        // prefix is GCM additional authenticated data.
        val headerTampered = bytes.copyOf()
        headerTampered[10] = (headerTampered[10].toInt() xor 1).toByte()
        try {
            ProfileNit.decode(headerTampered)
            fail("expected rejection for tampered header")
        } catch (_: Exception) {
            // NitException (AAD) — either way a rejection
        }
    }

    @Test
    fun lockedProfileCannotExportPlainButCanReExportLocked() {
        val locked = ProfileNit.decode(ProfileNit.encode(profile, locked = true))
        try {
            ProfileNit.encode(locked, locked = false)
            fail("plain export of locked profile must be refused")
        } catch (_: ProfileNit.NitException) {
            // expected
        }
        // Locked re-export (app-key and password) is allowed.
        val again = ProfileNit.decode(ProfileNit.encode(locked, locked = true))
        assertTrue(again.locked)
        assertEquals(profile.domain, again.domain)
        val withPw = ProfileNit.decode(
            ProfileNit.encode(locked, locked = true, password = "new-pw"),
            password = "new-pw",
        )
        assertTrue(withPw.locked)
    }

    @Test
    fun noteAndExpiryRoundTripLocked() {
        val expiry = System.currentTimeMillis() + 86_400_000L
        val bytes = ProfileNit.encode(
            profile, locked = true,
            note = "<b>Hello</b>", expiresAtEpochMs = expiry,
        )
        val meta = ProfileNit.peekMeta(bytes)
        assertEquals("<b>Hello</b>", meta.note)
        assertEquals(expiry, meta.expiresAtEpochMs)
        val decoded = ProfileNit.decode(bytes)
        assertTrue(decoded.locked)
        assertEquals("<b>Hello</b>", decoded.note)
        assertEquals(expiry, decoded.expiresAtEpochMs)
        assertFalse(bytes.toString(Charsets.UTF_8).contains("v.example.bond"))
    }

    @Test
    fun expiredProfileRefusedWithNote() {
        val bytes = ProfileNit.encode(
            profile, locked = false, note = "bye",
            expiresAtEpochMs = System.currentTimeMillis() - 1000,
        )
        try {
            ProfileNit.decode(bytes)
            fail("expected ExpiredException")
        } catch (e: ProfileNit.ExpiredException) {
            assertEquals("bye", e.note)
        }
    }

    @Test
    fun garbageRejected() {
        try {
            ProfileNit.decode("hello".toByteArray())
            fail("expected NitException")
        } catch (_: ProfileNit.NitException) {
            // expected
        }
    }

    @Test
    fun versionCompare() {
        assertTrue(Updater.isNewer("0.8.7", "0.8.6"))
        assertTrue(Updater.isNewer("v0.9.0", "0.8.6"))
        assertTrue(Updater.isNewer("0.8.10", "0.8.9"))
        assertFalse(Updater.isNewer("0.8.6", "0.8.6"))
        assertFalse(Updater.isNewer("0.8.3", "0.8.6"))
        // versionCode wins when present.
        val info = UpdateInfo(
            tagName = "v0.8.6", version = "0.8.6", versionCode = 18,
            releaseName = "", notes = "", htmlUrl = "", asset = null,
        )
        assertTrue(Updater.isNewer(info, "0.8.6", 17))
        assertFalse(Updater.isNewer(info, "0.8.6", 18))
    }

    @Test
    fun sessionStatusParse() {
        val sessions = SessionStatus.parse(
            "Connected · UDP · 2 session(s): TXT via 8.8.8.8 MTU1400, " +
                "NULL via 1.1.1.1 MTU512",
        )
        assertEquals(2, sessions.size)
        assertEquals("TXT", sessions[0].recordType)
        assertEquals("8.8.8.8", sessions[0].resolver)
        assertEquals(1400, sessions[0].mtu)
        assertEquals("NULL", sessions[1].recordType)
        assertEquals(512, sessions[1].mtu)
        assertTrue(SessionStatus.parse("Disconnected").isEmpty())
    }

    @Test
    fun diagnosticsParse() {
        val sessions = EngineDiagnostics.parseSessions(
            """{"v":1,"sessions":[{"record":"TXT","resolvers":["8.8.8.8"],
            "mtu":1000,"latencyMs":120,"throughputBps":450000,
            "bytesUp":10,"bytesDown":20,"pipes":[{"name":"8.8.8.8:53",
            "healthy":false,"reason":"truncated","downBps":0,"queries":9,
            "emptyResponses":1,"truncatedResponses":3,"errorResponses":0,
            "maxResponseBytes":512}]}]}""",
        )
        assertEquals(1, sessions.size)
        assertEquals("TXT", sessions[0].record)
        assertEquals(1000, sessions[0].mtu)
        assertEquals(120L, sessions[0].latencyMs)
        assertEquals(1, sessions[0].pipes.size)
        assertFalse(sessions[0].pipes[0].healthy)
        assertEquals("truncated", sessions[0].pipes[0].reason)
        assertTrue(EngineDiagnostics.parseSessions("{\"v\":1,\"sessions\":[]}").isEmpty())
        assertTrue(EngineDiagnostics.parseSessions("garbage").isEmpty())
        assertEquals("450 KB/s", EngineDiagnostics.formatRate(450_000))
    }

    @Test
    fun serverLockedRoundtrip() {
        val key = ByteArray(32) { it.toByte() }
        val bytes = ProfileNit.encodeServer(profile, "np_test1234567890", key,
            note = "hello", expiresAtEpochMs = 0)
        val text = bytes.toString(Charsets.UTF_8)
        assertFalse(text.contains("v.example.bond"))
        assertEquals(ProfileNit.Kind.LOCKED_SERVER, ProfileNit.peekKind(bytes))
        try {
            ProfileNit.decode(bytes)
            throw AssertionError("decode without key must refuse")
        } catch (e: ProfileNit.ServerKeyRequiredException) {
            assertEquals("np_test1234567890", e.profileId)
        }
        val decoded = ProfileNit.decodeServer(bytes, key)
        assertTrue(decoded.locked)
        assertEquals("np_test1234567890", decoded.serverProfileId)
        assertEquals("hello", decoded.note)
        try {
            ProfileNit.decodeServer(bytes, ByteArray(32) { 9 })
            throw AssertionError("wrong key must refuse")
        } catch (_: ProfileNit.NitException) {
        }
    }

    @Test
    fun sanitizeExportFileName() {
        val fb = "nitrogen-profile.nit"
        assertEquals("my-profile.nit",
            ProfileNit.sanitizeExportFileName("my-profile", fb))
        assertEquals("my-profile.nit",
            ProfileNit.sanitizeExportFileName("my-profile.NIT", fb))
        assertEquals("evil.nit",
            ProfileNit.sanitizeExportFileName("../../evil", fb))
        assertEquals("b-c.nit",
            ProfileNit.sanitizeExportFileName("a/b:c", fb))
        assertEquals(fb, ProfileNit.sanitizeExportFileName("", fb))
        assertEquals(fb, ProfileNit.sanitizeExportFileName("  .nit ", fb))
        // Bangla names are kept.
        assertEquals("আমার-প্রোফাইল.nit",
            ProfileNit.sanitizeExportFileName("আমার-প্রোফাইল", fb))
    }

    @Test
    fun customFileNameRoundTrip() {
        // v0.8.20: validity is content-only. Any custom name —
        // Bangla, spaces, no extension, double extension, or a
        // messenger-renamed numeric name — imports identically.
        val names = listOf(
            "আমার প্রোফাইল.nit", "my custom name", "profile.nit.txt",
            "5_6129747118346216227.nit", "no-extension",
        )
        for (locked in listOf(false, true)) {
            val bytes = ProfileNit.encode(profile, locked = locked)
            for (name in names) {
                val file = java.io.File.createTempFile("nit-test", ".bin")
                try {
                    val renamed = java.io.File(file.parent, name)
                    renamed.writeBytes(bytes)
                    val read = renamed.readBytes()
                    assertTrue(name, ProfileNit.isNitBytes(read))
                    assertEquals(name, locked,
                        ProfileNit.decode(read).locked)
                    renamed.delete()
                } finally {
                    file.delete()
                }
            }
        }
        assertFalse(ProfileNit.isNitBytes("hello".toByteArray()))
        assertFalse(ProfileNit.isNitBytes(ByteArray(0)))
    }

    @Test
    fun peekMetaForImportSheet() {
        val expiry = System.currentTimeMillis() + 86_400_000L
        val bytes = ProfileNit.encode(
            profile, locked = true, password = "secret",
            note = "হ্যালো", expiresAtEpochMs = expiry,
        )
        val meta = ProfileNit.peekMeta(bytes)
        assertEquals(ProfileNit.Kind.LOCKED_PASSWORD, meta.kind)
        assertEquals("হ্যালো", meta.note)
        assertEquals(expiry, meta.expiresAtEpochMs)
    }
}
