package com.trigco.nitrogen

import com.trigco.nitrogen.data.ExportDuration
import com.trigco.nitrogen.data.Hwid
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.PresetGrid
import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** v0.8.14: binary locked .nit, HWID binding, export duration, grid math. */
class BinaryNitTest {
    private val profile = TunnelProfile(
        name = "Secret profile",
        domain = "v.example.bond",
        publicKey = "a".repeat(64),
        resolver = "8.8.8.8",
        resolvers = listOf(ResolverEntry("Google", "8.8.8.8")),
        selectedResolvers = setOf("8.8.8.8"),
        transport = Transport.UDP,
        mode = TunnelMode.VPN,
        recordTypes = setOf("TXT"),
        mtu = 0,
    )
    private val hwidA = Hwid.derive("android-id-device-a")
    private val hwidB = Hwid.derive("android-id-device-b")

    @Test
    fun binaryLockedIsOpaqueAndRoundTrips() {
        val expiry = System.currentTimeMillis() + ExportDuration.HOUR_MS
        val bytes = ProfileNit.encode(
            profile, locked = true,
            note = "hello receiver", expiresAtEpochMs = expiry,
        )
        // Binary, not JSON: no readable field names / cipher labels /
        // domain / note text anywhere in the file.
        assertFalse(bytes.first() == '{'.code.toByte())
        val asText = bytes.toString(Charsets.ISO_8859_1)
        for (leak in listOf(
            "cipher", "kdf", "salt", "ciphertext", "locked-appkey",
            "AES-256-GCM", "PBKDF2", "v.example.bond", "hello receiver",
            "expiresAtEpochMs", "note", "formatVersion",
        )) {
            assertFalse("leaks '$leak'", asText.contains(leak))
        }
        // Randomized padding: two exports differ in size or bytes.
        val again = ProfileNit.encode(
            profile, locked = true,
            note = "hello receiver", expiresAtEpochMs = expiry,
        )
        assertFalse(bytes.contentEquals(again))
        val meta = ProfileNit.peekMeta(bytes)
        assertEquals(ProfileNit.Kind.LOCKED_APPKEY, meta.kind)
        assertEquals("hello receiver", meta.note)
        assertEquals(expiry, meta.expiresAtEpochMs)
        val decoded = ProfileNit.decode(bytes)
        assertTrue(decoded.locked)
        assertEquals(profile.domain, decoded.domain)
        assertEquals("hello receiver", decoded.note)
        assertEquals(expiry, decoded.expiresAtEpochMs)
    }

    @Test
    fun binaryPasswordAndServerRoundTrip() {
        val pw = ProfileNit.encode(profile, locked = true, password = "pw-123456")
        assertEquals(ProfileNit.Kind.LOCKED_PASSWORD, ProfileNit.peekKind(pw))
        try {
            ProfileNit.decode(pw)
            fail("password must be required")
        } catch (_: ProfileNit.PasswordRequiredException) {
        }
        try {
            ProfileNit.decode(pw, password = "wrong")
            fail("wrong password must be rejected")
        } catch (_: ProfileNit.WrongPasswordException) {
        }
        assertEquals(
            profile.domain,
            ProfileNit.decode(pw, password = "pw-123456").domain,
        )
        val key = ByteArray(32) { it.toByte() }
        val server = ProfileNit.encodeServer(
            profile, "np_test1234567890", key, note = "srv",
        )
        assertEquals(ProfileNit.Kind.LOCKED_SERVER, ProfileNit.peekKind(server))
        assertFalse(
            server.toString(Charsets.ISO_8859_1).contains("np_test1234567890"),
        )
        try {
            ProfileNit.decode(server)
            fail("server file must need the key service")
        } catch (e: ProfileNit.ServerKeyRequiredException) {
            assertEquals("np_test1234567890", e.profileId)
            assertEquals("srv", e.note)
        }
        val decoded = ProfileNit.decodeServer(server, key)
        assertTrue(decoded.locked)
        assertEquals("np_test1234567890", decoded.serverProfileId)
    }

