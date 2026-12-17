package com.trigco.nitrogen.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trigco.nitrogen.ui.theme.LocalPresetPersonality
import com.trigco.nitrogen.ui.theme.NitrogenBrand
import com.trigco.nitrogen.ui.theme.NitrogenFontFamily
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min

/**
 * Brand mark ("Shield N", owner-chosen Concept 2): two interlocking
 * angular shards — emerald left, teal right — forming a shield with an
 * N in the negative space, on a dark charcoal tile with a top-left
 * gloss. Same geometry as the launcher icon / splash vectors
 * (res/drawable/ic_launcher_foreground.xml, ic_splash.xml), drawn with
 * Canvas so the gradients render identically in-app.
 */
/**
 * Shard colors from the CURRENT scheme (preset or dynamic wallpaper,
 * v0.8.15): left shard = primary family, right = tertiary family,
 * value-boosted so the mark stays bright on the charcoal tile/disc
 * in light schemes too (primary T40 would wash into the tile).
 * Scheme colors already color-morph on preset change, so the logo
 * sweeps with the app.
 */
@Composable
private fun markColors(): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    return colors.primary.boostedForMark() to
        colors.tertiary.boostedForMark()
}

private fun Color.boostedForMark(): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    if (hsv[1] < 0.08f) {
        // Near-neutral preset (Graphite): keep it silver-bright.
        hsv[2] = maxOf(hsv[2], 0.82f)
    } else {
        hsv[1] = hsv[1].coerceIn(0.55f, 0.95f)
        hsv[2] = maxOf(hsv[2], 0.88f)
    }
    return Color(android.graphics.Color.HSVToColor(hsv))
}

@Composable
fun NitrogenLogoPremium(
    size: Dp = 46.dp,
    modifier: Modifier = Modifier,
    /** 0 = shards split apart, 1 = settled (splash/welcome). */
    assemble: Float = 1f,
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    val (left, right) = markColors()
    // Shape-morph container: tile corners follow the preset
    // personality and spring between presets (arch/squircle/leaf...).
    val base = personality.heroCorners
    val tl by animateFloatAsState(
        size.value * 0.30f * base[0] + size.value * 0.10f,
        spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "logoCornerTl",
    )
    val tr by animateFloatAsState(
        size.value * 0.30f * base[1] + size.value * 0.10f,
        spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "logoCornerTr",
    )
    val br by animateFloatAsState(
        size.value * 0.30f * base[2] + size.value * 0.10f,
        spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "logoCornerBr",
    )
    val bl by animateFloatAsState(
        size.value * 0.30f * base[3] + size.value * 0.10f,
        spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "logoCornerBl",
    )
    val shape = RoundedCornerShape(
        topStart = tl.dp, topEnd = tr.dp,
        bottomEnd = br.dp, bottomStart = bl.dp,
    )
    // Charcoal tile tinted toward the scheme so it belongs to the
    // preset instead of sitting on it as a fixed black square.
    val tileTop = lerp(Color(0xFF2B2B2E), colors.primary, 0.45f)
    val tileMid = lerp(Color(0xFF1E1E20), colors.primary, 0.35f)
    val tileBottom = lerp(Color(0xFF141415), colors.tertiary, 0.30f)
    Box(
        modifier
            .size(size)
            .shadow(
                elevation = if (size > 72.dp) 10.dp else size * 0.14f,
                shape = shape,
                clip = false,
                ambientColor = Color(0xFF141415).copy(alpha = 0.55f),
                spotColor = left.copy(alpha = 0.45f),
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(tileTop, tileMid, tileBottom),
                ),
            )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawTileGloss()
            drawShieldN(markScale = 1.08f, leftColor = left, rightColor = right, assemble = assemble)
        }
    }
}

/**
 * Mark only, transparent background — for hero cards and other dark
 * brand surfaces where the tile would be redundant.
 */
@Composable
fun NitrogenLogoMark(size: Dp = 46.dp, modifier: Modifier = Modifier) {
    val (left, right) = markColors()
    Canvas(modifier.size(size)) {
        drawShieldN(markScale = 1.18f, leftColor = left, rightColor = right)
    }
}

/** Connection motion states for [NitrogenLogoAnimated]. */
enum class LogoMotion { Idle, Connecting, Connected, Error }

/**
 * Vector Shield N with connection motion (v0.8.14) — drawn paths
 * only, no raster anywhere in the app:
 *  - Connecting: the two shards breathe apart/together on a spring
 *    cycle while the disc shows a rotating arc + pulse rings.
 *  - Connected: shards settle together (expressive spring, slight
 *    overshoot) and a soft shimmer sweeps the mark every few
 *    seconds.
 *  - Disconnect/Error: the same springs run in reverse back to the
 *    resting mark.
 * Infinite motion runs only while connecting/connected.
 */
