package com.trigco.nitrogen.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** One downloadable APK asset from an update channel. */
data class UpdateAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    /** Lowercase hex SHA-256 of the APK, or "" when not published. */
    val sha256: String = "",
    /** ABI this asset is built for (e.g. "arm64-v8a"), or "" if unknown. */
    val abi: String = "",
)

/**
 * One structured "What's new" entry from an update manifest:
 * {"icon":"sparkles","title":"...","body":"..."}.
 * [icon] is one of [Updater.WHATS_NEW_ICONS] (unknown values from a
 * manifest are normalized to "sparkles" at parse time), so the UI can
 * map it to a glyph without a fallback branch of its own.
 */
data class WhatsNewItem(
    val icon: String,
    val title: String,
    val body: String,
)

/** Latest release info for the in-app updater (either channel). */
data class UpdateInfo(
    val tagName: String,
    val version: String,
    /** Optional versionCode from the channel manifest; 0 = not provided. */
    val versionCode: Int = 0,
    val releaseName: String,
    val notes: String,
    val htmlUrl: String,
    val asset: UpdateAsset?,
    /** [Updater.CHANNEL_PRODUCTION] or [Updater.CHANNEL_CI]. */
    val channel: String = Updater.CHANNEL_PRODUCTION,
    /**
     * Structured What's New entries, when the manifest publishes a
     * "whatsNew" array. Empty for older manifests — the UI then falls
     * back to the plain [notes] string.
     */
    val whatsNew: List<WhatsNewItem> = emptyList(),
)

/**
 * In-app updater with two independent channels:
 *
 *  - **production**: the CDN mirror (https://apk.nitrogen.bond/latest.json),
 *    owner-signed builds. GitHub downloads are very slow for our users,
 *    so production APKs are served from the CDN.
 *  - **ci**: the rolling `ci-latest` GitHub Release of
 *    trigco/nitrogen-tunnel, which publishes an `update.json` manifest
 *    with one ci-signed APK per ABI (arm64-v8a / armeabi-v7a), each
 *    with its own per-ABI versionCode and SHA-256.
 *
 * [checkLatest] queries BOTH channels and offers whichever is newer
 * (ties prefer production). The channels are signed with different
 * keys, so a build from one channel cannot install over the other;
 * [signingCertMatches] detects that before launching the installer so
 * the UI can say so honestly instead of letting Android fail silently.
 *
 * No extra dependencies: HttpURLConnection + a small hand-rolled JSON
 * parser (org.json is not available to JVM unit tests, and the parse
 * functions below are kept pure so they can be tested there).
 */
object Updater {
    const val CHANNEL_PRODUCTION = "production"
    const val CHANNEL_CI = "ci"

    /** Icon names a manifest may use in "whatsNew" entries. */
    val WHATS_NEW_ICONS = setOf(
        "sparkles", "speed", "shield", "palette", "bug",
        "update", "split", "lock", "logs",
    )

    private const val CDN_LATEST_URL = "https://apk.nitrogen.bond/latest.json"
    // Own-domain mirror primary (GitHub hidden from users);
    // silent fallback below if mirror stale/unreachable.
    private const val CI_UPDATE_URL = "https://apk.nitrogen.bond/ci-update.json"
    private const val CI_FALLBACK_URL =
        "https://github.com/trigco/nitrogen-tunnel/releases/download/" +
            "ci-latest/update.json"
    private const val CI_RELEASE_URL =
        "https://github.com/trigco/nitrogen-tunnel/releases/tag/ci-latest"

    /**
     * Fetches the newest published build across both channels.
     * Either channel may fail or 404 (nothing published there yet);
     * that is tolerated as long as the other answers. Returns null
     * when neither channel has anything published. Throws only when
     * neither channel could be reached at all.
     */
    suspend fun checkLatest(): UpdateInfo? = withContext(Dispatchers.IO) {
        val supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        coroutineScope {
            val production = async { fetchChannel(CDN_LATEST_URL) { parseCdnJson(it) } }
            val ci = async {
                val primary = fetchChannel(CI_UPDATE_URL) {
                    parseCiUpdateJson(it, supportedAbis)
                }
                if (primary.info != null) primary else fetchChannel(
                    CI_FALLBACK_URL,
                ) { parseCiUpdateJson(it, supportedAbis) }
            }
            val results = listOf(production.await(), ci.await())
            val infos = results.mapNotNull { it.info }
            when {
                infos.isEmpty() -> {
                    val error = results.firstNotNullOfOrNull { it.error }
                    if (error != null && results.none { it.answered }) throw error
                    null
                }
                infos.size == 1 -> infos.single()
                else -> newerOf(infos[0], infos[1])
            }
        }
    }

