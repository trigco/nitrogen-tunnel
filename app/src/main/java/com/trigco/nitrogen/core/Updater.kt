package com.trigco.nitrogen.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One downloadable APK asset from a GitHub release. */
data class UpdateAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

/** Latest GitHub release info for the in-app updater. */
data class UpdateInfo(
    val tagName: String,
    val version: String,
    val releaseName: String,
    val notes: String,
    val htmlUrl: String,
    val asset: UpdateAsset?,
)

/**
 * In-app updater backed by GitHub Releases of trigco/nitrogen-tunnel.
 * No extra dependencies: HttpURLConnection + org.json. The downloaded
 * APK is installed through FileProvider; it must be signed with the
 * same key as the installed app or Android will refuse the update.
 */
object Updater {
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/trigco/nitrogen-tunnel/releases/latest"

    /** Fetches the latest release. Throws on network/HTTP errors. */
    suspend fun checkLatest(): UpdateInfo = withContext(Dispatchers.IO) {
        val connection = (URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "NitrogenTunnel-Android")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("GitHub returned HTTP $code")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name")
            UpdateInfo(
                tagName = tag,
                version = tag.removePrefix("v").removePrefix("V"),
                releaseName = json.optString("name").ifBlank { tag },
                notes = json.optString("body"),
                htmlUrl = json.optString("html_url"),
                asset = pickAsset(json),
            )
        } finally {
            connection.disconnect()
        }
    }

    /** Prefers an arm64 APK asset, then any APK asset. */
    private fun pickAsset(release: JSONObject): UpdateAsset? {
        val assets = release.optJSONArray("assets") ?: return null
        var fallback: UpdateAsset? = null
        for (i in 0 until assets.length()) {
            val obj = assets.getJSONObject(i)
            val name = obj.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val asset = UpdateAsset(
                name = name,
                downloadUrl = obj.optString("browser_download_url"),
                sizeBytes = obj.optLong("size", 0L),
            )
            if (name.contains("arm64", ignoreCase = true)) return asset
            if (fallback == null) fallback = asset
        }
        return fallback
    }

    /** True when [remoteVersion] is a newer semver than [currentVersion]. */
    fun isNewer(remoteVersion: String, currentVersion: String): Boolean {
        val remote = parseVersion(remoteVersion)
        val current = parseVersion(currentVersion)
        for (i in 0 until maxOf(remote.size, current.size)) {
            val r = remote.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun parseVersion(version: String): List<Int> =
        version.trim().removePrefix("v").removePrefix("V")
            .substringBefore("-")
            .split(".")
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /**
     * Downloads [asset] into cacheDir/updates, reporting 0f..1f progress
     * (or -1f when the size is unknown). Returns the downloaded file.
     */
    suspend fun download(
        context: Context,
        asset: UpdateAsset,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, asset.name.ifBlank { "nitrogen-tunnel-update.apk" })
        val connection = (URL(asset.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "NitrogenTunnel-Android")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Download failed: HTTP $code")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: asset.sizeBytes
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(if (total > 0) downloaded.toFloat() / total else -1f)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        target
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