    @Test
    fun legacyJsonV1AndV3StillImport() {
        val v1 = ProfileNit.decode(LEGACY_V1.toByteArray(Charsets.UTF_8))
        assertTrue(v1.locked)
        assertEquals("v.example.bond", v1.domain)
        val v3 = ProfileNit.decode(LEGACY_V3.toByteArray(Charsets.UTF_8))
        assertTrue(v3.locked)
        assertEquals("legacy note", v3.note)
        assertEquals(4102444800000L, v3.expiresAtEpochMs)
        val v3pw = ProfileNit.decode(
            LEGACY_V3_PASSWORD.toByteArray(Charsets.UTF_8),
            password = "legacy-pw",
        )
        assertEquals("v.example.bond", v3pw.domain)
        val v3server = ProfileNit.decodeServer(
            LEGACY_V3_SERVER.toByteArray(Charsets.UTF_8),
            ByteArray(32) { it.toByte() },
        )
        assertEquals("np_legacytest12345", v3server.serverProfileId)
    }

    @Test
    fun hwidDerivationAndFormatting() {
        assertEquals(32, hwidA.length)
        assertEquals(hwidA, Hwid.derive("android-id-device-a"))
        assertFalse(hwidA == hwidB)
        val formatted = Hwid.format(hwidA)
        assertEquals(39, formatted.length) // 32 hex + 7 dashes
        assertEquals(hwidA, Hwid.normalize(formatted))
        assertEquals(hwidA, Hwid.normalize(formatted.lowercase()))
        assertEquals(hwidA, Hwid.normalize("  $formatted  "))
        assertEquals("", Hwid.normalize(""))
        assertEquals(null, Hwid.normalize("not-a-hwid"))
        assertEquals(null, Hwid.normalize("ABCD"))
        assertTrue(Hwid.matches("", hwidB))
        assertTrue(Hwid.matches(hwidA, formatted))
        assertFalse(Hwid.matches(hwidA, hwidB))
    }

    @Test
    fun hwidBindingEnforcedPlainLockedPasswordServer() {
        // Plain
        val plain = ProfileNit.encode(
            profile, locked = false, boundHwid = Hwid.format(hwidA),
        )
        assertEquals(hwidA, ProfileNit.decode(plain, deviceHwid = hwidA).boundHwid)
        try {
            ProfileNit.decode(plain, deviceHwid = hwidB)
            fail("plain HWID mismatch must refuse")
        } catch (_: ProfileNit.HwidMismatchException) {
        }
        // Locked (app-key): mismatch refuses before decrypt.
        val locked = ProfileNit.encode(
            profile, locked = true, boundHwid = hwidA,
        )
        assertEquals(hwidA, ProfileNit.peekMeta(locked).boundHwid)
        assertEquals(
            profile.domain,
            ProfileNit.decode(locked, deviceHwid = hwidA).domain,
        )
        try {
            ProfileNit.decode(locked, deviceHwid = hwidB)
            fail("locked HWID mismatch must refuse")
        } catch (_: ProfileNit.HwidMismatchException) {
        }
        // Password
        val pw = ProfileNit.encode(
            profile, locked = true, password = "pw-123456", boundHwid = hwidA,
        )
        try {
            ProfileNit.decode(pw, password = "pw-123456", deviceHwid = hwidB)
            fail("password HWID mismatch must refuse")
        } catch (_: ProfileNit.HwidMismatchException) {
        }
        // Server
        val key = ByteArray(32) { it.toByte() }
        val server = ProfileNit.encodeServer(
            profile, "np_test1234567890", key, boundHwid = hwidA,
        )
        try {
            ProfileNit.decode(server, deviceHwid = hwidB)
            fail("server HWID mismatch must refuse at import")
        } catch (_: ProfileNit.HwidMismatchException) {
        }
        try {
            ProfileNit.decodeServer(server, key, deviceHwid = hwidB)
            fail("server HWID mismatch must refuse at decrypt")
        } catch (_: ProfileNit.HwidMismatchException) {
        }
        assertEquals(
            hwidA,
            ProfileNit.decodeServer(server, key, deviceHwid = hwidA).boundHwid,
        )
        // Invalid HWID at export is refused, not silently dropped.
        try {
            ProfileNit.encode(profile, locked = true, boundHwid = "xyz")
            fail("invalid HWID must refuse export")
        } catch (_: ProfileNit.NitException) {
        }
    }