    /**
     * The newer of two channel results. The version NAME decides
     * first; versionCode is only a tiebreak within the same version
     * name, and a full tie prefers production (owner-signed,
     * CDN-served).
     *
     * Raw versionCodes must never be compared across channels: the
     * CI channel uses per-ABI codes (base*10+digit, e.g. 191/192 for
     * v0.8.8) while production historically used small sequential
     * codes and its manifest may omit the code entirely. Comparing
     * codes first let an older CI build (0.8.8/192) beat a newer
     * production release (e.g. 0.8.9 with a small or absent code),
     * and let the arm64 code (192) look "newer" than the arm32 code
     * (191) of the very same release.
     */
    internal fun newerOf(a: UpdateInfo, b: UpdateInfo): UpdateInfo {
        val byName = compareVersions(a.version, b.version)
        val cmp = if (byName != 0) {
            byName
        } else {
            a.versionCode.compareTo(b.versionCode)
        }
        return when {
            cmp > 0 -> a
            cmp < 0 -> b
            a.channel == CHANNEL_PRODUCTION -> a
            else -> b
        }
    }

    private class ChannelResult(
        val info: UpdateInfo?,
        /** True when the server answered at all (including 404). */
        val answered: Boolean,
        val error: Exception?,
    )

    private fun fetchChannel(
        url: String,
        parse: (String) -> UpdateInfo?,
    ): ChannelResult {
        val connection = openConnection(url)
        return try {
            val code = connection.responseCode
            when {
                code == 404 -> ChannelResult(null, answered = true, error = null)
                code !in 200..299 -> ChannelResult(
                    null,
                    answered = true,
                    error = IllegalStateException("Update server returned HTTP $code"),
                )
                else -> {
                    val body = connection.inputStream.bufferedReader()
                        .use { it.readText() }
                    ChannelResult(parse(body), answered = true, error = null)
                }
            }
        } catch (e: Exception) {
            ChannelResult(null, answered = false, error = e)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Production CDN manifest:
     * {"version":"0.8.3","url":"https://apk.nitrogen.bond/.../file.apk",
     *  "notes":"...","size":123,"versionCode":12,"sha256":"...",
     *  "whatsNew":[{"icon":"sparkles","title":"...","body":"..."}]}
     * (sha256/versionCode/whatsNew optional.) Null when version or
     * url is missing.
     */
    fun parseCdnJson(json: String): UpdateInfo? {
        val root = MiniJson.parseObject(json) ?: return null
        val version = root.str("version")
            .ifBlank { root.str("tag_name") }
            .ifBlank { root.str("tag") }
            .trim().removePrefix("v").removePrefix("V")
        val url = root.str("url")
            .ifBlank { root.str("download_url") }
            .ifBlank { root.str("apk_url") }
            .trim()
        if (version.isBlank() || url.isBlank()) return null
        return UpdateInfo(
            tagName = "v$version",
            version = version,
            versionCode = root.int("versionCode").takeIf { it > 0 }
                ?: root.int("version_code"),
            releaseName = root.str("name").ifBlank { "Nitrogen Tunnel $version" },
            notes = root.str("notes").ifBlank { root.str("release_notes") },
            htmlUrl = url,
            asset = UpdateAsset(
                name = url.substringAfterLast('/').ifBlank {
                    "nitrogen-tunnel-$version-arm64.apk"
                },
                downloadUrl = url,
                sizeBytes = root.long("size").takeIf { it > 0 }
                    ?: root.long("sizeBytes"),
                sha256 = root.str("sha256").trim().lowercase(),
                abi = root.str("abi").trim(),
            ),
            channel = CHANNEL_PRODUCTION,
            whatsNew = parseWhatsNew(root),
        )
    }

    /**
     * Structured What's New from a manifest root:
     * "whatsNew":[{"icon":"sparkles","title":"...","body":"..."}, ...]
     * ("whats_new" accepted too). Malformed entries are skipped,
     * unknown icons normalize to "sparkles", and a missing/invalid
     * array yields an empty list — callers then fall back to the
     * plain "notes" string, which is always kept as-is.
     */
    private fun parseWhatsNew(root: JsonObject): List<WhatsNewItem> {
        val entries = root.arr("whatsNew") ?: root.arr("whats_new")
            ?: return emptyList()
        return entries.mapNotNull { entry ->
            @Suppress("UNCHECKED_CAST")
            val obj = entry as? Map<String, Any?> ?: return@mapNotNull null
            val title = obj.str("title").trim()
            val body = obj.str("body").trim()
            if (title.isBlank() && body.isBlank()) return@mapNotNull null
            val icon = obj.str("icon").trim().lowercase()
            WhatsNewItem(
                icon = if (icon in WHATS_NEW_ICONS) icon else "sparkles",
                title = title,
                body = body,
            )
        }
    }

    /**
     * CI channel manifest (GitHub Release `ci-latest`):
     * {"version":"0.8.9","notes":"...",
     *  "whatsNew":[{"icon":"sparkles","title":"...","body":"..."}],
     *  "assets":{
     *   "arm64-v8a":{"name":"...-arm64-ci-signed.apk","url":"https://...",
     *     "size":123,"sha256":"...","versionCode":192},
     *   "armeabi-v7a":{...,"versionCode":191}}}
     *
     * The asset is selected by [supportedAbis] order (the device's
     * preference order, i.e. Build.SUPPORTED_ABIS). When no asset
     * matches the device, the result has a null asset and the notes
     * explain why; versionCode still reports the newest published
     * code so "is it newer" comparisons stay meaningful.
     */
    fun parseCiUpdateJson(json: String, supportedAbis: List<String>): UpdateInfo? {
        val root = MiniJson.parseObject(json) ?: return null
        val version = root.str("version")
            .trim().removePrefix("v").removePrefix("V")
        if (version.isBlank()) return null
        val assets = root.obj("assets").orEmpty()
        val abi = supportedAbis.firstOrNull { candidate ->
            assets.obj(candidate)?.str("url")?.isNotBlank() == true
        }
        val asset = abi?.let { matched ->
            val entry = assets.obj(matched)!!
            UpdateAsset(
                name = entry.str("name").ifBlank {
                    "nitrogen-tunnel-$version-$matched.apk"
                },
                downloadUrl = entry.str("url").trim(),
                sizeBytes = entry.long("size"),
                sha256 = entry.str("sha256").trim().lowercase(),
                abi = matched,
            )
        }
        val versionCode = if (abi != null) {
            assets.obj(abi)!!.int("versionCode")
        } else {
            assets.values.filterIsInstance<Map<String, Any?>>()
                .maxOfOrNull { it.int("versionCode") } ?: 0
        }
        val notes = buildString {
            append(root.str("notes").trim())
            if (asset == null) {
                if (isNotEmpty()) append("\n\n")
                append(
                    "No CI build for this device's CPU " +
                        "(${supportedAbis.joinToString(", ").ifBlank { "unknown" }}).",
                )
            }
        }
        return UpdateInfo(
            tagName = "v$version",
            version = version,
            versionCode = versionCode,
            releaseName = root.str("name").ifBlank { "Nitrogen Tunnel $version" },
            notes = notes,
            htmlUrl = CI_RELEASE_URL,
            asset = asset,
            channel = CHANNEL_CI,
            whatsNew = parseWhatsNew(root),
        )
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "NitrogenTunnel-Android")
            // Never let a cached manifest hide a new release.
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Pragma", "no-cache")
            useCaches = false
        }

    /**
     * True only when [info] is a genuinely newer, installable build
     * than the installed one. The rules, in order:
     *
     *  - A CI result with no downloadable asset for this device (no
     *    build for its ABI) is never offered as an update.
     *  - Same or lower versionCode is never offered, whatever the
     *    version name says: Android would reject it as a downgrade,
     *    and re-offering the installed build is the "update to the
     *    version you already have" bug.
     *  - An older version name is never offered, even with a higher
     *    versionCode (cross-channel code schemes are not comparable:
     *    CI per-ABI codes dwarf production's).
     *  - A newer version name is offered (subject to the code rule
     *    above when both codes are known).
     *  - The same version name is offered only for a same-ABI
     *    rebuild with a higher code. In particular the arm64 code
     *    (…2) of a release is NOT an update over its arm32 code (…1):
     *    same base, different ABI digit, same version — that pair
     *    used to surface as "Update v0.8.8 available" on a phone
     *    already running v0.8.8.
     */
    fun isNewer(info: UpdateInfo, currentVersion: String, currentCode: Int): Boolean {
        if (info.channel == CHANNEL_CI && info.asset == null) return false
        val bothCodesKnown = info.versionCode > 0 && currentCode > 0
        if (bothCodesKnown && info.versionCode <= currentCode) return false
        val byName = compareVersions(info.version, currentVersion)
        return when {
            byName > 0 -> true
            byName < 0 -> false
            // Same version name: only a higher-code rebuild of the
            // same ABI counts; with no code to prove it, not newer.
            !bothCodesKnown -> false
            else -> !isSameReleaseOtherAbi(info.versionCode, currentCode)
        }
    }

    /**
     * True when two per-ABI versionCodes (base*10+digit, digit 1 =
     * armeabi-v7a, 2 = arm64-v8a) name the same release base with
     * different ABI digits, e.g. 192 vs 191. Codes outside that
     * scheme (small sequential production codes) never match.
     */
    private fun isSameReleaseOtherAbi(a: Int, b: Int): Boolean =
        a / 10 == b / 10 && a % 10 != b % 10 &&
            a % 10 in 1..2 && b % 10 in 1..2

    /** True when [remoteVersion] is a newer semver than [currentVersion]. */
    fun isNewer(remoteVersion: String, currentVersion: String): Boolean =
        compareVersions(remoteVersion, currentVersion) > 0

    private fun compareVersions(a: String, b: String): Int {
        val left = parseVersion(a)
        val right = parseVersion(b)
        for (i in 0 until maxOf(left.size, right.size)) {
            val l = left.getOrElse(i) { 0 }
            val r = right.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return 0
    }

    private fun parseVersion(version: String): List<Int> =
        version.trim().removePrefix("v").removePrefix("V")
            .substringBefore("-")
            .split(".")
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /**
     * Downloads [asset] into cacheDir/updates, reporting 0f..1f
     * progress (or -1f when size unknown).
     *
     * Resume + reinstall: a verified APK already in cache is
     * returned as-is (no re-download when the user retries install),
     * and an interrupted download keeps its `.part` file so the
     * next attempt resumes with an HTTP Range request instead of
     * starting over. A server that ignores Range (200 instead of
     * 206) simply restarts the file. SHA-256, when published, is
     * verified over the whole file including the resumed prefix;
     * a mismatch deletes both files and throws.
     */
    suspend fun download(
        context: Context,
        asset: UpdateAsset,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Asset name is server-supplied: basename only, so a
        // "../../" name can never write outside updates/.
        val safeName = asset.name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "-")
            .trim('.', ' ', '-')
            .ifBlank { "nitrogen-tunnel-update" }
            .let { if (it.endsWith(".apk", true)) it else "$it.apk" }
        val target = File(dir, safeName)
        val part = File(dir, "$safeName.part")
        val meta = File(dir, "$safeName.meta")
        // Identity binding: cached/resumed bytes are only trusted
        // for the exact URL+SHA+size they were downloaded from.
        val identity = asset.downloadUrl + "\n" + asset.sha256 +
            "\n" + asset.sizeBytes
        if ((target.exists() || part.exists()) &&
            (!meta.isFile || meta.readText() != identity)
        ) {
            target.delete(); part.delete()
        }
        meta.writeText(identity)
        require(
            target.canonicalPath.startsWith(
                dir.canonicalPath + File.separator,
            ),
        ) { "Invalid update file name" }
        // Prune other versions, keep this asset's APK/.part.
        dir.listFiles()?.forEach {
            if (it != target && it != part && it != meta) it.delete()
        }
        // Reinstall from cache: complete + verified, no network.
        if (target.isFile && target.length() > 0 &&
            (asset.sizeBytes <= 0 || target.length() == asset.sizeBytes) &&
            (asset.sha256.isBlank() ||
                sha256Matches(sha256Hex(target), asset.sha256))
        ) {
            onProgress(1f)
            return@withContext target
        }
        if (target.exists()) target.delete()
        // A .part at/over the published size cannot resume.
        if (asset.sizeBytes > 0 && part.length() >= asset.sizeBytes) {
            part.delete()
        }
        val resumeFrom = if (part.isFile) part.length() else 0L
        val connection = (URL(asset.downloadUrl).openConnection()
            as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "NitrogenTunnel-Android")
            setRequestProperty("Accept-Encoding", "identity")
            if (resumeFrom > 0) {
                setRequestProperty("Range", "bytes=$resumeFrom-")
            }
        }
        try {
            val code = connection.responseCode
            if (code == 416) {
                // Stale .part at/over real size: drop it so the
                // next tap starts fresh instead of looping.
                part.delete()
                throw IllegalStateException(
                    "Download restarted — tap again.",
                )
            }
            if (code !in 200..299) {
                throw IllegalStateException("Download failed: HTTP $code")
            }
            val rangeStart = connection.getHeaderField("Content-Range")
                ?.substringAfter("bytes ", "")?.substringBefore("-")
                ?.toLongOrNull()
            val appending = resumeFrom > 0 && code == 206 &&
                rangeStart == resumeFrom
            val total = when {
                asset.sizeBytes > 0 -> asset.sizeBytes
                appending && connection.contentLengthLong > 0 ->
                    resumeFrom + connection.contentLengthLong
                else -> connection.contentLengthLong
            }
            if (code == 206 && !appending) {
                part.delete()
                throw IllegalStateException(
                    "Download restarted — tap again.",
                )
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            if (appending) {
                part.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                    }
                }
                downloaded = resumeFrom
                onProgress(
                    if (total > 0) downloaded.toFloat() / total else -1f,
                )
            }
            connection.inputStream.use { input ->
                java.io.FileOutputStream(part, appending).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        onProgress(
                            if (total > 0) {
                                downloaded.toFloat() / total
                            } else {
                                -1f
                            },
                        )
                    }
                }
            }
            if (downloaded <= 0) {
                part.delete()
                throw IllegalStateException("Download failed: empty file")
            }
            if (total > 0 && downloaded != total) {
                // Keep .part: next tap resumes from here.
                throw IllegalStateException(
                    "Download incomplete — tap again to resume.",
                )
            }
            if (asset.sha256.isNotBlank() &&
                !sha256Matches(digest.digest().toHex(), asset.sha256)
            ) {
                part.delete()
                throw IllegalStateException(
                    "Downloaded file failed SHA-256 verification — " +
                        "the download may be corrupted. Please retry.",
                )
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } finally {
            connection.disconnect()
        }
        target
    }

    /** SHA-256 hex of a whole file, streamed. */
    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    /**
     * Prunes cacheDir/updates on app start, but keeps an APK newer
     * than the installed build (and its .part) so a dismissed or
     * failed install can be retried from cache without downloading
     * again. Installed/stale APKs are deleted.
     */
    fun cleanupUpdateCache(context: Context) {
        try {
            val installedCode = try {
                val info = installedInfo(
                    context.packageManager, context.packageName,
                )
                @Suppress("DEPRECATION")
                info?.versionCode ?: 0
            } catch (_: Exception) {
                0
            }
            val files = File(context.cacheDir, "updates")
                .listFiles()?.toList().orEmpty()
            val newestPart = files.filter {
                it.name.endsWith(".part")
            }.maxByOrNull { it.lastModified() }
            files.forEach { file ->
                if (file.name.endsWith(".part")) {
                    val sibling = File(
                        file.parentFile,
                        file.name.removeSuffix(".part"),
                    )
                    if (file != newestPart || sibling.exists()) {
                        file.delete()
                    }
                    return@forEach
                }
                val code = try {
                    @Suppress("DEPRECATION")
                    archiveInfo(context.packageManager, file)
                        ?.versionCode ?: 0
                } catch (_: Exception) {
                    0
                }
                if (code <= installedCode) file.delete()
            }
        } catch (_: Exception) {
        }
    }

    /** Total app cache size in bytes (for Settings display). */
    fun cacheSizeBytes(context: Context): Long =
        dirSize(context.cacheDir) + dirSize(context.codeCacheDir)

    /** Clears the whole app cache; returns bytes freed. */
    fun clearCache(context: Context): Long {
        val before = cacheSizeBytes(context)
        try {
            context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            context.codeCacheDir.listFiles()?.forEach { it.deleteRecursively() }
        } catch (_: Exception) {
        }
        return (before - cacheSizeBytes(context)).coerceAtLeast(0)
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0
        return try {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (_: Exception) {
            0
        }
    }

    /** Lowercase hex SHA-256 of [bytes]. */
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    /** Case-insensitive comparison of a computed hash with the published one. */
    fun sha256Matches(actualHex: String, expectedHex: String): Boolean =
        expectedHex.isNotBlank() &&
            actualHex.trim().equals(expectedHex.trim(), ignoreCase = true)

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it) }

    /**
     * Whether [apk] is signed with the same key as the installed app,
     * i.e. whether Android will accept it as an in-place update.
     * Returns null when that cannot be determined (unreadable APK,
     * no signing info) — callers should then let the installer decide.
     * A different package name also returns false: it is not an update
     * of this app at all.
     */
    fun signingCertMatches(context: Context, apk: File): Boolean? {
        return try {
            val pm = context.packageManager
            val archive = archiveInfo(pm, apk) ?: return null
            if (archive.packageName != context.packageName) return false
            val installed = installedInfo(pm, context.packageName) ?: return null
            val archiveCerts = certHashes(archive)
            val installedCerts = certHashes(installed)
            if (archiveCerts.isEmpty() || installedCerts.isEmpty()) return null
            // Any overlap counts: with key rotation the archive's signer
            // appears in the installed app's signing history (or the
            // reverse), and Android accepts that lineage as an update.
            archiveCerts.intersect(installedCerts).isNotEmpty()
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageArchiveInfo(
                apk.absolutePath,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } else {
            // minSdk 26/27: GET_SIGNING_CERTIFICATES arrived in API 28.
            pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNATURES)
        }

    @Suppress("DEPRECATION")
    private fun installedInfo(pm: PackageManager, packageName: String): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }

    @Suppress("DEPRECATION")
    private fun certHashes(info: PackageInfo): Set<String> {
        val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            val signers = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                // Single signer: history includes rotated-out keys.
                signingInfo.signingCertificateHistory
            }
            signers?.map { it.toByteArray() }.orEmpty()
        } else {
            info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        return certs.map { sha256Hex(it) }.toSet()
    }

    /** True when the user has allowed this app to install APKs. */
    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** Opens the system screen to allow installs from this app. */
    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Launches the system package installer for a downloaded APK. */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

