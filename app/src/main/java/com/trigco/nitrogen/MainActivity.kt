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
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.trigco.nitrogen.core.AppActions
import com.trigco.nitrogen.core.PendingAppAction
import com.trigco.nitrogen.ui.NitrogenApp
import com.trigco.nitrogen.ui.PendingNitImport
import android.net.Uri
import android.os.Build
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.ui.theme.NitrogenTheme
import com.trigco.nitrogen.ui.theme.ThemeMode
import com.trigco.nitrogen.ui.theme.ColorPreset
import com.trigco.nitrogen.ui.theme.ThemePrefs

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNitIntent(intent)
        handleAppActionIntent(intent)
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
    private fun handleNitIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            else -> null
        }
        uri ?: return
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use {
                    it.readBytes()
                } ?: return@Thread
                // Broad octet-stream filter: only accept real .nit
                // files (magic/JSON sniff), ignore everything else.
                if (bytes.size <= 1024 * 1024 &&
                    ProfileNit.isNitBytes(bytes)
                ) {
                    runOnUiThread { PendingNitImport.bytes = bytes }
                }
            } catch (_: Exception) { }
        }.start()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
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
        // animation (which runs underneath), so total time to Home
        // stays ~1.2s — no hard cut, no excessive delay.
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
                SystemClock.uptimeMillis() - splashShownAt < 900L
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
        enableEdgeToEdge()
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