    @Test
    fun exportDurationPresetsAndCustom() {
        val now = 1_700_000_000_000L
        assertEquals(0L, ExportDuration.expiryMs(now, 0L))
        assertEquals(
            now + ExportDuration.HOUR_MS,
            ExportDuration.expiryMs(now, ExportDuration.presets[1].durationMs),
        )
        assertEquals(
            listOf("Never", "1 hour", "6 hours", "1 day", "7 days", "30 days"),
            ExportDuration.presets.map { it.label },
        )
        val custom = ExportDuration.customMs(days = 2, hours = 3, minutes = 15)
        assertEquals(
            2 * ExportDuration.DAY_MS + 3 * ExportDuration.HOUR_MS +
                15 * ExportDuration.MINUTE_MS,
            custom,
        )
        assertEquals("2 days 3 hours 15 min", ExportDuration.label(custom))
        assertEquals("1 hour", ExportDuration.label(ExportDuration.HOUR_MS))
        assertEquals("Never", ExportDuration.label(0L))
        // Clamps: 25h -> 23h, 90m -> 59m.
        assertEquals(
            ExportDuration.customMs(0, 23, 59),
            ExportDuration.customMs(0, 25, 90),
        )
        // Exact timestamp lands in the file.
        val bytes = ProfileNit.encode(
            profile, locked = true,
            expiresAtEpochMs = ExportDuration.expiryMs(now, custom),
        )
        assertEquals(now + custom, ProfileNit.peekMeta(bytes).expiresAtEpochMs)
    }

    @Test
    fun presetGridMathAt360dp() {
        // 360dp screen - 40dp page padding - 40dp card padding.
        val contentDp = 360f - 40f - 40f
        val columns = PresetGrid.columnsForWidthDp(contentDp)
        assertEquals(2, columns)
        val card = PresetGrid.cardWidthDp(contentDp, columns)
        assertEquals(135f, card, 0.01f)
        // Full width: cards + gap == content, no right gap.
        assertEquals(contentDp, card * columns + 10f * (columns - 1), 0.01f)
        assertEquals(3, PresetGrid.columnsForWidthDp(600f))
        assertEquals(1, PresetGrid.columnsForWidthDp(200f))
        assertEquals(2, PresetGrid.columnsForWidthDp(280f))
    }

