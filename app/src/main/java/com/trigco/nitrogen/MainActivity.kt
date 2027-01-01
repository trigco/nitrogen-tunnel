package com.trigco.nitrogen

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.trigco.nitrogen.core.AppActions
import com.trigco.nitrogen.core.CrashLog
import com.trigco.nitrogen.core.Updater
import com.trigco.nitrogen.core.PendingAppAction
import com.trigco.nitrogen.ui.NitrogenApp
import com.trigco.nitrogen.ui.PendingNitImport
import com.trigco.nitrogen.ui.PendingProfileLink
import com.trigco.nitrogen.ui.PendingSshLink
import com.trigco.nitrogen.ui.NoteWebViewPool
import android.net.Uri
import android.os.Build
import com.trigco.nitrogen.core.ProfileImport
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.OvpnExternalFiles
import com.trigco.nitrogen.core.WireGuardConfig
import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.ui.theme.NitrogenTheme
import com.trigco.nitrogen.ui.theme.ThemeMode
import com.trigco.nitrogen.ui.theme.ColorPreset
import com.trigco.nitrogen.ui.theme.ThemePrefs

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSshLinkIntent(intent)
        handleProfileLinkIntent(intent)
        handleNitIntent(intent)
        handleAppActionIntent(intent)
    }

    /**
     * vless/vmess/trojan/ss/hysteria2/hy2/wireguard/wg deep
     * link tap: park it for the Add wizard (prefill only, never
     * auto-import/connect). Shared text (SEND) instead goes
     * through [handleNitIntent] into the Home import sheet,
     * where every link/config in it queues preselected.
     */
    private fun handleProfileLinkIntent(intent: Intent?) {
        if (intent == null) return
        val schemes = setOf(
            "vless", "vmess", "trojan", "ss",
            "hysteria2", "hy2", "wireguard", "wg",
            "socks", "socks5", "socks5h", "socks4", "socks4a",
        )
        val uri = intent.data
        if (uri != null &&
            uri.scheme?.lowercase() in schemes
        ) {
            intent.data = null
            PendingProfileLink.post(uri.toString())
            return
        }
    }

    /** ssh:// deep link: park it for the Add wizard. */
    private fun handleSshLinkIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme.equals("ssh", ignoreCase = true)) {
            intent.data = null
            PendingSshLink.post(uri.toString())
        }
    }

    /**
     * Tile / launcher-shortcut / notification actions (v0.8.16):
     * park the action for NitrogenApp, which consumes it once the
     * saved profile has loaded. The extra is stripped so a later
     * recreation does not replay it.
     */
    private fun handleAppActionIntent(intent: Intent?) {
        val action = intent?.getStringExtra(AppActions.EXTRA_ACTION)
            ?: return
        intent.removeExtra(AppActions.EXTRA_ACTION)
        PendingAppAction.post(action)
    }
    /**
     * .nit arriving from another app (v0.8.19). Cold or warm, the
     * bytes are parked in [PendingNitImport] (a process-level queue
     * with a monotonic id) and NitrogenApp opens the import sheet
     * on Home as soon as its UI is ready — the import is never lost
     * behind the splash/launch animation and never lands the user
     * on the Settings tab. Non-.nit files that matched a broad
     * filter still post an event so the sheet can say so politely
     * instead of the tap appearing to do nothing.
     */
    private fun handleNitIntent(intent: Intent?) {
        if (intent == null) return
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT ->
                intent.data?.let { uris += it }
            Intent.ACTION_SEND -> {
                streamUri(intent)?.let { uris += it }
                // Shared text: a link list, a pasted WireGuard
                // .conf or OpenVPN config. Content-detect and
                // queue it in the Home import sheet like a file.
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?.trim().orEmpty()
                if (uris.isEmpty() && text.isNotEmpty()) {
                    intent.removeExtra(Intent.EXTRA_TEXT)
                    Thread {
                        val bytes = text.toByteArray(Charsets.UTF_8)
                        if (bytes.size >
                                ProfileImport.MAX_PROFILE_BYTES ||
                            PendingNitImport.postExpanded(bytes) == 0
                        ) {
                            PendingNitImport.postError(
                                null,
                                "That shared text is not a profile " +
                                    "link or config.",
                            )
                        }
                    }.start()
                    return
                }
            }
            Intent.ACTION_SEND_MULTIPLE ->
                uris += streamUris(intent)
            else -> return
        }
        // Some senders only fill ClipData, not EXTRA_STREAM.
        if (uris.isEmpty()) {
            val clip = intent.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i).uri?.let { uris += it }
                }
            }
        }
        if (uris.isEmpty()) return
        intent.data = null
        intent.removeExtra(Intent.EXTRA_STREAM)
        intent.removeExtra(Intent.EXTRA_TEXT)
        val mimeHint = intent.type
        if (uris.size > 1) {
            handleMultiImport(uris)
            return
        }
        Thread {
            for (uri in uris.take(ProfileImport.MAX_ITEMS)) {
                importOne(uri, mimeHint)
            }
        }.start()
    }

    private fun handleMultiImport(uris: List<Uri>) {
        Thread {
            try {
                val files = linkedMapOf<String, ByteArray>()
                for (uri in uris.take(32)) {
                    val name = displayName(uri) ?: "file"
                    val bytes = readCapped(uri) ?: continue
                    var key = name
                    var n = 2
                    while (files.containsKey(key)) {
                        key = "$name (${n++})"
                    }
                    files[key] = bytes
                }
                if (files.isEmpty()) {
                    PendingNitImport.postError(
                        null, "Could not read those files.",
                    )
                } else {
                    com.trigco.nitrogen.ui.OvpnImportFiles
                        .postSelection(files)
                }
            } catch (e: Exception) {
                PendingNitImport.postError(
                    null,
                    e.message ?: "Could not read those files.",
                )
            }
        }.start()
    }

    private fun streamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    private fun streamUris(intent: Intent): List<Uri> =
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(
                Intent.EXTRA_STREAM, Uri::class.java,
            )
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        }).orEmpty()

    /** Read + expand + queue one external document. */
    private fun importOne(uri: Uri, mimeHint: String?) {
        val name = displayName(uri)
        try {
            var bytes = readCapped(uri)
            // Some providers (Telegram/WhatsApp) hand over an
            // empty or partial stream on the first tap while
            // the file is still materializing; retry briefly
            // before declaring it invalid (v0.8.20).
            var attempt = 0
            while ((bytes == null || bytes.isEmpty() ||
                    !ProfileImport.isImportable(bytes, name, mimeHint)) &&
                attempt < 3
            ) {
                Thread.sleep(400)
                val again = readCapped(uri)
                if (again != null && again.size > (bytes?.size ?: 0)) {
                    bytes = again
                }
                attempt++
            }
            when {
                bytes == null -> PendingNitImport.postError(
                    name, "Could not read that file.",
                )
                bytes.size > ProfileImport.MAX_CONTAINER_BYTES ->
                    PendingNitImport.postError(
                        name,
                        "That file is too large to be a profile.",
                    )
                PendingNitImport.postExpanded(
                    bytes, name, mimeHint,
                ) == 0 -> PendingNitImport.postError(
                    name,
                    if (ProfileImport.isZip(bytes)) {
                        "That .zip has no .nit, .ovpn, .conf " +
                            "or link profile inside."
                    } else {
                        "That file is not a .nit, .ovpn, .conf, " +
                            ".zip, link or JSON profile."
                    },
                )
            }
        } catch (e: Exception) {
            PendingNitImport.postError(
                name, e.message ?: "Could not read that file.",
            )
        }
    }

    private fun displayName(uri: Uri): String? = try {
        when (uri.scheme) {
            "content" -> contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
            else -> uri.lastPathSegment?.substringAfterLast('/')
                ?.let {
                    try {
                        java.net.URLDecoder.decode(it, "UTF-8")
                    } catch (_: Exception) {
                        it
                    }
                }
                ?.takeIf { it.isNotBlank() }
        }
    } catch (_: Exception) {
        null
    }

    /** Read at most container-cap+1 bytes so a huge file cannot
     *  OOM the app; per-profile caps apply during expansion. */
    private fun readCapped(uri: Uri): ByteArray? {
        val limit = ProfileImport.MAX_CONTAINER_BYTES + 1
        val input = when (uri.scheme) {
            "http", "https" -> {
                val conn = java.net.URL(uri.toString()).openConnection()
                    as java.net.HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                conn.instanceFollowRedirects = true
                conn.inputStream
            }
            else -> contentResolver.openInputStream(uri)
        } ?: return null
        return input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (out.size() <= limit) {
                val read = stream.read(
                    buffer, 0,
                    minOf(buffer.size, limit - out.size()),
                )
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.init(applicationContext)
        // Leftover update APKs (~7MB each) must not pile up in cache.
        Thread { Updater.cleanupUpdateCache(applicationContext) }.start()
        handleSshLinkIntent(intent)
        handleProfileLinkIntent(intent)
        handleNitIntent(intent)
        handleAppActionIntent(intent)
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        // Hold the system splash until the first frame is actually
        // ready AND a minimum display time has passed (owner report
        // v0.8.15: the app appeared before the splash animation had
        // finished loading). Without this the splash exits on the
        // first frame and the exit fade reveals a half-assembled
        // in-app launch surface. 900ms overlaps the in-app launch
        // animation. Hold is short (420ms, v0.8.25) so the animated
        // splash icon plays, then the in-app assemble is visible —
        // a long hold hid the animation entirely (owner report).
        val splashShownAt = SystemClock.uptimeMillis()
        var firstFrameReady = false
        window.decorView.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    firstFrameReady = true
                    window.decorView.viewTreeObserver
                        .removeOnPreDrawListener(this)
                    return true
                }
            },
        )
        splashScreen.setKeepOnScreenCondition {
            !firstFrameReady ||
                SystemClock.uptimeMillis() - splashShownAt < 420L
        }
        // Soft M3 splash exit (owner: previous exit felt hard/jarring):
        // mark barely scales (1.04, not a zoom), background fades late
        // and long on the M3 emphasized-decelerate curve, so splash ->
        // in-app launch -> Home reads as one continuous motion with no
        // hard cut. iconView is null pre-Android-12; fade still runs.
        splashScreen.setOnExitAnimationListener { provider ->
            val icon = provider.iconView
            val animators = mutableListOf<Animator>(
                ObjectAnimator.ofFloat(provider.view, "alpha", 1f, 0f)
                    .apply { startDelay = 90 },
            )
            if (icon != null) {
                animators += ObjectAnimator.ofFloat(icon, "scaleX", 1f, 1.04f)
                animators += ObjectAnimator.ofFloat(icon, "scaleY", 1f, 1.04f)
                animators += ObjectAnimator.ofFloat(icon, "alpha", 1f, 0f)
                    .apply { startDelay = 60 }
            }
            var removed = false
            fun removeOnce() {
                if (!removed) {
                    removed = true
                    provider.remove()
                }
            }
            AnimatorSet().apply {
                playTogether(animators)
                duration = 520
                // M3 emphasized decelerate: fast start, long soft land.
                interpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = removeOnce()
                    override fun onAnimationCancel(animation: Animator) = removeOnce()
                })
                start()
            }
        }
        // Bar icons follow the SAVED app theme, not the system:
        // forced Light on a dark-mode phone kept light icons on
        // the light background (invisible status bar). NitrogenTheme
        // re-applies this on every runtime theme change.
        val savedMode = ThemePrefs.loadMode(this)
        val savedDark = when (savedMode) {
            ThemeMode.Dark -> true
            ThemeMode.Light -> false
            ThemeMode.System ->
                (resources.configuration.uiMode and
                    android.content.res.Configuration
                        .UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration
                        .UI_MODE_NIGHT_YES
        }
        val barStyle = if (savedDark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            )
        }
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle,
        )
        // Warm the note WebView after first frame (v0.8.25): the
        // Chromium init cost is paid idle, so profile notes render
        // instantly instead of showing a slow blank frame.
        window.decorView.postDelayed(
            { NoteWebViewPool.warmUp(this) }, 1400,
        )
        // Saved appearance (Brand/Dynamic + Light/Dark/System) read
        // synchronously so the first frame already uses it.
        val initialMode = ThemePrefs.loadMode(this)
        val initialPreset = ThemePrefs.loadPreset(this)
        setContent {
            var themeMode by remember { mutableStateOf(initialMode) }
            var colorPreset by remember { mutableStateOf(initialPreset) }
            NitrogenTheme(mode = themeMode, preset = colorPreset) {
                NitrogenApp(
                    themeMode = themeMode,
                    colorPreset = colorPreset,
                    onThemeModeChange = { mode: ThemeMode ->
                        themeMode = mode
                        ThemePrefs.save(
                            this, mode,
                            colorPreset == ColorPreset.Dynamic,
                        )
                    },
                    onColorPresetChange = { preset: ColorPreset ->
                        colorPreset = preset
                        ThemePrefs.savePreset(this, preset)
                    },
                )
            }
        }
    }
}