// ---------------------------------------------------------------------------
// Minimal JSON reader for update manifests. org.json is stubbed out in
// JVM unit tests, so the (pure, tested) manifest parsers above use this
// instead. Supports objects, arrays, strings, numbers, booleans, null.
// ---------------------------------------------------------------------------

private typealias JsonObject = Map<String, Any?>

private fun JsonObject.str(key: String): String = this[key] as? String ?: ""

private fun JsonObject.long(key: String): Long =
    (this[key] as? Number)?.toLong() ?: 0L

private fun JsonObject.int(key: String): Int =
    (this[key] as? Number)?.toInt() ?: 0

@Suppress("UNCHECKED_CAST")
private fun JsonObject.obj(key: String): JsonObject? =
    this[key] as? Map<String, Any?>

@Suppress("UNCHECKED_CAST")
private fun JsonObject.arr(key: String): List<Any?>? =
    this[key] as? List<Any?>

private object MiniJson {
    /** Parses [text] as a JSON object; null on any malformed input. */
    fun parseObject(text: String): JsonObject? = try {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.atEnd()) null else value as? JsonObject
    } catch (_: Exception) {
        null
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (atEnd()) fail()
            return when (text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> parseNumber()
            }
        }

        private fun parseObject(): JsonObject {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (consume('}')) return result
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                result[key] = parseValue()
                skipWhitespace()
                if (consume('}')) return result
                expect(',')
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val result = mutableListOf<Any?>()
            skipWhitespace()
            if (consume(']')) return result
            while (true) {
                result.add(parseValue())
                skipWhitespace()
                if (consume(']')) return result
                expect(',')
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) fail()
                when (val c = text[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (atEnd()) fail()
                        when (val esc = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) fail()
                                val hex = text.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> fail("bad escape \\$esc")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < text.length && text[pos] in "-+0123456789.eE") pos++
            if (start == pos) fail()
            val raw = text.substring(start, pos)
            return raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: fail()
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!text.startsWith(word, pos)) fail()
            pos += word.length
            return value
        }

        private fun consume(c: Char): Boolean {
            if (pos < text.length && text[pos] == c) {
                pos++
                return true
            }
            return false
        }

        private fun expect(c: Char) {
            if (!consume(c)) fail("expected '$c'")
        }

        private fun fail(message: String = "malformed JSON"): Nothing =
            throw IllegalArgumentException("$message at $pos")
    }
}
