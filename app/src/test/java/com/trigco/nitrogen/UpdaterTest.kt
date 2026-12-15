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

    // --- Regression: v0.8.8 offered while v0.8.8 already installed ---

    @Test
    fun sameVersionNeverOfferedOnEitherChannel() {
        // CI channel, exact installed build (arm64 192 / arm32 191).
        val ci64 = Updater.parseCiUpdateJson(ciJson, listOf("arm64-v8a"))!!
        val ci32 = Updater.parseCiUpdateJson(ciJson, listOf("armeabi-v7a"))!!
        assertFalse(Updater.isNewer(ci64, "0.8.8", 192))
        assertFalse(Updater.isNewer(ci32, "0.8.8", 191))
        // Production channel, same version with no versionCode.
        val cdnNoCode = Updater.parseCdnJson(
            """{"version":"0.8.8","url":"https://apk.nitrogen.bond/x.apk"}""",
        )!!
        assertFalse(Updater.isNewer(cdnNoCode, "0.8.8", 192))
        // Production channel, same version AND same versionCode.
        val cdnSameCode = Updater.parseCdnJson(
            """{"version":"0.8.8","versionCode":192,""" +
                """"url":"https://apk.nitrogen.bond/x.apk"}""",
        )!!
        assertFalse(Updater.isNewer(cdnSameCode, "0.8.8", 192))
        // Same versionCode is never offered even if the name is newer
        // (Android would reject it as a non-upgrade anyway).
        val sameCodeNewerName = Updater.parseCdnJson(
            """{"version":"0.8.9","versionCode":192,""" +
                """"url":"https://apk.nitrogen.bond/x.apk"}""",
        )!!
        assertFalse(Updater.isNewer(sameCodeNewerName, "0.8.8", 192))
    }

    @Test
    fun abiMismatchSameReleaseNotOffered() {
        // arm32 build installed (191) on an arm64-capable phone: the
        // arm64 asset (192) is the SAME release, not an update.
        val ci64 = Updater.parseCiUpdateJson(
            ciJson, listOf("arm64-v8a", "armeabi-v7a"),
        )!!
        assertEquals(192, ci64.versionCode)
        assertFalse(Updater.isNewer(ci64, "0.8.8", 191))
        // Unsupported ABI: no asset, never offered even when newer.
        val unsupported = Updater.parseCiUpdateJson(ciJson, listOf("x86_64"))!!
        assertNull(unsupported.asset)
        assertFalse(Updater.isNewer(unsupported, "0.8.7", 18))
    }

    @Test
    fun olderNeverOfferedNewerOffered() {
        fun info(version: String, code: Int, channel: String) = UpdateInfo(
            tagName = "v$version", version = version, versionCode = code,
            releaseName = "", notes = "", htmlUrl = "",
            asset = com.trigco.nitrogen.core.UpdateAsset("x.apk", "https://x", 1),
            channel = channel,
        )
        // Older name with a higher (cross-scheme) code: not an update.
        assertFalse(
            Updater.isNewer(info("0.8.8", 192, Updater.CHANNEL_CI), "0.8.9", 20),
        )
        // Older code, same name: not an update.
        assertFalse(
            Updater.isNewer(info("0.8.8", 191, Updater.CHANNEL_CI), "0.8.8", 192),
        )
        // Genuinely newer: name + per-ABI code (v0.8.9 arm64 = 202).
        assertTrue(
            Updater.isNewer(info("0.8.9", 202, Updater.CHANNEL_CI), "0.8.8", 192),
        )
        assertTrue(
            Updater.isNewer(info("0.8.9", 201, Updater.CHANNEL_CI), "0.8.8", 191),
        )
        // Newer name, no code published (production CDN style).
        assertTrue(
            Updater.isNewer(
                info("0.8.9", 0, Updater.CHANNEL_PRODUCTION), "0.8.8", 192,
            ),
        )
        // Same-name, same-ABI rebuild with a higher code still offered.
        assertTrue(
            Updater.isNewer(info("0.8.8", 202, Updater.CHANNEL_CI), "0.8.8", 192),
        )
    }

    @Test
    fun newerOfPrefersNewerNameOverHigherCrossSchemeCode() {
        fun info(version: String, code: Int, channel: String) = UpdateInfo(
            tagName = "v$version", version = version, versionCode = code,
            releaseName = "", notes = "", htmlUrl = "", asset = null,
            channel = channel,
        )
        // Production 0.8.9 (small/absent code) beats CI 0.8.8/192.
        val production = info("0.8.9", 20, Updater.CHANNEL_PRODUCTION)
        val ci = info("0.8.8", 192, Updater.CHANNEL_CI)
        assertEquals(production, Updater.newerOf(production, ci))
        assertEquals(production, Updater.newerOf(ci, production))
    }

    // --- Structured What's New ---

    @Test
    fun whatsNewParsedFromCiAndCdnManifests() {
        val whatsNewJson = """"whatsNew":[
            {"icon":"sparkles","title":"Motion","body":"Springy."},
            {"icon":"bug","title":"Fixes","body":"Updater fixed."},
            {"icon":"unknown-icon","title":"Mystery","body":"Normalized."},
            {"icon":"speed","title":"","body":""},
            "garbage"
          ],"""
        val ci = Updater.parseCiUpdateJson(
            """{"version":"0.8.9","notes":"plain fallback",$whatsNewJson
               "assets":{"arm64-v8a":{"name":"a.apk","url":"https://x/a.apk",
               "size":1,"sha256":"","versionCode":202}}}""",
            listOf("arm64-v8a"),
        )!!
        assertEquals(3, ci.whatsNew.size)
        assertEquals("sparkles", ci.whatsNew[0].icon)
        assertEquals("Motion", ci.whatsNew[0].title)
        assertEquals("Springy.", ci.whatsNew[0].body)
        assertEquals("bug", ci.whatsNew[1].icon)
        // Unknown icon normalized; blank/garbage entries skipped.
        assertEquals("sparkles", ci.whatsNew[2].icon)
        // Plain notes kept alongside for fallback rendering.
        assertEquals("plain fallback", ci.notes)

        val cdn = Updater.parseCdnJson(
            """{"version":"0.8.9","url":"https://apk.nitrogen.bond/x.apk",
               "notes":"plain",$whatsNewJson "size":1}""",
        )!!
        assertEquals(3, cdn.whatsNew.size)
        assertEquals("Fixes", cdn.whatsNew[1].title)
    }

    @Test
    fun whatsNewAbsentFallsBackToPlainNotes() {
        // Old-style manifests: empty list, notes untouched (UI renders
        // notes when whatsNew is empty).
        val ci = Updater.parseCiUpdateJson(ciJson, listOf("arm64-v8a"))!!
        assertTrue(ci.whatsNew.isEmpty())
        assertTrue(ci.notes.contains("second line"))
        val cdn = Updater.parseCdnJson(
            """{"version":"0.8.3","url":"https://apk.nitrogen.bond/x.apk",""" +
                """"notes":"stable","whatsNew":"not-an-array"}""",
        )!!
        assertTrue(cdn.whatsNew.isEmpty())
        assertEquals("stable", cdn.notes)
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