    private companion object {
        // Legacy JSON fixtures generated with the pre-v0.8.14 format
        // (v1 app-key, v3 app-key/password/server), domain
        // v.example.bond, password "legacy-pw", server key 0..31.
        const val LEGACY_V1 = """{"format": "nitrogen-profile", "formatVersion": 1, "kind": "locked-appkey", "cipher": "AES-256-GCM", "iv": "AAECAwQFBgcICQoL", "ciphertext": "QJRm9+JMqXtyIDDu2P+qsg+XPzGdxL5jdrPkpvrFfGZNJ/uEX5n1uCJGO7+iXKpYYGsaeN6q2obXnBRcdOqXCTAmxKD0kEiCB2QGQ7q+2D9g1Ksq7m9FXXpniK7ngW/zJotauLQ3ge8fHR++uytWcsl6briGwZZQGKTiv/qbCOATmySU9XpnSQkYmIJ2C6i+6itxMkGIYfb8V6LKzDgBiTSTPXnA8fLdc/ax1OrRpl8HYblDoHobLjsib0tXV4aRUdZBsh5iF3tHes2Nk/iYd+r9cHxL+bBo2AKIlpUjJHWWgdDSC2yNKTpbyXVtlCFB1SoiKeOX57FWXLdKYSBnsyf0+8oiiEXnOaBqtIj9NMznV5vGlqjYqhs3P7vdJRXf50l8qg9Ey//2oK0ytaU4J0wkhOndjSotJ4rm7J0IOmYrY68lvVNaNPhz2b9LK3GCvBOKUeeMJ2vQtvMtkM0LR04BWKA4GAt974HvOtH6MSorTeKpXFdBMp8Jw2wrW/v25I4="}"""
        const val LEGACY_V3 = """{"format": "nitrogen-profile", "formatVersion": 3, "kind": "locked-appkey", "cipher": "AES-256-GCM", "kdf": "PBKDF2WithHmacSHA256", "kdfIterations": 10000, "salt": "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=", "note": "legacy note", "expiresAtEpochMs": 4102444800000, "iv": "AAECAwQFBgcICQoL", "ciphertext": "pQD9whg6svOvuQRXwwwei4pyWIsmOAN5B4tRhh6HkxZ9qOGdVvExzLjuDujhsvfIzmT6WoRF3tnatEIQf1Fvna8Zqd0DvF9BriFf25B7GN+haq0G4gka3p9ffWsFSD0BMlFoRHJPRiWoMqnMAWj78TrksRqr4vKoa8P8KCT0TqTbBc1vs1+QU1tgqwAn6HjXHYFifz1ndYeMGSCA7z/eTWQAMQkQXyKCHnYecvvfQabeMYXy281haXrTgCul2pSJ+UY60ww0qG9k8bF19uoDh3FNQo2/CMQObfLqu/WyT4HGEMk9a9iVV14NjfJT9dt7SluX3QJ9LsRcpIAoEyCfEoY6qvh8b9YUKKfm4Qt1FUC1ZQEMYdQdxdMu6neZz+KAgArdjFBo/GMdyLFyBmVTJaEgmiEsQhugoUcrd3U+Qxm8UW+eCFDIOhtJDVfKnYYA1hqvv1JK2i4oDgpcgqvtbzM1HhrNr6vaVVEl7du2hti6rAFNGPKfJWSgB/yUYVEX32E="}"""
        const val LEGACY_V3_PASSWORD = """{"format": "nitrogen-profile", "formatVersion": 3, "kind": "locked-password", "cipher": "AES-256-GCM", "kdf": "PBKDF2WithHmacSHA256", "kdfIterations": 10000, "salt": "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=", "note": "", "expiresAtEpochMs": 0, "iv": "AAECAwQFBgcICQoL", "ciphertext": "tC+fCc2QrLPUeFyWddH2Q2DrNGnR82u0Of7BrBUkhn6VtThGr15yEVycaOgemLE8bDe0Wf2nl8mB7pz/lbdn55kurNfjCY6SCHTML0VtnlshkD4U5Qc8cCvCXqzKeeWJQ5iwU7k4dRb6ks/h0aTQ+zqixrH8pxOO7tyaIJUUYzAFoINpGBjBGntyFESvmcRjabaP/+BDfGBPVvXRh6RnOq6MUabdHmT9V/ZuEVHyIFj0x+LhSlQo6YqVHsQ7sm+nM/aOBmy+0yw/aP4ifEWBZ7ZLgDCllOA03enP+HGeKJX8NrD6f79zzwhGYJl4QKXf+P0xiNC7B6GLILhp+TgrlyWnKifAbASHVDlppcPTq/VMltxjSgXToJFtmB6ydx6k3Ydpa4z1rtIDStZdzV4msh2Pm8bMCgZhzbNQJxHerm9D/St22CFk+8In8Y/hYD3E9om2XbPIOq93u+9+hAuhvqJaIt4ecrJZR6QYtQMslEuuwX3wZ6z7pozHaeGcRZTKw8k="}"""
        const val LEGACY_V3_SERVER = """{"format": "nitrogen-profile", "formatVersion": 3, "kind": "locked-server", "cipher": "AES-256-GCM", "profileId": "np_legacytest12345", "salt": "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=", "note": "", "expiresAtEpochMs": 0, "iv": "AAECAwQFBgcICQoL", "ciphertext": "PCC4eqiA4CGvDfLs0IoBT6/041udGjYSGl3H8zMMeNNsYMKZgaN99hCGU8/48kpUhzor6CP0mfhe9kt4eYKUj5FdpxuysEcAfTXLD47ub4lZ66gDFwIyCZyc/60Zkdjsqpk4h8UgqXv/fV/TKRRAHtsGA8qCpET7b9N1v+eVAWLNN3LkjvXzfTDPcI8F+GDgRJGQWlln9jj/fdIsgfCHj/7yvC/LuKMRwA+42POi59/5vK9R+IlJnl3x+OlJ64/RP27pj36puaQVbLWH1jK8qMMZihlIcJjLU7Pnmm1q/J8vRrfbg0RRQCEo1H7QYw9zksibTbMIp505U0Uup74283W/geDyqDwcTf0nQ+cPFii3266oorGj+SFhT30oht8obnG6HMO1q2SwBmF4Xs308cXmeTgo4qBl8UV4RPJeKputwQZa7hNa0/i9VwIwp2hAqSr7pvJ78W1rmVpEoZMthylGi7z2FQaOUMDHS9rGQBK0gE+JfbPWcUXw6PhSmy7UsYo="}"""
    }
}