@Composable
fun NitrogenLogoAnimated(
    size: Dp = 66.dp,
    motion: LogoMotion = LogoMotion.Idle,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "logoMotion")
    val breathe by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "logoShardBreathe",
    )
    val shimmerPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "logoShimmer",
    )
    val settle by animateFloatAsState(
        targetValue = when (motion) {
            LogoMotion.Connected -> 1f
            LogoMotion.Connecting -> 0.55f
            LogoMotion.Error -> 0.25f
            LogoMotion.Idle -> 0f
        },
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
        label = "logoSettle",
    )
    val spread = when (motion) {
        LogoMotion.Connecting -> 0.35f + breathe * 0.65f
        LogoMotion.Error -> 0.45f
        else -> (1f - settle) * 0.35f
    }
    val logoScale = when (motion) {
        LogoMotion.Connecting -> 0.97f + breathe * 0.05f
        LogoMotion.Connected -> 1f + settle * 0.04f
        else -> 1f
    }
    val (left, right) = markColors()
    Canvas(
        modifier.size(size).graphicsLayer {
            scaleX = logoScale
            scaleY = logoScale
        },
    ) {
        drawShieldN(
            markScale = 1.18f,
            spread = spread,
            shimmer = if (motion == LogoMotion.Connected) shimmerPhase else -1f,
            leftColor = left,
            rightColor = right,
        )
    }
}

/**
 * Animated launch screen matching the system splash (same charcoal
 * gradient family, same Shield N mark), for use as a brief in-app launch/loading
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
    val colors = MaterialTheme.colorScheme
    val (left, right) = markColors()
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // Wait for the system splash exit (~400ms hold) so the
        // assemble spring is actually SEEN, not spent underneath
        // the splash (owner: splash had no animation, just a green
        // stage then a black logo).
        delay(380)
        started = true
        // Brand beat: shards assemble, gradient sweeps, wordmark
        // lands, then the caller fades/scales this surface out —
        // one continuous motion, no hard cut. 1150ms lets the
        // assemble spring actually settle before dismissal (owner
        // report: app appeared before the splash finished); the
        // system splash hold (900ms in MainActivity) overlaps most
        // of this, so Home still arrives at ~1.2s.
        delay(1150)
        onAnimationFinished?.invoke()
    }
    // Shards assemble: split -> settled on an expressive spring.
    val assemble by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.62f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "splashAssemble",
    )
    val logoScale by animateFloatAsState(
        targetValue = if (started) 1f else 0.82f,
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "launchLogoScale",
    )
    val logoAlpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "launchLogoAlpha",
    )
    // Gradient sweep following the preset/dynamic scheme: a soft
    // primary->tertiary wash travels across the charcoal ground.
    val sweep by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessVeryLow,
        ),
        label = "splashSweep",
    )
    var textStarted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(620)
        textStarted = true
    }
    val textAlpha by animateFloatAsState(
        targetValue = if (textStarted) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "launchTextAlpha",
    )
    // Rich dynamic ground (v0.8.25): deep primary->tertiary tones
    // from the preset/wallpaper scheme — never a flat black stage.
    val groundTop = lerp(colors.primary, Color.Black, 0.52f)
    val groundMid = lerp(
        lerp(colors.primary, colors.tertiary, 0.5f), Color.Black, 0.62f,
    )
    val groundBottom = lerp(colors.tertiary, Color.Black, 0.58f)

    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(groundTop, groundMid, groundBottom),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // Travelling gradient sweep band.
            val bandX = (sweep * 1.6f - 0.3f) * size.width
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        left.copy(alpha = 0.30f),
                        right.copy(alpha = 0.24f),
                        Color.Transparent,
                    ),
                    start = Offset(bandX - size.width * 0.45f, size.height),
                    end = Offset(bandX + size.width * 0.45f, 0f),
                ),
            )
            // Expanding expressive rings from the mark as shards land.
            val ringCenter = Offset(size.width / 2f, size.height * 0.42f)
            for (i in 0..2) {
                val phase = ((assemble - i * 0.18f) / 0.82f)
                    .coerceIn(0f, 1f)
                if (phase > 0f) {
                    drawCircle(
                        color = left.copy(alpha = (1f - phase) * 0.20f),
                        radius = size.minDimension *
                            (0.16f + phase * 0.42f),
                        center = ringCenter,
                        style = androidx.compose.ui.graphics.drawscope
                            .Stroke(width = 2.5f),
                    )
                }
            }
            // Soft radial glow behind the mark, in scheme hues.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        left.copy(alpha = 0.34f),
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
            // Assembling shards on the morphing tile: tile springs
            // in while the two shards fly together into the N.
            Box(
                Modifier
                    .size(112.dp)
                    .graphicsLayer {
                        scaleX = logoScale
                        scaleY = logoScale
                        alpha = logoAlpha
                    },
                contentAlignment = Alignment.Center,
            ) {
                NitrogenLogoPremium(size = 112.dp, assemble = assemble)
            }
            Spacer(Modifier.height(28.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha
                    translationY = (1f - textAlpha) * 18f
                    scaleX = 0.92f + textAlpha * 0.08f
                    scaleY = 0.92f + textAlpha * 0.08f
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
                    color = left,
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
    val (dotColor, _) = markColors()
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
                    .background(dotColor.copy(alpha = alpha)),
            )
        }
    }
}

/** Top-left gloss over the charcoal tile, in the icon's 108-unit grid. */
private fun DrawScope.drawTileGloss() {
    val u = size.minDimension / 108f
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
            center = Offset(28f * u, 12f * u),
            radius = 80f * u,
        ),
    )
}

