package com.trigco.nitrogen.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trigco.nitrogen.ui.theme.NitrogenBrand
import com.trigco.nitrogen.ui.theme.NitrogenFontFamily
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min

/**
 * Premium brand mark ("flow N"): two capsule pillars in a mint-to-emerald
 * gradient with a luminous diagonal stream flowing over them, on a
 * deep-teal gradient tile with faint tunnel rings and a top-left gloss.
 * Same geometry as the launcher icon / splash vectors
 * (res/drawable/ic_launcher_foreground.xml, ic_splash.xml), drawn with
 * Canvas so the gradients and glow render identically in-app.
 *
 * Drop-in replacement for the old private NitrogenLogo() tile in
 * NitrogenApp.kt — same size parameter, works on light and dark surfaces.
 */
@Composable
fun NitrogenLogoPremium(size: Dp = 46.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * 0.30f)
    Box(
        modifier
            .size(size)
            .shadow(
                elevation = if (size > 72.dp) 10.dp else size * 0.14f,
                shape = shape,
                clip = false,
                ambientColor = NitrogenBrand.DeepTeal.copy(alpha = 0.55f),
                spotColor = NitrogenBrand.Emerald.copy(alpha = 0.45f),
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF0B6353),
                        Color(0xFF05463B),
                        Color(0xFF032720),
                    ),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawTileDepth()
            drawFlowN(markScale = 1.08f)
        }
    }
}

/**
 * Mark only, transparent background — for hero cards and other dark
 * brand surfaces where the tile would be redundant.
 */
@Composable
fun NitrogenLogoMark(size: Dp = 46.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        drawFlowN(markScale = 1.18f)
    }
}

/**
 * Animated launch screen matching the system splash (same deep-teal
 * gradient family, same mark), for use as a brief in-app launch/loading
 * surface. The logo settles in with a soft scale/fade, the wordmark
 * follows, and three dots pulse while loading.
 *
 * It does not dismiss itself: show it conditionally and hide it when the
 * app is ready, or use [onAnimationFinished] (fired once, ~1.5s in) as
 * the cue to swap to the main UI.
 */
@Composable
fun NitrogenLaunchScreen(
    modifier: Modifier = Modifier,
    onAnimationFinished: (() -> Unit)? = null,
) {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        started = true
        delay(1_500)
        onAnimationFinished?.invoke()
    }
    val easeOut = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
    val logoScale by animateFloatAsState(
        targetValue = if (started) 1f else 0.82f,
        animationSpec = tween(durationMillis = 700, easing = easeOut),
        label = "launchLogoScale",
    )
    val logoAlpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(durationMillis = 500, easing = easeOut),
        label = "launchLogoAlpha",
    )
    val textAlpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(durationMillis = 600, delayMillis = 250, easing = easeOut),
        label = "launchTextAlpha",
    )

    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF07584A),
                        NitrogenBrand.DeepTeal,
                        Color(0xFF021A15),
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Soft radial glow behind the mark.
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        NitrogenBrand.Mint.copy(alpha = 0.20f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width / 2f, size.height * 0.42f),
                    radius = size.minDimension * 0.55f,
                ),
                radius = size.minDimension * 0.55f,
                center = Offset(size.width / 2f, size.height * 0.42f),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.offset(y = (-24).dp),
        ) {
            NitrogenLogoPremium(
                size = 104.dp,
                modifier = Modifier.graphicsLayer {
                    scaleX = logoScale
                    scaleY = logoScale
                    alpha = logoAlpha
                },
            )
            Spacer(Modifier.height(28.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha
                    translationY = (1f - textAlpha) * 14f
                },
            ) {
                Text(
                    text = "Nitrogen",
                    fontFamily = NitrogenFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 34.sp,
                    color = Color.White,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "TUNNEL",
                    fontFamily = NitrogenFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    letterSpacing = 6.sp,
                    color = NitrogenBrand.Mint,
                    // letterSpacing adds trailing space; nudge back to centre.
                    modifier = Modifier.offset(x = 3.dp),
                )
            }
        }
        LoadingDots(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = (-72).dp)
                .graphicsLayer { alpha = textAlpha },
        )
    }
}

@Composable
private fun LoadingDots(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "launchDots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "launchDotsPhase",
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(3) { index ->
            val distance = min(abs(phase - index), 3f - abs(phase - index))
            val alpha = 0.30f + 0.70f * (1f - distance).coerceIn(0f, 1f)
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(NitrogenBrand.Mint.copy(alpha = alpha)),
            )
        }
    }
}

/** Tunnel rings + top-left gloss, in the icon's 108-unit grid. */
private fun DrawScope.drawTileDepth() {
    val u = size.minDimension / 108f
    val center = Offset(size.width / 2f, size.height / 2f)
    drawCircle(
        color = NitrogenBrand.Glow.copy(alpha = 0.07f),
        radius = 42f * u,
        center = center,
        style = Stroke(width = 1.2f * u),
    )
    drawCircle(
        color = NitrogenBrand.Glow.copy(alpha = 0.11f),
        radius = 30f * u,
        center = center,
        style = Stroke(width = 1.2f * u),
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
            center = Offset(26f * u, 14f * u),
            radius = 78f * u,
        ),
    )
}

/**
 * The flow-N mark in the icon's 108-unit grid, optionally scaled about
 * the centre (the launcher keeps it inside the adaptive safe zone; the
 * in-app tile can afford to fill slightly more of the frame).
 */
private fun DrawScope.drawFlowN(markScale: Float) {
    val u = size.minDimension / 108f * markScale
    val cx = size.width / 2f
    val cy = size.height / 2f
    fun point(x: Float, y: Float) = Offset(cx + (x - 54f) * u, cy + (y - 54f) * u)

    // Capsule pillars, mint at the top fading to emerald.
    val pillarBrush = Brush.verticalGradient(
        colors = listOf(NitrogenBrand.Mint, NitrogenBrand.Emerald),
        startY = point(0f, 30f).y,
        endY = point(0f, 78f).y,
    )
    for (left in listOf(30f, 64f)) {
        drawRoundRect(
            brush = pillarBrush,
            topLeft = point(left, 30f),
            size = Size(14f * u, 48f * u),
            cornerRadius = CornerRadius(7f * u, 7f * u),
        )
    }

    // Diagonal stream: soft halo under a luminous glow-to-white body.
    val start = point(37f, 33f)
    val end = point(71f, 75f)
    drawLine(
        color = NitrogenBrand.Mint.copy(alpha = 0.18f),
        start = start,
        end = end,
        strokeWidth = 20f * u,
        cap = StrokeCap.Round,
    )
    drawLine(
        brush = Brush.linearGradient(
            colors = listOf(NitrogenBrand.Glow, Color.White),
            start = start,
            end = end,
        ),
        start = start,
        end = end,
        strokeWidth = 13f * u,
        cap = StrokeCap.Round,
    )
}
