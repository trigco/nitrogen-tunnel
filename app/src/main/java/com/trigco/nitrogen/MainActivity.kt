package com.trigco.nitrogen

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Bundle
import android.view.animation.PathInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.trigco.nitrogen.ui.NitrogenApp
import com.trigco.nitrogen.ui.PendingNitImport
import com.trigco.nitrogen.ui.theme.NitrogenTheme
import com.trigco.nitrogen.ui.theme.ThemeMode
import com.trigco.nitrogen.ui.theme.ColorPreset
import com.trigco.nitrogen.ui.theme.ThemePrefs

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNitIntent(intent)
    }
    private fun handleNitIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW &&
            intent.action != Intent.ACTION_EDIT) return
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use {
                    it.readBytes()
                } ?: return@Thread
                if (bytes.size <= 1024 * 1024) {
                    runOnUiThread { PendingNitImport.bytes = bytes }
                }
            } catch (_: Exception) { }
        }.start()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        handleNitIntent(intent)
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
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