/**
 * The Shield N mark in the icon's 108-unit grid, optionally scaled about
 * the centre. Two shard polygons with facet overlays, matching
 * res/drawable/ic_launcher_foreground.xml exactly.
 */
private fun DrawScope.drawShieldN(
    markScale: Float,
    spread: Float = 0f,
    shimmer: Float = -1f,
    leftColor: Color = NitrogenBrand.MarkEmerald,
    rightColor: Color = NitrogenBrand.MarkCyan,
    assemble: Float = 1f,
) {
    val u = size.minDimension / 108f * markScale
    val cx = size.width / 2f
    val cy = size.height / 2f
    fun point(x: Float, y: Float) = Offset(cx + (x - 54f) * u, cy + (y - 54f) * u)
    // Shard separation: left shard slides down-left, right shard
    // up-right, opening the N negative space while connecting.
    fun shard(
        points: List<Pair<Float, Float>>,
        dx: Float = 0f,
        dy: Float = 0f,
    ): Path {
        val path = Path()
        points.forEachIndexed { index, (x, y) ->
            val p = point(x + dx, y + dy)
            if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        path.close()
        return path
    }

    val left = listOf(
        31f to 26f, 41f to 26f, 63f to 51f, 44f to 46f,
        55f to 79f, 47f to 74f, 33f to 60f, 31f to 39f,
    )
    val leftFacet = listOf(31f to 26f, 34f to 28f, 47f to 74f, 33f to 60f, 31f to 39f)
    val right = listOf(
        55f to 23f, 78f to 32f, 78f to 49f, 64f to 72f,
        49f to 50f, 67f to 56f, 61f to 37f,
    )
    val rightFacet = listOf(55f to 23f, 78f to 32f, 78f to 49f, 61f to 37f)

    // Assemble (splash/welcome): shards fly in from a wider split
    // and settle together as assemble goes 0 -> 1.
    val split = spread + (1f - assemble) * 2.2f
    val leftPath = shard(left, dx = -5f * split, dy = 2.5f * split)
    val rightPath = shard(right, dx = 5f * split, dy = -2.5f * split)
    drawPath(
        path = leftPath,
        brush = Brush.linearGradient(
            colors = listOf(
                lerp(leftColor, Color.White, 0.18f),
                leftColor,
                lerp(leftColor, Color.Black, 0.22f),
            ),
            start = point(28f, 24f),
            end = point(58f, 80f),
        ),
    )
    drawPath(path = shard(leftFacet, dx = -5f * split, dy = 2.5f * split), color = Color.Black.copy(alpha = 0.20f))
    drawPath(
        path = rightPath,
        brush = Brush.linearGradient(
            colors = listOf(
                lerp(rightColor, Color.White, 0.18f),
                rightColor,
                lerp(rightColor, Color.Black, 0.22f),
            ),
            start = point(52f, 22f),
            end = point(80f, 74f),
        ),
    )
    drawPath(path = shard(rightFacet, dx = 5f * split, dy = -2.5f * split), color = Color(0x40FFFFFF))
    if (shimmer in 0f..1f) {
        // Connected shimmer: a soft diagonal light band sweeping
        // the mark, clipped to the two shards. Alpha envelopes so
        // it fades in/out instead of popping at the loop point.
        val band = (shimmer * 1.5f - 0.25f) * size.width
        val alpha = kotlin.math.sin(shimmer * Math.PI).toFloat() * 0.28f
        if (alpha > 0.01f) {
            val clip = Path().apply {
                op(leftPath, rightPath, PathOperation.Union)
            }
            clipPath(clip) {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = alpha),
                            Color.Transparent,
                        ),
                        start = Offset(band - size.width * 0.22f, size.height),
                        end = Offset(band + size.width * 0.22f, 0f),
                    ),
                )
            }
        }
    }
}
