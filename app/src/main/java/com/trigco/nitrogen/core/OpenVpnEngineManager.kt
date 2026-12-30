package com.trigco.nitrogen.core

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * On-demand OpenVPN engine (v0.8.48).
 *
 * The native core (~2.6 MB compressed arm64) is NOT in the APK.
 * First OpenVPN use downloads it once from Nitrogen's CDN, verifies
 * SHA-256 against the hash pinned in this file (a compromised CDN
 * cannot swap the code), and caches exactly one copy per device.
 * A new engine version replaces the old file atomically — versions
 * never accumulate (no 2+2+2). Partial downloads are never loaded.
 *
 * Engine: OpenVPN3 core (libovpn3.so) from io.github.tim06:openvpn
 * 1.1.3; only its SWIG Java classes ship in the APK.
 */
object OpenVpnEngineManager {

    const val ENGINE_VERSION = "1.1.3"
    private const val BASE_URL = "https://apk.nitrogen.bond/ovpn-engine/"

    private data class Pack(
        val abi: String,
        val fileName: String,
        val gzSize: Long,
        val rawSize: Long,
        val rawSha256: String,
    )

    private val PACKS = listOf(
        Pack(
            abi = "arm64-v8a",
            fileName = "libovpn3-arm64-v8a.so.gz",
            gzSize = 2_613_116L,
            rawSize = 7_195_280L,
            rawSha256 = "a9e3c9a2cba91e5bf632fabee796558ecd61abc1" +
                "5594cd9e828c60f401d04e33",
        ),
        Pack(
            abi = "armeabi-v7a",
            fileName = "libovpn3-armeabi-v7a.so.gz",
            gzSize = 2_352_041L,
            rawSize = 4_915_624L,
            rawSha256 = "7c0d4d0630a0a0c6e5c0f4e8891c70980c4cf3952" +
                "78d93ba47a8db5bbf44f25e",
        ),
    )

    sealed interface State {
        data object NotInstalled : State
        data class Downloading(val fraction: Float) : State
        data class Installed(val version: String, val sizeBytes: Long) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.NotInstalled)
    val state: StateFlow<State> = _state

    @Volatile
    private var loaded = false

    private val mutex = Mutex()