/** v0.8.17: Open-With magic sniffing. */
class NitSniffTest {
    @Test fun binaryMagicAccepted() {
        val bytes = ProfileNit.encode(locked = true, profile = 
            TunnelProfile(domain = "v.example.bond", publicKey = "a".repeat(64)),
        )
        assertTrue(ProfileNit.isNitBytes(bytes))
    }
    @Test fun legacyJsonAccepted() {
        assertTrue(ProfileNit.isNitBytes(
            """{"format":"nitrogen-profile"}""".encodeToByteArray()))
    }
    @Test fun genericFilesRejected() {
        assertFalse(ProfileNit.isNitBytes("hello".encodeToByteArray()))
        assertFalse(ProfileNit.isNitBytes("""{"x":1}""".encodeToByteArray()))
        assertFalse(ProfileNit.isNitBytes(ByteArray(0)))
    }
}

/** v0.8.17: all export kinds round-trip through import decode,
 *  incl. transfer-mangled files. */
class NitRoundTripTest {
    private val profile = TunnelProfile(
        domain = "v.example.bond", publicKey = "a".repeat(64),
        resolver = "8.8.8.8",
        resolvers = listOf(ResolverEntry("Google", "8.8.8.8")),
        selectedResolvers = setOf("8.8.8.8"),
        recordTypes = setOf("TXT"),
    )
    @Test fun plainHtmlNote() {
        val bytes = ProfileNit.encode(profile, locked = false,
            note = "<b>hi</b> \"quoted\" \\ path")
        assertEquals("v.example.bond", ProfileNit.decode(bytes).domain)
    }
    @Test fun lockedAppKey() {
        val bytes = ProfileNit.encode(profile, locked = true)
        assertTrue(ProfileNit.decode(bytes).locked)
    }
    @Test fun lockedPassword() {
        val bytes = ProfileNit.encode(profile, locked = true, password = "pw1234")
        assertTrue(ProfileNit.decode(bytes, password = "pw1234").locked)
    }
    @Test fun serverLocked() {
        val key = ByteArray(32) { it.toByte() }
        val bytes = ProfileNit.encodeServer(profile, "np_test", key)
        assertTrue(ProfileNit.decodeServer(bytes, key).locked)
    }
    @Test fun mangledTransfers() {
        val locked = ProfileNit.encode(profile, locked = true)
        val prefixed = byteArrayOf(0, 1, 2) + locked
        assertTrue(ProfileNit.decode(prefixed).locked)
        val plain = ProfileNit.encode(profile, locked = false)
        val padded = "\uFEFF\n".encodeToByteArray() + plain +
            "\n\u0000".encodeToByteArray()
        assertEquals("v.example.bond", ProfileNit.decode(padded).domain)
    }
}
