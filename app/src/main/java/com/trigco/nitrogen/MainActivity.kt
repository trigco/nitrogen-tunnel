package com.trigco.nitrogen

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.os.Bundle
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.trigco.nitrogen.ui.NitrogenApp
import com.trigco.nitrogen.ui.theme.NitrogenTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        // Premium splash exit: the mark gently scales up and fades while
        // the deep-teal background dissolves into the first frame, instead
        // of the splash vanishing in one hard cut. Safe on every API level:
        // iconView is null pre-Android-12, where only the fade runs.
        splashScreen.setOnExitAnimationListener { provider ->
            val icon = provider.iconView
            val animators = mutableListOf<Animator>(
                ObjectAnimator.ofFloat(provider.view, "alpha", 1f, 0f),
            )
            if (icon != null) {
                animators += ObjectAnimator.ofFloat(icon, "scaleX", 1f, 1.12f)
                animators += ObjectAnimator.ofFloat(icon, "scaleY", 1f, 1.12f)
                animators += ObjectAnimator.ofFloat(icon, "alpha", 1f, 0f)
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
                duration = 350
                interpolator = AccelerateDecelerateInterpolator()
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = removeOnce()
                    override fun onAnimationCancel(animation: Animator) = removeOnce()
                })
                start()
            }
        }
        enableEdgeToEdge()
        setContent {
            NitrogenTheme {
                NitrogenApp()
            }
        }
    }
}