    private fun packForDevice(): Pack? =
        Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi ->
            PACKS.firstOrNull { it.abi == abi }
        }

    private fun engineDir(context: Context): File =
        File(context.filesDir, "ovpn-engine").apply { mkdirs() }

    private fun engineFile(context: Context): File =
        File(engineDir(context), "libovpn3.so")

    private fun versionFile(context: Context): File =
        File(engineDir(context), "version.txt")

    /** Refresh [state] from disk; cheap, call before showing UI. */
    fun refresh(context: Context) {
        if (_state.value is State.Downloading) return
        val file = engineFile(context)
        val version = try {
            versionFile(context).readText().trim()
        } catch (_: Exception) {
            ""
        }
        val pack = packForDevice()
        _state.value = if (file.isFile &&
            version == ENGINE_VERSION &&
            (pack == null || file.length() == pack.rawSize)
        ) {
            State.Installed(version, file.length())
        } else {
            State.NotInstalled
        }
    }

    fun isInstalled(context: Context): Boolean {
        refresh(context)
        return _state.value is State.Installed
    }

    /** Download size for the confirm dialog, MB with one decimal. */
    fun downloadSizeMb(): String {
        val pack = packForDevice() ?: return "2.6"
        return String.format("%.1f", pack.gzSize / 1_000_000.0)
    }

    /**
     * Ensure the engine is present and loaded into this process.
     * Downloads once if needed; [onProgress] 0f..1f for the UI.
     * Throws with a user-readable message on failure.
     */
    suspend fun ensureLoaded(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ) = mutex.withLock {
        val appContext = context.applicationContext
        if (!isInstalled(appContext)) {
            download(appContext, onProgress)
        }
        if (!loaded) {
            val file = engineFile(appContext)
            // Verify before every first load in a process: the file
            // is code execution, a tampered cache must not run.
            val sha = withContext(Dispatchers.IO) { sha256(file) }
            val pack = packForDevice()
                ?: throw IllegalStateException(
                    "OpenVPN engine is not available for this CPU.",
                )
            if (!sha.equals(pack.rawSha256, ignoreCase = true)) {
                file.delete()
                versionFile(appContext).delete()
                _state.value = State.NotInstalled
                throw IllegalStateException(
                    "OpenVPN engine file was corrupted and has " +
                        "been removed. Connect again to re-download.",
                )
            }
            file.setReadOnly()
            System.load(file.absolutePath)
            loaded = true
        }
    }

    /** Download only (Settings / first-connect sheet), no load. */
    suspend fun ensureDownloaded(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ) {
        if (!isInstalled(context.applicationContext)) {
            mutex.withLock {
                if (!isInstalled(context.applicationContext)) {
                    download(context.applicationContext, onProgress)
                }
            }
        }
    }

    private suspend fun download(
        context: Context,
        onProgress: (Float) -> Unit,
    ) {
        val pack = packForDevice()
            ?: throw IllegalStateException(
                "OpenVPN engine is not available for this CPU " +
                    "(${Build.SUPPORTED_ABIS.joinToString()}).",
            )
        _state.value = State.Downloading(0f)
        try {
            withContext(Dispatchers.IO) {
                val dir = engineDir(context)
                val tmpGz = File(dir, "download.gz.tmp")
                val tmpSo = File(dir, "libovpn3.so.tmp")
                try {
                    downloadTo(BASE_URL + pack.fileName, tmpGz) { read ->
                        val fraction = if (pack.gzSize > 0) {
                            (read.toFloat() / pack.gzSize)
                                .coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        _state.value = State.Downloading(fraction)
                        onProgress(fraction)
                    }
                    // Decompress to a temp file, verify, then replace
                    // the single cached copy atomically.
                    GZIPInputStream(tmpGz.inputStream()).use { input ->
                        FileOutputStream(tmpSo).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (tmpSo.length() != pack.rawSize ||
                        !sha256(tmpSo).equals(
                            pack.rawSha256, ignoreCase = true,
                        )
                    ) {
                        throw IllegalStateException(
                            "Engine download failed verification " +
                                "(SHA-256 mismatch). Try again.",
                        )
                    }
                    val target = engineFile(context)
                    target.setWritable(true)
                    if (!tmpSo.renameTo(target)) {
                        tmpSo.copyTo(target, overwrite = true)
                        tmpSo.delete()
                    }
                    versionFile(context).writeText(ENGINE_VERSION)
                    // No accumulation: drop any other engine files.
                    dir.listFiles()?.forEach { other ->
                        if (other.name != target.name &&
                            other.name != versionFile(context).name
                        ) {
                            other.setWritable(true)
                            other.delete()
                        }
                    }
                } finally {
                    tmpGz.delete()
                    tmpSo.delete()
                }
            }
            _state.value = State.Installed(
                ENGINE_VERSION, engineFile(context).length(),
            )
            onProgress(1f)
        } catch (e: Exception) {
            _state.value = State.Failed(
                e.message ?: "Engine download failed.",
            )
            throw e
        }
    }

    private fun downloadTo(
        url: String,
        dest: File,
        onRead: (Long) -> Unit,
    ) {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                val conn = URL(url).openConnection()
                    as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty(
                    "User-Agent", "NitrogenTunnel-OpenVPN-Engine",
                )
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException(
                        "Engine download failed " +
                            "(HTTP ${conn.responseCode}).",
                    )
                }
                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            total += read
                            onRead(total)
                        }
                    }
                }
                return
            } catch (e: Exception) {
                lastError = e
                if (attempt < 2) Thread.sleep(1_500L * (attempt + 1))
            }
        }
        throw lastError ?: IllegalStateException("Download failed.")
    }

    /** Delete the cached engine (Settings). Blocked while loaded
     *  code is running a tunnel — caller checks tunnel state. */
    fun delete(context: Context) {
        val dir = engineDir(context)
        dir.listFiles()?.forEach {
            it.setWritable(true)
            it.delete()
        }
        _state.value = State.NotInstalled
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
