package com.trigco.nitrogen

import com.trigco.nitrogen.core.UpdateInfo
import com.trigco.nitrogen.core.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    private val ciJson = """
        {
          "version": "0.8.8",
          "notes": "CI build\nsecond line",
          "assets": {
            "arm64-v8a": {
              "name": "nitrogen-tunnel-v0.8.8-arm64-debug-signed.apk",
              "url": "https://github.com/trigco/nitrogen-tunnel/releases/download/ci-latest/nitrogen-tunnel-v0.8.8-arm64-debug-signed.apk",
              "size": 6635520,
              "sha256": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
              "versionCode": 192
            },
            "armeabi-v7a": {
              "name": "nitrogen-tunnel-v0.8.8-arm32-debug-signed.apk",
              "url": "https://github.com/trigco/nitrogen-tunnel/releases/download/ci-latest/nitrogen-tunnel-v0.8.8-arm32-debug-signed.apk",
              "size": 5242880,
              "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
              "versionCode": 191
            }
          }
        }
    """.trimIndent()

    @Test
    fun ciParseSelectsArm64First() {
        val info = Updater.parseCiUpdateJson(
            ciJson,
            listOf("arm64-v8a", "armeabi-v7a", "armeabi"),
        )
        assertNotNull(info)
        info!!
        assertEquals(Updater.CHANNEL_CI, info.channel)
        assertEquals("0.8.8", info.version)
        assertEquals(192, info.versionCode)
        val asset = info.asset
        assertNotNull(asset)
        asset!!
        assertEquals("arm64-v8a", asset.abi)
        assertEquals("nitrogen-tunnel-v0.8.8-arm64-debug-signed.apk", asset.name)
        assertEquals(6635520L, asset.sizeBytes)
        // Published hash is normalized to lowercase.
        assertEquals("a".repeat(64), asset.sha256)
        assertTrue(asset.downloadUrl.endsWith("arm64-debug-signed.apk"))
        assertTrue(info.notes.contains("second line"))
    }

    @Test
    fun ciParseSelectsArm32On32BitDevice() {
        val info = Updater.parseCiUpdateJson(ciJson, listOf("armeabi-v7a", "armeabi"))
        assertNotNull(info)
        info!!
        assertEquals(191, info.versionCode)
        assertEquals("armeabi-v7a", info.asset?.abi)
        assertEquals("b".repeat(64), info.asset?.sha256)
    }

    @Test
    fun ciParseUnsupportedAbiHasNoAsset() {
        val info = Updater.parseCiUpdateJson(ciJson, listOf("x86_64", "x86"))
        assertNotNull(info)
        info!!
        assertNull(info.asset)
        assertTrue(info.notes.contains("x86_64"))
        // Still reports the newest published code for comparisons.
        assertEquals(192, info.versionCode)
    }

    @Test
    fun ciParseRejectsGarbage() {
        assertNull(Updater.parseCiUpdateJson("not json", listOf("arm64-v8a")))
        assertNull(Updater.parseCiUpdateJson("""{"notes":"x"}""", listOf("arm64-v8a")))
        assertNull(Updater.parseCiUpdateJson("", listOf("arm64-v8a")))
    }

    @Test
    fun cdnParseKeepsProductionChannel() {
        val info = Updater.parseCdnJson(
            """{"version":"0.8.3","url":"https://apk.nitrogen.bond/nitrogen-0.8.3.apk",""" +
                """"notes":"stable","size":6291456}""",
        )
        assertNotNull(info)
        info!!
        assertEquals(Updater.CHANNEL_PRODUCTION, info.channel)
        assertEquals("0.8.3", info.version)
        assertEquals(0, info.versionCode)
        assertEquals("nitrogen-0.8.3.apk", info.asset?.name)
        assertEquals("", info.asset?.sha256)
        assertNull(Updater.parseCdnJson("""{"version":"0.8.3"}"""))
    }

    @Test
    fun perAbiVersionCodesCompare() {
        val arm64 = Updater.parseCiUpdateJson(ciJson, listOf("arm64-v8a"))!!
        val arm32 = Updater.parseCiUpdateJson(ciJson, listOf("armeabi-v7a"))!!
        // Both per-ABI codes are newer than the old single code 18.
        assertTrue(Updater.isNewer(arm64, "0.8.7", 18))
        assertTrue(Updater.isNewer(arm32, "0.8.7", 18))
        // Neither is newer than a later build (e.g. code 201).
        assertFalse(Updater.isNewer(arm64, "0.8.9", 201))
        assertFalse(Updater.isNewer(arm32, "0.8.9", 201))
        // Same build already installed: not an update.
        assertFalse(Updater.isNewer(arm64, "0.8.8", 192))
        assertFalse(Updater.isNewer(arm32, "0.8.8", 191))
    }

    @Test
    fun newerOfPicksNewerChannelAndPrefersProductionOnTie() {
        fun info(version: String, code: Int, channel: String) = UpdateInfo(
            tagName = "v$version", version = version, versionCode = code,
            releaseName = "", notes = "", htmlUrl = "", asset = null,
            channel = channel,
        )
        val production = info("0.8.3", 0, Updater.CHANNEL_PRODUCTION)
        val ci = info("0.8.8", 192, Updater.CHANNEL_CI)
        // Production has no versionCode: version name decides.
        assertEquals(ci, Updater.newerOf(production, ci))
        assertEquals(ci, Updater.newerOf(ci, production))
        // Both have codes: code decides even against the version name.
        val newerProduction = info("0.8.9", 202, Updater.CHANNEL_PRODUCTION)
        assertEquals(newerProduction, Updater.newerOf(newerProduction, ci))
        // Tie: production wins regardless of argument order.
        val tieProduction = info("0.8.8", 192, Updater.CHANNEL_PRODUCTION)
        assertEquals(tieProduction, Updater.newerOf(tieProduction, ci))
        assertEquals(tieProduction, Updater.newerOf(ci, tieProduction))
    }

    @Test
    fun sha256Helpers() {
        // Well-known SHA-256 of "abc".
        val expected =
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(expected, Updater.sha256Hex("abc".toByteArray()))
        assertTrue(Updater.sha256Matches(expected, expected.uppercase()))
        assertFalse(Updater.sha256Matches(expected, "0".repeat(64)))
        assertFalse(Updater.sha256Matches(expected, ""))
    }
}
