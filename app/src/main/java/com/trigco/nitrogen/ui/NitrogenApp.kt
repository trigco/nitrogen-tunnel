package com.trigco.nitrogen.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import android.view.MotionEvent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.net.Uri
import androidx.compose.foundation.text.ClickableText
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle as TextSpanStyle
import androidx.compose.ui.text.style.TextDecoration
import java.io.ByteArrayInputStream
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.zIndex
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.DockedSearchBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trigco.nitrogen.BuildConfig
import com.trigco.nitrogen.R
import com.trigco.nitrogen.core.AppActions
import com.trigco.nitrogen.core.AppLog
import com.trigco.nitrogen.core.ConnectLog
import com.trigco.nitrogen.core.AppShortcuts
import com.trigco.nitrogen.core.PendingAppAction
import com.trigco.nitrogen.core.TunnelActionResult
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.ProfileImport
import com.trigco.nitrogen.core.TunnelController
import com.trigco.nitrogen.core.EngineDiagnostics
import com.trigco.nitrogen.core.ServerIdentityParser
import com.trigco.nitrogen.core.SessionDiag
import com.trigco.nitrogen.core.SessionInfo
import com.trigco.nitrogen.core.SessionStatus
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.core.UpdateInfo
import com.trigco.nitrogen.core.WhatsNewItem
import com.trigco.nitrogen.core.Updater
import com.trigco.nitrogen.model.Carrier
import com.trigco.nitrogen.model.MTU_AUTO
import com.trigco.nitrogen.model.BUFFER_OPTIONS
import com.trigco.nitrogen.model.DNS_WORKER_OPTIONS
import com.trigco.nitrogen.model.MTU_OPTIONS
import com.trigco.nitrogen.model.DnsRecordType
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.isValidPublicKey
import com.trigco.nitrogen.model.isValidTunnelDomain
import com.trigco.nitrogen.data.AutoPoolSelector
import com.trigco.nitrogen.data.AutoPoolStrategy
import com.trigco.nitrogen.data.DefaultServer
import com.trigco.nitrogen.data.DefaultServerList
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.data.PanelSubscription
import com.trigco.nitrogen.data.DeviceHwid
import com.trigco.nitrogen.data.ExportDuration
import com.trigco.nitrogen.data.Hwid
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.PresetGrid
import com.trigco.nitrogen.data.ServerKeyClient
import com.trigco.nitrogen.data.XraySubscriptionStore
import android.widget.Toast
import com.trigco.nitrogen.service.NitrogenTileService
import com.trigco.nitrogen.service.NitrogenVpnService
import com.trigco.nitrogen.ui.theme.ColorPreset
import com.trigco.nitrogen.ui.theme.HeroGradient
import com.trigco.nitrogen.ui.theme.HeroPattern
import com.trigco.nitrogen.ui.theme.LocalPresetPersonality
import com.trigco.nitrogen.ui.theme.NitrogenBrand
import com.trigco.nitrogen.ui.theme.ShapeKind
import com.trigco.nitrogen.ui.theme.personalityFor
import com.trigco.nitrogen.ui.theme.expressive
import com.trigco.nitrogen.ui.theme.presetScheme
import com.trigco.nitrogen.ui.theme.NitrogenPillShape
import com.trigco.nitrogen.ui.theme.ThemeMode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Hero surface from color-scheme roles only (v0.8.10): the home /
 * resolver / updater heroes follow the active scheme — dynamic
 * wallpaper color on Android 12+, brand scheme otherwise — in
 * connected AND disconnected states. No hardcoded greens: the
 * gradient runs rich primary/tertiary stops (see below) and
 * foregrounds are contrast-picked against the actual stops via
 * [heroForeground] / [heroAccent] — never a fixed on-container
 * role, which is a dark tone in light schemes.
 */
/**
 * Read an imported profile file with the size cap enforced
 * DURING the read: readBytes() first and checking after lets a
 * huge picked/shared file OOM the app before the cap fires.
 */
private fun readBoundedProfileBytes(
    input: java.io.InputStream,
): ByteArray {
    val limit = ProfileNit.MAX_FILE_BYTES
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > limit) {
            throw ProfileNit.NitException(
                "File is too large to be a profile.",
            )
        }
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

@Composable
private fun heroStops(active: Boolean): List<Color> {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    // Rich expressive stops (v0.8.22): container roles alone are
    // pale T90 in light schemes and some OEM dynamic-dark schemes
    // (vivo) also return washed-out light containers, giving a
    // pale hero with white text. Blend containers toward their
    // saturated primary/secondary/tertiary family, then deepen
    // any still-light stop toward black so the hero is always a
    // rich tonal surface and white/on-hero text keeps AA contrast.
    val primary = richStop(colors.primaryContainer, colors.primary)
    val secondary = richStop(colors.secondaryContainer, colors.secondary)
    val tertiary = richStop(colors.tertiaryContainer, colors.tertiary)
    if (!active) return listOf(primary, tertiary)
    return when (personality.gradient) {
        HeroGradient.PrimaryTertiary -> listOf(primary, tertiary)
        HeroGradient.TertiaryPrimary -> listOf(tertiary, primary)
        HeroGradient.PrimarySecondary ->
            listOf(primary, secondary, tertiary)
        HeroGradient.SecondaryTertiary ->
            listOf(secondary, primary, tertiary)
        HeroGradient.DeepPrimary ->
            listOf(lerp(primary, Color.Black, 0.18f), primary, tertiary)
        HeroGradient.PrimaryGlow ->
            listOf(primary, lerp(tertiary, colors.tertiary, 0.25f), secondary)
    }
}

@Composable
internal fun heroBrush(active: Boolean): Brush =
    Brush.linearGradient(colors = heroStops(active))

/**
 * Contrast-safe hero foreground: best WCAG contrast against the
 * actual rich hero stops, white/black included as candidates so
 * a readable foreground is always available.
 */
@Composable
internal fun heroForeground(): Color {
    val colors = MaterialTheme.colorScheme
    return heroAccent(
        listOf(
            Color.White, colors.onPrimary, colors.inverseOnSurface,
            colors.onPrimaryContainer, colors.onSurface, Color.Black,
        ),
    )
}

/**
 * Best-contrast member of a scheme family against the actual rich
 * hero stops. No single role is light in both schemes (light
 * primary/error are dark tones, dark primary/error are pale), so
 * hero accents — ring, dots, error text — must pick from the
 * family instead of naming one role, or they vanish into the
 * rich hero in light schemes.
 */
@Composable
internal fun heroAccent(candidates: List<Color>): Color {
    val stops = heroStops(active = true) + heroStops(active = false)
    fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble() + 0.05
        val lb = b.luminance().toDouble() + 0.05
        return maxOf(la, lb) / minOf(la, lb)
    }
    return candidates.maxByOrNull { fg ->
        stops.minOf { contrast(fg, it) }
    } ?: candidates.first()
}

/**
 * Personality pattern overlay for hero surfaces (v0.8.15): dots,
 * waves, rings, bands... drawn in the hero foreground at low alpha
 * so text contrast is unaffected. One Canvas, no animation.
 */
@Composable
private fun HeroPatternOverlay(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val pattern = LocalPresetPersonality.current.pattern
    val ink = heroForeground()
    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        when (pattern) {
            HeroPattern.GlowCircles -> {
                drawCircle(ink.copy(alpha = 0.06f), w * 0.30f,
                    Offset(w * 0.92f, -h * 0.10f))
                drawCircle(colors.primary.copy(alpha = 0.10f), w * 0.26f,
                    Offset(-w * 0.05f, h * 1.02f))
            }
            HeroPattern.Dots -> {
                val step = 34f
                var row = 0
                var y = step / 2
                while (y < h) {
                    var x = if (row % 2 == 0) step / 2 else step
                    while (x < w) {
                        drawCircle(ink.copy(alpha = 0.10f), 3.2f, Offset(x, y))
                        x += step
                    }
                    y += step; row++
                }
            }
            HeroPattern.Rings -> {
                for (i in 1..4) {
                    drawCircle(
                        ink.copy(alpha = 0.10f - i * 0.015f),
                        w * 0.14f * i,
                        Offset(w * 0.88f, h * 0.08f),
                        style = DrawStroke(width = 5f),
                    )
                }
            }
            HeroPattern.DiagonalBands -> {
                var x = -h
                while (x < w) {
                    drawLine(
                        ink.copy(alpha = 0.07f),
                        Offset(x, h), Offset(x + h, 0f), strokeWidth = 16f,
                    )
                    x += 52f
                }
            }
            HeroPattern.Waves -> {
                for (band in 0..3) {
                    val baseY = h * (0.18f + band * 0.22f)
                    val path = androidx.compose.ui.graphics.Path()
                    path.moveTo(0f, baseY)
                    var x = 0f
                    while (x < w) {
                        path.quadraticBezierTo(
                            x + w * 0.08f, baseY - 22f,
                            x + w * 0.16f, baseY,
                        )
                        path.quadraticBezierTo(
                            x + w * 0.24f, baseY + 22f,
                            x + w * 0.32f, baseY,
                        )
                        x += w * 0.32f
                    }
                    drawPath(path, ink.copy(alpha = 0.09f),
                        style = DrawStroke(width = 5f))
                }
            }
            HeroPattern.Grid -> {
                var x = 36f
                while (x < w) {
                    drawLine(ink.copy(alpha = 0.06f),
                        Offset(x, 0f), Offset(x, h), strokeWidth = 2f)
                    x += 36f
                }
                var y = 36f
                while (y < h) {
                    drawLine(ink.copy(alpha = 0.06f),
                        Offset(0f, y), Offset(w, y), strokeWidth = 2f)
                    y += 36f
                }
            }
            HeroPattern.Sunburst -> {
                val cx = w * 0.90f; val cy = -h * 0.05f
                for (i in 0..11) {
                    val a = Math.PI * i / 12.0
                    drawLine(
                        ink.copy(alpha = 0.08f),
                        Offset(cx, cy),
                        Offset(
                            cx + (kotlin.math.cos(a) * w * 0.55f).toFloat(),
                            cy + (kotlin.math.sin(a) * w * 0.55f).toFloat(),
                        ),
                        strokeWidth = 7f,
                    )
                }
            }
            HeroPattern.Petals -> {
                val spots = listOf(
                    0.88f to 0.10f, 0.70f to 0.30f, 0.08f to 0.88f,
                    0.24f to 0.70f, 0.95f to 0.55f,
                )
                spots.forEach { (fx, fy) ->
                    drawOval(
                        ink.copy(alpha = 0.08f),
                        topLeft = Offset(w * fx - 34f, h * fy - 18f),
                        size = Size(68f, 36f),
                    )
                }
            }
            HeroPattern.Peaks -> {
                val path = androidx.compose.ui.graphics.Path()
                path.moveTo(0f, h)
                val peaks = listOf(0.16f, 0.42f, 0.30f, 0.58f, 0.40f, 0.66f)
                peaks.forEachIndexed { i, fy ->
                    path.lineTo(w * (i + 1) / (peaks.size + 1), h * (1f - fy * 0.55f))
                }
                path.lineTo(w, h)
                path.close()
                drawPath(path, ink.copy(alpha = 0.08f))
            }
            HeroPattern.Crosshatch -> {
                var x = -h
                while (x < w) {
                    drawLine(ink.copy(alpha = 0.05f),
                        Offset(x, h), Offset(x + h, 0f), strokeWidth = 2.5f)
                    drawLine(ink.copy(alpha = 0.05f),
                        Offset(x, 0f), Offset(x + h, h), strokeWidth = 2.5f)
                    x += 30f
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// M3 Expressive motion + pill system (v0.8.9)
//
// Google M3 motion is spring-based, not linear tweens: spatial moves use a
// slightly under-damped spring (gentle overshoot, settles fast), effects
// (alpha/color) use a critically-damped spring. Every interactive pill
// scales on press through its interactionSource, labels never wrap, and
// list content rises in with a short stagger. Infinite animation runs
// ONLY while connecting — disconnected/connected states are static so
// the connect screen costs no battery at idle.
// ---------------------------------------------------------------------------

/** Spatial spring: position/scale, soft overshoot (M3 expressive). */
private fun <T> expressiveSpring() = spring<T>(
    dampingRatio = 0.82f,
    stiffness = Spring.StiffnessMediumLow,
)

/** Effects spring: alpha/color, no overshoot. */
private fun <T> effectsSpring() = spring<T>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMedium,
)

/** Press scale for pills/buttons: 0.96 while held, spring back on release. */
@Composable
private fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = expressiveSpring(),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Staggered entrance: fade + 18dp rise on a spring, delayed by [index]
 * (capped, so long lists never crawl). Used for tiles/cards/rows.
 */
@Composable
private fun Modifier.appear(index: Int = 0): Modifier {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay((index.coerceIn(0, 8) * 45).toLong())
        shown = true
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = expressiveSpring(),
        label = "appear",
    )
    return this.graphicsLayer {
        alpha = progress.coerceIn(0f, 1f)
        translationY = (1f - progress) * 18f * density
        val s = 0.97f + 0.03f * progress
        scaleX = s
        scaleY = s
    }
}


// ---------------------------------------------------------------------------
// M3 Expressive shapes (emulated on material3 1.3.1 — the expressive
// shape/morph APIs land in 1.4; upgrading the BOM would force a
// Kotlin/AGP jump, so the shapes are built in Compose instead).
// Icon containers cycle squircle / arch / cookie / leaf with
// primary/secondary/tertiary tonal variety per section, instead of
// every badge being the same mint rounded square.
// ---------------------------------------------------------------------------

/** Scalloped "cookie" shape: 8 soft lobes around a circle. */
private val CookieShape = GenericShape { size, _ ->
    val cx = size.width / 2f
    val cy = size.height / 2f
    val base = size.minDimension / 2f
    val lobes = 8
    for (i in 0 until lobes) {
        val a0 = (i * 2.0 * Math.PI / lobes)
        val a1 = ((i + 0.5) * 2.0 * Math.PI / lobes)
        val a2 = ((i + 1) * 2.0 * Math.PI / lobes)
        val r0 = base * 0.92f
        val r1 = base * 1.0f
        val x0 = cx + (r0 * kotlin.math.cos(a0)).toFloat()
        val y0 = cy + (r0 * kotlin.math.sin(a0)).toFloat()
        val x1 = cx + (r1 * kotlin.math.cos(a1)).toFloat()
        val y1 = cy + (r1 * kotlin.math.sin(a1)).toFloat()
        val x2 = cx + (r0 * kotlin.math.cos(a2)).toFloat()
        val y2 = cy + (r0 * kotlin.math.sin(a2)).toFloat()
        if (i == 0) moveTo(x0, y0)
        quadraticBezierTo(x1, y1, x2, y2)
    }
    close()
}

private enum class BadgeShape { Squircle, Arch, Cookie, Leaf }

private fun BadgeShape.shape(size: androidx.compose.ui.unit.Dp): Shape =
    when (this) {
        BadgeShape.Squircle -> RoundedCornerShape(size * 0.36f)
        BadgeShape.Arch -> RoundedCornerShape(
            topStartPercent = 50,
            topEndPercent = 50,
            bottomEndPercent = 28,
            bottomStartPercent = 28,
        )
        BadgeShape.Cookie -> CookieShape
        BadgeShape.Leaf -> RoundedCornerShape(
            topStartPercent = 52,
            topEndPercent = 14,
            bottomEndPercent = 52,
            bottomStartPercent = 14,
        )
    }

/** Deterministic per-section variety: same title, same shape/tone. */
private fun badgeShapeFor(key: String): BadgeShape =
    BadgeShape.entries[(key.hashCode() and Int.MAX_VALUE) % BadgeShape.entries.size]

@Composable
private fun badgeColorsFor(key: String): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    return when ((key.hashCode() and Int.MAX_VALUE) % 3) {
        0 -> colors.primaryContainer to colors.onPrimaryContainer
        1 -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
}

/**
 * M3 Expressive morphing loading indicator (emulated): a cookie
 * blob that rotates and pulses its scallops on springs. Runs ONLY
 * while a check/download is in flight — never at idle (battery).
 */
@Composable
private fun MorphingLoadingIndicator(
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 44.dp,
) {
    val colors = MaterialTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "morphLoader")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "morphRotation",
    )
    val pulse by transition.animateFloat(
        initialValue = 0.86f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "morphPulse",
    )
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(size)
                .graphicsLayer {
                    rotationZ = rotation
                    scaleX = pulse
                    scaleY = pulse
                }
                .background(colors.primaryContainer, CookieShape),
        )
        Icon(
            NitrogenIcons.Update,
            contentDescription = "Loading",
            tint = colors.onPrimaryContainer,
            modifier = Modifier.size(size * 0.52f),
        )
    }
}

/** Real M3 docked search bar (material3 1.3 inputField API). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NitrogenSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    DockedSearchBar(
        inputField = {
            SearchBarDefaults.InputField(
                query = query,
                onQueryChange = onQueryChange,
                onSearch = { },
                expanded = false,
                onExpandedChange = { },
                placeholder = {
                    NitrogenText(
                        placeholder,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(NitrogenIcons.Search, contentDescription = null)
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(
                                NitrogenIcons.Close,
                                contentDescription = "Clear search",
                            )
                        }
                    }
                } else {
                    null
                },
            )
        },
        expanded = false,
        onExpandedChange = { },
        modifier = modifier.fillMaxWidth(),
        shape = NitrogenPillShape,
        colors = SearchBarDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) { }
}

/** Single-line pill label: never wraps, ellipsizes instead. */
@Composable
private fun PillLabel(text: String) {
    NitrogenText(
        text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

internal enum class PillKind { Filled, Tonal, Outlined }

/**
 * The one pill button used across the app: 52dp (56 for primary CTAs),
 * full-radius, 20dp icon + 8dp gap, single-line label, press scale,
 * filled/tonal/outlined hierarchy.
 */
@Composable
internal fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    kind: PillKind = PillKind.Filled,
    enabled: Boolean = true,
    height: androidx.compose.ui.unit.Dp = 52.dp,
    compact: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    // Expressive press morph: pill corners tighten while held.
    val pressed by interaction.collectIsPressedAsState()
    val cornerPercent by animateFloatAsState(
        targetValue = if (pressed) 30f else 50f,
        animationSpec = expressiveSpring(),
        label = "pillMorph",
    )
    // Chip/button shape is a personality token: pill presets keep
    // the morphing pill, leaf/arch/sharp presets reshape every
    // button (press morph still tightens the corners).
    val personality = LocalPresetPersonality.current
    val morphShape = when (personality.chipShape) {
        ShapeKind.Pill, ShapeKind.Cookie ->
            RoundedCornerShape(percent = cornerPercent.toInt())
        ShapeKind.Leaf -> RoundedCornerShape(
            topStartPercent = cornerPercent.toInt(),
            topEndPercent = 18,
            bottomEndPercent = cornerPercent.toInt(),
            bottomStartPercent = 18,
        )
        ShapeKind.Arch -> RoundedCornerShape(
            topStartPercent = cornerPercent.toInt(),
            topEndPercent = cornerPercent.toInt(),
            bottomEndPercent = 20,
            bottomStartPercent = 20,
        )
        ShapeKind.Squircle -> RoundedCornerShape(percent = 34)
        ShapeKind.Sharp -> RoundedCornerShape(percent = 18)
    }
    val content: @Composable () -> Unit = {
        if (icon != null) {
            Icon(
                icon, contentDescription = null,
                modifier = Modifier.size(if (compact) 17.dp else 20.dp),
            )
            Spacer(Modifier.width(if (compact) 5.dp else 8.dp))
        }
        PillLabel(text)
    }
    val mod = modifier
        .height(height)
        .pressScale(interaction)
    when (kind) {
        PillKind.Filled -> Button(
            onClick = onClick,
            enabled = enabled,
            shape = morphShape,
            interactionSource = interaction,
            contentPadding = PaddingValues(horizontal = if (compact) 10.dp else 20.dp),
            modifier = mod,
        ) { content() }
        // Tonal = primaryContainer (not the M3 default
        // secondaryContainer): on surfaceContainer toolbars/cards
        // secondaryContainer blended into the container; the
        // primary tonal step stays clearly separated while still
        // reading below the filled primary CTA.
        PillKind.Tonal -> FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            shape = morphShape,
            interactionSource = interaction,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor =
                    MaterialTheme.colorScheme.primaryContainer,
                contentColor =
                    MaterialTheme.colorScheme.onPrimaryContainer,
            ),
            contentPadding = PaddingValues(horizontal = if (compact) 10.dp else 20.dp),
            modifier = mod,
        ) { content() }
        PillKind.Outlined -> OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = morphShape,
            interactionSource = interaction,
            border = BorderStroke(
                1.5.dp,
                if (enabled) {
                    MaterialTheme.colorScheme.outline
                } else {
                    MaterialTheme.colorScheme.outline
                        .copy(alpha = 0.35f)
                },
            ),
            contentPadding = PaddingValues(horizontal = if (compact) 10.dp else 20.dp),
            modifier = mod,
        ) { content() }
    }
}

/**
 * Duotone icon badge in an expressive container shape (squircle /
 * arch / cookie / leaf) with primary/secondary/tertiary tonal
 * variety keyed by the icon, so sections don't all read as the
 * same mint square. A small offset accent disc sits behind the
 * glyph — consistent everywhere (section headers, info cards,
 * What's New rows, About rows).
 */
@Composable
internal fun IconBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 40.dp,
    shapeKey: String = icon.name,
    container: Color? = null,
    content: Color? = null,
    accent: Color? = null,
) {
    val (defaultContainer, defaultContent) = badgeColorsFor(shapeKey)
    val container = container ?: defaultContainer
    val content = content ?: defaultContent
    // Accent disc family rotates opposite the container family
    // (same hash), so it never matches the badge and disappears.
    val scheme = MaterialTheme.colorScheme
    val accent = accent ?: when (
        (shapeKey.hashCode() and Int.MAX_VALUE) % 3
    ) {
        0 -> scheme.tertiaryContainer
        1 -> scheme.primaryContainer
        else -> scheme.secondaryContainer
    }
    val shape = badgeShapeFor(shapeKey).shape(size)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .offset(x = size * 0.18f, y = size * 0.18f)
                .size(size * 0.55f)
                .background(accent.copy(alpha = 0.55f), CircleShape),
        )
        Icon(
            icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(size * 0.54f),
        )
    }
}

/**
 * Premium expressive fact pill (updater sheet, v0.8.14): each pill
 * gets a deterministic shape (pill / leaf / squircle-arch) and
 * tonal family by [index], an icon in its own mini disc, a soft
 * shadow and a staggered spring entrance — instead of identical
 * flat secondaryContainer chips. Single line, never wraps.
 */
@Composable
private fun MetaChip(icon: ImageVector?, text: String, index: Int = 0) {
    val colors = MaterialTheme.colorScheme
    val (container, content, disc, onDisc) = when (index % 3) {
        0 -> listOf(
            colors.primaryContainer, colors.onPrimaryContainer,
            colors.primary, colors.onPrimary,
        )
        1 -> listOf(
            colors.secondaryContainer, colors.onSecondaryContainer,
            colors.secondary, colors.onSecondary,
        )
        else -> listOf(
            colors.tertiaryContainer, colors.onTertiaryContainer,
            colors.tertiary, colors.onTertiary,
        )
    }
    // Shape follows the preset personality; tonal family rotates.
    val shape = LocalPresetPersonality.current.chip()
    Surface(
        shape = shape,
        color = container,
        contentColor = content,
        border = BorderStroke(1.dp, disc.copy(alpha = 0.45f)),
        shadowElevation = 3.dp,
        // Cap chip width so a long file name / domain ellipsizes
        // inside the pill instead of overflowing the sheet.
        modifier = Modifier.appear(index).widthIn(max = 264.dp),
    ) {
        Row(
            Modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(disc),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = onDisc,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
            NitrogenText(
                text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/**
 * Expressive segmented control (v0.8.11), replacing the stock M3
 * SegmentedButtonRow: the stock selected segment is a square-cornered
 * rectangle flush inside the pill outline (owner screenshot), which
 * reads broken next to every other pill in the app. Here the track is
 * a rounded pill with an inset, fully-rounded selected indicator that
 * slides between segments on the expressive spring (with a slight
 * scale morph while travelling), the check icon expands/fades in, and
 * label/icon colors cross-fade. [selectedIndex] may be -1 (no segment
 * matches the current value — e.g. a custom record selection); the
 * indicator then fades out instead of pointing at a wrong segment.
 */
@Composable
internal fun ExpressiveSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icons: List<ImageVector?> = emptyList(),
    height: androidx.compose.ui.unit.Dp = 52.dp,
) {
    val colors = MaterialTheme.colorScheme
    // 4-5 segments (Servers tabs): icons drop and type steps
    // down so every label fits whole at 360dp; segments stay
    // exactly equal width.
    val compact = options.size >= 4
    val indicatorPos by animateFloatAsState(
        targetValue = selectedIndex.coerceAtLeast(0).toFloat(),
        animationSpec = expressiveSpring(),
        label = "segmentedIndicator",
    )
    val indicatorAlpha by animateFloatAsState(
        targetValue = if (selectedIndex >= 0) 1f else 0f,
        animationSpec = effectsSpring(),
        label = "segmentedIndicatorAlpha",
    )
    // Shape morph while travelling: stretch a touch mid-slide,
    // settle back to the exact segment width.
    val travel = kotlin.math.abs(indicatorPos - selectedIndex.coerceAtLeast(0))
    Surface(
        shape = NitrogenPillShape,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
        modifier = modifier.fillMaxWidth().height(height),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(4.dp).selectableGroup(),
        ) {
            val segmentWidth = maxWidth / options.size
            Box(
                Modifier
                    .offset(x = segmentWidth * indicatorPos)
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        alpha = indicatorAlpha
                        scaleX = 1f + (travel.coerceAtMost(1f) * 0.06f)
                        scaleY = 1f - (travel.coerceAtMost(1f) * 0.05f)
                    }
                    .clip(NitrogenPillShape)
                    .background(colors.primary),
            )
            Row(Modifier.fillMaxSize()) {
                options.forEachIndexed { index, label ->
                    val selected = index == selectedIndex
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) {
                            colors.onPrimary
                        } else {
                            colors.onSurfaceVariant
                        },
                        animationSpec = effectsSpring(),
                        label = "segmentedContent",
                    )
                    Row(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(NitrogenPillShape)
.clickable(role = Role.Tab) { onSelect(index) }
                            .semantics { this.selected = selected }
                            .padding(
                                horizontal = if (compact) 2.dp else 6.dp,
                            ),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val icon = if (compact) {
                            null
                        } else {
                            icons.getOrNull(index)
                        }
                        if (icon != null) {
                            Icon(
                                icon,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                        } else if (!compact) {
                            AnimatedVisibility(
                                visible = selected,
                                enter = expandHorizontally(
                                    expressiveSpring(),
                                ) + fadeIn(effectsSpring()) +
                                    scaleIn(expressiveSpring()),
                                exit = shrinkHorizontally(
                                    expressiveSpring(),
                                ) + fadeOut(effectsSpring()) +
                                    scaleOut(effectsSpring()),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        NitrogenIcons.Check,
                                        contentDescription = null,
                                        tint = contentColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                            }
                        }
                        NitrogenText(
                            label,
                            style = if (compact) {
                                MaterialTheme.typography.labelMedium
                            } else {
                                MaterialTheme.typography.labelLarge
                            },
                            fontWeight = FontWeight.Bold,
                            color = contentColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Premium M3 snackbar host (v0.8.11): inverse-surface container,
 * expressive 24dp shape, leading icon keyed to the message, bold
 * inverse-primary action (e.g. Undo after clearing logs), dismiss
 * affordance, spring rise/scale entrance. Scaffold already anchors
 * the host above the bottom navigation bar; padding keeps it off the
 * screen edges. Used for every snackbar in the app.
 */
@Composable
private fun NitrogenSnackbarHost(hostState: SnackbarHostState) {
    val colors = MaterialTheme.colorScheme
    SnackbarHost(
        hostState = hostState,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    ) { data ->
        var shown by remember(data) { mutableStateOf(false) }
        LaunchedEffect(data) { shown = true }
        val progress by animateFloatAsState(
            targetValue = if (shown) 1f else 0f,
            animationSpec = expressiveSpring(),
            label = "snackbarEntrance",
        )
        val message = data.visuals.message
        val lower = message.lowercase()
        val icon = when {
            "clear" in lower -> NitrogenIcons.Delete
            "copied" in lower || "copy" in lower -> NitrogenIcons.Copy
            "fail" in lower || "error" in lower || "wrong" in lower ->
                NitrogenIcons.Error
            "import" in lower -> NitrogenIcons.Import
            "saved" in lower || "export" in lower -> NitrogenIcons.Export
            "removed" in lower -> NitrogenIcons.CheckCircle
            else -> NitrogenIcons.Sparkles
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colors.inverseSurface,
            contentColor = colors.inverseOnSurface,
            border = BorderStroke(
                1.dp,
                colors.inversePrimary.copy(alpha = 0.35f),
            ),
            shadowElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = progress.coerceIn(0f, 1f)
                    translationY = (1f - progress) * 28f * density
                    val sc = 0.96f + 0.04f * progress
                    scaleX = sc
                    scaleY = sc
                },
        ) {
            Row(
                Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            colors.inverseOnSurface.copy(alpha = 0.14f),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = colors.inversePrimary,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                NitrogenText(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                data.visuals.actionLabel?.let { action ->
                    TextButton(onClick = { data.performAction() }) {
                        NitrogenText(
                            action,
                            color = colors.inversePrimary,
                            fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (data.visuals.withDismissAction) {
                    IconButton(
                        onClick = { data.dismiss() },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            NitrogenIcons.Close,
                            contentDescription = "Dismiss",
                            tint = colors.inverseOnSurface.copy(alpha = 0.75f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Live Auto pool session (v0.8.54): the panel pool + connect
 * options chosen in the Auto sheet, the server currently
 * connected, and the failure/health bookkeeping that drives
 * rotation. One session at a time; manual disconnect, manual
 * server pick or profile switch ends it.
 */
private class AutoSession(
    var serverList: DefaultServerList,
    val options: DefaultConnectOptions,
) {
    var current: DefaultServer? = null
    val failedIds = mutableSetOf<String>()
    var wasConnected = false
    var rotating = false
    var connectedSinceMs = 0L
    var lastHealthMs = 0L
    var unhealthyStreak = 0
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NitrogenApp(
    viewModel: MainViewModel = viewModel(),
    themeMode: ThemeMode = ThemeMode.Dark,
    colorPreset: ColorPreset = ColorPreset.Dynamic,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onColorPresetChange: (ColorPreset) -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var tab by remember { mutableIntStateOf(0) }
    val profile by viewModel.profile.collectAsState()
    val profileLibrary by viewModel.library.collectAsState()
    val socksStatus by viewModel.status.collectAsState()
    val vpnStatus by NitrogenVpnService.status.collectAsState()
    // Status shown is exactly what the Go core reported — the UI never
    // invents a "connected" state of its own.
    // OpenVPN always runs in the VPN service, whatever the DNS
    // mode toggle says.
    val status = if (profile.isVpnEngine || profile.mode == TunnelMode.VPN) {
        vpnStatus
    } else {
        socksStatus
    }
    val context = LocalContext.current

    // Update pill: check once on launch (silently). Previously there
    // was no auto-check and no pill at all — the only entry point was
    // a Settings button, so owners never saw that an update existed.
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var showUpdateSheet by remember { mutableStateOf(false) }
    var installLaunched by remember { mutableStateOf(false) }
    val appScope = rememberCoroutineScope()
    // Stale-offer guard: an offer fetched before an install must never
    // survive it. On every resume (returning from the installer, or
    // just foregrounding) re-validate against the installed version;
    // after an install launch, re-check the channels so a cancelled
    // installer restores a still-valid offer and a completed one
    // clears it for good.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val offer = availableUpdate
        if (offer != null &&
            !Updater.isNewer(offer, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        ) {
            availableUpdate = null
            AppLog.add("update", "Cleared stale update offer v${offer.version}")
        }
        if (installLaunched) {
            installLaunched = false
            appScope.launch {
                try {
                    val info = Updater.checkLatest()
                    availableUpdate = info?.takeIf {
                        Updater.isNewer(
                            it,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                        )
                    }
                } catch (_: Exception) {
                    // Keep cleared; next launch re-checks silently.
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        try {
            val info = Updater.checkLatest()
            if (info != null &&
                Updater.isNewer(info, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            ) {
                availableUpdate = info
                AppLog.add("update", "Update available: v${info.version}")
            } else {
                AppLog.add(
                    "update",
                    "Up to date (installed ${BuildConfig.VERSION_NAME}" +
                        (info?.let { ", latest ${it.version}" } ?: ", none published") +
                        ")",
                )
            }
        } catch (e: Exception) {
            AppLog.add(
                "update",
                "Auto update check failed: " +
                    com.trigco.nitrogen.core.SafeError
                        .sanitize(e.message),
            )
        }
    }

    // Feed engine status into the in-app log. Locked profiles log
    // state only — the raw engine message names resolver/record.
    var lastLoggedStatus by remember { mutableStateOf("") }
    LaunchedEffect(status.state, status.message, profile.locked) {
        val key = "${status.state}|${status.message}|${profile.locked}"
        if (key == lastLoggedStatus) return@LaunchedEffect
        lastLoggedStatus = key
        if (profile.locked) {
            AppLog.add("tunnel", "State: ${status.state} (locked profile)")
        } else if (status.message.isNotBlank()) {
            AppLog.add(
                "tunnel",
                "${status.state}: " +
                    com.trigco.nitrogen.core.SafeError
                        .redactIdentifiers(status.message),
            )
        } else {
            AppLog.add("tunnel", "State: ${status.state}")
        }
    }

    // First VPN connect: if the app is not exempt from battery
    // optimization, ask once — aggressive OEM battery savers were
    // killing the VPN after ~1 minute. Passed to TunnelController
    // as its pre-permission hook so the prompt keeps its exact
    // place in the flow (after guards, before the consent dialog).
    fun maybeRequestBatteryExemption() {
        try {
            val prefs = context.getSharedPreferences(
                "nitrogen_ui", android.content.Context.MODE_PRIVATE,
            )
            if (prefs.getBoolean("battery_prompt_shown", false)) return
            val power = context.getSystemService(
                android.content.Context.POWER_SERVICE,
            ) as android.os.PowerManager
            if (power.isIgnoringBatteryOptimizations(context.packageName)) {
                return
            }
            prefs.edit().putBoolean("battery_prompt_shown", true).apply()
            context.startActivity(
                Intent(
                    android.provider.Settings
                        .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:${context.packageName}"),
                ),
            )
        } catch (_: Exception) {
        }
    }

    /**
     * Connect through the shared [TunnelController] (v0.8.16) — the
     * same path the Quick Settings tile and launcher shortcuts use,
     * with identical guards, server-locked revalidation and start
     * extras. The in-memory [profile] is passed so a just-changed
     * setting connects exactly as shown. [onNeedsVpnPermission]
     * surfaces the system consent dialog; guard failures toast the
     * controller's message (the same texts the UI always showed).
     */
    var showEngineSheet by remember { mutableStateOf(false) }

    // Latest panel payload (v0.8.55): cached instantly, then
    // AnnouncementHost/servers screen feed fresh copies in.
    // Drives the Home subscription card + Access blocked sheet.
    var announcementFeed by remember {
        mutableStateOf<DefaultServerList?>(
            DefaultServers.loadCache(context),
        )
    }
    val subscription = announcementFeed?.subscription
    val bannedSubscription = subscription?.takeIf { it.accessBlocked }
    var showBlockedSheet by remember { mutableStateOf(false) }
    var blockedDismissedKey by remember { mutableStateOf("") }

    fun connectViaController(onNeedsVpnPermission: () -> Unit) {
        // Panel-banned device: sheet, never a connect attempt.
        if (bannedSubscription != null) {
            showBlockedSheet = true
            return
        }
        appScope.launch {
            val outcome = TunnelController.connect(
                context,
                profileOverride = profile,
                onBeforeVpnPermission = ::maybeRequestBatteryExemption,
            )
            when (outcome.result) {
                TunnelActionResult.NeedsVpnPermission ->
                    onNeedsVpnPermission()
                TunnelActionResult.NeedsEngineDownload ->
                    showEngineSheet = true
                TunnelActionResult.AccessBlocked ->
                    showBlockedSheet = true
                TunnelActionResult.Started,
                TunnelActionResult.AlreadyActive -> Unit
                else -> if (outcome.message.isNotBlank()) {
                    Toast.makeText(
                        context, outcome.message, Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            // Consent granted: connect again through the controller
            // (guards + revalidation re-run, permission now passes).
            connectViaController(onNeedsVpnPermission = {})
        }
    }

    var autoSession by remember {
        mutableStateOf<AutoSession?>(null)
    }

    fun toggleConnection() {
        if (TunnelController.isAnyActive()) {
            // Manual disconnect ends any Auto session.
            autoSession = null
            appScope.launch { TunnelController.disconnect(context) }
            return
        }
        connectViaController(
            onNeedsVpnPermission = {
                VpnService.prepare(context)?.let { prepareIntent ->
                    vpnPermissionLauncher.launch(prepareIntent)
                }
            },
        )
    }

    fun disconnectIfConnected() {
        if (status.state == TunnelState.CONNECTED ||
            status.state == TunnelState.CONNECTING
        ) {
            toggleConnection()
        }
    }

    // Instant panel delivery: fetch on launch, on every
    // foreground, and every 60s while open — a publish (new
    // subscription, ban, disable) lands immediately, not
    // after a minute. DefaultServers.fetch is single-flight,
    // so overlapping triggers share one request. Each fresh
    // payload also prefetches due/new subscription lists in
    // parallel, so Servers -> Xray opens already populated.
    // Failures keep the last known feed.
    fun refreshPanelFeed() {
        appScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                runCatching { DefaultServers.fetch(context) }
                    .getOrNull()
            } ?: return@launch
            announcementFeed = fresh
            withContext(Dispatchers.IO) {
                runCatching {
                    XraySubscriptionStore(context).refreshDue(
                        fresh.xraySubscriptions,
                        authoritative = true,
                    )
                }
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshPanelFeed()
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            refreshPanelFeed()
        }
    }

    // Panel ban discovered (cache or fresh payload): kill any
    // live tunnel and show Access blocked once per ban state;
    // dismissing keeps the Home card + connect guard.
    LaunchedEffect(bannedSubscription) {
        val banned = bannedSubscription ?: return@LaunchedEffect
        autoSession = null
        if (TunnelController.isAnyActive()) {
            TunnelController.disconnect(context)
        }
        val key = banned.reason + "|" + banned.banExpiry
        if (key != blockedDismissedKey) {
            showBlockedSheet = true
        }
    }

    val colors = MaterialTheme.colorScheme
    // Premium in-app launch surface after the system splash; dismisses
    // itself via callback (~1.5s) and never blocks the tunnel state.
    var showLaunch by remember { mutableStateOf(true) }
    var showAddProfile by remember { mutableStateOf(false) }
    var showHotspot by remember { mutableStateOf(false) }
    var showServers by remember { mutableStateOf(false) }
    LaunchedEffect(profile.profileType) {
        if (profile.isVpnEngine && (tab == 1 || tab == 2)) {
            tab = 0
        }
    }
    // Default server failed -> auto-fallback to the
    // opposite-proto sibling (same city first) once.
    var fallbackAction by remember {
        mutableStateOf<(() -> Unit)?>(null)
    }
    LaunchedEffect(status.state, status.ovpnError?.stage) {
        if (status.state == TunnelState.ERROR) {
            val action = fallbackAction
            fallbackAction = null
            // Opposite-proto fallback only when the server
            // never answered (timeout / unreachable): an
            // auth or config error fails identically on the
            // sibling and the retry just doubles the wait
            // before the real error shows.
            val stage = status.ovpnError?.stage
            if (stage ==
                com.trigco.nitrogen.core.OpenVpnErrorStage.TIMEOUT ||
                stage == com.trigco.nitrogen.core
                    .OpenVpnErrorStage.NETWORK_UNREACHABLE
            ) {
                if (action != null) {
                    ConnectLog.fallback(
                        "opposite-proto",
                        stage.name.lowercase(),
                    )
                }
                action?.invoke()
            }
        }
        if (status.state == TunnelState.CONNECTED) {
            fallbackAction = null
        }
    }

    // ---- Auto pool session manager (v0.8.54) ----
    // Pool filtered to TCP when the chosen mode needs it
    // (proxy/payload/SNI); Direct uses the whole pool.
    fun autoPoolFor(session: AutoSession): List<DefaultServer> {
        val pool = session.serverList.poolServers()
        return if (session.options.mode == OvpnMode.DIRECT) {
            pool
        } else {
            pool.filter { it.isTcp }
        }
    }

    // Parallel ping sweep, 40 in flight, no chunk barrier
    // (a silent host used to stall its whole chunk). The app
    // is VPN-disallowed, so health pings bypass the tunnel
    // and stay honest.
    suspend fun measureAutoPings(
        pool: List<DefaultServer>,
    ): Map<String, Int> = withContext(Dispatchers.IO) {
        ConnectLog.pingSweepStart("auto", pool.size, pool.size)
        val sweepStartMs = System.currentTimeMillis()
        val gate = Semaphore(24)
        val results = pool.map { server ->
            async {
                gate.withPermit {
                    server.id to DefaultServers.pingMs(server)
                }
            }
        }.awaitAll().toMap()
        val ok = results.values.count { it > 0 }
        ConnectLog.pingSweepDone(
            "auto", pool.size, results.size, ok,
            results.size - ok,
            System.currentTimeMillis() - sweepStartMs,
        )
        results
    }

    // Create the ephemeral Auto profile and connect. Returns
    // false when profile creation refuses (bad config/creds) so
    // the caller can mark the server failed and rotate.
    suspend fun connectAutoServer(
        session: AutoSession,
        server: DefaultServer,
    ): Boolean {
        val options = session.options
        val ok = viewModel.createDefaultServerProfile(
            name = "Auto · ${server.displayName}",
            config = server.effectiveConfig,
            mode = options.mode,
            username = session.serverList.username,
            altUsername = session.serverList.altUsername,
            altPassword = session.serverList.altPassword,
            password = session.serverList.password,
            proxyHost = options.proxyHost,
            proxyPort = options.proxyPort,
            proxyUsername = options.proxyUsername,
            proxyPassword = options.proxyPassword,
            payload = options.payload,
            sni = options.sni,
            icon = server.icon, flagCode = server.flagCode,
            credSource = server.cred,
            perServerUsername = server.username,
            perServerPassword = server.password,
        )
        if (!ok) return false
        session.current = server
        // Pool rotation is Auto's rescue; the same-country
        // UDP->TCP fallback must not also fire.
        fallbackAction = null
        if (TunnelController.isAnyActive()) {
            TunnelController.disconnect(context)
            // Disconnect is fire-and-forget; wait for the
            // service to actually stop before toggling, or the
            // toggle would read as a disconnect.
            var waited = 0
            while (TunnelController.isAnyActive() && waited < 60) {
                delay(100)
                waited++
            }
        }
        viewModel.toggleConnection()
        return true
    }

    fun endAutoAllFailed(session: AutoSession) {
        if (autoSession === session) autoSession = null
        Toast.makeText(
            context,
            "Auto: every pool server failed. " +
                "Pick a server manually.",
            Toast.LENGTH_LONG,
        ).show()
    }

    // Rotate to the next pool server. Problem rotation excludes
    // the current server for the rest of the cycle; timer /
    // faster-server rotation excludes it only for this pick.
    fun rotateAuto(session: AutoSession, markCurrentFailed: Boolean) {
        if (session.rotating || autoSession !== session) return
        session.rotating = true
        appScope.launch {
            try {
                val current = session.current
                if (markCurrentFailed && current != null) {
                    session.failedIds += current.id
                }
                while (true) {
                    val pool = autoPoolFor(session)
                    if (pool.isEmpty() ||
                        pool.all { it.id in session.failedIds }
                    ) {
                        endAutoAllFailed(session)
                        return@launch
                    }
                    val excluded = if (markCurrentFailed) {
                        session.failedIds.toSet()
                    } else {
                        session.failedIds +
                            listOfNotNull(current?.id)
                    }
                    val pings = measureAutoPings(pool)
                    val next = AutoPoolSelector.pick(
                        session.serverList.autoPool.strategy,
                        pool, pings, excluded,
                        currentId = current?.id,
                    )
                    if (next == null ||
                        next.id in session.failedIds
                    ) {
                        endAutoAllFailed(session)
                        return@launch
                    }
                    ConnectLog.fallback(
                        "auto-rotate",
                        if (markCurrentFailed) {
                            "server-failed"
                        } else {
                            "timer-or-faster"
                        },
                        "pool=${pool.size} " +
                            "failed=${session.failedIds.size}",
                    )
                    Toast.makeText(
                        context,
                        "Auto: switching to ${next.displayName}…",
                        Toast.LENGTH_SHORT,
                    ).show()
                    if (connectAutoServer(session, next)) {
                        session.wasConnected = false
                        return@launch
                    }
                    session.failedIds += next.id
                }
            } finally {
                session.rotating = false
            }
        }
    }

    fun startAuto(
        list: DefaultServerList,
        options: DefaultConnectOptions,
        knownPings: Map<String, Int>,
    ) {
        val session = AutoSession(list, options)
        autoSession = session
        appScope.launch {
            val pool = autoPoolFor(session)
            if (pool.isEmpty()) {
                endAutoAllFailed(session)
                return@launch
            }
            // Trust the servers-screen sweep when it already
            // has a healthy pool ping; measure otherwise.
            val pings = if (AutoPoolSelector.bestPing(
                    pool, knownPings,
                ) != null
            ) {
                knownPings
            } else {
                measureAutoPings(pool)
            }
            while (true) {
                if (pool.all { it.id in session.failedIds }) {
                    endAutoAllFailed(session)
                    return@launch
                }
                val next = AutoPoolSelector.pick(
                    list.autoPool.strategy, pool, pings,
                    session.failedIds.toSet(),
                )
                if (next == null ||
                    next.id in session.failedIds
                ) {
                    endAutoAllFailed(session)
                    return@launch
                }
                if (connectAutoServer(session, next)) {
                    return@launch
                }
                session.failedIds += next.id
            }
        }
    }

    // Auto state reactions: connected resets the cycle, an
    // error rotates to the next pool server, a clean
    // disconnect Auto did not initiate is the user ending it.
    LaunchedEffect(status.state) {
        val session = autoSession ?: return@LaunchedEffect
        when (status.state) {
            TunnelState.CONNECTED -> {
                session.wasConnected = true
                session.failedIds.clear()
                session.connectedSinceMs =
                    System.currentTimeMillis()
                session.lastHealthMs = session.connectedSinceMs
                session.unhealthyStreak = 0
            }
            TunnelState.ERROR -> if (!session.rotating) {
                rotateAuto(session, markCurrentFailed = true)
            }
            TunnelState.DISCONNECTED -> if (session.wasConnected &&
                !session.rotating
            ) {
                autoSession = null
            }
            TunnelState.CONNECTING -> Unit
        }
    }

    // Health + timer loop: 5s tick while connected. Timer
    // rotation (never for failover), dead-current detection
    // (2 consecutive failed health pings), and lowest-ping
    // switching only to a >=30% faster server (anti-flap).
    // Load-balance keeps its connect-time pick until timer or
    // problem; failover never ping-switches.
    LaunchedEffect(autoSession) {
        val session = autoSession ?: return@LaunchedEffect
        while (autoSession === session) {
            delay(5_000)
            if (NitrogenVpnService.status.value.state !=
                TunnelState.CONNECTED
            ) {
                continue
            }
            val config = session.serverList.autoPool
            val now = System.currentTimeMillis()
            if (config.rotateMinutes > 0 &&
                config.strategy != AutoPoolStrategy.FAILOVER &&
                session.connectedSinceMs > 0 &&
                now - session.connectedSinceMs >=
                config.rotateMinutes * 60_000L
            ) {
                rotateAuto(session, markCurrentFailed = false)
                continue
            }
            if (now - session.lastHealthMs <
                config.healthCheckSeconds * 1000L
            ) {
                continue
            }
            session.lastHealthMs = now
            val pool = autoPoolFor(session)
            if (pool.isEmpty()) continue
            val pings = measureAutoPings(pool)
            val current = session.current ?: continue
            val currentPing = pings[current.id]
            if (currentPing == null || currentPing <= 0) {
                session.unhealthyStreak++
                if (session.unhealthyStreak >= 2) {
                    session.unhealthyStreak = 0
                    rotateAuto(session, markCurrentFailed = true)
                }
                continue
            }
            session.unhealthyStreak = 0
            if (config.strategy ==
                AutoPoolStrategy.LOWEST_PING
            ) {
                val best = AutoPoolSelector.bestPing(pool, pings)
                if (best != null && best < currentPing * 0.7) {
                    rotateAuto(session, markCurrentFailed = false)
                }
            }
        }
    }

    // .nit import (v0.8.19): sheet over Home, immediately — skip
    // the launch animation and any open overlay so a cold-start
    // file tap loads smoothly on the first screen.
    val pendingSshLink = PendingSshLink.link
    val pendingProfileLink = PendingProfileLink.link
    LaunchedEffect(pendingSshLink, pendingProfileLink) {
        if (pendingSshLink != null || pendingProfileLink != null) {
            showLaunch = false
            showAddProfile = true
        }
    }
    val pendingImportEvent = PendingNitImport.event
    LaunchedEffect(pendingImportEvent?.id) {
        if (pendingImportEvent != null) {
            tab = 0
            showLaunch = false
            showAddProfile = false
            showHotspot = false
            showUpdateSheet = false
        }
    }

    // Tile / launcher-shortcut actions (v0.8.16), parked by
    // MainActivity in PendingAppAction. Connect/Add-Profile wait for
    // the saved profile to load so a cold start never races
    // DataStore; Disconnect acts immediately on the shared status.
    val pendingAction by PendingAppAction.action.collectAsState()
    val profileLoaded by viewModel.profileLoaded.collectAsState()
    LaunchedEffect(pendingAction, profileLoaded) {
        val action = pendingAction ?: return@LaunchedEffect
        if (action != AppActions.ACTION_DISCONNECT && !profileLoaded) {
            return@LaunchedEffect
        }
        PendingAppAction.consume()
        when (action) {
            AppActions.ACTION_CONNECT -> when {
                // Connect only if disconnected.
                TunnelController.isAnyActive() -> Unit
                !profile.isConfigured -> {
                    tab = 0
                    showAddProfile = true
                }
                else -> toggleConnection()
            }
            AppActions.ACTION_DISCONNECT -> appScope.launch {
                TunnelController.disconnect(context)
            }
            AppActions.ACTION_ADD_PROFILE -> {
                tab = 0
                showAddProfile = true
            }
        }
    }

    // Keep the QS tile + dynamic launcher shortcuts in sync with
    // profile/state (signature-cached inside AppShortcuts).
    LaunchedEffect(
        profileLoaded,
        profile.isConfigured,
        profile.locked,
        profile.mode,
        profile.profileType,
        profile.ovpnMode,
        profile.recordTypes,
        profile.resolver,
        vpnStatus.state,
        socksStatus.state,
        status.activeRecordType,
    ) {
        if (!profileLoaded) return@LaunchedEffect
        AppShortcuts.refresh(context, profile)
        NitrogenTileService.requestRefresh(context)
    }
    val personality = LocalPresetPersonality.current
    // Auto updater sheet on app open (v0.8.11): the silent launch
    // check above fills availableUpdate; once Home is loaded (splash
    // done, not mid-connect) show the sheet once per session.
    // Dismissing (Later/Close/swipe) hides it for this session only
    // — next launch re-shows while still outdated. Manual check and
    // the update pill keep working regardless.
    var autoUpdateShown by remember { mutableStateOf(false) }
    LaunchedEffect(availableUpdate, showLaunch, status.state) {
        if (availableUpdate != null &&
            PendingNitImport.event == null &&
            !showLaunch &&
            !autoUpdateShown &&
            !showUpdateSheet &&
            status.state != TunnelState.CONNECTING
        ) {
            delay(900)
            // Re-check after the delay: user may have started
            // connecting, opened the sheet manually, or the offer
            // may have been cleared as stale.
            if (availableUpdate != null &&
                !autoUpdateShown &&
                !showUpdateSheet &&
                status.state != TunnelState.CONNECTING
            ) {
                autoUpdateShown = true
                showUpdateSheet = true
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        // Edge-to-edge (v0.8.25): content clears the status bar and
        // display cutout on every tab; bottom inset is owned by the
        // SheetNavBar so it is not applied twice.
        contentWindowInsets = WindowInsets.systemBars.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
        ),
        containerColor = colors.background,
        snackbarHost = { NitrogenSnackbarHost(snackbarHostState) },
        bottomBar = {
            SheetNavBar(
                tab = tab,
                onSelect = { tab = it },
                updateAvailable = availableUpdate != null,
                isOpenVpn = profile.isVpnEngine,
                onOpenServers = { showServers = true },
                serversOpen = showServers,
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.surfaceContainerLowest)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            richStop(colors.primaryContainer, colors.primary).copy(
                                alpha = (personality.backgroundTint + 0.22f).coerceAtMost(0.72f),
                            ),
                            colors.secondaryContainer.copy(alpha = 0.28f),
                            colors.surfaceContainerLow.copy(alpha = 0.72f),
                            colors.background,
                        ),
                    ),
                )
                .padding(padding),
        ) {
            // Soft dynamic tonal blobs (preset/dynamic scheme) so the
            // main surface is never a flat hard background.
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 90.dp, y = (-70).dp)
                    .size(300.dp)
                    .background(
                        Brush.radialGradient(
                            listOf(
                                colors.tertiaryContainer.copy(alpha = 0.55f),
                                colors.tertiaryContainer.copy(alpha = 0f),
                            ),
                        ),
                        CircleShape,
                    ),
            )
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = (-110).dp, y = 80.dp)
                    .size(340.dp)
                    .background(
                        Brush.radialGradient(
                            listOf(
                                colors.primaryContainer.copy(alpha = 0.5f),
                                colors.primaryContainer.copy(alpha = 0f),
                            ),
                        ),
                        CircleShape,
                    ),
            )
            // M3 screen transition: incoming tab fades/slides/scales in
            // on springs, direction follows nav order. Each screen keeps
            // its own scroll state via the AnimatedContent slot.
            var previousTab by remember { mutableIntStateOf(tab) }
            val direction = if (tab >= previousTab) 1 else -1
            LaunchedEffect(tab) { previousTab = tab }
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    (fadeIn(effectsSpring()) +
                        slideInHorizontally(expressiveSpring()) {
                            direction * it / 6
                        } +
                        scaleIn(expressiveSpring(), initialScale = 0.985f))
                        .togetherWith(
                            fadeOut(effectsSpring()) +
                                slideOutHorizontally(expressiveSpring()) {
                                    -direction * it / 8
                                },
                        )
                },
                label = "tabTransition",
            ) { currentTab ->
            when (currentTab) {
                0 -> HomeScreen(
                    profile = profile,
                    state = status.state,
                    activeType = status.activeRecordType,
                    message = com.trigco.nitrogen.core.SafeError
                        .sanitize(status.message),
                    onToggle = ::toggleConnection,
                    onOpenRecords = { tab = 1 },
                    onOpenResolvers = { tab = 2 },
                    onToggleMode = {
                        viewModel.setMode(
                            if (profile.mode == TunnelMode.VPN) TunnelMode.SOCKS else TunnelMode.VPN
                        )
                    },
                    availableUpdate = availableUpdate,
                    onOpenUpdate = {
                        autoUpdateShown = true
                        showUpdateSheet = true
                    },
                    onAddProfile = { showAddProfile = true },
                    onOpenHotspot = { showHotspot = true },
                    profiles = profileLibrary.profiles,
                    activeProfileId = profileLibrary.activeId,
                    onSwitchProfile = { id ->
                        autoSession = null
                        disconnectIfConnected()
                        viewModel.switchProfile(id)
                    },
                    onOpenProfiles = { tab = 3 },
                    onOpenServers = { showServers = true },
                    subscription = subscription,
                    onOpenBlocked = { showBlockedSheet = true },
                )
                1 -> if (profile.isVpnEngine) {
                    EmptyState(
                        icon = NitrogenIcons.Shield,
                        title = "${profile.typeLabel} profile",
                        body = "Record types belong to DNS tunnel " +
                            "profiles. Mode, proxy and payload " +
                            "for this profile live in Settings.",
                    )
                } else RecordsScreen(
                    locked = profile.locked,
                    selected = profile.recordTypes,
                    favorites = profile.favoriteRecordTypes,
                    onToggle = viewModel::toggleRecordType,
                    onToggleFavorite = viewModel::toggleFavoriteRecordType,
                    onRecommended = viewModel::selectRecommended,
                    onAll = viewModel::selectAll,
                    onClear = viewModel::clearRecordTypes,
                    smartTransport = profile.smartTransport,
                    quicTransport = profile.quicTransport,
                    smartRecord = profile.smartRecord,
                    onSetSmartTransport = viewModel::setSmartTransport,
                    onSetQuicTransport = viewModel::setQuicTransport,
                    onSetSmartRecord = viewModel::setSmartRecord,
                )
                2 -> if (profile.isVpnEngine) {
                    EmptyState(
                        icon = NitrogenIcons.Globe,
                        title = "${profile.typeLabel} profile",
                        body = "Resolvers belong to DNS tunnel " +
                            "profiles. DNS for this profile " +
                            "rides the tunnel (no carrier leak).",
                    )
                } else ResolversScreen(
                    profile = profile,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                )
                3 -> SettingsScreen(
                    profile = profile,
                    viewModel = viewModel,
                    availableUpdate = availableUpdate,
                    onOpenUpdate = {
                        autoUpdateShown = true
                        showUpdateSheet = true
                    },
                    onDisconnect = ::disconnectIfConnected,
                    themeMode = themeMode,
                    colorPreset = colorPreset,
                    onThemeModeChange = onThemeModeChange,
                    onColorPresetChange = onColorPresetChange,
                    snackbarHostState = snackbarHostState,
                    onAddProfile = { showAddProfile = true },
                    onOpenHotspot = { showHotspot = true },
                    profiles = profileLibrary.profiles,
                    activeProfileId = profileLibrary.activeId,
                )
                5 -> ProfilesScreen(
                    profiles = profileLibrary.profiles,
                    activeProfileId = profileLibrary.activeId,
                    viewModel = viewModel,
                    onDisconnect = ::disconnectIfConnected,
                    onAddProfile = { showAddProfile = true },
                )
                else -> LogsScreen(
                    locked = profile.locked,
                    protocol = profile.typeLabel,
                    snackbarHostState = snackbarHostState,
                )
            }
            }
        }
    }

    // Named OpenVPN error sheet (slice I): once per failure, never
    // while Auto/fallback rotation is handling the error itself.
    var dismissedErrorKey by remember { mutableStateOf<String?>(null) }
    val ovpnError = status.ovpnError
    val errorKey = ovpnError?.let {
        it.stage.code + "|" + (it.detail ?: "") + "|" + profile.id
    }
    LaunchedEffect(status.state) {
        if (status.state != TunnelState.ERROR) {
            dismissedErrorKey = null
        }
    }
    if (status.state == TunnelState.ERROR && ovpnError != null &&
        autoSession == null && fallbackAction == null &&
        dismissedErrorKey != errorKey
    ) {
        OpenVpnErrorSheet(
            error = ovpnError,
            locked = profile.locked,
            onRetry = {
                dismissedErrorKey = errorKey
                toggleConnection()
            },
            onEditProfile = {
                dismissedErrorKey = errorKey
                tab = 3
            },
            onOpenLogs = {
                dismissedErrorKey = errorKey
                tab = 4
            },
            onDismiss = { dismissedErrorKey = errorKey },
        )
    }
    PresetReveal(colorPreset)
    if (showUpdateSheet) {
        UpdateSheet(
            initialInfo = availableUpdate,
            onDismiss = { showUpdateSheet = false },
            onStaleOffer = { availableUpdate = null },
            onInstallLaunched = {
                installLaunched = true
                availableUpdate = null
            },
        )
    }
    pendingImportEvent?.let { event ->
        ImportProfileSheet(
            event = event,
            onDismiss = { PendingNitImport.consume(event.id) },
            onImported = { imported, replaceCurrent ->
                disconnectIfConnected()
                viewModel.importProfile(
                    imported,
                    replaceCurrent = replaceCurrent,
                    suggestedName = event.fileName,
                )
                AppLog.add(
                    "profile",
                    if (imported.locked) {
                        "Imported locked profile (details hidden)"
                    } else {
                        "Imported plain profile"
                    },
                )
                appScope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        if (imported.locked) {
                            "Locked profile imported — tap Connect"
                        } else {
                            "Profile imported: ${imported.name}"
                        },
                        withDismissAction = true,
                    )
                }
            },
        )
    }
    AnimatedVisibility(
        visible = showAddProfile,
        enter = fadeIn(effectsSpring()) +
            slideInVertically(expressiveSpring()) { it / 8 } +
            scaleIn(expressiveSpring(), initialScale = 0.97f),
        exit = fadeOut(effectsSpring()) +
            slideOutVertically(expressiveSpring()) { it / 10 },
    ) {
        AddProfileWizard(
            profile = profile,
            viewModel = viewModel,
            initialSshLink = pendingSshLink,
            initialProfileLink = pendingProfileLink,
            onDisconnect = ::disconnectIfConnected,
            onClose = { showAddProfile = false },
            onDone = {
                showAddProfile = false
                tab = 0
            },
            onDefaultServers = {
                showAddProfile = false
                showServers = true
            },
        )
    }
    // Interactive OpenVPN sign-in (OTP/passphrase/missing creds):
    // posted by the core thread, shown over any tab.
    OpenVpnAuthSheet()
    if (showEngineSheet) {
        EngineDownloadSheet(
            onDismiss = { showEngineSheet = false },
            onReady = {
                showEngineSheet = false
                toggleConnection()
            },
        )
    }
    if (showServers) {
        DefaultServersScreen(
            onBack = { showServers = false },
            initialList = announcementFeed,
            onListRefreshed = { announcementFeed = it },
            onConnectAuto = { serverList, options, knownPings ->
                announcementFeed = serverList
                showServers = false
                tab = 0
                if (serverList.subscription?.accessBlocked == true) {
                    showBlockedSheet = true
                } else {
                    startAuto(serverList, options, knownPings)
                }
            },
            onConnect = { serverList, server, options ->
                announcementFeed = serverList
                if (serverList.subscription?.accessBlocked == true) {
                    showServers = false
                    tab = 0
                    showBlockedSheet = true
                    return@DefaultServersScreen
                }
                autoSession = null
                val ok = viewModel.createDefaultServerProfile(
                    name = server.displayName,
                    config = server.effectiveConfig,
                    mode = options.mode,
                    username = serverList.username,
                    altUsername = serverList.altUsername,
                    altPassword = serverList.altPassword,
                    password = serverList.password,
                    proxyHost = options.proxyHost,
                    proxyPort = options.proxyPort,
                    proxyUsername = options.proxyUsername,
                    proxyPassword = options.proxyPassword,
                    payload = options.payload,
                    sni = options.sni,
                    icon = server.icon,
                    flagCode = server.flagCode,
                    credSource = server.cred,
                    perServerUsername = server.username,
                    perServerPassword = server.password,
                )
                if (ok) {
                    showServers = false
                    tab = 0
                    // Direct failure -> opposite-proto
                    // sibling once, same city first
                    // (Denver TCP -> Denver UDP, and the
                    // old UDP -> TCP direction). Proxy/
                    // payload/SNI modes stay TCP-only, so
                    // no proto fallback there.
                    fallbackAction = if (
                        options.mode == OvpnMode.DIRECT
                    ) {
                        val sibling = DefaultServers
                            .fallbackFor(
                                server, serverList.servers,
                            )
                        if (sibling == null) {
                            null
                        } else {
                            {
                                val ok2 = viewModel
                                    .createDefaultServerProfile(
                                        name = sibling.displayName,
                                        config = sibling.effectiveConfig,
                                        mode = options.mode,
                                        username = serverList.username,
                                        altUsername = serverList.altUsername,
                                        altPassword = serverList.altPassword,
                                        password = serverList.password,
                                        icon = sibling.icon,
                                        flagCode = sibling.flagCode,
                                        credSource = sibling.cred,
                                        perServerUsername =
                                            sibling.username,
                                        perServerPassword =
                                            sibling.password,
                                    )
                                if (ok2) {
                                    Toast.makeText(
                                        context,
                                        "Trying ${sibling.displayName} " +
                                            if (sibling.isTcp) {
                                                "TCP…"
                                            } else {
                                                "UDP…"
                                            },
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    viewModel.connectWhenInactive()
                                }
                            }
                        }
                    } else {
                        null
                    }
                    viewModel.connectWhenInactive()
                }
            },
            onConnectDns = { dns ->
                if (bannedSubscription != null) {
                    showServers = false
                    tab = 0
                    showBlockedSheet = true
                    return@DefaultServersScreen
                }
                // Locked ephemeral DNS profile; domain/key stay
                // hidden, connect waits out any live tunnel.
                if (viewModel.createDefaultDnsProfile(dns)) {
                    autoSession = null
                    showServers = false
                    tab = 0
                    fallbackAction = null
                    viewModel.connectWhenInactive()
                } else {
                    Toast.makeText(
                        context,
                        "This DNS server is not available.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onConnectSsh = { ssh ->
                if (bannedSubscription != null) {
                    showServers = false
                    tab = 0
                    showBlockedSheet = true
                    return@DefaultServersScreen
                }
                // Locked ephemeral SSH profile; host/user/
                // credential stay hidden.
                if (viewModel.createDefaultSshProfile(ssh)) {
                    autoSession = null
                    showServers = false
                    tab = 0
                    fallbackAction = null
                    viewModel.connectWhenInactive()
                } else {
                    Toast.makeText(
                        context,
                        "This SSH server is not available.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onConnectXray = { xray ->
                if (bannedSubscription != null) {
                    showServers = false
                    tab = 0
                    showBlockedSheet = true
                    return@DefaultServersScreen
                }
                // Locked ephemeral Xray profile; link/JSON and
                // proxy secrets stay hidden.
                if (viewModel.createDefaultXrayProfile(xray)) {
                    autoSession = null
                    showServers = false
                    tab = 0
                    fallbackAction = null
                    viewModel.connectWhenInactive()
                } else {
                    Toast.makeText(
                        context,
                        "This Xray server is not available.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onConnectXraySubscription = { server, locked ->
                if (bannedSubscription != null && locked) {
                    showServers = false
                    tab = 0
                    showBlockedSheet = true
                    return@DefaultServersScreen
                }
                // Panel subscription = locked ephemeral slot
                // (link/host hidden); user subscription = own
                // editable Xray profile in the library.
                val ok = if (locked) {
                    viewModel.createDefaultXrayProfile(
                        com.trigco.nitrogen.data
                            .DefaultXrayProfile(
                                id = "sub-" + server.id,
                                name = server.name,
                                description = "",
                                icon = "",
                                config = server.link,
                            ),
                    )
                } else {
                    viewModel.createXrayProfile(
                        TunnelProfile(
                            name = server.name,
                            profileType = ProfileType.XRAY,
                            xrayConfig = server.link,
                            profileSet = true,
                        ),
                    )
                }
                if (ok) {
                    autoSession = null
                    showServers = false
                    tab = 0
                    fallbackAction = null
                    viewModel.connectWhenInactive()
                } else {
                    Toast.makeText(
                        context,
                        "This server is not available.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onConnectWireGuard = { wg ->
                if (bannedSubscription != null) {
                    showServers = false
                    tab = 0
                    showBlockedSheet = true
                    return@DefaultServersScreen
                }
                // Locked ephemeral WireGuard profile; .conf and
                // keys stay hidden. Null = ready to connect;
                // otherwise the plain reason (no secrets).
                val wgError =
                    viewModel.createDefaultWireGuardProfile(wg)
                if (wgError == null) {
                    autoSession = null
                    showServers = false
                    tab = 0
                    fallbackAction = null
                    viewModel.connectWhenInactive()
                } else {
                    Toast.makeText(
                        context,
                        wgError,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
        )
    }
    AnnouncementHost(
        feed = announcementFeed,
        enabled = !showLaunch && !showServers &&
            !showAddProfile && !showHotspot &&
            !showBlockedSheet,
        onViewServers = { showServers = true },
        onList = { announcementFeed = it },
    )
    if (showBlockedSheet && !showLaunch) {
        // Banned state may only be known from the controller
        // guard (cache) before the feed lands; fall back to a
        // plain blocked sheet rather than no feedback.
        AccessBlockedSheet(
            subscription = bannedSubscription
                ?: PanelSubscription(banned = true),
            onDismiss = {
                showBlockedSheet = false
                bannedSubscription?.let {
                    blockedDismissedKey =
                        it.reason + "|" + it.banExpiry
                }
            },
        )
    }
    BackHandler(enabled = showHotspot) { showHotspot = false }
    BackHandler(enabled = showServers) { showServers = false }
    BackHandler(enabled = !showServers && !showHotspot && tab != 0) {
        tab = 0
    }
    AnimatedVisibility(
        visible = showHotspot,
        enter = fadeIn(effectsSpring()) +
            slideInVertically(expressiveSpring()) { it / 8 } +
            scaleIn(expressiveSpring(), initialScale = 0.97f),
        exit = fadeOut(effectsSpring()) +
            slideOutVertically(expressiveSpring()) { it / 10 },
    ) {
        // Every profile type shares: DNS and SSH via the
        // engine SOCKS at 127.0.0.1:1080, OpenVPN via
        // VPN-network-bound proxy sockets (TUN).
        HotspotShareScreen(
            tunnelState = status.state,
            onConnectTunnel = ::toggleConnection,
            onClose = { showHotspot = false },
            isOpenVpn = profile.isOpenVpn,
            isSsh = profile.isSsh,
            isXray = profile.isXray,
            isWireGuard = profile.isWireGuard,
        )
    }
    AnimatedVisibility(
        visible = showLaunch,
        exit = fadeOut(effectsSpring()) +
            scaleOut(expressiveSpring(), targetScale = 1.04f),
    ) {
        NitrogenLaunchScreen(
            modifier = Modifier.fillMaxSize(),
            onAnimationFinished = { showLaunch = false },
        )
    }
    }
}

/**
 * Bottom navigation as a sheet attached to the screen bottom edge:
 * full width, no margins, top corners rounded (32dp), M3 pill
 * indicator. Height/insets follow the M3 spec exactly: the
 * NavigationBar owns the navigation-bar inset (passed explicitly
 * so the Scaffold/wrapper can never double it), and labels use
 * labelMedium — without an explicit style they inherited the
 * root 16sp LocalTextStyle, overflowed the 80dp bar and clipped
 * at the bottom edge.
 */
private enum class NavTab(val index: Int) {
    HOME(0), SERVERS(-1), RECORDS(1), RESOLVERS(2),
    PROFILES(5), SETTINGS(3), LOGS(4),
}

@Composable
private fun SheetNavBar(
    tab: Int,
    onSelect: (Int) -> Unit,
    updateAvailable: Boolean = false,
    isOpenVpn: Boolean = false,
    onOpenServers: () -> Unit = {},
    serversOpen: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    // Servers is its own destination (user feedback: buried server
    // list was hard to find). Records/Resolvers belong to DNS
    // profiles only, so OpenVPN hides them entirely.
    // Triple: tab index (-1 = Servers overlay), icon, label.
    val items = if (isOpenVpn) {
        listOf(
            Triple(NavTab.HOME.index, NitrogenIcons.Home, "Home"),
            Triple(NavTab.SERVERS.index, NitrogenIcons.Globe, "Servers"),
            Triple(NavTab.PROFILES.index, NitrogenIcons.Shield, "Profiles"),
            Triple(NavTab.SETTINGS.index, NitrogenIcons.Settings, "Settings"),
            Triple(NavTab.LOGS.index, NitrogenIcons.Logs, "Logs"),
        )
    } else {
        listOf(
            Triple(NavTab.HOME.index, NitrogenIcons.Home, "Home"),
            Triple(NavTab.SERVERS.index, NitrogenIcons.Globe, "Servers"),
            Triple(NavTab.RECORDS.index, NitrogenIcons.Records, "Records"),
            Triple(NavTab.RESOLVERS.index, NitrogenIcons.Resolvers, "Resolvers"),
            Triple(NavTab.SETTINGS.index, NitrogenIcons.Settings, "Settings"),
            Triple(NavTab.LOGS.index, NitrogenIcons.Logs, "Logs"),
        )
    }
    // One shared indicator that springs between destinations
    // (M3 Expressive spatial spring), Servers included — it is
    // a real destination, so it owns the indicator while open
    // instead of the pill vanishing/jumping per item.
    val selectedPosition = items.indexOfFirst { (index, _, _) ->
        if (index < 0) serversOpen else !serversOpen && tab == index
    }.coerceAtLeast(0)
    Surface(
        shape = RoundedCornerShape(
            topStart = personality.cardRadius(32.dp),
            topEnd = personality.cardRadius(32.dp),
        ),
        color = colors.surfaceContainer,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(80.dp)
                .padding(horizontal = 8.dp),
        ) {
            val itemWidth = maxWidth / items.size
            val indicatorWidth = if (items.size > 5) 46.dp else 58.dp
            val indicatorX by animateDpAsState(
                targetValue = itemWidth * selectedPosition +
                    (itemWidth - indicatorWidth) / 2,
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                label = "navIndicatorSlide",
            )
            Box(
                Modifier
                    .offset(x = indicatorX, y = 10.dp)
                    .size(width = indicatorWidth, height = 34.dp)
                    .background(
                        colors.primaryContainer,
                        personality.nav(),
                    )
                    .border(
                        1.dp,
                        colors.primary.copy(alpha = 0.35f),
                        personality.nav(),
                    ),
            )
            Row(Modifier.fillMaxSize()) {
                items.forEachIndexed { position, (index, icon, label) ->
                    val selected = position == selectedPosition
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.08f else 1f,
                        animationSpec = expressiveSpring(),
                        label = "navIconScale",
                    )
                    val iconTint by animateColorAsState(
                        targetValue = if (selected) {
                            colors.onPrimaryContainer
                        } else {
                            colors.onSurface.copy(alpha = 0.78f)
                        },
                        animationSpec = effectsSpring(),
                        label = "navIconTint",
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(role = Role.Tab) {
                                if (index < 0) {
                                    onOpenServers()
                                } else {
                                    onSelect(index)
                                }
                            }
                            .padding(top = 10.dp, bottom = 8.dp)
                            .semantics {
                                contentDescription = label
                                this.selected = selected
                            },
                        horizontalAlignment =
                            Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(
                                width = indicatorWidth,
                                height = 34.dp,
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            BadgedBox(
                                badge = {
                                    if (label == "Settings" &&
                                        updateAvailable
                                    ) {
                                        Badge(
                                            containerColor = colors.error,
                                        )
                                    }
                                },
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = label,
                                    tint = iconTint,
                                    modifier = Modifier
                                        .size(26.dp)
                                        .graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                        },
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        NitrogenText(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (selected) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Medium
                            },
                            color = if (selected) {
                                colors.onSurface
                            } else {
                                colors.onSurface.copy(alpha = 0.78f)
                            },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Shared pieces
// ---------------------------------------------------------------------------

/** Placeholder shown wherever a locked profile's details would be. */
@Composable
private fun LockedNotice(text: String) {
    val colors = MaterialTheme.colorScheme
    ElevatedCard(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.elevatedCardColors(
            containerColor = lerp(
                colors.surfaceContainerLow, colors.secondaryContainer, 0.6f,
            ),
        ),
        elevation = CardDefaults.elevatedCardElevation(
            defaultElevation = 2.dp,
        ),
    ) {
        Row(
            Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(NitrogenIcons.Lock)
            Spacer(Modifier.width(14.dp))
            NitrogenText(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}


/** Expressive empty state: cookie icon badge in a tonal card. */
@Composable
private fun EmptyState(icon: ImageVector, title: String, body: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = lerp(colors.surfaceContainerLow, colors.secondaryContainer, 0.45f),
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().appear(0),
    ) {
        Column(
            Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconBadge(icon, size = 52.dp, shapeKey = title)
            NitrogenText(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            NitrogenText(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Compact screen header: logo tile + title/subtitle in one row
 * (~52dp). The old CenterAlignedTopAppBar + description stack
 * ate half the Records screen before the first tile; this keeps
 * the header to one row on every tab.
 */
/**
 * Note HTML with Bangla typography injected: Baloo Da 2 via a
 * unicode-range @font-face (only Bangla runs use it), Latin falls
 * back to Google Sans, then system sans. The font files are served
 * by shouldInterceptRequest from app resources — no network/file
 * access is opened up.
 */
internal fun noteHtmlWithBanglaFont(note: String): String {
    val css = """
        <style>
        @font-face{font-family:'Baloo Da 2';font-weight:400;
          src:url('https://nitrogen-note.local/baloo_da_2_regular.ttf');
          unicode-range:U+0980-09FF,U+200C-200D;}
        @font-face{font-family:'Baloo Da 2';font-weight:700;
          src:url('https://nitrogen-note.local/baloo_da_2_bold.ttf');
          unicode-range:U+0980-09FF,U+200C-200D;}
        html,body{margin:0;padding:0;max-width:100%;}
        *,*::before,*::after{box-sizing:border-box;}
        body{font-family:'Baloo Da 2','Google Sans','Product Sans',
          Roboto,sans-serif;overflow-x:hidden;
          overflow-wrap:break-word;word-break:break-word;
          -webkit-text-size-adjust:100%;}
        img,video,canvas,svg,table,pre{max-width:100%!important;}
        img,video{height:auto;}
        </style>
    """.trimIndent()
    val viewport = "<meta name=\"viewport\" " +
        "content=\"width=device-width,initial-scale=1\">"
    var out = note
    // Responsive viewport when the author did not provide one;
    // without it desktop-width notes render tiny / overflow.
    if (!out.contains("name=\"viewport\"", ignoreCase = true) &&
        !out.contains("name='viewport'", ignoreCase = true)
    ) {
        val headEnd = out.indexOf("<head", ignoreCase = true)
            .let { if (it >= 0) out.indexOf('>', it) else -1 }
        out = if (headEnd >= 0) {
            out.substring(0, headEnd + 1) + viewport +
                out.substring(headEnd + 1)
        } else {
            viewport + out
        }
    }
    val close = out.lastIndexOf("</body>", ignoreCase = true)
    return if (close >= 0) {
        out.substring(0, close) + css + out.substring(close)
    } else {
        out + css
    }
}


/** Open a note link in the external app; sandbox stays closed. */
internal fun openNoteLink(ctx: android.content.Context, url: String): Boolean {
    val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    if (scheme !in setOf("http","https","tg","mailto","tel","sms","whatsapp")) return false
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
}

private val NOTE_URL_REGEX = Regex(
    """(?i)\b((?:https?://|tg://|mailto:|tel:)[^\s<>"']+|www\.[^\s<>"']+|t\.me/[^\s<>"']+)"""
)


/**
 * Note WebView pool + warmup (v0.8.25, owner: note view slow to
 * render/show, square frame). First WebView creation pays the
 * Chromium/renderer init cost (~100s of ms, blank square); warming
 * one up after first frame and reusing it across import sheet /
 * Settings makes the note appear instantly. Measured heights are
 * cached per note so reopening starts at the final height instead
 * of springing from a guess.
 */
object NoteWebViewPool {
    private var pooled: WebView? = null
    private val heightCache = mutableMapOf<Int, Float>()
    private val htmlCache = mutableMapOf<Int, String>()

    fun warmUp(ctx: android.content.Context) {
        if (pooled != null) return
        runCatching {
            pooled = WebView(ctx.applicationContext).apply {
                setBackgroundColor(0)
                settings.javaScriptEnabled = true
                loadDataWithBaseURL(
                    "about:blank",
                    "<html><body></body></html>",
                    "text/html", "utf-8", null,
                )
            }
        }
    }

    fun acquire(ctx: android.content.Context): WebView {
        val v = pooled
        pooled = null
        return if (v != null && v.parent == null) v else WebView(ctx)
    }

    fun release(v: WebView) {
        runCatching {
            v.stopLoading()
            (v.parent as? android.view.ViewGroup)?.removeView(v)
            v.loadDataWithBaseURL(
                "about:blank", "<html><body></body></html>",
                "text/html", "utf-8", null,
            )
            v.clearHistory()
            if (pooled == null) pooled = v else v.destroy()
        }
    }

    fun cachedHeightDp(note: String): Float? = heightCache[note.hashCode()]
    fun cacheHeight(note: String, dp: Float) {
        if (heightCache.size > 24) heightCache.clear()
        heightCache[note.hashCode()] = dp
    }
    fun cachedHtml(note: String): String =
        htmlCache.getOrPut(note.hashCode()) {
            if (htmlCache.size > 12) htmlCache.clear()
            noteHtmlWithBanglaFont(note)
        }
}

/** Rough first height from visible text, so no blank-then-jump. */
private fun estimateNoteHeightDp(note: String): Float {
    val text = note.replace(Regex("<[^>]+>"), " ")
        .replace(Regex("\\s+"), " ").trim()
    val lines = (text.length / 42f).coerceAtLeast(1f)
    val breaks = note.count { it == '\n' } +
        Regex("(?i)<br|</p>|</div>|</li>").findAll(note).count()
    return (28f + (lines + breaks) * 22f).coerceIn(64f, 440f)
}

/**
 * Sandboxed note renderer: HTML/CSS/JS, no bridge, no network/file.
 *
 * Sizing (v0.8.22): the WebView measures its content height via JS
 * (no JS bridge — evaluateJavascript only) and auto-resizes with a
 * spring up to [maxHeight]; taller notes scroll inside the WebView.
 * Touch handling only claims the gesture while the WebView can
 * actually scroll in that direction, so the bottom-sheet drag and
 * the sheet's own scroll keep working when the note fits.
 */
@Composable
private fun ProfileNoteView(
    note: String,
    modifier: Modifier = Modifier,
    maxHeight: androidx.compose.ui.unit.Dp = 360.dp,
) {
    if (note.isBlank()) return
    val isHtml = note.contains("<") && note.contains(">")
    if (!isHtml) {
        val ctx = LocalContext.current
        val linkColor = MaterialTheme.colorScheme.primary
        val annotated = remember(note, linkColor) {
            val base = banglaAnnotated(note)
            buildAnnotatedString {
                append(base)
                // re-apply bangla spans lost by append(AnnotatedString) is
                // preserved; add link annotations on top
                NOTE_URL_REGEX.findAll(note).forEach { m ->
                    val raw = m.value.trimEnd('.', ',', ')', ']', '!')
                    val href = when {
                        raw.startsWith("www.", true) -> "https://$raw"
                        raw.startsWith("t.me/", true) -> "https://$raw"
                        else -> raw
                    }
                    addStyle(
                        TextSpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                        m.range.first, m.range.first + raw.length,
                    )
                    addStringAnnotation("URL", href, m.range.first, m.range.first + raw.length)
                }
            }
        }
        val shape = RoundedCornerShape(28.dp)
        Box(
            modifier.fillMaxWidth()
                .shadow(2.dp, shape)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    shape,
                )
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
        @Suppress("DEPRECATION")
        ClickableText(
            annotated,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) { offset ->
            annotated.getStringAnnotations("URL", offset, offset)
                .firstOrNull()?.let { openNoteLink(ctx, it.item) }
        }
        }
        return
    }
    val html = remember(note) { NoteWebViewPool.cachedHtml(note) }
    // Start at cached/estimated height: no blank square, no jump.
    var contentDp by remember(note) {
        mutableStateOf(
            (NoteWebViewPool.cachedHeightDp(note)
                ?: estimateNoteHeightDp(note)).dp,
        )
    }
    var loaded by remember(note) { mutableStateOf(false) }
    val animatedHeight by animateDpAsState(
        targetValue = contentDp.coerceIn(40.dp, maxHeight),
        animationSpec = expressiveSpring(),
        label = "noteHeight",
    )
    val scrollable = contentDp > maxHeight
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier.fillMaxWidth()
            .shadow(2.dp, shape)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                shape,
            ),
    ) {
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(animatedHeight)
            .clip(shape),
        factory = { ctx ->
            NoteWebViewPool.acquire(ctx).apply {
                setBackgroundColor(0)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.safeBrowsingEnabled = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.textZoom = 100
                settings.offscreenPreRaster = true
                setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                settings.setSupportMultipleWindows(true)
                settings.javaScriptCanOpenWindowsAutomatically = false
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = android.view.View.OVER_SCROLL_NEVER
                // Nested-scroll: claim the gesture only when the
                // note itself can scroll that way; otherwise let
                // the sheet drag / parent scroll have it.
                var lastY = 0f
                setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            lastY = event.y
                            v.parent?.requestDisallowInterceptTouchEvent(
                                v.canScrollVertically(1) ||
                                    v.canScrollVertically(-1),
                            )
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dy = lastY - event.y
                            lastY = event.y
                            val dir = if (dy > 0) 1 else -1
                            v.parent?.requestDisallowInterceptTouchEvent(
                                v.canScrollVertically(dir),
                            )
                        }
                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                fun measure() {
                    evaluateJavascript(
                        "(function(){var b=document.body," +
                            "d=document.documentElement;" +
                            "return Math.max(b?b.scrollHeight:0," +
                            "b?b.offsetHeight:0,d.scrollHeight," +
                            "d.offsetHeight);})()",
                    ) { raw ->
                        val px = raw?.trim('"')?.toFloatOrNull()
                        if (px != null && px > 0f) {
                            // JS px are CSS px == dp at scale 1.
                            contentDp = px.dp
                            NoteWebViewPool.cacheHeight(note, px)
                            loaded = true
                            isVerticalScrollBarEnabled =
                                px.dp > maxHeight
                        }
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageCommitVisible(
                        view: WebView?, url: String?,
                    ) {
                        // First paint: show + measure now, do not
                        // wait for full page finish (slow show fix).
                        loaded = true
                        measure()
                    }
                    override fun onPageFinished(view: WebView?, url: String?) {
                        loaded = true
                        measure()
                        // Fonts/images/JS layout settle late;
                        // one bounded re-measure is enough.
                        postDelayed({ measure() }, 600)
                    }
                    override fun shouldInterceptRequest(
                        view: WebView?, request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val url = request?.url?.toString().orEmpty()
                        val fontRes = when (url) {
                            "https://nitrogen-note.local/baloo_da_2_regular.ttf" ->
                                R.font.baloo_da_2_regular
                            "https://nitrogen-note.local/baloo_da_2_bold.ttf" ->
                                R.font.baloo_da_2_bold
                            else -> null
                        }
                        if (fontRes != null) {
                            return WebResourceResponse(
                                "font/ttf", null, 200, "OK",
                                mapOf("Access-Control-Allow-Origin" to "*"),
                                ctx.resources.openRawResource(fontRes),
                            )
                        }
                        return if (url.startsWith("data:") || url == "about:blank") null
                        else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    override fun shouldOverrideUrlLoading(
                        view: WebView?, request: WebResourceRequest?,
                    ): Boolean {
                        val url = request?.url?.toString().orEmpty()
                        if (url == "about:blank") return false
                        openNoteLink(ctx, url)
                        return true
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(
                        view: WebView?, isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: android.os.Message?,
                    ): Boolean {
                        val href = view?.hitTestResult?.extra
                        if (!href.isNullOrBlank()) openNoteLink(ctx, href)
                        return false
                    }
                }
                tag = html
                loadDataWithBaseURL("about:blank", html, "text/html", "utf-8", null)
            }
        },
        update = { view ->
            // Reload only when the note actually changed —
            // unconditional reload on every recomposition caused
            // flicker and height resets while scrolling the sheet.
            if (view.tag != html) {
                view.tag = html
                loaded = false
                contentDp = (NoteWebViewPool.cachedHeightDp(note)
                    ?: estimateNoteHeightDp(note)).dp
                view.loadDataWithBaseURL(
                    "about:blank", html, "text/html", "utf-8", null,
                )
            }
        },
        onRelease = { view -> NoteWebViewPool.release(view) },
    )
    // Skeleton shimmer until first paint — never a blank frame.
    AnimatedVisibility(
        visible = !loaded,
        enter = fadeIn(effectsSpring()),
        exit = fadeOut(effectsSpring()),
        modifier = Modifier.matchParentSize(),
    ) {
        val transition = rememberInfiniteTransition(label = "noteShimmer")
        val shift by transition.animateFloat(
            initialValue = -1f, targetValue = 2f,
            animationSpec = infiniteRepeatable(
                tween(1100, easing = LinearEasing), RepeatMode.Restart,
            ),
            label = "noteShimmerShift",
        )
        val base = MaterialTheme.colorScheme.surfaceContainerHigh
        val glow = MaterialTheme.colorScheme.surfaceContainerHighest
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    colors = listOf(base, glow, base),
                    startX = shift * 600f - 600f,
                    endX = shift * 600f,
                ),
            ).padding(18.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) { i ->
                    Box(
                        Modifier.fillMaxWidth(if (i == 2) 0.55f else 0.92f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(
                                MaterialTheme.colorScheme
                                    .onSurface.copy(alpha = 0.08f),
                            ),
                    )
                }
            }
        }
    }
    }
}

fun formatExpiry(ms: Long): String =
    java.text.SimpleDateFormat("dd MMM yyyy, hh:mm a", java.util.Locale.ENGLISH)
        .format(java.util.Date(ms))

/** Adaptive vector provider mark (drawn, no raster images). */
@Composable
private fun ResolverProviderIcon(name: String, group: String, modifier: Modifier = Modifier) {
    val lower = name.lowercase()
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            when {
                "google" in lower -> {
                    val colors = listOf(Color(0xFF4285F4), Color(0xFFEA4335), Color(0xFFFBBC05), Color(0xFF34A853))
                    colors.forEachIndexed { i, c ->
                        drawArc(c, startAngle = -40f + i * 90f, sweepAngle = 80f,
                            useCenter = false, topLeft = Offset(w*0.18f, h*0.18f),
                            size = Size(w*0.64f, h*0.64f), style = DrawStroke(width = w*0.16f))
                    }
                    drawRect(Color(0xFF4285F4), Offset(w*0.5f, h*0.44f), Size(w*0.34f, h*0.14f))
                }
                "cloudflare" in lower -> {
                    drawCircle(Color(0xFFF6821F), w*0.26f, Offset(w*0.42f, h*0.58f))
                    drawCircle(Color(0xFFFBAD41), w*0.20f, Offset(w*0.64f, h*0.52f))
                    drawRect(Color(0xFFF6821F), Offset(w*0.2f, h*0.56f), Size(w*0.62f, h*0.2f))
                }
                "quad9" in lower -> {
                    drawCircle(Color(0xFF6C3FA0), w*0.3f, Offset(w*0.5f, h*0.42f), style = DrawStroke(width = w*0.15f))
                    drawLine(Color(0xFF6C3FA0), Offset(w*0.68f, h*0.6f), Offset(w*0.68f, h*0.86f), strokeWidth = w*0.15f)
                }
                "opendns" in lower -> {
                    drawCircle(Color(0xFF0B6FA4), w*0.32f, Offset(w*0.5f, h*0.5f), style = DrawStroke(width = w*0.13f))
                    drawCircle(Color(0xFF39B54A), w*0.13f, Offset(w*0.5f, h*0.5f))
                }
                "adguard" in lower -> {
                    drawCircle(Color(0xFF67B279), w*0.34f, Offset(w*0.5f, h*0.5f))
                    drawLine(Color.White, Offset(w*0.36f, h*0.52f), Offset(w*0.47f, h*0.64f), strokeWidth = w*0.1f)
                    drawLine(Color.White, Offset(w*0.47f, h*0.64f), Offset(w*0.66f, h*0.38f), strokeWidth = w*0.1f)
                }
                group == "Robi" || "robi" in lower -> {
                    drawCircle(Color(0xFFE4002B), w*0.34f, Offset(w*0.5f, h*0.5f))
                    drawArc(Color.White, -30f, 240f, false, Offset(w*0.3f,h*0.3f), Size(w*0.4f,h*0.4f), style = DrawStroke(width = w*0.1f))
                }
                else -> {
                    drawCircle(Color(0xFF2F6FDE), w*0.34f, Offset(w*0.5f, h*0.5f), style = DrawStroke(width = w*0.09f))
                    drawLine(Color(0xFF2F6FDE), Offset(w*0.16f, h*0.5f), Offset(w*0.84f, h*0.5f), strokeWidth = w*0.07f)
                    drawArc(Color(0xFF2F6FDE), -90f, 180f, false, Offset(w*0.34f,h*0.16f), Size(w*0.32f,h*0.68f), style = DrawStroke(width = w*0.07f))
                    drawArc(Color(0xFF2F6FDE), 90f, 180f, false, Offset(w*0.34f,h*0.16f), Size(w*0.32f,h*0.68f), style = DrawStroke(width = w*0.07f))
                }
            }
        }
    }
}

/**
 * Profile import queue (v0.8.19, FIFO since external-import
 * batch). Open-with / share / manual picks all post here;
 * NitrogenApp opens [ImportProfileSheet] over Home for the head
 * event, preselected by content type. Process-level state +
 * monotonic id: a cold-start intent posted before composition is
 * never lost. Multiple arrivals (SEND_MULTIPLE, multi-pick, a
 * .zip bundle, a multi-link file) queue in order and the sheet
 * steps through them one by one instead of the last file
 * silently replacing the rest.
 */
object PendingNitImport {
    data class Event(
        val id: Long,
        val bytes: ByteArray?,
        val fileName: String?,
        val error: String?,
        /** ca.crt/client.key/ta.key/p12 picked with the .ovpn. */
        val companions: Map<String, ByteArray> = emptyMap(),
        /** Extra .ovpn configs from a multi-file pick. */
        val altConfigs: List<Pair<String, String>> = emptyList(),
    )

    var event by mutableStateOf<Event?>(null)
        private set

    /** Events waiting behind the one on screen. */
    var waiting by mutableStateOf(0)
        private set

    private val queue = ArrayDeque<Event>()
    private var nextId = 0L

    @Synchronized
    private fun enqueue(e: Event) {
        if (event == null) {
            event = e
        } else {
            queue.addLast(e)
            waiting = queue.size
        }
    }

    fun post(
        bytes: ByteArray,
        fileName: String? = null,
        companions: Map<String, ByteArray> = emptyMap(),
        altConfigs: List<Pair<String, String>> = emptyList(),
    ) {
        synchronized(this) {
            enqueue(Event(++nextId, bytes, fileName, null,
                companions, altConfigs))
        }
    }

    fun postError(fileName: String?, message: String) {
        synchronized(this) {
            enqueue(Event(++nextId, null, fileName, message))
        }
    }

    /**
     * Expand one arrival (zip / multi-link / single file) and
     * queue every profile inside it. Returns how many were
     * queued; 0 = nothing importable (caller posts the error so
     * the wording fits its surface). Zip expansion is CPU/IO —
     * call off the main thread.
     */
    fun postExpanded(
        bytes: ByteArray,
        fileName: String? = null,
        mimeType: String? = null,
    ): Int {
        val items = ProfileImport.expand(bytes, fileName, mimeType)
        for (item in items) post(item.bytes, item.fileName)
        return items.size
    }

    fun consume(id: Long) {
        synchronized(this) {
            if (event?.id != id) return
            event = queue.removeFirstOrNull()
            waiting = queue.size
        }
    }
}

/**
 * Read one picked/shared document with a hard cap (a .zip bundle
 * may be larger than one profile; expansion enforces the
 * per-profile cap) plus its display name + mime for the
 * content-detect tie-break. Blocking — call on Dispatchers.IO.
 * Returns null when the provider gives no stream.
 */
private fun readImportDocument(
    context: android.content.Context,
    uri: Uri,
): Triple<ByteArray, String?, String?>? {
    val name = try {
        context.contentResolver.query(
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
    } catch (_: Exception) {
        null
    } ?: uri.lastPathSegment?.substringAfterLast('/')
        ?.takeIf { it.isNotBlank() }
    val mime = try {
        context.contentResolver.getType(uri)
    } catch (_: Exception) {
        null
    }
    val limit = ProfileImport.MAX_CONTAINER_BYTES + 1
    val bytes = context.contentResolver.openInputStream(uri)
        ?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (out.size() <= limit) {
                val read = input.read(
                    buffer, 0,
                    minOf(buffer.size, limit - out.size()),
                )
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: return null
    return Triple(bytes, name, mime)
}

private sealed interface ImportPhase {
    data object Loading : ImportPhase
    data class Preview(
        val meta: ProfileNit.Meta,
        val profile: TunnelProfile?,
    ) : ImportPhase
    data class Password(val meta: ProfileNit.Meta) : ImportPhase
    data class Ovpn(val configText: String) : ImportPhase
    /** Zip / multi-pick with several .ovpn: user picks one. */
    data class OvpnChoice(
        val configs: List<Pair<String, String>>,
        val files: Map<String, ByteArray>,
    ) : ImportPhase
    data class Xray(val configText: String) : ImportPhase
    data class WireGuard(val configText: String) : ImportPhase
    data class Busy(val message: String) : ImportPhase
    data object Success : ImportPhase
    data class Failed(
        val message: String,
        val note: String = "",
        val expiresAtEpochMs: Long = 0L,
    ) : ImportPhase
}

/**
 * Expressive import sheet over Home (v0.8.19): note (Bangla in
 * Baloo Da 2 via [ProfileNoteView]), kind/expiry/HWID pills,
 * password field when needed, progress + success animation.
 * All parsing (incl. 600k-iteration PBKDF2) runs off the main
 * thread — previously decode ran on the UI thread in Settings and
 * froze the app for seconds on password profiles.
 */

@Composable
private fun ImportModeChoice(
    replaceCurrent: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NitrogenText(
            "Save as",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !replaceCurrent,
                onClick = { onChange(false) },
                label = { NitrogenText("New profile") },
                leadingIcon = {
                    Icon(NitrogenIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                },
            )
            FilterChip(
                selected = replaceCurrent,
                onClick = { onChange(true) },
                label = { NitrogenText("Replace current") },
                leadingIcon = {
                    Icon(NitrogenIcons.Swap, contentDescription = null, modifier = Modifier.size(18.dp))
                },
            )
        }
        NitrogenText(
            if (replaceCurrent) {
                "Replaces the active profile and disconnects if connected."
            } else {
                "Added to your profile library and made active. " +
                    "Your other profiles stay untouched."
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ImportProfileSheet(
    event: PendingNitImport.Event,
    onDismiss: () -> Unit,
    onImported: (TunnelProfile, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var replaceCurrent by remember(event.id) { mutableStateOf(false) }
    var phase by remember(event.id) {
        mutableStateOf<ImportPhase>(ImportPhase.Loading)
    }
    var password by remember(event.id) { mutableStateOf("") }
    var passwordError by remember(event.id) { mutableStateOf<String?>(null) }
    // OpenVPN file preview form (mode/proxy/payload/SNI/creds).
    var ovpnForm by remember(event.id) { mutableStateOf<OvpnForm?>(null) }
    var xrayForm by remember(event.id) {
        mutableStateOf<XrayForm?>(null)
    }
    var wgForm by remember(event.id) {
        mutableStateOf<WireGuardForm?>(null)
    }
    var textError by remember(event.id) {
        mutableStateOf<String?>(null)
    }
    // Custom name for .nit imports (the OpenVPN/WireGuard/Xray
    // forms carry their own editable name field). Prefilled from
    // the file name; only applied when the user actually edits
    // it, so the profile's own name wins by default.
    var customName by remember(event.id) {
        mutableStateOf(ProfileImport.suggestedName(event.fileName) ?: "")
    }
    var customNameEdited by remember(event.id) { mutableStateOf(false) }

    /** Form with companion files already inlined when present. */
    fun ovpnFormFor(
        fileName: String?,
        text: String,
        companions: Map<String, ByteArray>,
    ): OvpnForm {
        val form = OvpnForm(
            name = fileName
                ?.substringAfterLast('/')
                ?.removeSuffix(".ovpn")
                ?.removeSuffix(".OVPN")
                ?: "OpenVPN profile",
            config = text,
        )
        if (companions.isNotEmpty()) {
            form.attachFiles(companions)
        }
        // OvpnForm init already prefilled inline username +
        // password (masked) from <auth-user-pass>.
        return form
    }

    fun fail(e: Exception) {
        phase = when (e) {
            is ProfileNit.ExpiredException -> ImportPhase.Failed(
                "This profile expired on " +
                    formatExpiry(e.expiresAtEpochMs) +
                    " and cannot be imported or used to connect.",
                note = e.note,
                expiresAtEpochMs = e.expiresAtEpochMs,
            )
            else -> ImportPhase.Failed(
                e.message ?: "Import failed.",
            )
        }
        AppLog.add(
            "profile",
            "Import failed: " +
                com.trigco.nitrogen.core.SafeError
                    .sanitize(e.message),
        )
    }

    suspend fun succeed(profile: TunnelProfile) {
        val named = if (customNameEdited &&
            customName.isNotBlank()
        ) {
            profile.copy(name = customName.trim().take(60))
        } else {
            profile
        }
        onImported(named, replaceCurrent)
        phase = ImportPhase.Success
        delay(1150)
        onDismiss()
    }

    // First parse: peek meta instantly, decode plain/locked in the
    // background; password/server wait for the user's tap.
    LaunchedEffect(event.id) {
        val bytes = event.bytes
        if (bytes == null) {
            phase = ImportPhase.Failed(
                event.error ?: "That file is not a .nit, .ovpn, .conf, link or JSON profile.",
            )
            return@LaunchedEffect
        }
        // Zip bundle: .ovpn + referenced ca/key/ta/p12 (slice D).
        if (com.trigco.nitrogen.core.OvpnExternalFiles.isZip(bytes)) {
            try {
                val bundle = withContext(Dispatchers.Default) {
                    com.trigco.nitrogen.core.OvpnExternalFiles
                        .readZip(bytes)
                }
                if (bundle.configs.size == 1) {
                    val (name, cfg) = bundle.configs[0]
                    ovpnForm = ovpnFormFor(
                        name.substringAfterLast('/'), cfg,
                        bundle.files,
                    )
                    phase = ImportPhase.Ovpn(cfg)
                } else {
                    phase = ImportPhase.OvpnChoice(
                        bundle.configs, bundle.files,
                    )
                }
            } catch (e: Exception) {
                phase = ImportPhase.Failed(
                    e.message ?: "That .zip could not be read.",
                )
            }
            return@LaunchedEffect
        }
        // Unified import: content decides the type (a .conf may
        // be OpenVPN, a .ovpn may be WireGuard, an opaque
        // text/plain share may be any of them) and the matching
        // form is preselected. Detection + first parse run off
        // the main thread so a large config never freezes Home.
        val kind = withContext(Dispatchers.Default) {
            ProfileImport.detect(bytes, event.fileName)
        }
        if (kind != ProfileImport.Kind.NIT) {
            val text = withContext(Dispatchers.Default) {
                ProfileImport.decodeText(bytes)
            }
            when {
                kind == ProfileImport.Kind.OPENVPN && text != null -> {
                    if (event.altConfigs.isNotEmpty()) {
                        phase = ImportPhase.OvpnChoice(
                            listOf(
                                (event.fileName ?: "profile.ovpn") to text,
                            ) + event.altConfigs,
                            event.companions,
                        )
                    } else {
                        ovpnForm = ovpnFormFor(
                            event.fileName, text, event.companions,
                        )
                        phase = ImportPhase.Ovpn(text)
                    }
                }
                kind == ProfileImport.Kind.WIREGUARD && text != null -> {
                    val form = WireGuardForm()
                    if (form.applyText(text)) {
                        if (form.name.isBlank()) {
                            form.name = ProfileImport
                                .suggestedName(event.fileName)
                                ?: "WireGuard profile"
                        }
                        wgForm = form
                        phase = ImportPhase.WireGuard(text)
                    } else {
                        phase = ImportPhase.Failed(
                            "That WireGuard config could not be " +
                                "parsed — check PrivateKey, " +
                                "PublicKey and Endpoint.",
                        )
                    }
                }
                kind == ProfileImport.Kind.XRAY && text != null -> {
                    val form = XrayForm()
                    if (form.applyText(text)) {
                        if (form.name.isBlank()) {
                            form.name = ProfileImport
                                .suggestedName(event.fileName)
                                ?: "Xray profile"
                        }
                        xrayForm = form
                        phase = ImportPhase.Xray(text)
                    } else {
                        phase = ImportPhase.Failed(
                            "That Xray link or JSON could not " +
                                "be parsed.",
                        )
                    }
                }
                else -> {
                    phase = ImportPhase.Failed(
                        "That file is not a .nit, .ovpn, .conf, " +
                            ".zip, link or JSON profile.",
                    )
                }
            }
            return@LaunchedEffect
        }
        try {
            val meta = withContext(Dispatchers.Default) {
                ProfileNit.peekMeta(bytes)
            }
            when (meta.kind) {
                ProfileNit.Kind.LOCKED_PASSWORD ->
                    phase = ImportPhase.Password(meta)
                ProfileNit.Kind.LOCKED_SERVER ->
                    phase = ImportPhase.Preview(meta, null)
                else -> {
                    val profile = withContext(Dispatchers.Default) {
                        ProfileNit.decode(
                            bytes,
                            deviceHwid = DeviceHwid.current(context),
                        )
                    }
                    phase = ImportPhase.Preview(meta, profile)
                }
            }
        } catch (e: Exception) {
            fail(e)
        }
    }

    fun importNow() {
        val bytes = event.bytes ?: return
        val current = phase
        scope.launch {
            try {
                when {
                    current is ImportPhase.Ovpn -> {
                        val built = ovpnForm?.build("OpenVPN profile")
                        if (built != null) {
                            succeed(built)
                        }
                        // Invalid: form.error shows in the sheet.
                    }
                    current is ImportPhase.Xray -> {
                        val form = xrayForm
                        val validation = form?.validationError()
                        if (form != null && validation == null) {
                            succeed(form.build())
                        } else {
                            textError = validation
                        }
                    }
                    current is ImportPhase.WireGuard -> {
                        val form = wgForm
                        val validation = form?.validationError()
                        if (form != null && validation == null) {
                            succeed(form.build())
                        } else {
                            textError = validation
                        }
                    }
                    current is ImportPhase.Preview &&
                        current.profile != null ->
                        succeed(current.profile)
                    current is ImportPhase.Preview -> {
                        // Server-locked: fetch key, then decode.
                        if (!Hwid.matches(
                                current.meta.boundHwid,
                                DeviceHwid.current(context),
                            )
                        ) {
                            fail(ProfileNit.HwidMismatchException())
                            return@launch
                        }
                        phase = ImportPhase.Busy(
                            "Fetching profile key from server…",
                        )
                        val key = ServerKeyClient.cachedKey(
                            context, current.meta.profileId,
                        ) ?: withContext(Dispatchers.IO) {
                            ServerKeyClient.fetchKey(
                                context, current.meta.profileId,
                            )
                        }
                        val profile = withContext(Dispatchers.Default) {
                            ProfileNit.decodeServer(
                                bytes, key, DeviceHwid.current(context),
                            )
                        }
                        key.fill(0)
                        succeed(profile)
                    }
                    current is ImportPhase.Password -> {
                        phase = ImportPhase.Busy("Unlocking profile…")
                        try {
                            val profile = withContext(Dispatchers.Default) {
                                ProfileNit.decode(
                                    bytes, password,
                                    DeviceHwid.current(context),
                                )
                            }
                            password = ""
                            succeed(profile)
                        } catch (_: ProfileNit.WrongPasswordException) {
                            passwordError = "Wrong password. Try again."
                            phase = current
                            AppLog.add(
                                "profile", "Locked import: wrong password",
                            )
                        }
                    }
                    else -> Unit
                }
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    @Composable
    fun MetaPills(meta: ProfileNit.Meta) {
        val kindLabel = when (meta.kind) {
            ProfileNit.Kind.PLAIN -> "Plain profile"
            ProfileNit.Kind.LOCKED_APPKEY -> "Locked profile"
            ProfileNit.Kind.LOCKED_PASSWORD -> "Locked · password"
            ProfileNit.Kind.LOCKED_SERVER -> "Locked · server"
        }
        val expiryLabel = if (meta.expiresAtEpochMs <= 0L) {
            "Never expires"
        } else {
            val remaining = meta.expiresAtEpochMs -
                System.currentTimeMillis()
            if (remaining <= 0L) {
                "Expired"
            } else {
                "Valid ${ExportDuration.label(remaining)} more"
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetaChip(NitrogenIcons.Lock, kindLabel, index = 0)
            MetaChip(NitrogenIcons.Sparkles, expiryLabel, index = 1)
            if (meta.expiresAtEpochMs > 0L) {
                MetaChip(
                    NitrogenIcons.Info,
                    "Expires ${formatExpiry(meta.expiresAtEpochMs)}",
                    index = 2,
                )
            }
            MetaChip(
                NitrogenIcons.Shield,
                if (meta.boundHwid.isNotBlank()) {
                    "Bound to one device (HWID)"
                } else {
                    "Any device"
                },
                index = 3,
            )
            event.fileName?.takeIf { it.isNotBlank() }?.let { name ->
                MetaChip(NitrogenIcons.Import, name, index = 4)
            }
        }
    }

    val sheetMaxHeight =
        (LocalConfiguration.current.screenHeightDp * 0.92f).dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
        shape = RoundedCornerShape(
            topStart = LocalPresetPersonality.current.cardRadius(32.dp),
            topEnd = LocalPresetPersonality.current.cardRadius(32.dp),
        ),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = sheetMaxHeight)
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                NitrogenLogoPremium(52.dp)
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        when (phase) {
                            is ImportPhase.Success -> "Profile imported"
                            is ImportPhase.Failed -> "Couldn't import"
                            else -> "Import profile"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NitrogenText(
                        when (val p = phase) {
                            is ImportPhase.Ovpn ->
                                "OpenVPN config — check mode and " +
                                    "credentials"
                            is ImportPhase.OvpnChoice ->
                                "OpenVPN bundle — pick a server"
                            is ImportPhase.Xray ->
                                "Xray profile — check combination"
                            is ImportPhase.WireGuard ->
                                "WireGuard config — check DNS " +
                                    "and MTU"
                            is ImportPhase.Preview ->
                                if (p.profile?.locked == true ||
                                    p.meta.kind != ProfileNit.Kind.PLAIN
                                ) {
                                    "Locked profile — settings stay hidden"
                                } else {
                                    p.profile?.let {
                                        if (it.isVpnEngine) {
                                            "${it.name} · " +
                                                it.typeLabel
                                        } else {
                                            "${it.name} · ${it.domain}"
                                        }
                                    } ?: "Review and import"
                                }
                            is ImportPhase.Password ->
                                "This profile needs its password"
                            is ImportPhase.Success ->
                                "Ready — tap Connect on Home"
                            is ImportPhase.Failed ->
                                "Nothing was changed"
                            else -> "Reading profile file…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (PendingNitImport.waiting > 0) {
                NitrogenText(
                    "${PendingNitImport.waiting} more profile" +
                        if (PendingNitImport.waiting == 1) {
                            " waiting after this one"
                        } else {
                            "s waiting after this one"
                        },
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Box(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                AnimatedContent(
                    targetState = phase,
                    transitionSpec = {
                        (fadeIn(effectsSpring()) +
                            slideInVertically(expressiveSpring()) {
                                it / 10
                            } +
                            scaleIn(
                                expressiveSpring(),
                                initialScale = 0.98f,
                            )).togetherWith(fadeOut(effectsSpring()))
                    },
                    contentKey = { it::class },
                    label = "importPhase",
                ) { current ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        when (current) {
                            is ImportPhase.Loading,
                            is ImportPhase.Busy -> {
                                Row(
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                    horizontalArrangement =
                                        Arrangement.spacedBy(14.dp),
                                ) {
                                    MorphingLoadingIndicator(size = 46.dp)
                                    NitrogenText(
                                        (current as? ImportPhase.Busy)
                                            ?.message
                                            ?: "Reading profile file…",
                                        style = MaterialTheme.typography
                                            .bodyLarge,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            is ImportPhase.Preview -> {
                                MetaPills(current.meta)
                                ProfileNoteView(current.meta.note, maxHeight = 440.dp)
                                OutlinedTextField(
                                    value = customName,
                                    onValueChange = {
                                        customName = it.take(60)
                                        customNameEdited = true
                                    },
                                    label = { NitrogenText("Profile name") },
                                    placeholder = {
                                        NitrogenText("Keep the profile's own name")
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                ImportModeChoice(
                                    replaceCurrent = replaceCurrent,
                                    onChange = { replaceCurrent = it },
                                )
                            }
                            is ImportPhase.OvpnChoice -> {
                                NitrogenText(
                                    "Choose a config",
                                    style = MaterialTheme.typography
                                        .titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                NitrogenText(
                                    "Referenced files (ca, key, " +
                                        "ta.key, p12) are included " +
                                        "automatically.",
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                                current.configs.forEach { (name, cfg) ->
                                    Surface(
                                        onClick = {
                                            ovpnForm = ovpnFormFor(
                                                name, cfg,
                                                current.files,
                                            )
                                            phase =
                                                ImportPhase.Ovpn(cfg)
                                        },
                                        shape = MaterialTheme.shapes
                                            .large,
                                        color = colors
                                            .surfaceContainerLow,
                                        modifier = Modifier
                                            .fillMaxWidth(),
                                    ) {
                                        Row(
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                            horizontalArrangement =
                                                Arrangement.spacedBy(12.dp),
                                            modifier = Modifier
                                                .padding(16.dp),
                                        ) {
                                            Icon(
                                                NitrogenIcons.Shield,
                                                contentDescription = null,
                                                tint = colors.primary,
                                            )
                                            NitrogenText(
                                                name.substringAfterLast('/'),
                                                style = MaterialTheme
                                                    .typography.bodyLarge,
                                                maxLines = 1,
                                                overflow =
                                                    TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                            is ImportPhase.Ovpn -> {
                                FlowRow(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                    verticalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                ) {
                                    MetaChip(
                                        NitrogenIcons.Shield,
                                        "OpenVPN",
                                        index = 0,
                                    )
                                    event.fileName
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let { name ->
                                            MetaChip(
                                                NitrogenIcons.Import,
                                                name,
                                                index = 1,
                                            )
                                        }
                                }
                                ovpnForm?.let { form ->
                                    OvpnFormFields(
                                        form,
                                        showConfig = false,
                                    )
                                    form.error?.let {
                                        NitrogenText(
                                            it,
                                            style = MaterialTheme
                                                .typography.bodyMedium,
                                            color = colors.error,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                ImportModeChoice(
                                    replaceCurrent = replaceCurrent,
                                    onChange = { replaceCurrent = it },
                                )
                            }
                            is ImportPhase.Xray -> {
                                FlowRow(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                    verticalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                ) {
                                    MetaChip(
                                        NitrogenIcons.Bolt,
                                        "Xray",
                                        index = 0,
                                    )
                                    event.fileName
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let { name ->
                                            MetaChip(
                                                NitrogenIcons.Import,
                                                name,
                                                index = 1,
                                            )
                                        }
                                }
                                xrayForm?.let { form ->
                                    XrayFormFields(
                                        form,
                                        showConfig = false,
                                    )
                                }
                                textError?.let {
                                    NitrogenText(
                                        it,
                                        style = MaterialTheme
                                            .typography.bodyMedium,
                                        color = colors.error,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                ImportModeChoice(
                                    replaceCurrent = replaceCurrent,
                                    onChange = { replaceCurrent = it },
                                )
                            }
                            is ImportPhase.WireGuard -> {
                                FlowRow(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                    verticalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                ) {
                                    MetaChip(
                                        NitrogenIcons.Shield,
                                        "WireGuard",
                                        index = 0,
                                    )
                                    event.fileName
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let { name ->
                                            MetaChip(
                                                NitrogenIcons.Import,
                                                name,
                                                index = 1,
                                            )
                                        }
                                }
                                wgForm?.let { form ->
                                    WireGuardFormFields(
                                        form,
                                        showConfig = false,
                                    )
                                }
                                textError?.let {
                                    NitrogenText(
                                        it,
                                        style = MaterialTheme
                                            .typography.bodyMedium,
                                        color = colors.error,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                ImportModeChoice(
                                    replaceCurrent = replaceCurrent,
                                    onChange = { replaceCurrent = it },
                                )
                            }
                            is ImportPhase.Password -> {
                                MetaPills(current.meta)
                                ProfileNoteView(current.meta.note, maxHeight = 440.dp)
                                OutlinedTextField(
                                    value = customName,
                                    onValueChange = {
                                        customName = it.take(60)
                                        customNameEdited = true
                                    },
                                    label = { NitrogenText("Profile name") },
                                    placeholder = {
                                        NitrogenText("Keep the profile's own name")
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                ImportModeChoice(
                                    replaceCurrent = replaceCurrent,
                                    onChange = { replaceCurrent = it },
                                )
                                SecretTextField(
                                    value = password,
                                    onValueChange = {
                                        password = it
                                        passwordError = null
                                    },
                                    label = "Password",
                                    secretName = "profile password",
                                    identityKey = event.id,
                                    isError = passwordError != null,
                                    supportingText = passwordError?.let {
                                        { NitrogenText(it) }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            is ImportPhase.Success -> {
                                Box(
                                    Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    IconBadge(
                                        NitrogenIcons.CheckCircle,
                                        size = 76.dp,
                                        shapeKey = "import-success",
                                    )
                                }
                            }
                            is ImportPhase.Failed -> {
                                NitrogenText(
                                    current.message,
                                    style = MaterialTheme.typography
                                        .bodyLarge,
                                    color = colors.error,
                                )
                                ProfileNoteView(current.note, maxHeight = 440.dp)
                            }
                        }
                    }
                }
            }
            when (phase) {
                is ImportPhase.Preview, is ImportPhase.Password,
                is ImportPhase.Ovpn, is ImportPhase.Xray,
                is ImportPhase.WireGuard -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(
                            text = "Cancel",
                            kind = PillKind.Outlined,
                            height = 54.dp,
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss,
                        )
                        PillButton(
                            text = "Import",
                            icon = NitrogenIcons.Import,
                            height = 54.dp,
                            modifier = Modifier.weight(1.4f),
                            enabled = phase !is ImportPhase.Password ||
                                password.isNotEmpty(),
                            onClick = ::importNow,
                        )
                    }
                }
                is ImportPhase.OvpnChoice -> PillButton(
                    text = "Cancel",
                    kind = PillKind.Outlined,
                    height = 54.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDismiss,
                )
                is ImportPhase.Failed -> PillButton(
                    text = "OK",
                    icon = NitrogenIcons.Check,
                    height = 54.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDismiss,
                )
                else -> Unit
            }
        }
    }
}

@Composable
private fun ScreenHeader(title: String, subtitle: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NitrogenLogoPremium(42.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            NitrogenText(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            NitrogenText(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NitrogenText(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        action?.invoke()
    }
}

@Composable
private fun StatusPill(state: TunnelState) {
    val colors = MaterialTheme.colorScheme
    // Scheme-role dot + short labels so the pill never squeezes
    // the Home title ("Offline", not "Disconnected" — the hero
    // headline below already spells the state out).
    val (dotColor, label) = when (state) {
        TunnelState.CONNECTED -> colors.primary to "Connected"
        TunnelState.CONNECTING -> colors.tertiary to "Connecting"
        TunnelState.ERROR -> colors.error to "Error"
        TunnelState.DISCONNECTED -> colors.outline to "Offline"
    }
    val animatedDot by animateColorAsState(
        dotColor,
        animationSpec = effectsSpring(),
        label = "statusDot",
    )
    Surface(
        shape = LocalPresetPersonality.current.chip(),
        color = colors.surfaceContainerLowest,
        contentColor = colors.onSurface,
        border = BorderStroke(
            1.dp,
            colors.outline.copy(alpha = 0.4f),
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(animatedDot, CircleShape),
            )
            Spacer(Modifier.width(6.dp))
            AnimatedContent(
                targetState = label,
                transitionSpec = {
                    (fadeIn(effectsSpring()) +
                        slideInVertically(expressiveSpring()) { it / 2 })
                        .togetherWith(fadeOut(effectsSpring()))
                },
                label = "statusLabel",
            ) { text ->
                NitrogenText(
                    text,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Home
// ---------------------------------------------------------------------------

@Composable
private fun HomeScreen(
    profile: TunnelProfile,
    state: TunnelState,
    activeType: String?,
    message: String,
    onToggle: () -> Unit,
    onOpenRecords: () -> Unit,
    onOpenResolvers: () -> Unit,
    onToggleMode: () -> Unit,
    availableUpdate: UpdateInfo? = null,
    onOpenUpdate: () -> Unit = {},
    onAddProfile: () -> Unit = {},
    onOpenHotspot: () -> Unit = {},
    profiles: List<TunnelProfile> = emptyList(),
    activeProfileId: String = "",
    onSwitchProfile: (String) -> Unit = {},
    onOpenProfiles: () -> Unit = {},
    onOpenServers: () -> Unit = {},
    subscription: PanelSubscription? = null,
    onOpenBlocked: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val locked = profile.locked
    val configured = profile.isConfigured
    val personality = LocalPresetPersonality.current
    // Tidy per-session rows parsed from the engine status string;
    // the raw string itself now lives only in Logs.
    val sessions = remember(
        message, locked, profile.profileType,
    ) {
        if (locked || profile.isVpnEngine) {
            emptyList()
        } else {
            SessionStatus.parse(message)
        }
    }
    val ovpnServerLabel = remember(profile) {
        if (!profile.isOpenVpn || locked) {
            "Hidden"
        } else {
            try {
                val parsed = OpenVpnConfig.parse(
                    profile.ovpnConfig, profile.ovpnMode,
                )
                parsed.primary?.let {
                    "${it.host}:${it.port} ${parsed.proto.uppercase()}"
                } ?: "OpenVPN"
            } catch (_: Exception) {
                "Check config"
            }
        }
    }
    // Structured per-pipe diagnostics from the engine (preferred
    // over parsing the status string). Polled while active; never
    // fetched for a locked profile — it names resolvers/records.
    var diagSessions by remember { mutableStateOf<List<SessionDiag>>(emptyList()) }
    // Live down/up rates for the hero. Speeds are not secret, so
    // they show for locked/server profiles too: only aggregated
    // totals (bytes + rate, no record/resolver names) are kept in
    // UI state for a locked profile, while the detailed per-pipe
    // rows stay unlocked-only.
    var downBps by remember { mutableStateOf<Long?>(null) }
    var upBps by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(state, locked, profile.profileType) {
        if (state != TunnelState.CONNECTED &&
            state != TunnelState.CONNECTING
        ) {
            diagSessions = emptyList()
            downBps = null
            upBps = null
            return@LaunchedEffect
        }
        var prevBytesUp: Long? = null
        var prevBytesDown: Long? = null
        var prevAtMs = 0L
        while (true) {
            if (profile.isVpnEngine) {
                // Live speed from engine counters; no DNS sessions.
                diagSessions = emptyList()
                val totals = when {
                    profile.isSsh ->
                        NitrogenVpnService.sshByteTotals()
                    profile.isXray ->
                        NitrogenVpnService.xrayByteTotals()
                    profile.isWireGuard ->
                        NitrogenVpnService.wgByteTotals()
                    else -> NitrogenVpnService.ovpnByteTotals()
                }
                if (totals == null) {
                    downBps = null
                    upBps = null
                    prevBytesDown = null
                    prevBytesUp = null
                } else {
                    val now = System.currentTimeMillis()
                    val prevDown = prevBytesDown
                    val prevUp = prevBytesUp
                    if (prevDown != null && prevUp != null &&
                        now > prevAtMs &&
                        totals.first >= prevDown &&
                        totals.second >= prevUp
                    ) {
                        downBps = (totals.first - prevDown) *
                            1_000 / (now - prevAtMs)
                        upBps = (totals.second - prevUp) *
                            1_000 / (now - prevAtMs)
                    } else {
                        downBps = downBps ?: 0L
                        upBps = upBps ?: 0L
                    }
                    prevBytesDown = totals.first
                    prevBytesUp = totals.second
                    prevAtMs = now
                }
                delay(1_000)
                continue
            }
            val sessions = withContext(Dispatchers.IO) {
                EngineDiagnostics.sessions()
            }
            diagSessions = if (locked) emptyList() else sessions
            val totals = EngineDiagnostics.totalsOf(sessions)
            if (totals == null) {
                downBps = null
                upBps = null
                prevBytesUp = null
            } else {
                downBps = totals.downBps
                val now = System.currentTimeMillis()
                val prev = prevBytesUp
                upBps = if (prev != null &&
                    totals.bytesUp >= prev && now > prevAtMs
                ) {
                    (totals.bytesUp - prev) * 1_000 / (now - prevAtMs)
                } else {
                    upBps ?: 0L
                }
                prevBytesUp = totals.bytesUp
                prevAtMs = now
            }
            delay(2_000)
        }
    }
    var connectedSinceMs by remember { mutableStateOf<Long?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state) {
        if (state == TunnelState.CONNECTED ||
            state == TunnelState.CONNECTING
        ) {
            if (connectedSinceMs == null) {
                connectedSinceMs = System.currentTimeMillis()
            }
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1_000)
            }
        } else {
            connectedSinceMs = null
        }
    }
    val elapsedSeconds = connectedSinceMs?.let {
        ((nowMs - it) / 1_000).coerceAtLeast(0)
    }
    val headline = when {
        !configured -> "Add a profile"
        state == TunnelState.CONNECTED -> "Connected"
        state == TunnelState.CONNECTING -> "Connecting…"
        state == TunnelState.ERROR -> "Connection error"
        else -> "Disconnected"
    }
    val resolverSummary = remember(profile) {
        val active = profile.activeResolvers()
        if (active.size <= 1) {
            profile.resolver
        } else {
            "${profile.resolver} +${active.size - 1} more"
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            // ---- Scheme-role hero (dynamic-aware) ------------------
            // onHero is the single foreground role for everything
            // inside the hero; muted text is its alpha step.
            val onHero = heroForeground()
            val heroError = heroAccent(
                listOf(
                    colors.error, colors.errorContainer,
                    colors.onErrorContainer,
                ),
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(personality.heroShape())
                    .background(
                        heroBrush(
                            active = configured &&
                                (state == TunnelState.CONNECTED ||
                                    state == TunnelState.CONNECTING),
                        ),
                    )
                    .border(
                        1.dp,
                        colors.outline.copy(alpha = 0.35f),
                        personality.heroShape(),
                    ),
            ) {
                // Personality pattern (dots/waves/rings/bands...).
                HeroPatternOverlay()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Clean charcoal logo tile, no extra
                        // border/background wrapper around it.
                        NitrogenLogoPremium(40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            NitrogenText(
                                "Nitrogen Tunnel",
                                style = MaterialTheme.typography
                                    .titleLarge.copy(fontSize = 19.sp),
                                fontWeight = FontWeight.ExtraBold,
                                color = onHero,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!configured) {
                                NitrogenText(
                                    "No profile yet · set one up to connect",
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = onHero.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else if (locked) {
                                NitrogenText(
                                    "Locked profile · details hidden",
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = onHero.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(state)
                    }
                    // VPN-first Home (v0.8.50): Servers | My
                    // Profiles. 170 default servers for every
                    // user; DNS/custom/imported in My Profiles.
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected =
                                profile.isDefaultEphemeral,
                            onClick = onOpenServers,
                            colors = FilterChipDefaults
                                .filterChipColors(
                                    containerColor = onHero
                                        .copy(alpha = 0.16f),
                                    labelColor = onHero,
                                    iconColor = onHero,
                                    selectedContainerColor =
                                        colors.primary,
                                    selectedLabelColor =
                                        colors.onPrimary,
                                    selectedLeadingIconColor =
                                        colors.onPrimary,
                                ),
                            border = FilterChipDefaults
                                .filterChipBorder(
                                    enabled = true,
                                    selected = profile.isDefaultEphemeral,
                                    borderColor = onHero
                                        .copy(alpha = 0.5f),
                                    selectedBorderColor =
                                        colors.primary,
                                ),
                            label = {
                                NitrogenText(
                                    "Servers",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    NitrogenIcons.Globe,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected =
                                !profile.isDefaultEphemeral &&
                                    configured,
                            onClick = onOpenProfiles,
                            colors = FilterChipDefaults
                                .filterChipColors(
                                    containerColor = onHero
                                        .copy(alpha = 0.16f),
                                    labelColor = onHero,
                                    iconColor = onHero,
                                    selectedContainerColor =
                                        colors.primary,
                                    selectedLabelColor =
                                        colors.onPrimary,
                                    selectedLeadingIconColor =
                                        colors.onPrimary,
                                ),
                            border = FilterChipDefaults
                                .filterChipBorder(
                                    enabled = true,
                                    selected = !profile.isDefaultEphemeral && configured,
                                    borderColor = onHero
                                        .copy(alpha = 0.5f),
                                    selectedBorderColor =
                                        colors.primary,
                                ),
                            label = {
                                NitrogenText(
                                    "My Profiles",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    NitrogenIcons.Shield,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (!configured) {
                        Spacer(Modifier.height(8.dp))
                        NitrogenText(
                            "Tap Servers and pick a country — " +
                                "no setup needed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = onHero.copy(alpha = 0.85f),
                        )
                    }
                    // Selected server/profile card (v0.8.52):
                    // clean, one row, tap opens picker. No chips.
                    if (configured) {
                        Spacer(Modifier.height(14.dp))
                        Surface(
                            onClick = {
                                if (profile.isDefaultEphemeral) {
                                    onOpenServers()
                                } else {
                                    onOpenProfiles()
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = onHero.copy(alpha = 0.14f),
                            contentColor = onHero,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(
                                    horizontal = 14.dp,
                                    vertical = 12.dp,
                                ),
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                // Home disc follows the stored
                                // icon for EVERY engine
                                // (v0.8.73): flag:XX fills the
                                // disc, an explicit custom/
                                // operator icon is the profile
                                // disc; only a plain/default
                                // icon falls back to the
                                // engine glyph / DNS disc.
                                val homeIcon = profile.icon.trim()
                                if (homeIcon.startsWith(
                                        "flag:", ignoreCase = true,
                                    )
                                ) {
                                    PremiumFlag(
                                        country = homeIcon
                                            .substringAfter(':')
                                            .trim(),
                                        size = 40.dp,
                                    )
                                } else if (
                                    ServerIdentityParser
                                        .isExplicitIcon(homeIcon)
                                ) {
                                    ProfileIcon(
                                        profile = profile,
                                        size = 40.dp,
                                    )
                                } else if (profile
                                        .isDefaultEphemeral
                                ) {
                                    // Every default engine
                                    // (OpenVPN/WireGuard/SSH/
                                    // Xray/DNS): flag fills
                                    // the disc, resolved from
                                    // the profile name country
                                    // when no flag icon was
                                    // stored (Md 2027-01-02:
                                    // flag in list, shield on
                                    // disc).
                                    PremiumFlag(
                                        country = profile.name
                                            .removePrefix("Auto · ")
                                            .substringBefore(" ·"),
                                        size = 40.dp,
                                    )
                                } else if (profile.isVpnEngine) {
                                    Surface(
                                        shape = RoundedCornerShape(
                                            13.dp,
                                        ),
                                        color = onHero.copy(
                                            alpha = 0.16f,
                                        ),
                                        contentColor = onHero,
                                        modifier = Modifier
                                            .size(40.dp),
                                    ) {
                                        Box(
                                            contentAlignment =
                                                Alignment.Center,
                                        ) {
                                            Icon(
                                                when {
                                                    profile.isSsh ->
                                                        NitrogenIcons
                                                            .Lock
                                                    profile.isXray ->
                                                        NitrogenIcons
                                                            .Bolt
                                                    profile
                                                        .isWireGuard ->
                                                        NitrogenIcons
                                                            .Shield
                                                    else ->
                                                        NitrogenIcons
                                                            .Globe
                                                },
                                                contentDescription =
                                                    null,
                                                tint = onHero,
                                                modifier = Modifier
                                                    .size(20.dp),
                                            )
                                        }
                                    }
                                } else {
                                    // DNS profile icon: Shield N
                                    // disc + flag badge (or the
                                    // selected flag/operator/
                                    // custom variant).
                                    ProfileIcon(
                                        profile = profile,
                                        size = 40.dp,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    NitrogenText(
                                        profile.name,
                                        style = MaterialTheme
                                            .typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = onHero,
                                        maxLines = 1,
                                        overflow =
                                            TextOverflow.Ellipsis,
                                    )
                                    NitrogenText(
                                        if (profile.serverProfileId ==
                                            "default-ovpn"
                                        ) {
                                            "OpenVPN · tap to change"
                                        } else if (
                                            profile.serverProfileId ==
                                            "default-dns"
                                        ) {
                                            "DNS · tap to change"
                                        } else if (
                                            profile.serverProfileId ==
                                            "default-ssh"
                                        ) {
                                            "SSH · tap to change"
                                        } else if (
                                            profile.serverProfileId ==
                                            "default-xray"
                                        ) {
                                            "Xray · tap to change"
                                        } else if (
                                            profile.serverProfileId ==
                                            "default-wireguard"
                                        ) {
                                            "WireGuard · tap to change"
                                        } else if (profile.isVpnEngine) {
                                            "My ${profile.typeLabel} " +
                                                "profile · tap to change"
                                        } else {
                                            "My DNS profile · tap to change"
                                        },
                                        style = MaterialTheme
                                            .typography.bodySmall,
                                        color = onHero
                                            .copy(alpha = 0.8f),
                                    )
                                }
                                Icon(
                                    NitrogenIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = onHero,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                    }

                    if (availableUpdate != null) {
                        Spacer(Modifier.height(16.dp))
                        val updateInteraction =
                            remember { MutableInteractionSource() }
                        Surface(
                            onClick = onOpenUpdate,
                            shape = NitrogenPillShape,
                            color = colors.primary,
                            contentColor = colors.onPrimary,
                            interactionSource = updateInteraction,
                            shadowElevation = 6.dp,
                            modifier = Modifier
                                .height(48.dp)
                                .widthIn(max = 320.dp)
                                .pressScale(updateInteraction),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    NitrogenIcons.Update,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                NitrogenText(
                                    "Update v${availableUpdate.version} available",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    NitrogenIcons.Download,
                                    contentDescription = "Tap to install",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(20.dp))
                    ConnectButton(state = state, onToggle = onToggle, enabled = configured)
                    Spacer(Modifier.height(16.dp))
                    AnimatedContent(
                        targetState = headline,
                        transitionSpec = {
                            (fadeIn(effectsSpring()) +
                                slideInVertically(expressiveSpring()) { it / 3 } +
                                scaleIn(expressiveSpring(), initialScale = 0.96f))
                                .togetherWith(fadeOut(effectsSpring()))
                        },
                        label = "homeHeadline",
                    ) { text ->
                        NitrogenText(
                            text,
                            // Emphasized display type for the hero state.
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = onHero,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    NitrogenText(
                        when {
                            !configured ->
                                "Add a profile — DNS, OpenVPN, " +
                                    "SSH, Xray or WireGuard."
                            locked && state == TunnelState.CONNECTED ->
                                "Connected with locked profile"
                            locked && state == TunnelState.CONNECTING ->
                                "Connecting locked profile…"
                            locked && state == TunnelState.ERROR ->
                                // Status line is stage-only and
                                // secret-free, safe when locked.
                                message.ifEmpty {
                                    "Connection failed. See Logs."
                                }
                            diagSessions.isNotEmpty() ->
                                "${diagSessions.size} session(s) · " +
                                    "↓ ${EngineDiagnostics.formatRate(diagSessions.sumOf { it.throughputBps })}"
                            sessions.isNotEmpty() ->
                                "${sessions.size} session(s) active"
                            state == TunnelState.ERROR && message.isNotEmpty() ->
                                message
                            state == TunnelState.CONNECTING &&
                                message.isNotEmpty() -> message
                            state == TunnelState.DISCONNECTED ->
                                if (profile.isVpnEngine) {
                                    "Tap connect to start " +
                                        profile.typeLabel
                                } else {
                                    "Tap connect to start the DNS tunnel"
                                }
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state == TunnelState.ERROR) {
                            heroError
                        } else {
                            onHero.copy(alpha = 0.85f)
                        },
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                    )
                    if (!configured) {
                        Spacer(Modifier.height(18.dp))
                        PillButton(
                            text = "Add profile",
                            icon = NitrogenIcons.Add,
                            height = 56.dp,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onAddProfile,
                        )
                        Spacer(Modifier.height(10.dp))
                        NitrogenText(
                            "DNS · OpenVPN · SSH · Xray · WireGuard",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = onHero.copy(alpha = 0.75f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (diagSessions.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            diagSessions.forEach { session ->
                                if (session.pipes.isEmpty()) {
                                    DiagSessionRow(session, null)
                                } else {
                                    session.pipes.forEach { pipe ->
                                        DiagSessionRow(session, pipe)
                                    }
                                }
                            }
                        }
                    } else if (sessions.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            sessions.forEach { session ->
                                SessionRow(session)
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (elapsedSeconds != null) {
                            HeroStat(
                                "Time",
                                formatElapsed(elapsedSeconds),
                                Modifier.weight(1f),
                                icon = NitrogenIcons.Refresh,
                            )
                            HeroStat(
                                "Down",
                                if (downBps == null) {
                                    "—"
                                } else {
                                    "↓ " + EngineDiagnostics.formatRate(
                                        downBps ?: 0,
                                    )
                                },
                                Modifier.weight(1f),
                                icon = NitrogenIcons.Download,
                            )
                            HeroStat(
                                "Up",
                                if (upBps == null) {
                                    "—"
                                } else {
                                    "↑ " + EngineDiagnostics.formatRate(
                                        upBps ?: 0,
                                    )
                                },
                                Modifier.weight(1f),
                                icon = NitrogenIcons.Upload,
                            )
                        } else {
                            HeroStat(
                                if (profile.isVpnEngine) {
                                    "Type"
                                } else {
                                    "Mode"
                                },
                                when {
                                    profile.isVpnEngine ->
                                        profile.typeLabel
                                    locked -> "Hidden"
                                    else -> profile.mode.name
                                },
                                Modifier.weight(1f),
                                icon = NitrogenIcons.Shield,
                            )
                            HeroStat(
                                if (profile.isVpnEngine) {
                                    "Mode"
                                } else {
                                    "Link"
                                },
                                when {
                                    profile.isSsh ->
                                        com.trigco.nitrogen.core
                                            .SshConfig.modeLabel(
                                                profile.sshMode,
                                            )
                                    profile.isOpenVpn ->
                                        ovpnModeLabel(profile.ovpnMode) +
                                            " · " + ovpnProtoLabel(profile)
                                    profile.isXray ->
                                        xrayComboLabel(profile.xrayCombo)
                                    profile.isWireGuard -> "UDP"
                                    locked -> "Hidden"
                                    else -> profile.transport.name
                                },
                                Modifier.weight(1f),
                                icon = NitrogenIcons.Swap,
                            )
                            HeroStat(
                                when {
                                    profile.isSsh -> "Port"
                                    profile.isVpnEngine -> "MTU"
                                    else -> "Record"
                                },
                                when {
                                    profile.isSsh ->
                                        if (locked) {
                                            "Hidden"
                                        } else {
                                            profile.sshPort.toString()
                                        }
                                    profile.isOpenVpn ->
                                        if (profile.ovpnMtu > 0) {
                                            profile.ovpnMtu.toString()
                                        } else {
                                            "Auto"
                                        }
                                    profile.isXray ->
                                        if (profile.xrayMtu > 0) {
                                            profile.xrayMtu.toString()
                                        } else {
                                            "Auto"
                                        }
                                    profile.isWireGuard ->
                                        if (profile.wgMtu > 0) {
                                            profile.wgMtu.toString()
                                        } else {
                                            "Auto"
                                        }
                                    locked -> "Hidden"
                                    activeType != null ->
                                        activeType.uppercase()
                                    else ->
                                        "${profile.recordTypes.size} types"
                                },
                                Modifier.weight(1f),
                                icon = NitrogenIcons.Records,
                            )
                        }
                    }
                }
            }
        }

        // Free/no-expiry/no-limit card is noise: it appeared
        // whenever an announcement fetch refreshed the payload
        // (subscription rides the same response). Only show a
        // card that carries a real plan, expiry, limit or ban.
        if (subscription?.isMeaningful == true) {
            item {
                SubscriptionCard(
                    subscription = subscription,
                    onOpenBlocked = onOpenBlocked,
                )
            }
        }

        item { SectionTitle("Connection") }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard(
                        icon = if (locked && !profile.isOpenVpn) {
                            NitrogenIcons.Lock
                        } else {
                            NitrogenIcons.Globe
                        },
                        label = if (profile.isVpnEngine) {
                            "Type"
                        } else {
                            "Domain"
                        },
                        tone = 0,
                        value = when {
                            profile.isVpnEngine -> profile.typeLabel
                            locked -> "Hidden"
                            profile.domain.isBlank() -> "Not set"
                            else -> profile.domain
                        },
                        modifier = Modifier.weight(1f),
                    )
                    InfoCard(
                        icon = if (locked) NitrogenIcons.Lock else NitrogenIcons.Resolvers,
                        label = if (profile.isVpnEngine) {
                            "Mode"
                        } else {
                            "Resolver(s)"
                        },
                        tone = 1,
                        value = when {
                            profile.isSsh ->
                                com.trigco.nitrogen.core.SshConfig
                                    .modeLabel(profile.sshMode)
                            profile.isOpenVpn ->
                                ovpnModeLabel(profile.ovpnMode) +
                                    " · " + ovpnProtoLabel(profile)
                            profile.isXray ->
                                xrayComboLabel(profile.xrayCombo)
                            profile.isWireGuard -> "UDP"
                            locked -> "Hidden"
                            else -> resolverSummary
                        },
                        modifier = Modifier.weight(1f),
                        onClick = if (locked || profile.isVpnEngine) {
                            null
                        } else {
                            onOpenResolvers
                        },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard(
                        icon = if (locked) NitrogenIcons.Lock else NitrogenIcons.Swap,
                        label = if (profile.isVpnEngine) {
                            "Server"
                        } else {
                            "Transport"
                        },
                        tone = 2,
                        value = when {
                            locked -> "Hidden"
                            profile.isSsh ->
                                "${profile.sshHost}:${profile.sshPort}"
                            profile.isOpenVpn -> ovpnServerLabel
                            profile.isXray -> xraySummary(profile)
                            profile.isWireGuard ->
                                wireGuardSummary(profile)
                            else -> profile.transport.name
                        },
                        modifier = Modifier.weight(1f),
                    )
                    InfoCard(
                        icon = if (locked) NitrogenIcons.Lock else NitrogenIcons.Shield,
                        label = if (profile.isVpnEngine) {
                            "DNS"
                        } else {
                            "Mode" + if (locked) "" else " (tap)"
                        },
                        tone = 0,
                        value = when {
                            profile.isSsh ->
                                if (profile.sshUdpgwPort > 0) {
                                    "udpgw UDP"
                                } else {
                                    "DNS over TCP"
                                }
                            profile.isOpenVpn ->
                                if (locked) {
                                    "Server DNS"
                                } else {
                                    profile.ovpnDnsOverride
                                        .ifBlank { "Server DNS" }
                                }
                            profile.isXray ->
                                profile.xrayDnsOverride
                                    .ifBlank { "Tunnel DNS" }
                            profile.isWireGuard ->
                                profile.wgDnsOverride
                                    .ifBlank { "Config DNS" }
                            locked -> "Hidden"
                            else -> profile.mode.name
                        },
                        modifier = Modifier.weight(1f),
                        onClick = if (locked || profile.isVpnEngine) {
                            null
                        } else {
                            onToggleMode
                        },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard(
                        icon = NitrogenIcons.Router,
                        label = if (profile.isOpenVpn ||
                            profile.isWireGuard
                        ) {
                            "MTU"
                        } else {
                            "SOCKS endpoint"
                        },
                        tone = 1,
                        value = when {
                            profile.isOpenVpn ->
                                if (profile.ovpnMtu > 0) {
                                    profile.ovpnMtu.toString()
                                } else {
                                    "Auto"
                                }
                            profile.isWireGuard ->
                                if (profile.wgMtu > 0) {
                                    profile.wgMtu.toString()
                                } else {
                                    "Auto"
                                }
                            else -> "127.0.0.1:1080"
                        },
                        modifier = Modifier.weight(1f),
                    )
                    InfoCard(
                        icon = if (locked) NitrogenIcons.Lock else NitrogenIcons.Records,
                        label = if (profile.isVpnEngine) {
                            "Profile"
                        } else {
                            "Record types"
                        },
                        tone = 2,
                        value = when {
                            profile.isVpnEngine ->
                                profile.kindLabel
                            locked -> "Hidden"
                            else ->
                                "${profile.recordTypes.size} selected"
                        },
                        modifier = Modifier.weight(1f),
                        onClick = if (locked || profile.isVpnEngine) {
                            null
                        } else {
                            onOpenRecords
                        },
                    )
                }
            }
        }

        item {
            // Hotspot share tool (v0.8.16): proxy/root sharing for
            // hotspot clients, which Android otherwise routes
            // around the VPN.
            ElevatedCard(
                onClick = onOpenHotspot,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.elevatedCardColors(
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                ),
                elevation = CardDefaults.elevatedCardElevation(
                    defaultElevation = 2.dp,
                ),
            ) {
                Row(
                    Modifier.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconBadge(NitrogenIcons.Router)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        NitrogenText(
                            "Hotspot share",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        NitrogenText(
                            "Share the tunnel with hotspot " +
                                "clients via proxy (or root NAT) " +
                                "— every profile type.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Icon(
                        NitrogenIcons.Share,
                        contentDescription = "Open hotspot share",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        item {
            if (locked) {
                LockedNotice(
                    if (profile.isSsh) {
                        "Locked SSH profile: host, username, " +
                            "password and private key are " +
                            "hidden. Connection mode, proxy, " +
                            "payload, SNI, SlowDNS resolver / " +
                            "transport and the other transport " +
                            "options below stay editable."
                    } else if (profile.isVpnEngine) {
                        "This is a locked ${profile.typeLabel} " +
                            "profile. Config, server and " +
                            "credentials are hidden. Non-secret " +
                            "options stay editable in Settings. " +
                            "You can still connect."
                    } else {
                        "This is a locked profile. Domain, " +
                            "resolvers, record types and every " +
                            "other setting are hidden and cannot " +
                            "be changed. You can still connect. " +
                            "Manage it in Settings."
                    },
                )
            }
        }

        if (!locked && !profile.isVpnEngine) item {
            Column(Modifier.fillMaxWidth()) {
                SectionTitle("Selected record types") {
                    PillButton(text = "Edit", icon = NitrogenIcons.Records, kind = PillKind.Tonal, height = 40.dp, onClick = onOpenRecords)
                }
                Spacer(Modifier.height(8.dp))
                if (profile.recordTypes.isEmpty()) {
                    NitrogenText(
                        "None selected — pick at least one in the Records tab.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                    )
                } else {
                    val ordered = RecordTypes.all
                        .map { it.name }
                        .filter { it in profile.recordTypes }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ordered) { name ->
                            val isActive = name.equals(activeType, ignoreCase = true)
                            FilterChip(
                                selected = true,
                                onClick = onOpenRecords,
                                shape = personality.chip(),
                                colors = FilterChipDefaults
                                    .filterChipColors(
                                        selectedContainerColor =
                                            colors.primaryContainer,
                                        selectedLabelColor =
                                            colors.onPrimaryContainer,
                                        selectedLeadingIconColor =
                                            colors.onPrimaryContainer,
                                    ),
                                border = FilterChipDefaults
                                    .filterChipBorder(
                                        enabled = true,
                                        selected = true,
                                        selectedBorderColor =
                                            colors.primary.copy(
                                                alpha = 0.55f,
                                            ),
                                        selectedBorderWidth = 1.dp,
                                    ),
                                label = {
                                    NitrogenText(
                                        name,
                                        style = MaterialTheme
                                            .typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                },
                                leadingIcon = if (isActive) {
                                    {
                                        Icon(
                                            NitrogenIcons.Check,
                                            contentDescription = "Active",
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }

    }
}

/**
 * One engine pipe as a tidy row from diagnostics JSON: health dot,
 * record, resolver pipe, MTU, latency, download rate, and the
 * unhealthy reason when the pipe is struggling.
 */
@Composable
private fun DiagSessionRow(
    session: SessionDiag,
    pipe: com.trigco.nitrogen.core.PipeDiag?,
) {
    val healthy = pipe?.healthy ?: true
    val colors = MaterialTheme.colorScheme
    val onHero = heroForeground()
    val healthyDot = heroAccent(
        listOf(
            colors.primary, colors.primaryContainer,
            colors.inversePrimary, colors.onPrimaryContainer,
        ),
    )
    val errorDot = heroAccent(
        listOf(
            colors.error, colors.errorContainer,
            colors.onErrorContainer,
        ),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(onHero.copy(alpha = 0.18f))
            .border(
                1.dp,
                onHero.copy(alpha = 0.20f),
                RoundedCornerShape(16.dp),
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(
                    if (healthy) healthyDot else errorDot,
                    CircleShape,
                ),
        )
        Spacer(Modifier.width(10.dp))
        NitrogenText(
            session.record.ifEmpty { "DNS" },
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.ExtraBold,
            color = onHero,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            NitrogenText(
                pipe?.name ?: session.resolvers.joinToString(", "),
                style = MaterialTheme.typography.bodyMedium,
                color = onHero.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildString {
                if (session.mtu > 0) append("MTU ${session.mtu}")
                if (session.latencyMs > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${session.latencyMs} ms")
                }
                if (!healthy && pipe != null && pipe.reason.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(pipe.reason)
                }
            }
            if (sub.isNotEmpty()) {
                NitrogenText(
                    sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = onHero.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        NitrogenText(
            "↓ " + EngineDiagnostics.formatRate(
                pipe?.downBps ?: session.throughputBps,
            ),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = onHero.copy(alpha = 0.9f),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * One live session as a tidy row (record · resolver · MTU) instead
 * of the raw engine status string, which now lives only in Logs.
 */
@Composable
private fun SessionRow(session: SessionInfo) {
    val colors = MaterialTheme.colorScheme
    val onHero = heroForeground()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(onHero.copy(alpha = 0.18f))
            .border(
                1.dp,
                onHero.copy(alpha = 0.20f),
                RoundedCornerShape(16.dp),
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(
                    heroAccent(
                        listOf(
                            colors.primary,
                            colors.primaryContainer,
                            colors.inversePrimary,
                            colors.onPrimaryContainer,
                        ),
                    ),
                    CircleShape,
                ),
        )
        Spacer(Modifier.width(10.dp))
        NitrogenText(
            session.recordType,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.ExtraBold,
            color = onHero,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(10.dp))
        NitrogenText(
            session.resolver,
            style = MaterialTheme.typography.bodyMedium,
            color = onHero.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (session.mtu != null) {
            NitrogenText(
                "MTU ${session.mtu}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = onHero.copy(alpha = 0.85f),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * Connect hero button: bright Shield-N mark on the brand charcoal
 * disc (same tile family as the logo, so the mark never washes
 * out in either theme) inside ONE state ring.
 *  - The ring is a border in the exact disc shape, so ring and
 *    disc morph together (circle -> squircle -> arch-squircle)
 *    with a uniform gap — no mismatched circular arc, glow disc
 *    or second border.
 *  - Ring color is a scheme role: primary connected/connecting,
 *    error on error, outline at rest (dynamic-aware).
 *  - Connecting: rotating arc + two staggered pulse rings in the
 *    morph shape, logo shards breathing (NitrogenLogoAnimated).
 *  - Connected: slow rotating gradient ring + logo shimmer.
 *  - Disconnect: every spring runs in reverse to the resting disc.
 */
@Composable
private fun ConnectButton(
    state: TunnelState,
    onToggle: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    val interaction = remember { MutableInteractionSource() }
    val discScale by animateFloatAsState(
        targetValue = when (state) {
            TunnelState.CONNECTED -> 1.02f
            TunnelState.CONNECTING -> 0.99f
            else -> 1f
        },
        animationSpec = expressiveSpring(),
        label = "connectDiscScale",
    )
    // Disc corner: personality base, morphing tighter while
    // connecting/connected. Expressed in dp (not percent) so the
    // ring can be the EXACT same geometry offset by a fixed gap —
    // the old percent ring + circular sweep arc were two mismatched
    // offset rings (owner screenshot).
    val discSize = 168.dp
    val ringGap = 9.dp
    val cornerDp by animateFloatAsState(
        targetValue = discSize.value * when {
            !enabled -> personality.discCornerPercent / 100f
            state == TunnelState.CONNECTED ->
                (personality.discCornerPercent - 12f).coerceAtLeast(18f) / 100f
            state == TunnelState.CONNECTING ->
                (personality.discCornerPercent - 6f).coerceAtLeast(20f) / 100f
            else -> personality.discCornerPercent / 100f
        },
        animationSpec = expressiveSpring(),
        label = "connectShapeMorph",
    )
    val discShape = RoundedCornerShape(cornerDp.dp)
    val primaryAccent = heroAccent(
        listOf(
            colors.primary, colors.primaryContainer,
            colors.inversePrimary, colors.onPrimaryContainer,
        ),
    )
    val tertiaryAccent = heroAccent(
        listOf(
            colors.tertiary, colors.tertiaryContainer,
            colors.onTertiaryContainer,
        ),
    )
    val errorAccent = heroAccent(
        listOf(
            colors.error, colors.errorContainer,
            colors.onErrorContainer,
        ),
    )
    val ringColor by animateColorAsState(
        targetValue = when {
            !enabled -> heroForeground().copy(alpha = 0.35f)
            state == TunnelState.CONNECTED -> primaryAccent
            state == TunnelState.CONNECTING -> primaryAccent
            state == TunnelState.ERROR -> errorAccent
            else -> heroForeground().copy(alpha = 0.55f)
        },
        animationSpec = effectsSpring(),
        label = "connectRingColor",
    )
    // Infinite motion ONLY while connecting/connected (shimmer).
    val transition = rememberInfiniteTransition(label = "connectPulse")
    val chase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "connectChase",
    )
    val shimmer by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "connectedShimmer",
    )

    Box(
        Modifier.size(212.dp),
        contentAlignment = Alignment.Center,
    ) {
        // THE single ring: same rounded-rect geometry as the disc,
        // radius = disc radius + gap, centred on the disc — always
        // concentric and parallel, in every state.
        //  - Connecting: a bright segment chases along the ring path.
        //  - Connected: the ring itself carries a slow shimmer
        //    (sweep gradient rotating in place, geometry fixed).
        //  - Idle/error/no-profile: quiet solid ring.
        Canvas(Modifier.size(discSize + ringGap * 2)) {
            val stroke = 3.5.dp.toPx()
            val inset = stroke / 2f
            val ringSize = Size(size.width - stroke, size.height - stroke)
            val radius = cornerDp.dp.toPx() + ringGap.toPx()
            val corner = androidx.compose.ui.geometry.CornerRadius(
                radius, radius,
            )
            // Faint full ring underneath in active states.
            if (state == TunnelState.CONNECTING ||
                state == TunnelState.CONNECTED
            ) {
                drawRoundRect(
                    color = ringColor.copy(alpha = 0.22f),
                    topLeft = Offset(inset, inset),
                    size = ringSize,
                    cornerRadius = corner,
                    style = DrawStroke(width = stroke),
                )
            }
            when (state) {
                TunnelState.CONNECTING -> {
                    // Chase segment following the ring path itself.
                    val path = androidx.compose.ui.graphics.Path().apply {
                        addRoundRect(
                            androidx.compose.ui.geometry.RoundRect(
                                left = inset, top = inset,
                                right = inset + ringSize.width,
                                bottom = inset + ringSize.height,
                                cornerRadius = corner,
                            ),
                        )
                    }
                    val measure = androidx.compose.ui.graphics
                        .PathMeasure()
                    measure.setPath(path, false)
                    val length = measure.length
                    val segment = androidx.compose.ui.graphics.Path()
                    val start = chase * length
                    val segLen = length * 0.28f
                    if (start + segLen <= length) {
                        measure.getSegment(start, start + segLen, segment)
                    } else {
                        measure.getSegment(start, length, segment)
                        val wrap = androidx.compose.ui.graphics.Path()
                        measure.getSegment(
                            0f, start + segLen - length, wrap,
                        )
                        segment.addPath(wrap)
                    }
                    drawPath(
                        segment, ringColor,
                        style = DrawStroke(
                            width = stroke, cap = StrokeCap.Round,
                        ),
                    )
                }
                TunnelState.CONNECTED -> {
                    // Shimmer travels around the fixed ring: sweep
                    // gradient phase rotates, ring never moves.
                    val phase = shimmer * 360f
                    drawRoundRect(
                        brush = Brush.sweepGradient(
                            colorStops = arrayOf(
                                0f to ringColor.copy(alpha = 0.35f),
                                0.25f to ringColor,
                                0.5f to tertiaryAccent,
                                0.75f to ringColor,
                                1f to ringColor.copy(alpha = 0.35f),
                            ),
                            center = Offset(size.width / 2, size.height / 2),
                        ),
                        topLeft = Offset(inset, inset),
                        size = ringSize,
                        cornerRadius = corner,
                        style = DrawStroke(width = stroke),
                    )
                    // A soft bright bead rides the ring path.
                    val path = androidx.compose.ui.graphics.Path().apply {
                        addRoundRect(
                            androidx.compose.ui.geometry.RoundRect(
                                left = inset, top = inset,
                                right = inset + ringSize.width,
                                bottom = inset + ringSize.height,
                                cornerRadius = corner,
                            ),
                        )
                    }
                    val measure = androidx.compose.ui.graphics
                        .PathMeasure()
                    measure.setPath(path, false)
                    val pos = measure.getPosition(
                        (phase / 360f) * measure.length,
                    )
                    drawCircle(
                        tertiaryAccent.copy(alpha = 0.55f),
                        radius = stroke * 1.6f,
                        center = pos,
                    )
                    drawCircle(
                        Color.White.copy(alpha = 0.85f),
                        radius = stroke * 0.7f,
                        center = pos,
                    )
                }
                else -> {
                    drawRoundRect(
                        color = ringColor,
                        topLeft = Offset(inset, inset),
                        size = ringSize,
                        cornerRadius = corner,
                        style = DrawStroke(width = stroke),
                    )
                }
            }
        }
        Surface(
            onClick = onToggle,
            enabled = enabled,
            shape = discShape,
            color = Color.Transparent,
            contentColor = Color.White,
            interactionSource = interaction,
            shadowElevation = if (state == TunnelState.CONNECTED) {
                16.dp
            } else {
                8.dp
            },
            modifier = Modifier
                .size(discSize)
                .pressScale(interaction)
                .graphicsLayer {
                    scaleX = discScale
                    scaleY = discScale
                    alpha = if (enabled) 1f else 0.62f
                }
                .semantics {
                    contentDescription = if (enabled) {
                        "Connect or disconnect"
                    } else {
                        "Add a profile to connect"
                    }
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = when (state) {
                                TunnelState.ERROR -> listOf(
                                    Color(0xFF3A2320),
                                    Color(0xFF241614),
                                    Color(0xFF17100F),
                                )
                                else -> listOf(
                                    lerp(
                                        Color(0xFF2B2B2E),
                                        colors.primary, 0.45f,
                                    ),
                                    lerp(
                                        Color(0xFF1E1E20),
                                        colors.primary, 0.35f,
                                    ),
                                    lerp(
                                        Color(0xFF141415),
                                        colors.tertiary, 0.30f,
                                    ),
                                )
                            },
                        ),
                        discShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    NitrogenLogoAnimated(
                        size = 66.dp,
                        motion = when (state) {
                            TunnelState.CONNECTING -> LogoMotion.Connecting
                            TunnelState.CONNECTED -> LogoMotion.Connected
                            TunnelState.ERROR -> LogoMotion.Error
                            TunnelState.DISCONNECTED -> LogoMotion.Idle
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            NitrogenIcons.Power,
                            contentDescription = null,
                            tint = if (
                                state == TunnelState.CONNECTED
                            ) {
                                primaryAccent
                            } else {
                                Color.White
                            },
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        AnimatedContent(
                            targetState = when {
                                !enabled -> "No profile"
                                state == TunnelState.DISCONNECTED ||
                                    state == TunnelState.ERROR -> "Connect"
                                else -> "Disconnect"
                            },
                            transitionSpec = {
                                (fadeIn(effectsSpring()) +
                                    slideInVertically(
                                        expressiveSpring(),
                                    ) { it / 2 })
                                    .togetherWith(
                                        fadeOut(effectsSpring()),
                                    )
                            },
                            label = "connectLabel",
                        ) { text ->
                            NitrogenText(
                                text,
                                style = MaterialTheme.typography
                                    .titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** "00:12:34" (or "12:34" under an hour). */
private fun formatElapsed(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val sec = totalSeconds % 60
    return if (h > 0) {
        "%d:%02d:%02d".format(h, m, sec)
    } else {
        "%02d:%02d".format(m, sec)
    }
}

/** Cumulative byte total, e.g. "3.2 MB". */
private fun formatBytes(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1_000} KB"
    bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    else -> "%.2f GB".format(bytes / 1_000_000_000.0)
}

@Composable
private fun HeroStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    val onHero = heroForeground()
    val statShape = RoundedCornerShape(
        LocalPresetPersonality.current.cardRadius(18.dp),
    )
    Box(
        modifier
            .clip(statShape)
            .background(onHero.copy(alpha = 0.18f))
            .border(1.dp, onHero.copy(alpha = 0.20f), statShape)
            .padding(horizontal = 10.dp, vertical = 11.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = onHero,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                NitrogenText(
                    label.uppercase(),
                    style = MaterialTheme.typography.labelSmall
                        .copy(letterSpacing = 0.2.sp),
                    color = onHero.copy(alpha = 0.8f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(3.dp))
            AnimatedContent(
                targetState = value,
                transitionSpec = {
                    fadeIn(effectsSpring()).togetherWith(fadeOut(effectsSpring()))
                },
                label = "heroStatValue",
            ) { text ->
                NitrogenText(
                    text,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = onHero,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Home Connection tile (v0.8.11): tinted container per tile —
 * primary/secondary/tertiary container tones blended toward the
 * surface so the six tiles read as distinct, harmonized cards
 * instead of blending into the background (owner screenshot), with
 * a subtle outline, solid tonal icon badge, and on-container text.
 * Container roles follow the active scheme, so dynamic color and
 * light/dark all stay harmonized.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InfoCard(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    tone: Int = 0,
    onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val (container, onContainer, family, onFamily) = when (tone % 3) {
        0 -> listOf(
            colors.primaryContainer, colors.onPrimaryContainer,
            colors.primary, colors.onPrimary,
        )
        1 -> listOf(
            colors.secondaryContainer, colors.onSecondaryContainer,
            colors.secondary, colors.onSecondary,
        )
        else -> listOf(
            colors.tertiaryContainer, colors.onTertiaryContainer,
            colors.tertiary, colors.onTertiary,
        )
    }
    val cardColor = lerp(container, colors.primary, 0.10f)
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(16.dp)) {
            // Solid family badge: a container-tone badge on the
            // container-tone card blended into it (washed out).
            IconBadge(
                icon,
                shapeKey = label,
                container = family,
                content = onFamily,
                accent = colors.surface.copy(alpha = 0.35f),
            )
            Spacer(Modifier.height(12.dp))
            NitrogenText(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = onContainer.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            NitrogenText(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = onContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val cardColors = CardDefaults.cardColors(containerColor = cardColor)
    val border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.4f))
    val shape = when (badgeShapeFor(label)) {
        BadgeShape.Arch -> RoundedCornerShape(
            topStart = 30.dp, topEnd = 30.dp,
            bottomEnd = 20.dp, bottomStart = 20.dp,
        )
        BadgeShape.Leaf -> RoundedCornerShape(
            topStart = 30.dp, topEnd = 16.dp,
            bottomEnd = 30.dp, bottomStart = 16.dp,
        )
        else -> MaterialTheme.shapes.large
    }
    if (onClick != null) {
        val cardInteraction = remember { MutableInteractionSource() }
        Card(
            onClick = onClick,
            interactionSource = cardInteraction,
            modifier = modifier.pressScale(cardInteraction),
            shape = shape,
            colors = cardColors,
            border = border,
            elevation = CardDefaults.cardElevation(
                defaultElevation = 2.dp,
                pressedElevation = 6.dp,
            ),
        ) { content() }
    } else {
        Card(
            modifier = modifier,
            shape = shape,
            colors = cardColors,
            border = border,
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) { content() }
    }
}

// ---------------------------------------------------------------------------
// Records
// ---------------------------------------------------------------------------

private fun carrierShortLabel(carrier: Carrier): String = when (carrier) {
    Carrier.RAW -> "Raw"
    Carrier.NAME -> "Name"
    Carrier.TEXT -> "Text"
    Carrier.MULTI -> "Multi"
}

/** Group order for the selector: capacity first, stealth last. */
private val carrierGroupOrder = listOf(
    Carrier.TEXT, Carrier.RAW, Carrier.NAME, Carrier.MULTI,
)

private fun carrierGroupTitle(carrier: Carrier): String = when (carrier) {
    Carrier.TEXT -> "Text — biggest & fastest"
    Carrier.RAW -> "Raw binary — large payloads"
    Carrier.NAME -> "Name-based — stealthier"
    Carrier.MULTI -> "Address — hardest to block"
}

private fun carrierGroupSubtitle(carrier: Carrier): String = when (carrier) {
    Carrier.TEXT -> "Data rides in text answers. Fastest when the network allows it."
    Carrier.RAW -> "Data rides in raw binary answers. Large, but sometimes filtered."
    Carrier.NAME -> "Data hides in hostnames. Looks ordinary, carries less."
    Carrier.MULTI -> "Data rides in A / AAAA answers. Smallest payload, very stealthy."
}

/** Overview icon per carrier group / category tag. */
private fun carrierIcon(carrier: Carrier): ImageVector = when (carrier) {
    Carrier.TEXT -> NitrogenIcons.Logs
    Carrier.RAW -> NitrogenIcons.Bolt
    Carrier.NAME -> NitrogenIcons.Globe
    Carrier.MULTI -> NitrogenIcons.Router
}

/** One-line, plain-language description per record type. */
private fun recordDescription(type: DnsRecordType): String =
    when (type.name) {
        "TXT" -> "Text answers · biggest payloads"
        "NULL" -> "Raw binary · biggest payloads, often filtered"
        "CNAME" -> "Alias names · blends with normal DNS"
        "A" -> "IPv4 answers · tiny payload, very stealthy"
        "AAAA" -> "IPv6 answers · small payload, stealthy"
        "MX" -> "Mail-server names · looks ordinary"
        "NS" -> "Nameserver names · looks ordinary"
        "SRV" -> "Service target names"
        "CAA" -> "Cert-authority data · raw, roomy"
        "PTR" -> "Reverse-lookup names"
        "DNAME" -> "Domain-alias names"
        "KX" -> "Key-exchanger names"
        "AFSDB" -> "AFS database server names"
        "RT" -> "Route-through names"
        "NAPTR" -> "Naming-authority pointer names"
        "RP" -> "Responsible-person names"
        "MINFO" -> "Mailbox-info names"
        "SOA" -> "Zone-authority names"
        "NSEC" -> "DNSSEC next-record names"
        "RRSIG" -> "DNSSEC signatures in names"
        "TLSA" -> "TLS certificate data · raw, roomy"
        "SMIMEA" -> "S/MIME certificate data · raw"
        "SSHFP" -> "SSH fingerprint data · raw"
        "CERT" -> "Certificate data · raw"
        "DS" -> "Delegation-signer hashes · raw"
        "DNSKEY" -> "DNSSEC public keys · raw, roomy"
        "OPENPGPKEY" -> "PGP key data · raw, roomy"
        "DHCID" -> "DHCP identity data · raw"
        "IPSECKEY" -> "IPsec key data · raw"
        "CSYNC" -> "Child-sync data · raw"
        "ZONEMD" -> "Zone-digest data · raw"
        "SVCB" -> "Service-binding data · raw, modern"
        "HTTPS" -> "HTTPS service data · raw, blends in"
        "URI" -> "URI text answers"
        "HINFO" -> "Host-info text answers"
        "SPF" -> "Legacy SPF text answers"
        else -> type.carrier.label
    }

/** Non-clickable summary pill (AssistChip implies an action). */
@Composable
private fun SummaryPill(icon: ImageVector, text: String, highlighted: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = NitrogenPillShape,
        // Highlighted = filled primary so the count pill never
        // blends into selected tiles / segmented segments, which
        // use the container tones.
        color = if (highlighted) {
            colors.primary
        } else {
            colors.surfaceContainerHigh
        },
        contentColor = if (highlighted) {
            colors.onPrimary
        } else {
            colors.onSurfaceVariant
        },
        border = if (highlighted) {
            null
        } else {
            BorderStroke(1.dp, colors.outline.copy(alpha = 0.45f))
        },
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            NitrogenText(
                text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/**
 * Selector group header: overview icon, plain title + subtitle and
 * a clear "N types" count pill (the old lone number badge read as
 * a mystery circle in the owner screenshot).
 */
@Composable
private fun SelectorGroupHeader(
    title: String,
    subtitle: String,
    count: Int,
    icon: ImageVector = NitrogenIcons.Records,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.secondaryContainer, RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(
            icon, size = 40.dp, shapeKey = title,
            container = colors.secondary,
            content = colors.onSecondary,
            accent = colors.secondaryContainer,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            NitrogenText(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                color = colors.onSecondaryContainer,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            NitrogenText(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSecondaryContainer.copy(alpha = 0.85f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Surface(
            shape = NitrogenPillShape,
            color = colors.secondary,
            contentColor = colors.onSecondary,
        ) {
            NitrogenText(
                "$count types",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

/**
 * Category tags (v0.8.14): wrapping pill tags with an overview
 * icon each, replacing the 4-way segmented row that truncated
 * "Recommended" to "Reco…" at phone width. Tags size to their
 * label and wrap instead of ever truncating; the selected tag
 * morphs shape and fills primary on an expressive spring.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordCategoryTags(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tags = listOf(
        NitrogenIcons.Star to "Recommended",
        NitrogenIcons.Logs to "Text",
        NitrogenIcons.Bolt to "Raw binary",
        NitrogenIcons.Globe to "Others",
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        tags.forEachIndexed { index, (icon, label) ->
            val selected = index == selectedIndex
            val corner by animateFloatAsState(
                targetValue = if (selected) 50f else 30f,
                animationSpec = expressiveSpring(),
                label = "categoryTagMorph",
            )
            val container by animateColorAsState(
                targetValue = if (selected) {
                    colors.primary
                } else {
                    colors.surfaceContainerHigh
                },
                animationSpec = effectsSpring(),
                label = "categoryTagColor",
            )
            val content by animateColorAsState(
                targetValue = if (selected) {
                    colors.onPrimary
                } else {
                    colors.onSurfaceVariant
                },
                animationSpec = effectsSpring(),
                label = "categoryTagContent",
            )
            val tagInteraction = remember { MutableInteractionSource() }
            Surface(
                onClick = { onSelect(index) },
                interactionSource = tagInteraction,
                shape = RoundedCornerShape(percent = corner.toInt()),
                color = container,
                contentColor = content,
                border = if (selected) {
                    null
                } else {
                    BorderStroke(1.dp, colors.outline.copy(alpha = 0.5f))
                },
                shadowElevation = if (selected) 5.dp else 0.dp,
                modifier = Modifier.appear(index)
                    .pressScale(tagInteraction)
                    .semantics { this.selected = selected },
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    NitrogenText(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    AnimatedVisibility(
                        visible = selected,
                        enter = expandHorizontally(expressiveSpring()) +
                            fadeIn(effectsSpring()),
                        exit = shrinkHorizontally(expressiveSpring()) +
                            fadeOut(effectsSpring()),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                NitrogenIcons.Check,
                                contentDescription = "Selected category",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RecordsScreen(
    locked: Boolean = false,
    selected: Set<String>,
    favorites: Set<String>,
    onToggle: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onRecommended: () -> Unit,
    onAll: () -> Unit,
    onClear: () -> Unit,
    smartTransport: Boolean = false,
    quicTransport: Boolean = false,
    smartRecord: String = "TXT",
    onSetSmartTransport: (Boolean) -> Unit = {},
    onSetQuicTransport: (Boolean) -> Unit = {},
    onSetSmartRecord: (String) -> Unit = {},
) {
    // Engine + record choice live here (owner v0.8.38): Legacy is
    // multi-select, Smart/QUIC are exactly one record from this page.
    // QUIC supports TXT/NULL only.
    val smartMode = smartTransport
    val quicMode = quicTransport
    val singleMode = smartMode || quicMode
    val effectiveSelected = when {
        quicMode -> setOf(
            if (smartRecord.uppercase() == "NULL") "NULL" else "TXT",
        )
        smartMode -> setOf(RecordTypes.normalizeSmartRecord(smartRecord))
        else -> selected
    }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableIntStateOf(0) } // 0 Best 1 Text 2 Raw 3 Others
    val categoryFiltered = remember(category, favorites) {
        when (category) {
            1 -> RecordTypes.all.filter { it.carrier == Carrier.TEXT }
            2 -> RecordTypes.all.filter { it.carrier == Carrier.RAW }
            3 -> RecordTypes.all.filter {
                it.carrier != Carrier.TEXT && it.carrier != Carrier.RAW
            }
            else -> RecordTypes.all.filter {
                it.recommended || it.name in favorites
            }
        }
    }
    val filtered = remember(query, categoryFiltered) {
        val q = query.trim()
        if (q.isEmpty()) {
            categoryFiltered
        } else {
            categoryFiltered.filter {
                it.name.contains(q, ignoreCase = true) ||
                    carrierShortLabel(it.carrier).contains(q, ignoreCase = true) ||
                    recordDescription(it).contains(q, ignoreCase = true) ||
                    (it.recommended && "recommended best".contains(q, ignoreCase = true))
            }
        }
    }
    val favoriteTypes = filtered.filter { it.name in favorites }
    val colors = MaterialTheme.colorScheme
    // The chip selects favorites once the user has starred anything.
    val recommendedSet = favorites.ifEmpty { RecordTypes.recommended }

    if (locked) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ScreenHeader(
                title = "Record types",
                subtitle = "Locked profile",
            )
            LockedNotice(
                "Record types are hidden for this locked profile and " +
                    "cannot be changed. Connecting still works with " +
                    "the profile's own settings.",
            )
        }
        return
    }

    // v0.8.14: ONE unified scroll — header, search, tags and the
    // tile grid all live in a single LazyVerticalGrid (full-span
    // header items + 2-column tiles). No fixed header eating half
    // the screen with a separate grid scroll underneath.
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ScreenHeader(
                    title = "Record types",
                    subtitle = if (quicMode) {
                        "QUIC Transport · TXT/NULL"
                    } else if (smartMode) {
                        "Smart Transport · one record"
                    } else {
                        "36 types · parallel probing"
                    },
                )
                ExpressiveSegmented(
                    options = listOf("Legacy", "Smart", "QUIC"),
                    selectedIndex = when {
                        quicMode -> 2
                        smartMode -> 1
                        else -> 0
                    },
                    onSelect = {
                        when (it) {
                            1 -> onSetSmartTransport(true)
                            2 -> onSetQuicTransport(true)
                            else -> {
                                onSetSmartTransport(false)
                                onSetQuicTransport(false)
                            }
                        }
                    },
                    icons = listOf(
                        NitrogenIcons.Shield,
                        NitrogenIcons.Bolt,
                        NitrogenIcons.Speed,
                    ),
                )
                NitrogenText(
                    if (quicMode) {
                        "Tap TXT or NULL for QUIC · other records are legacy/Smart"
                    } else if (smartMode) {
                        "Tap one record for Smart · A/AAAA are legacy-only"
                    } else {
                        "Tap to select · star = favorite · favorites probed first"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                NitrogenSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "Search record types",
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Compact count: "7/36 selected".
                    SummaryPill(
                        icon = NitrogenIcons.Check,
                        text = if (singleMode) {
                            "${if (quicMode) "QUIC" else "Smart"} · " +
                                effectiveSelected.first()
                        } else {
                            "${selected.size}/${RecordTypes.all.size} selected"
                        },
                        highlighted = effectiveSelected.isNotEmpty(),
                    )
                    if (favorites.isNotEmpty()) {
                        SummaryPill(
                            icon = NitrogenIcons.Star,
                            text = "${favorites.size} favorites",
                            highlighted = false,
                        )
                    }
                }
                val groupOptions = listOf(
                    (if (favorites.isEmpty()) "Best" else "Favorites") to
                        onRecommended,
                    "All 36" to onAll,
                    "Clear" to onClear,
                )
                val groupSelected = when {
                    selected.isEmpty() -> 2
                    selected.size == RecordTypes.all.size -> 1
                    selected == recommendedSet -> 0
                    else -> -1
                }
                if (!singleMode) {
                    ExpressiveSegmented(
                        options = groupOptions.map { it.first },
                        selectedIndex = groupSelected,
                        onSelect = { groupOptions[it].second() },
                        icons = listOf(NitrogenIcons.Star, null, null),
                    )
                }
                RecordCategoryTags(
                    selectedIndex = category,
                    onSelect = { category = it },
                )
                NitrogenText(
                    when (category) {
                        1 -> "Text — biggest payloads, fastest when allowed."
                        2 -> "Raw binary — large payloads, sometimes filtered."
                        3 -> "Others — name/address types, stealthier, slower."
                        else -> "Recommended — best types for most networks. Start here."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (filtered.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(
                    NitrogenIcons.Search,
                    "No matches",
                    "No record type matches \u201C$query\u201D. " +
                        "Try a shorter search.",
                )
            }
        }
        // User favorites first, in their own section; they are
        // excluded from the carrier sections below (no duplicates).
        if (favoriteTypes.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                SelectorGroupHeader(
                    title = "My favorites",
                    subtitle = "Starred by you · tried first when connecting",
                    count = favoriteTypes.size,
                    icon = NitrogenIcons.Star,
                )
            }
            itemsIndexed(
                favoriteTypes,
                key = { _, type -> "fav-" + type.name },
            ) { index, type ->
                RecordTile(
                    modifier = Modifier.appear(index),
                    type = type,
                    isSelected = type.name in effectiveSelected,
                    isFavorite = true,
                    onToggle = {
                        if (quicMode) {
                            if (type.name == "TXT" || type.name == "NULL") {
                                onSetSmartRecord(type.name)
                            }
                        } else if (smartMode) {
                            if (type.name in RecordTypes.smartSupported) {
                                onSetSmartRecord(type.name)
                            }
                        } else {
                            onToggle(type.name)
                        }
                    },
                    onToggleFavorite = { onToggleFavorite(type.name) },
                )
            }
        }
        for (carrier in carrierGroupOrder) {
            val types = filtered.filter {
                it.carrier == carrier && it.name !in favorites
            }
            if (types.isEmpty()) continue
            item(span = { GridItemSpan(maxLineSpan) }) {
                SelectorGroupHeader(
                    title = carrierGroupTitle(carrier),
                    subtitle = carrierGroupSubtitle(carrier),
                    count = types.size,
                    icon = carrierIcon(carrier),
                )
            }
            itemsIndexed(types, key = { _, type -> type.name }) { index, type ->
                RecordTile(
                    modifier = Modifier.appear(index),
                    type = type,
                    isSelected = type.name in effectiveSelected,
                    isFavorite = false,
                    onToggle = {
                        if (quicMode) {
                            if (type.name == "TXT" || type.name == "NULL") {
                                onSetSmartRecord(type.name)
                            }
                        } else if (smartMode) {
                            if (type.name in RecordTypes.smartSupported) {
                                onSetSmartRecord(type.name)
                            }
                        } else {
                            onToggle(type.name)
                        }
                    },
                    onToggleFavorite = { onToggleFavorite(type.name) },
                )
            }
        }
    }
}

/**
 * One record-type tile. Tap = select/deselect for connecting;
 * star button = favorite/unfavorite (independent of selection).
 * Real M3 Card; corner radius morphs on selection.
 */
@Composable
private fun RecordTile(
    type: DnsRecordType,
    isSelected: Boolean,
    isFavorite: Boolean,
    onToggle: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileInteraction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    // Shape morph on selection: rounder when selected.
    val tileCorner by animateFloatAsState(
        targetValue = if (isSelected) 32f else 22f,
        animationSpec = expressiveSpring(),
        label = "recordTileMorph",
    )
    Card(
        onClick = onToggle,
        shape = RoundedCornerShape(tileCorner.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                colors.primaryContainer
            } else {
                colors.surfaceContainerLowest
            },
            contentColor = if (isSelected) {
                colors.onPrimaryContainer
            } else {
                colors.onSurface
            },
        ),
        border = if (isSelected) {
            BorderStroke(2.dp, colors.primary)
        } else {
            BorderStroke(1.dp, colors.outline.copy(alpha = 0.5f))
        },
        interactionSource = tileInteraction,
        modifier = modifier
            .height(112.dp)
            .pressScale(tileInteraction),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NitrogenText(
                    type.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val starScale by animateFloatAsState(
                    targetValue = if (isFavorite) 1.18f else 1f,
                    animationSpec = expressiveSpring(),
                    label = "starScale",
                )
                IconToggleButton(
                    checked = isFavorite,
                    onCheckedChange = { onToggleFavorite() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        if (isFavorite) {
                            NitrogenIcons.Star
                        } else {
                            NitrogenIcons.StarOutline
                        },
                        contentDescription = if (isFavorite) {
                            "Remove ${type.name} from favorites"
                        } else {
                            "Add ${type.name} to favorites"
                        },
                        tint = if (isFavorite) {
                            colors.primary
                        } else {
                            colors.outline
                        },
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer {
                                scaleX = starScale
                                scaleY = starScale
                            },
                    )
                }
            }
            NitrogenText(
                recordDescription(type),
                style = MaterialTheme.typography.bodySmall,
                color = if (isSelected) {
                    colors.onPrimaryContainer.copy(alpha = 0.8f)
                } else {
                    colors.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(end = 8.dp),
            ) {
                Surface(
                    shape = NitrogenPillShape,
                    color = if (isSelected) {
                        colors.surfaceContainerLowest
                    } else {
                        colors.surfaceContainerHigh
                    },
                    contentColor = if (isSelected) {
                        colors.onPrimaryContainer
                    } else {
                        colors.onSurfaceVariant
                    },
                ) {
                    NitrogenText(
                        carrierShortLabel(type.carrier),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(
                            horizontal = 9.dp,
                            vertical = 3.dp,
                        ),
                    )
                }
                if (type.recommended) {
                    Surface(
                        shape = NitrogenPillShape,
                        color = colors.tertiaryContainer,
                        contentColor = colors.onTertiaryContainer,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                NitrogenIcons.Star,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            NitrogenText(
                                "Best",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                AnimatedVisibility(
                    visible = isSelected,
                    enter = scaleIn(expressiveSpring(), initialScale = 0.4f) +
                        fadeIn(effectsSpring()),
                    exit = scaleOut(effectsSpring(), targetScale = 0.4f) +
                        fadeOut(effectsSpring()),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.primary,
                        contentColor = colors.onPrimary,
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(
                            NitrogenIcons.Check,
                            contentDescription = "Selected",
                            modifier = Modifier
                                .padding(3.dp)
                                .size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Resolvers
// ---------------------------------------------------------------------------


/**
 * Current local DNS servers from the active network's link
 * properties. When the VPN is up the active network is the tunnel
 * itself, so prefer a non-VPN underlying network (Wi-Fi/cellular/
 * ethernet with internet) and only fall back to the active one.
 */
private fun fetchLocalDns(context: android.content.Context): List<String> {
    return try {
        val cm = context.getSystemService(
            android.content.Context.CONNECTIVITY_SERVICE,
        ) as android.net.ConnectivityManager
        fun dnsOf(network: android.net.Network?): List<String> =
            network?.let { cm.getLinkProperties(it)?.dnsServers }
                ?.mapNotNull { it.hostAddress }
                ?.distinct()
                .orEmpty()
        val candidates = cm.allNetworks.sortedByDescending { network ->
            val caps = cm.getNetworkCapabilities(network)
            var score = 0
            if (caps != null) {
                if (!caps.hasTransport(
                        android.net.NetworkCapabilities.TRANSPORT_VPN,
                    )
                ) {
                    score += 4
                }
                if (caps.hasCapability(
                        android.net.NetworkCapabilities
                            .NET_CAPABILITY_INTERNET,
                    )
                ) {
                    score += 2
                }
                if (caps.hasTransport(
                        android.net.NetworkCapabilities.TRANSPORT_WIFI,
                    ) ||
                    caps.hasTransport(
                        android.net.NetworkCapabilities.TRANSPORT_CELLULAR,
                    ) ||
                    caps.hasTransport(
                        android.net.NetworkCapabilities.TRANSPORT_ETHERNET,
                    )
                ) {
                    score += 1
                }
            }
            if (network == cm.activeNetwork) score += 1
            score
        }
        for (network in candidates) {
            val dns = dnsOf(network)
            if (dns.isNotEmpty()) return dns
        }
        dnsOf(cm.activeNetwork)
    } catch (_: Exception) {
        emptyList()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ResolversScreen(
    profile: TunnelProfile,
    viewModel: MainViewModel,
    snackbarHostState: SnackbarHostState? = null,
) {
    var query by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newAddress by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }
    var localDnsOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    val resolverContext = LocalContext.current
    val resolverScope = rememberCoroutineScope()
    if (profile.locked) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ScreenHeader(
                title = "Resolvers",
                subtitle = "Locked profile",
            )
            LockedNotice(
                "Resolvers are hidden for this locked profile and " +
                    "cannot be changed. Connecting still works with " +
                    "the profile's own settings.",
            )
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    val primaryEntry = profile.resolvers.firstOrNull { it.address == profile.resolver }
    val filteredResolvers = remember(query, profile.resolvers) {
        val q = query.trim()
        if (q.isEmpty()) {
            profile.resolvers
        } else {
            profile.resolvers.filter {
                it.name.contains(q, ignoreCase = true) ||
                    it.address.contains(q, ignoreCase = true)
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ScreenHeader(
                    title = "Resolvers",
                    subtitle = "Primary first, then automatic failover",
                )
                // Primary banner: exactly which resolver the next
                // connect will use first. Scheme-role hero, same
                // as Home (dynamic-aware, no hardcoded greens).
                val onHero = heroForeground()
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(heroBrush(active = true))
                        .border(
                            1.dp,
                            colors.outline.copy(alpha = 0.35f),
                            RoundedCornerShape(28.dp),
                        ),
                ) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        onHero.copy(alpha = 0.07f),
                                        Color.Transparent,
                                    ),
                                    center = androidx.compose.ui.geometry
                                        .Offset(900f, -80f),
                                    radius = 520f,
                                ),
                            ),
                    )
                    Column(
                        Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Glass tile like HeroStat: a primary
                            // disc blends into the rich hero in
                            // light schemes.
                            Box(
                                Modifier
                                    .size(52.dp)
                                    .background(
                                        onHero.copy(alpha = 0.18f),
                                        RoundedCornerShape(17.dp),
                                    )
                                    .border(
                                        1.dp,
                                        onHero.copy(alpha = 0.20f),
                                        RoundedCornerShape(17.dp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    NitrogenIcons.Resolvers,
                                    contentDescription = null,
                                    tint = onHero,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                NitrogenText(
                                    "PRIMARY · USED FIRST",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = onHero.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                AnimatedContent(
                                    targetState = profile.resolver,
                                    transitionSpec = {
                                        (fadeIn(effectsSpring()) +
                                            slideInVertically(
                                                expressiveSpring(),
                                            ) { it / 3 })
                                            .togetherWith(
                                                fadeOut(effectsSpring()),
                                            )
                                    },
                                    label = "primaryResolver",
                                ) { address ->
                                    NitrogenText(
                                        address,
                                        style = MaterialTheme.typography
                                            .headlineMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = onHero,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                NitrogenText(
                                    primaryEntry?.name ?: "Custom resolver",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = onHero.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            // Glass pill: translucent lowest was
                            // pale in light schemes, putting the
                            // white hero text on a light surface.
                            Surface(
                                shape = NitrogenPillShape,
                                color = onHero.copy(alpha = 0.18f),
                                contentColor = onHero,
                                border = BorderStroke(
                                    1.dp,
                                    onHero.copy(alpha = 0.20f),
                                ),
                            ) {
                                Row(
                                    Modifier.padding(
                                        horizontal = 12.dp,
                                        vertical = 7.dp,
                                    ),
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .size(8.dp)
                                            .background(
                                                if (profile
                                                        .selectedResolvers
                                                        .size > 1
                                                ) {
                                                    onHero
                                                } else {
                                                    onHero.copy(alpha = 0.45f)
                                                },
                                                CircleShape,
                                            ),
                                    )
                                    Spacer(Modifier.width(7.dp))
                                    NitrogenText(
                                        if (profile.selectedResolvers.size > 1) {
                                            "Failover on"
                                        } else {
                                            "Failover off"
                                        },
                                        style = MaterialTheme.typography
                                            .labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            HeroStat(
                                "Rotation",
                                "${profile.selectedResolvers.size} of " +
                                    "${profile.resolvers.size}",
                                Modifier.weight(1f),
                                NitrogenIcons.Refresh,
                            )
                            HeroStat(
                                "Failover",
                                if (profile.selectedResolvers.size > 1) {
                                    "Auto"
                                } else {
                                    "Primary"
                                },
                                Modifier.weight(1f),
                                NitrogenIcons.Swap,
                            )
                            HeroStat(
                                "Next",
                                primaryEntry?.name ?: "Custom",
                                Modifier.weight(1f),
                                NitrogenIcons.Bolt,
                            )
                        }
                    }
                }
                NitrogenText(
                    "Long-press and drag to reorder. Tap to make primary; checkbox keeps " +
                        "it in the failover rotation if the primary fails.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                NitrogenSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "Search resolvers",
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SummaryPill(
                            icon = NitrogenIcons.Resolvers,
                            text = "${profile.selectedResolvers.size}/" +
                                "${profile.resolvers.size} rotation",
                            highlighted = profile.selectedResolvers.isNotEmpty(),
                        )
                    }
                    PillButton(
                        text = "All", icon = NitrogenIcons.Check,
                        kind = PillKind.Tonal, height = 40.dp,
                        onClick = viewModel::selectAllResolvers,
                    )
                    Spacer(Modifier.width(8.dp))
                    PillButton(
                        text = "Clear", icon = NitrogenIcons.Close,
                        kind = PillKind.Outlined, height = 40.dp,
                        onClick = viewModel::clearResolvers,
                    )
                }
            }
        }

        if (filteredResolvers.isEmpty()) {
            item {
                EmptyState(
                    NitrogenIcons.Search,
                    "No matches",
                    "No resolver matches \u201C$query\u201D. " +
                        "Try a name or an IP fragment.",
                )
            }
        }
        itemsIndexed(filteredResolvers, key = { _, it -> it.address }) { index, entry ->
            val isSelected = entry.address in profile.selectedResolvers
            val isPrimary = entry.address == profile.resolver
            val rowInteraction = remember { MutableInteractionSource() }
            var dragOffset by remember(entry.address) { mutableStateOf(0f) }
            Card(
                onClick = { viewModel.setPrimaryResolver(entry.address) },
                interactionSource = rowInteraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .appear(index)
                    .zIndex(if (dragOffset != 0f) 1f else 0f)
                    .offset(y = with(androidx.compose.ui.platform.LocalDensity.current) { dragOffset.toDp() })
                    .pointerInput(entry.address, filteredResolvers) {
                        detectDragGesturesAfterLongPress(
                            onDragEnd = {
                                val steps = (dragOffset / 260f).toInt()
                                if (steps != 0) {
                                    val target = (index + steps).coerceIn(
                                        0, filteredResolvers.lastIndex,
                                    )
                                    viewModel.reorderResolvers(
                                        entry.address,
                                        filteredResolvers[target].address,
                                    )
                                }
                                dragOffset = 0f
                            },
                            onDragCancel = { dragOffset = 0f },
                        ) { change, drag ->
                            change.consume()
                            dragOffset += drag.y
                        }
                    }
                    .pressScale(rowInteraction),
                shape = RoundedCornerShape(if (isPrimary) 28.dp else 24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        isPrimary -> colors.primaryContainer
                        isSelected -> colors.surfaceContainer
                        else -> colors.surfaceContainerLowest
                    },
                ),
                border = when {
                    isPrimary -> BorderStroke(2.dp, colors.primary)
                    isSelected -> BorderStroke(
                        1.dp,
                        colors.primary.copy(alpha = 0.55f),
                    )
                    else -> BorderStroke(
                        1.dp,
                        colors.outline.copy(alpha = 0.5f),
                    )
                },
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Real M3 Checkbox (states, ripple, semantics
                    // from the component, not hand-rolled). This
                    // also removes the old compile error:
                    // AnimatedVisibility inside Box inside Row
                    // resolved to RowScope.AnimatedVisibility.
                    val checkboxScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.12f else 1f,
                        animationSpec = spring(
                            dampingRatio = 0.5f,
                            stiffness = Spring.StiffnessMedium,
                        ),
                        label = "checkboxScale",
                    )
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = {
                            viewModel.toggleResolver(entry.address)
                        },
                        colors = CheckboxDefaults.colors(
                            checkedColor = colors.primary,
                            checkmarkColor = colors.onPrimary,
                            uncheckedColor = colors.outline,
                        ),
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = checkboxScale
                                scaleY = checkboxScale
                            }
                            .semantics {
                                contentDescription =
                                    "${entry.name} in failover rotation"
                            },
                    )
                    Spacer(Modifier.width(6.dp))
                    // Lowest (white / near-black) so brand marks
                    // keep contrast in both schemes; border keeps
                    // it defined on a lowest-tone unselected card.
                    Box(
                        Modifier
                            .size(42.dp)
                            .background(
                                colors.surfaceContainerLowest,
                                badgeShapeFor(entry.name).shape(42.dp),
                            )
                            .border(
                                1.dp,
                                colors.outline.copy(alpha = 0.35f),
                                badgeShapeFor(entry.name).shape(42.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        ResolverProviderIcon(
                            entry.name, entry.group, Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    // Name / address / kind on separate lines: the old
                    // "8.8.4.4 · built-in pr…" truncation is gone.
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        NitrogenText(
                            entry.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        NitrogenText(
                            entry.address,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        NitrogenText(
                            when {
                                isPrimary -> "Primary · used first"
                                entry.custom -> "Custom resolver"
                                entry.group.isNotEmpty() ->
                                    "${entry.group} · built-in"
                                else -> "Built-in preset"
                            } + if (isSelected && !isPrimary) {
                                " · in rotation"
                            } else {
                                ""
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isPrimary) {
                                colors.primary
                            } else {
                                colors.onSurfaceVariant
                            },
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    if (isPrimary) {
                        Surface(
                            shape = NitrogenPillShape,
                            color = colors.primary,
                            contentColor = colors.onPrimary,
                            modifier = Modifier.height(38.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    NitrogenIcons.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                NitrogenText(
                                    "Primary",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    } else {
                        // Compact "Use" pill: the old wide
                        // "Make primary" button starved the
                        // name/address column to a few dp on
                        // phone widths (row tap also sets primary).
                        val useInteraction =
                            remember { MutableInteractionSource() }
                        Surface(
                            onClick = {
                                viewModel.setPrimaryResolver(entry.address)
                            },
                            shape = NitrogenPillShape,
                            color = colors.primaryContainer,
                            contentColor = colors.onPrimaryContainer,
                            interactionSource = useInteraction,
                            modifier = Modifier
                                .height(38.dp)
                                .pressScale(useInteraction)
                                .semantics {
                                    contentDescription =
                                        "Make ${entry.name} primary"
                                },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    NitrogenIcons.Bolt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                NitrogenText(
                                    "Use",
                                    style = MaterialTheme.typography
                                        .labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    if (entry.custom) {
                        FilledTonalIconButton(
                            onClick = { viewModel.removeResolver(entry.address) },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                NitrogenIcons.Delete,
                                contentDescription = "Delete ${entry.name}",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }

        item {
            OutlinedCard(
                Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.outlinedCardColors(
                    containerColor = colors.surfaceContainerLow,
                ),
                border = BorderStroke(
                    1.dp,
                    colors.outline.copy(alpha = 0.4f),
                ),
            ) {
                Column(
                    Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    NitrogenText(
                        "Add custom resolver",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    NitrogenText(
                        "It becomes the primary resolver immediately, so " +
                            "the next connect uses it first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it; addError = null },
                        label = { NitrogenText("Name (optional)") },
                        placeholder = { NitrogenText("e.g. My ISP DNS") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newAddress,
                        onValueChange = { newAddress = it; addError = null },
                        label = { NitrogenText("IP address or hostname") },
                        placeholder = { NitrogenText("e.g. 203.0.113.53 or dns.example.com") },
                        singleLine = true,
                        isError = addError != null,
                        supportingText = {
                            NitrogenText(
                                addError
                                    ?: "Tap Fetch local to fill your " +
                                        "current network DNS",
                            )
                        },
                        trailingIcon = {
                            FilledTonalIconButton(
                                onClick = {
                                    val found = fetchLocalDns(resolverContext)
                                    if (found.isEmpty()) {
                                        localDnsOptions = emptyList()
                                        resolverScope.launch {
                                            snackbarHostState
                                                ?.currentSnackbarData
                                                ?.dismiss()
                                            snackbarHostState?.showSnackbar(
                                                "No local DNS found — " +
                                                    "connect to Wi-Fi or " +
                                                    "mobile data first",
                                                withDismissAction = true,
                                            )
                                        }
                                    } else if (found.size == 1) {
                                        localDnsOptions = emptyList()
                                        newAddress = found.single()
                                        if (newName.isBlank()) newName = "Local"
                                        addError = null
                                    } else {
                                        localDnsOptions = found
                                    }
                                },
                                modifier = Modifier
                                    .size(42.dp)
                                    .semantics {
                                        contentDescription =
                                            "Fetch local DNS"
                                    },
                            ) {
                                Icon(
                                    NitrogenIcons.Router,
                                    contentDescription = "Fetch local",
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        },
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (localDnsOptions.isNotEmpty()) {
                        NitrogenText(
                            "Local DNS servers — tap one:",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            localDnsOptions.forEachIndexed { index, dns ->
                                FilterChip(
                                    selected = newAddress == dns,
                                    onClick = {
                                        newAddress = dns
                                        if (newName.isBlank() ||
                                            newName.startsWith("Local")
                                        ) {
                                            newName = if (index == 0) {
                                                "Local"
                                            } else {
                                                "Local ${index + 1}"
                                            }
                                        }
                                        addError = null
                                    },
                                    shape = NitrogenPillShape,
                                    colors = FilterChipDefaults
                                        .filterChipColors(
                                            selectedContainerColor =
                                                colors.primary,
                                            selectedLabelColor =
                                                colors.onPrimary,
                                            containerColor =
                                                colors.surfaceContainerLowest,
                                            labelColor =
                                                colors.onSurfaceVariant,
                                        ),
                                    leadingIcon = {
                                        Icon(
                                            NitrogenIcons.Router,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = {
                                        NitrogenText(
                                            dns,
                                            style = MaterialTheme.typography
                                                .labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    },
                                )
                            }
                        }
                    }
                    PillButton(
                        text = "Add & make primary",
                        icon = NitrogenIcons.Add,
                        height = 54.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (viewModel.addResolver(newName, newAddress)) {
                                newName = ""
                                newAddress = ""
                                addError = null
                            } else {
                                addError = "Enter a valid IP or hostname."
                            }
                        },
                    )
                }
            }
        }
    }
}


/** Same rich-stop recipe as [heroStops], for a foreign scheme. */
private fun richStop(container: Color, family: Color): Color {
    var c = lerp(container, family, 0.5f)
    if (c.luminance() > 0.12f) c = lerp(c, Color.Black, 0.38f)
    return c
}

/**
 * Preset picker card: mini hero + chip mock rendered in the
 * preset's own scheme, shape-morph + spring overshoot when
 * selected, animated check badge.
 */
@Composable
private fun PresetPreviewCard(
    preset: ColorPreset,
    selected: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = presetScheme(preset, dark)?.expressive(dark)
    val previewPersonality = personalityFor(preset)
    val corner by animateFloatAsState(
        targetValue = if (selected) 34f else 22f,
        animationSpec = expressiveSpring(),
        label = "presetCardMorph",
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.02f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
        label = "presetCardScale",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
        },
        animationSpec = effectsSpring(),
        label = "presetCardBorder",
    )
    val presetInteraction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = presetInteraction,
        shape = RoundedCornerShape(corner.dp),
        color = scheme?.let {
            lerp(it.surfaceContainerLow, it.primaryContainer, 0.35f)
        } ?: MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = scheme?.onSurface
            ?: MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(if (selected) 2.5.dp else 1.dp, borderColor),
        shadowElevation = if (selected) 6.dp else 1.dp,
        modifier = modifier
            .pressScale(presetInteraction)
            .semantics { this.selected = selected }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box {
            Column(
                Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Mini hero mock in preset colors + personality
                // shape, so the grid previews the transformation.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(
                            RoundedCornerShape(
                                topStart = 16.dp *
                                    previewPersonality.heroCorners[0],
                                topEnd = 16.dp *
                                    previewPersonality.heroCorners[1],
                                bottomEnd = 16.dp *
                                    previewPersonality.heroCorners[2],
                                bottomStart = 16.dp *
                                    previewPersonality.heroCorners[3],
                            ),
                        )
                        .background(
                            // Rich stops, same recipe as the real
                            // hero — pale container tones previewed
                            // a washed-out hero that no longer
                            // exists.
                            if (scheme != null) {
                                Brush.linearGradient(
                                    listOf(
                                        richStop(
                                            scheme.primaryContainer,
                                            scheme.primary,
                                        ),
                                        richStop(
                                            scheme.tertiaryContainer,
                                            scheme.tertiary,
                                        ),
                                    ),
                                )
                            } else {
                                // Dynamic = wallpaper: multi-hue hint.
                                Brush.linearGradient(
                                    listOf(
                                        ColorPreset.Ocean,
                                        ColorPreset.VioletNebula,
                                        ColorPreset.SunsetCoral,
                                    ).map { preset ->
                                        val hint =
                                            presetScheme(preset, dark)!!.expressive(dark)
                                        richStop(
                                            hint.primaryContainer,
                                            hint.primary,
                                        )
                                    },
                                )
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(
                                RoundedCornerShape(
                                    percent = previewPersonality
                                        .discCornerPercent.toInt(),
                                ),
                            )
                            .background(
                                scheme?.primary
                                    ?: MaterialTheme.colorScheme.primary,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            NitrogenIcons.Bolt,
                            contentDescription = null,
                            tint = scheme?.onPrimary
                                ?: MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf(
                        scheme?.secondaryContainer,
                        scheme?.tertiaryContainer,
                        scheme?.primaryContainer,
                    ).forEach { chipColor ->
                        Box(
                            Modifier
                                .weight(1f)
                                .height(12.dp)
                                .clip(previewPersonality.chip())
                                .background(
                                    chipColor
                                        ?: MaterialTheme.colorScheme
                                            .secondaryContainer,
                                ),
                        )
                    }
                }
                NitrogenText(
                    preset.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AnimatedVisibility(
                visible = selected,
                enter = scaleIn(
                    spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
                ) + fadeIn(effectsSpring()),
                exit = scaleOut(effectsSpring()) + fadeOut(effectsSpring()),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(
                            2.dp,
                            MaterialTheme.colorScheme.surfaceContainer,
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NitrogenIcons.Check,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

/**
 * Crazy preset-change reveal: expanding primary/tertiary rings
 * sweep the screen while every scheme role color-morphs (see
 * NitrogenTheme). Runs only on an actual preset change, never at
 * launch/idle.
 */
@Composable
private fun BoxScope.PresetReveal(preset: ColorPreset) {
    val progress = remember { Animatable(1f) }
    var last by remember { mutableStateOf(preset) }
    LaunchedEffect(preset) {
        if (last != preset) {
            last = preset
            progress.snapTo(0f)
            progress.animateTo(
                1f,
                spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessVeryLow),
            )
        }
    }
    if (progress.value < 1f) {
        val colors = MaterialTheme.colorScheme
        listOf(colors.primary, colors.tertiary).forEachIndexed { i, ring ->
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(150.dp)
                    .graphicsLayer {
                        val p = (progress.value - i * 0.12f).coerceIn(0f, 1f)
                        scaleX = 0.2f + p * 7f
                        scaleY = 0.2f + p * 7f
                        alpha = (1f - p) * 0.55f
                    }
                    .border(3.dp, ring, CircleShape),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

/**
 * Device HWID card (v0.8.14): stable grouped HWID with copy button.
 * Senders paste this into "Bind to HWID" when exporting a profile
 * for this device. Honest caveat shown inline: factory reset
 * changes it.
 */
@Composable
private fun HwidCard(
    snackbarHostState: SnackbarHostState? = null,
    showHeader: Boolean = true,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val formatted = remember { DeviceHwid.formatted(context) }
    val deviceCode = remember { DeviceHwid.deviceCode(context) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showHeader) SectionHeader(NitrogenIcons.Shield, "Device")
        SettingsCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconBadge(NitrogenIcons.Lock, size = 44.dp, shapeKey = "hwid")
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        formatted,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NitrogenText(
                        "Share this HWID with whoever exports a profile " +
                            "for you — they can bind the profile to this " +
                            "device only.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            PillButton(
                text = "Copy HWID",
                icon = NitrogenIcons.Copy,
                kind = PillKind.Tonal,
                height = 48.dp,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    clipboard.setText(AnnotatedString(formatted))
                    scope.launch {
                        snackbarHostState?.currentSnackbarData?.dismiss()
                        snackbarHostState?.showSnackbar(
                            "HWID copied",
                            withDismissAction = true,
                        )
                    }
                },
            )
            HorizontalDivider(color = colors.outlineVariant)
            // Device code (v0.8.55): sha256(hwid) for the admin
            // panel Users tab — short form shown, full copied.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconBadge(
                    NitrogenIcons.Shield, size = 44.dp,
                    shapeKey = "device-code",
                )
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        "Device code",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    NitrogenText(
                        if (deviceCode.isEmpty()) {
                            "Unavailable"
                        } else {
                            deviceCode.take(16) + "…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NitrogenText(
                        "Give this code to your provider to assign " +
                            "servers or a plan to this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            PillButton(
                text = "Copy device code",
                icon = NitrogenIcons.Copy,
                kind = PillKind.Tonal,
                height = 48.dp,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (deviceCode.isNotEmpty()) {
                        clipboard.setText(AnnotatedString(deviceCode))
                        scope.launch {
                            snackbarHostState?.currentSnackbarData
                                ?.dismiss()
                            snackbarHostState?.showSnackbar(
                                "Device code copied",
                                withDismissAction = true,
                            )
                        }
                    }
                },
            )
            NitrogenText(
                "HWID stays the same across app restarts and updates, " +
                    "but changes after a factory reset — HWID-bound " +
                    "profiles then need to be re-exported for the new HWID.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@OptIn(
    ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class,
)
@Composable
private fun SettingsScreen(
    profile: TunnelProfile,
    viewModel: MainViewModel,
    availableUpdate: UpdateInfo? = null,
    onOpenUpdate: () -> Unit = {},
    onDisconnect: () -> Unit = {},
    themeMode: ThemeMode = ThemeMode.Dark,
    colorPreset: ColorPreset = ColorPreset.Dynamic,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onColorPresetChange: (ColorPreset) -> Unit = {},
    snackbarHostState: SnackbarHostState? = null,
    onAddProfile: () -> Unit = {},
    onOpenHotspot: () -> Unit = {},
    profiles: List<TunnelProfile> = emptyList(),
    activeProfileId: String = "",
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var exportTarget by remember { mutableStateOf<TunnelProfile?>(null) }
    // Local text for the primary-resolver field: committed on blur /
    // Done so half-typed addresses never become the primary.
    var resolverText by remember(profile.resolver) { mutableStateOf(profile.resolver) }
    val colors = MaterialTheme.colorScheme
    // Compact settings (user feedback): long sections start
    // collapsed behind one expandable row each.
    var settingsQuery by remember { mutableStateOf("") }
    // Single-open accordion: one state value, so two sections
    // can never be open at once. Three booleans allowed that,
    // and chip taps only ever set true, so reselecting a chip
    // never closed its section.
    var openSection by remember { mutableStateOf<String?>(null) }
    val deviceOpen = openSection == "device"
    val appearanceOpen = openSection == "appearance"
    val toolsOpen = openSection == "tools"
    val settingsScope = rememberCoroutineScope()
    val settingsListState = rememberLazyListState()
    var sectionScrollJob by remember { mutableStateOf<Job?>(null) }
    // Chip tap: reselect closes in place; otherwise expand
    // (closing any other section) AND scroll the header to the
    // top. Scroll by LazyColumn index, not bringIntoView: the
    // Appearance/Tools headers sit uncomposed below the fold,
    // so their BringIntoViewRequester was never attached and
    // the tap silently did nothing. Device header is item 3
    // (screen header, search, chips, device). Appearance/Tools
    // are counted from the end because the profile branch above
    // them varies (locked/OpenVPN/DNS item counts): with
    // single-open, after Appearance come its content, the Tools
    // header, the App header and the App card (total - 5);
    // after Tools come its content, the App header and the App
    // card (total - 4). Adding items after Tools/App means
    // updating these offsets.
    fun onSectionChip(section: String) {
        // A rapid second tap wins: cancel any scroll still
        // heading for the previously tapped section.
        sectionScrollJob?.cancel()
        if (openSection == section) {
            openSection = null
            return
        }
        openSection = section
        sectionScrollJob = settingsScope.launch {
            // Let the expand/close lay out so totalItemsCount
            // reflects the new single-open item set.
            repeat(2) { withFrameNanos { } }
            val total = settingsListState.layoutInfo.totalItemsCount
            val index = when (section) {
                "device" -> 3
                "appearance" -> total - 5
                else -> total - 4
            }.coerceIn(0, (total - 1).coerceAtLeast(0))
            settingsListState.animateScrollToItem(index)
        }
    }
    fun toggleSection(section: String) {
        openSection = if (openSection == section) null else section
    }

    LazyColumn(
        state = settingsListState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            ScreenHeader(
                title = "Settings",
                subtitle = "Saved automatically, survives restarts",
            )
        }
        item {
            OutlinedTextField(
                value = settingsQuery,
                onValueChange = { q ->
                    settingsQuery = q
                    val needle = q.trim().lowercase()
                    if (needle.isNotEmpty()) {
                        fun matches(words: String) = words.split(" ")
                            .any { it.startsWith(needle) || needle in it }
                        if (!appearanceOpen && matches(
                                "appearance theme color colour palette dynamic dark light",
                            )
                        ) openSection = "appearance"
                        if (!toolsOpen &&
                            matches("tools network band mode 5g 4g sim operator")
                        ) {
                            openSection = "tools"
                        }
                        if (!deviceOpen && matches("device hwid code")) {
                            openSection = "device"
                        }
                    }
                },
                label = { NitrogenText("Search settings") },
                placeholder = { NitrogenText("Appearance, device, tools…") },
                singleLine = true,
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            // Two rows so every label fits whole: three chips in
            // one row left ~38dp for "Device" after icon and
            // padding at 360dp, so labels ellipsized to
            // Devi../Appearan... Row 1 splits 45/55 (Appearance
            // is the long label), Tools takes row 2 full width;
            // all three keep the same 52dp height.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsJumpChip(
                        text = "Device", icon = NitrogenIcons.Shield,
                        selected = deviceOpen,
                        modifier = Modifier.weight(0.9f),
                        onClick = { onSectionChip("device") },
                    )
                    SettingsJumpChip(
                        text = "Appearance", icon = NitrogenIcons.Palette,
                        selected = appearanceOpen,
                        modifier = Modifier.weight(1.1f),
                        onClick = { onSectionChip("appearance") },
                    )
                }
                SettingsJumpChip(
                    text = "Tools", icon = NitrogenIcons.Speed,
                    selected = toolsOpen,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onSectionChip("tools") },
                )
            }
        }
        item {
            ExpandableSectionHeader(
                icon = NitrogenIcons.Shield,
                title = "Device",
                subtitle = "HWID and device code",
                expanded = deviceOpen,
                onToggle = { toggleSection("device") },
            )
        }
        if (deviceOpen) {
            item { HwidCard(snackbarHostState, showHeader = false) }
        }
        item {
            ProfileLibraryCard(
                profiles = profiles,
                activeProfileId = activeProfileId,
                viewModel = viewModel,
                onDisconnect = onDisconnect,
                onAddProfile = onAddProfile,
                // Exactly one Add profile CTA in Settings: the
                // onboarding hero owns it while unconfigured.
                showAddProfile = profile.locked ||
                    profile.isConfigured,
                onExport = { exportTarget = it },
            )
        }

        item {
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(NitrogenIcons.Router)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        NitrogenText(
                            "Hotspot share",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        NitrogenText(
                            "Android hotspot clients bypass " +
                                "the VPN. Share the tunnel via " +
                                "a local proxy, or root NAT " +
                                "if available — works with DNS " +
                                "and OpenVPN profiles.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                PillButton(
                    text = "Open hotspot share",
                    icon = NitrogenIcons.Share,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenHotspot,
                )
            }
        }

        if (profile.locked) {
            item {
                LockedNotice(
                    if (profile.isXray) {
                        // Xray editor lives in profile Edit only
                        // (Profiles tab), never in Settings.
                        "Locked Xray profile: config, server and " +
                            "credentials are hidden. For a saved " +
                            "profile, non-secret options (combo, " +
                            "proxy, payload, SNI, DNS, MTU) are " +
                            "editable from Profiles \u2192 Edit. " +
                            "You can connect, " +
                            "export it locked again, import " +
                            "another profile, or remove it below."
                    } else if (profile.isVpnEngine) {
                        "Locked ${profile.typeLabel} profile: " +
                            "config, server and credentials are " +
                            "hidden. Non-secret options below " +
                            "stay editable. You can connect, " +
                            "export it locked again, import " +
                            "another profile, or remove it below."
                    } else {
                        "Locked profile: domain, key, resolvers, " +
                            "record types, transport, mode and " +
                            "MTU are hidden and cannot be " +
                            "edited. You can connect, export it " +
                            "locked again, import another " +
                            "profile, or remove it below."
                    },
                )
            }
            if (profile.isSsh) {
                item {
                    SshSettingsSection(
                        profile = profile,
                        viewModel = viewModel,
                    )
                }
            }
            if (profile.isOpenVpn) {
                item {
                    OpenVpnSettingsSection(
                        profile = profile,
                        viewModel = viewModel,
                    )
                }
            }
            item {
                ProfileFileCard(
                    activeProfile = profile,
                    exportTarget = exportTarget,
                    onExportTargetConsumed = { exportTarget = null },
                    viewModel = viewModel,
                    onDisconnect = onDisconnect,
                    snackbarHostState = snackbarHostState,
                )
            }
            // Locked WireGuard: non-secret overrides stay
            // editable here (ViewModel whitelist enforces it).
            // Locked Xray overrides edit via Profiles -> Edit.
            if (profile.isWireGuard) {
                item {
                    WireGuardSettingsSection(
                        profile = profile,
                        viewModel = viewModel,
                    )
                }
            }
        } else {
        if (!profile.isConfigured) {
            item {
                // Onboarding CTA (v0.8.15): no default profile —
                // the wizard imports a .nit or takes domain/key.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(LocalPresetPersonality.current.heroShape())
                        .background(heroBrush(active = true)),
                ) {
                    HeroPatternOverlay()
                    Column(
                        Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(14.dp),
                        ) {
                            NitrogenLogoPremium(48.dp)
                            Column(Modifier.weight(1f)) {
                                NitrogenText(
                                    "No profile yet",
                                    style = MaterialTheme.typography
                                        .titleLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = heroForeground(),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                NitrogenText(
                                    "Add your own profile to " +
                                        "connect — DNS, OpenVPN, " +
                                        "SSH, Xray or WireGuard.",
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = heroForeground()
                                        .copy(alpha = 0.85f),
                                )
                            }
                        }
                        PillButton(
                            text = "Add profile",
                            icon = NitrogenIcons.Add,
                            height = 54.dp,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onAddProfile,
                        )
                    }
                }
            }
        }
        // No Xray editor in Settings: the full pro editor is
        // Profiles -> Xray profile -> Edit (and Add/import).
        if (profile.isWireGuard) {
            item {
                WireGuardSettingsSection(
                    profile = profile,
                    viewModel = viewModel,
                )
            }
        } else if (profile.isSsh) {
            item {
                SshSettingsSection(
                    profile = profile,
                    viewModel = viewModel,
                )
            }
        } else if (profile.isOpenVpn) {
            item {
                OpenVpnSettingsSection(
                    profile = profile,
                    viewModel = viewModel,
                )
            }
        } else if (!profile.isXray) {
        item { SectionHeader(NitrogenIcons.Globe, "Profile") }
        item {
            SettingsCard {
                OutlinedTextField(
                    value = profile.domain,
                    onValueChange = viewModel::setDomain,
                    label = { NitrogenText("Tunnel domain") },
                    placeholder = { NitrogenText("e.g. tunnel.example.com") },
                    supportingText = {
                        NitrogenText(
                            "Your server's tunnel domain — from your " +
                                "provider or your own vaydns server.",
                        )
                    },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = profile.publicKey,
                    onValueChange = viewModel::setPublicKey,
                    label = { NitrogenText("Server public key (hex)") },
                    placeholder = { NitrogenText("64 hex characters") },
                    supportingText = {
                        NitrogenText(
                            when {
                                profile.publicKey.isEmpty() ->
                                    "Paste the 64-character hex key " +
                                        "that matches your domain."
                                isValidPublicKey(profile.publicKey) ->
                                    "Key looks valid."
                                else ->
                                    "Needs exactly 64 hex characters " +
                                        "(${profile.publicKey.length}/64)."
                            },
                        )
                    },
                    isError = profile.publicKey.isNotEmpty() &&
                        !isValidPublicKey(profile.publicKey),
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column {
                    OutlinedTextField(
                        value = resolverText,
                        onValueChange = { resolverText = it },
                        label = { NitrogenText("Primary resolver") },
                        shape = MaterialTheme.shapes.medium,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                viewModel.setResolver(resolverText)
                                focusManager.clearFocus()
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focusState ->
                                if (!focusState.isFocused &&
                                    resolverText != profile.resolver
                                ) {
                                    viewModel.setResolver(resolverText)
                                }
                            },
                    )
                    Spacer(Modifier.height(6.dp))
                    NitrogenText(
                        "${profile.selectedResolvers.size} resolver(s) in the " +
                            "failover rotation — manage them in the " +
                            "Resolvers tab. A new address typed here is " +
                            "added as a custom resolver and used first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }

        item { SectionHeader(NitrogenIcons.Swap, "Transport") }
        item {
            SettingsCard {
                ExpressiveSegmented(
                    options = Transport.entries.map { it.name },
                    selectedIndex = Transport.entries.indexOf(profile.transport),
                    onSelect = { viewModel.setTransport(Transport.entries[it]) },
                )
                NitrogenText(
                    when (profile.transport) {
                        Transport.UDP ->
                            "DNS over UDP — fastest, works on most networks."
                        Transport.TCP ->
                            "DNS over TCP — use when UDP is blocked or " +
                                "answers are truncated."
                        Transport.DOH ->
                            "DNS over HTTPS — encrypted, blends with web traffic."
                        Transport.DOT ->
                            "DNS over TLS — encrypted on port 853."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(NitrogenIcons.Router, "MTU") }
        item {
            SettingsCard {
                val isCustomMtu = profile.mtu !in MTU_OPTIONS
                var customMtuText by remember(profile.mtu) {
                    mutableStateOf(if (isCustomMtu) profile.mtu.toString() else "")
                }
                var showCustom by remember(profile.mtu) { mutableStateOf(isCustomMtu) }
                ExpressiveSegmented(
                    options = MTU_OPTIONS.map {
                        if (it == MTU_AUTO) "Auto" else it.toString()
                    } + "Custom",
                    selectedIndex = if (showCustom) MTU_OPTIONS.size
                        else MTU_OPTIONS.indexOf(profile.mtu).coerceAtLeast(0),
                    onSelect = {
                        if (it == MTU_OPTIONS.size) {
                            showCustom = true
                        } else {
                            showCustom = false
                            viewModel.setMtu(MTU_OPTIONS[it])
                        }
                    },
                )
                if (showCustom) {
                    val parsed = customMtuText.toIntOrNull()
                    val valid = parsed != null && parsed in 512..1500
                    OutlinedTextField(
                        value = customMtuText,
                        onValueChange = { customMtuText = it.filter { c -> c.isDigit() }.take(4) },
                        label = { NitrogenText("Custom MTU (512-1500)") },
                        placeholder = { NitrogenText("e.g. 1280") },
                        isError = customMtuText.isNotEmpty() && !valid,
                        supportingText = {
                            NitrogenText(
                                if (valid) "Cap $parsed — a resolver that fails " +
                                    "at this size steps down automatically."
                                else "Enter 512 to 1500.",
                            )
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (valid) viewModel.setMtu(parsed!!) },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PillButton(
                        text = "Apply custom MTU",
                        icon = NitrogenIcons.Check,
                        kind = PillKind.Filled,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { if (valid) viewModel.setMtu(parsed!!) },
                    )
                }
                NitrogenText(
                    if (profile.mtu == MTU_AUTO) {
                        "Auto: per resolver, trying 1400, 1232, 1000, " +
                            "then 512, and remembering what worked for " +
                            "each resolver. Recommended."
                    } else {
                        "Cap ${profile.mtu}: if a resolver/record will " +
                            "not connect at this size it steps down " +
                            "automatically and remembers. Applies on " +
                            "next connect."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(NitrogenIcons.Speed, "Buffer size") }
        item {
            SettingsCard {
                ExpressiveSegmented(
                    options = BUFFER_OPTIONS.map {
                        if (it == 0) "Auto" else "${it / 1024} MB"
                    },
                    selectedIndex = BUFFER_OPTIONS.indexOf(profile.bufferSizeKb)
                        .coerceAtLeast(0),
                    onSelect = { viewModel.setBufferSizeKb(BUFFER_OPTIONS[it]) },
                )
                NitrogenText(
                    "Bigger buffer = smoother video/downloads on " +
                        "high-latency resolvers, uses more RAM. Auto " +
                        "is 1 MB. Applies on next connect.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(NitrogenIcons.Speed, "DNS workers") }
        item {
            SettingsCard {
                ExpressiveSegmented(
                    options = DNS_WORKER_OPTIONS.map {
                        if (it == 0) "Auto" else it.toString()
                    },
                    selectedIndex = DNS_WORKER_OPTIONS.indexOf(profile.dnsWorkers)
                        .coerceAtLeast(0),
                    onSelect = { viewModel.setDnsWorkers(DNS_WORKER_OPTIONS[it]) },
                )
                NitrogenText(
                    "How many DNS queries stay in flight at once. " +
                        "Auto is the proven setting. On a high-ping " +
                        "network speed can cap near 1 Mbps because " +
                        "too few queries are in flight — try 200-300 " +
                        "for smoother video. Total query rate stays " +
                        "capped, so this does not flood the network; " +
                        "very high values use more battery. Applies " +
                        "on next connect.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(NitrogenIcons.Speed, "Engine (experimental)") }
        item {
            SettingsCard {
                ExpressiveSegmented(
                    options = listOf("Legacy", "Smart", "QUIC"),
                    selectedIndex = when {
                        profile.quicTransport -> 2
                        profile.smartTransport -> 1
                        else -> 0
                    },
                    onSelect = {
                        when (it) {
                            1 -> viewModel.setSmartTransport(true)
                            2 -> viewModel.setQuicTransport(true)
                            else -> {
                                viewModel.setSmartTransport(false)
                                viewModel.setQuicTransport(false)
                            }
                        }
                    },
                )
                NitrogenText(
                    "Smart is the low-header transport with FEC; " +
                        "QUIC is quic-go over DNS fragments with " +
                        "Reed-Solomon FEC + NACK (TXT/NULL). Pick the " +
                        "record on the Records page — currently " +
                        "${profile.smartRecord}. Domain and key come " +
                        "from this profile automatically — keep the " +
                        "normal domain, do not set st.*/quic.* " +
                        "manually. If it cannot connect, the app " +
                        "falls back to the legacy engine " +
                        "automatically. Applies on next connect.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(NitrogenIcons.Shield, "Mode") }
        item {
            SettingsCard {
                ExpressiveSegmented(
                    options = TunnelMode.entries.map { it.name },
                    selectedIndex = TunnelMode.entries.indexOf(profile.mode),
                    onSelect = { viewModel.setMode(TunnelMode.entries[it]) },
                )
                NitrogenText(
                    if (profile.mode == TunnelMode.VPN) {
                        "VPN: all device traffic goes through the DNS tunnel."
                    } else {
                        "SOCKS: only apps pointed at 127.0.0.1:1080 use the tunnel."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                PillButton(
                    text = "Allow background running",
                    icon = NitrogenIcons.Battery,
                    kind = PillKind.Outlined,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings
                                        .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    android.net.Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        } catch (_: Exception) {
                        }
                    },
                )
                NitrogenText(
                    "Stops the system from auto-disconnecting the tunnel " +
                        "in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        }
        item {
            ProfileFileCard(
                activeProfile = profile,
                exportTarget = exportTarget,
                onExportTargetConsumed = { exportTarget = null },
                viewModel = viewModel,
                onDisconnect = onDisconnect,
                snackbarHostState = snackbarHostState,
            )
        }
        }

        // Appearance: always available, locked profile or not.
        // Collapsed behind one row (user feedback: settings
        // scroll was too long); palette is a horizontal row.
        item {
            ExpandableSectionHeader(
                icon = NitrogenIcons.Palette,
                title = "Appearance",
                subtitle = themeMode.name + " · " + colorPreset.label,
                expanded = appearanceOpen,
                onToggle = { toggleSection("appearance") },
            )
        }
        if (appearanceOpen) {
        item {
            SettingsCard {
                NitrogenText(
                    "Theme",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                ExpressiveSegmented(
                    options = ThemeMode.entries.map { it.name },
                    selectedIndex = ThemeMode.entries.indexOf(themeMode),
                    onSelect = { onThemeModeChange(ThemeMode.entries[it]) },
                )
                // Dynamic colour is opt-in (off by default, brand
                // theme wins) — a clear labelled toggle, not only
                // a palette card to discover.
                var lastPreset by remember {
                    mutableStateOf(
                        if (colorPreset == ColorPreset.Dynamic) {
                            ColorPreset.NitrogenEmerald
                        } else {
                            colorPreset
                        },
                    )
                }
                LaunchedEffect(colorPreset) {
                    if (colorPreset != ColorPreset.Dynamic) {
                        lastPreset = colorPreset
                    }
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(
                            horizontal = 16.dp, vertical = 12.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconBadge(
                            NitrogenIcons.Palette, size = 38.dp,
                            shapeKey = "Dynamic colour",
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            NitrogenText(
                                "Dynamic colour",
                                style = MaterialTheme
                                    .typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            NitrogenText(
                                "Material You wallpaper colours " +
                                    "(Android 12+). Off by " +
                                    "default — Nitrogen brand " +
                                    "theme is used instead.",
                                style = MaterialTheme
                                    .typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked =
                                colorPreset == ColorPreset.Dynamic,
                            onCheckedChange = { on ->
                                onColorPresetChange(
                                    if (on) {
                                        ColorPreset.Dynamic
                                    } else {
                                        lastPreset
                                    },
                                )
                            },
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NitrogenText(
                        "Color preset",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    NitrogenText(
                        "Nitrogen Emerald is the brand default. " +
                            "Picking a preset turns Dynamic " +
                            "colour off.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                val darkPreview = when (themeMode) {
                    ThemeMode.System -> isSystemInDarkTheme()
                    ThemeMode.Light -> false
                    ThemeMode.Dark -> true
                }
                // v0.8.14 root-cause fix: exact-width cards in a
                // FlowRow overflowed by a rounding pixel on the
                // owner's device and wrapped to a single column
                // with a right gap. Explicit chunked rows with
                // weight(1f) divide the pixel width in Compose
                // itself, so rows always fill the full width
                // (360dp: 280dp content -> two 135dp cards).
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    // Breathing room inside the row: the selected
                    // card scales up with a shadow and a check
                    // badge — flush to the LazyRow edge all three
                    // clipped (card cut, check half-hidden).
                    contentPadding = PaddingValues(
                        horizontal = 4.dp, vertical = 8.dp,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(ColorPreset.entries.size) { index ->
                        val preset = ColorPreset.entries[index]
                        PresetPreviewCard(
                            preset = preset,
                            selected = colorPreset == preset,
                            dark = darkPreview,
                            modifier = Modifier
                                .width(112.dp)
                                .appear(index),
                            onClick = { onColorPresetChange(preset) },
                        )
                    }
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
                    colorPreset == ColorPreset.Dynamic
                ) {
                    NitrogenText(
                        "Dynamic color needs Android 12+; Nitrogen " +
                            "Emerald is used on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }

        }

        // Tools: network band/mode changer (v0.8.11). Android does
        // not let a normal app set the preferred network type (that
        // needs system/root), so this is a best-effort launcher into
        // the system Phone info / operator pages where the owner
        // picks NR/LTE/WCDMA/GSM themselves.
        item {
            ExpandableSectionHeader(
                icon = NitrogenIcons.Speed,
                title = "Tools",
                subtitle = "Network band / mode guide",
                expanded = toolsOpen,
                onToggle = { toggleSection("tools") },
            )
        }
        if (toolsOpen) {
        item {
            SettingsCard {
                val toolsScope = rememberCoroutineScope()
                fun openFirst(intents: List<Intent>, label: String) {
                    for (intent in intents) {
                        try {
                            context.startActivity(intent)
                            return
                        } catch (_: Exception) {
                            // Try the next fallback.
                        }
                    }
                    toolsScope.launch {
                        snackbarHostState?.currentSnackbarData?.dismiss()
                        snackbarHostState?.showSnackbar(
                            "Could not open $label on this device",
                            withDismissAction = true,
                        )
                    }
                }
                NitrogenText(
                    "Network band / mode",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                // Current network type when the platform allows it
                // without a dangerous permission; degrades quietly.
                val networkInfo = remember {
                    try {
                        val tm = context.getSystemService(
                            android.content.Context.TELEPHONY_SERVICE,
                        ) as android.telephony.TelephonyManager
                        val type = when (tm.dataNetworkType) {
                            android.telephony.TelephonyManager
                                .NETWORK_TYPE_NR -> "5G NR"
                            android.telephony.TelephonyManager
                                .NETWORK_TYPE_LTE -> "4G LTE"
                            android.telephony.TelephonyManager
                                .NETWORK_TYPE_HSPAP,
                            android.telephony.TelephonyManager
                                .NETWORK_TYPE_HSPA,
                            android.telephony.TelephonyManager
                                .NETWORK_TYPE_UMTS -> "3G WCDMA"
                            android.telephony.TelephonyManager
                                .NETWORK_TYPE_EDGE,
                            android.telephony.TelephonyManager
                                .NETWORK_TYPE_GPRS,
                            android.telephony.TelephonyManager
                                .NETWORK_TYPE_GSM -> "2G GSM"
                            else -> null
                        }
                        val operator = tm.networkOperatorName
                            ?.takeIf { it.isNotBlank() }
                        listOfNotNull(operator, type)
                            .joinToString(" · ")
                            .ifEmpty { null }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (networkInfo != null) {
                    SummaryPill(
                        icon = NitrogenIcons.Bolt,
                        text = "Now: $networkInfo",
                        highlighted = true,
                    )
                }
                NitrogenText(
                    "Android does not allow any app to change " +
                        "this directly — only you can, on the " +
                        "system Phone info page. Pick what you " +
                        "want below and this guide shows the " +
                        "exact option to choose there.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                // Guided picker: plain-language cards, exact
                // Phone-info mapping per choice.
                data class ModeOption(
                    val title: String,
                    val plain: String,
                    val detail: String,
                    val phoneInfoOption: String,
                    val warning: String?,
                )
                val modeOptions = listOf(
                    ModeOption(
                        "Auto (recommended)",
                        "Phone picks the best network",
                        "Fastest available internet, normal " +
                            "calls and SMS, normal battery. " +
                            "Best for almost everyone.",
                        "\"NR/LTE/WCDMA/GSM auto\" (or " +
                            "\"LTE/WCDMA/GSM auto\" if there " +
                            "is no 5G option)",
                        null,
                    ),
                    ModeOption(
                        "5G",
                        "Fastest internet, where 5G exists",
                        "Very fast downloads in 5G areas. " +
                            "Uses more battery. Outside 5G " +
                            "areas it falls back to 4G.",
                        "\"NR/LTE\"",
                        "Do not pick \"NR only\": calls can " +
                            "fail where voice-over-5G (VoNR) " +
                            "or 5G coverage is missing.",
                    ),
                    ModeOption(
                        "4G",
                        "Fast and stable",
                        "Fast internet almost everywhere, " +
                            "good battery. A good choice if " +
                            "5G keeps dropping or the tunnel " +
                            "feels unstable.",
                        "\"LTE only\" for pure 4G, or " +
                            "\"LTE/WCDMA/GSM\" to still allow " +
                            "calls on older networks",
                        "\"LTE only\" can block calls if your " +
                            "operator has no voice-over-4G " +
                            "(VoLTE). If calls fail, use " +
                            "\"LTE/WCDMA/GSM\" instead.",
                    ),
                    ModeOption(
                        "3G",
                        "Slow internet, calls OK",
                        "Websites and apps load slowly. " +
                            "Only useful if 4G is broken in " +
                            "your area.",
                        "\"WCDMA only\" or \"WCDMA preferred\"",
                        "Many operators are switching 3G " +
                            "off — it may stop working " +
                            "completely.",
                    ),
                    ModeOption(
                        "2G",
                        "Calls & SMS only",
                        "Longest battery and reaches far, " +
                            "but internet is extremely slow " +
                            "and most apps will fail. For " +
                            "emergencies or no-coverage areas.",
                        "\"GSM only\"",
                        "2G only: calls and SMS work, but " +
                            "apps and browsing will be very " +
                            "slow or fail. The tunnel will " +
                            "barely work.",
                    ),
                )
                var selectedMode by remember { mutableIntStateOf(0) }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val fullWidth = maxWidth
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        modeOptions.forEachIndexed { index, option ->
                            val selected = selectedMode == index
                            val corner by animateFloatAsState(
                                targetValue = if (selected) 30f else 20f,
                                animationSpec = expressiveSpring(),
                                label = "modeCardMorph",
                            )
                            val cardScale by animateFloatAsState(
                                targetValue = if (selected) 1.03f else 1f,
                                animationSpec = spring(
                                    dampingRatio = 0.55f,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                                label = "modeCardScale",
                            )
                            val modeInteraction =
                                remember { MutableInteractionSource() }
                            Surface(
                                onClick = { selectedMode = index },
                                interactionSource = modeInteraction,
                                shape = RoundedCornerShape(corner.dp),
                                color = if (selected) {
                                    colors.primaryContainer
                                } else {
                                    colors.surfaceContainerLow
                                },
                                contentColor = if (selected) {
                                    colors.onPrimaryContainer
                                } else {
                                    colors.onSurface
                                },
                                border = BorderStroke(
                                    if (selected) 2.5.dp else 1.dp,
                                    if (selected) {
                                        colors.primary
                                    } else {
                                        colors.outline.copy(alpha = 0.4f)
                                    },
                                ),
                                shadowElevation = if (selected) 5.dp else 1.dp,
                                modifier = Modifier
                                    .width(fullWidth)
                                    .pressScale(modeInteraction)
                                    .semantics {
                                        this.selected = selected
                                    }
                                    .graphicsLayer {
                                        scaleX = cardScale
                                        scaleY = cardScale
                                    },
                            ) {
                                Row(
                                    Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        NitrogenText(
                                            option.title,
                                            style = MaterialTheme.typography
                                                .titleSmall,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow =
                                                TextOverflow.Ellipsis,
                                        )
                                        NitrogenText(
                                            option.plain,
                                            style = MaterialTheme.typography
                                                .bodySmall,
                                            color = if (selected) {
                                                colors.onPrimaryContainer
                                                    .copy(alpha = 0.85f)
                                            } else {
                                                colors.onSurfaceVariant
                                            },
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = selected,
                                        enter = scaleIn(
                                            spring(
                                                dampingRatio = 0.5f,
                                                stiffness =
                                                    Spring.StiffnessMedium,
                                            ),
                                        ) + fadeIn(effectsSpring()),
                                        exit = scaleOut(effectsSpring()) +
                                            fadeOut(effectsSpring()),
                                    ) {
                                        Box(
                                            Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(colors.primary),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                NitrogenIcons.Check,
                                                contentDescription = "Selected",
                                                tint = colors.onPrimary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                AnimatedContent(
                    targetState = selectedMode,
                    transitionSpec = {
                        (fadeIn(effectsSpring()) +
                            slideInVertically(expressiveSpring()) { it / 8 })
                            .togetherWith(fadeOut(effectsSpring()))
                    },
                    label = "modeDetail",
                ) { index ->
                    val option = modeOptions[index]
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        NitrogenText(
                            option.detail,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (option.warning != null) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.errorContainer,
                                contentColor = colors.onErrorContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Icon(
                                        NitrogenIcons.Error,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    NitrogenText(
                                        option.warning,
                                        style = MaterialTheme.typography
                                            .bodySmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                        NitrogenText(
                            "How to set it:",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        listOf(
                            "Tap \"Open Phone info\" below." +
                                " On dual-SIM phones, first pick " +
                                "the SIM at the top of that page.",
                            "Find \"Set preferred network type\".",
                            "Choose ${option.phoneInfoOption}.",
                        ).forEachIndexed { step, text ->
                            Row(verticalAlignment = Alignment.Top) {
                                Box(
                                    Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(colors.primary),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    NitrogenText(
                                        "${step + 1}",
                                        color = colors.onPrimary,
                                        style = MaterialTheme.typography
                                            .labelMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                NitrogenText(
                                    text,
                                    style = MaterialTheme.typography
                                        .bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                PillButton(
                    text = "Open Phone info",
                    icon = NitrogenIcons.Speed,
                    height = 56.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        openFirst(
                            listOf(
                                Intent().setClassName(
                                    "com.android.settings",
                                    "com.android.settings.Settings" +
                                        "\$TestingSettingsActivity",
                                ),
                                Intent(Intent.ACTION_MAIN).setClassName(
                                    "com.android.settings",
                                    "com.android.settings.RadioInfo",
                                ),
                                Intent(
                                    Intent.ACTION_DIAL,
                                    android.net.Uri.parse(
                                        "tel:*%23*%234636%23*%23*",
                                    ),
                                ),
                            ),
                            "Phone info",
                        )
                    },
                )
                // Safety: prominent revert-to-Auto guide.
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = colors.tertiaryContainer,
                    contentColor = colors.onTertiaryContainer,
                    border = BorderStroke(1.dp, colors.tertiary),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        IconBadge(
                            NitrogenIcons.Shield,
                            size = 40.dp,
                            container = colors.tertiary,
                            content = colors.onTertiary,
                            accent = colors.tertiaryContainer,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            NitrogenText(
                                "Lost signal or calls? Go back to Auto",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            NitrogenText(
                                "Choose Auto above, open Phone " +
                                    "info, and set \"NR/LTE/WCDMA/" +
                                    "GSM auto\". Signal usually " +
                                    "returns within a minute. " +
                                    "Restart the phone if it does not.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton(
                        text = "Operator",
                        icon = NitrogenIcons.Resolvers,
                        kind = PillKind.Tonal,
                        height = 50.dp,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openFirst(
                                listOf(
                                    Intent(
                                        android.provider.Settings
                                            .ACTION_NETWORK_OPERATOR_SETTINGS,
                                    ),
                                    Intent(
                                        android.provider.Settings
                                            .ACTION_WIRELESS_SETTINGS,
                                    ),
                                ),
                                "network operator settings",
                            )
                        },
                    )
                    PillButton(
                        text = "Mobile data",
                        icon = NitrogenIcons.Router,
                        kind = PillKind.Tonal,
                        height = 50.dp,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openFirst(
                                listOf(
                                    Intent(
                                        android.provider.Settings
                                            .ACTION_DATA_ROAMING_SETTINGS,
                                    ),
                                    Intent(
                                        android.provider.Settings
                                            .ACTION_WIRELESS_SETTINGS,
                                    ),
                                ),
                                "mobile network settings",
                            )
                        },
                    )
                    PillButton(
                        text = "SIM",
                        icon = NitrogenIcons.Shield,
                        kind = PillKind.Outlined,
                        height = 50.dp,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openFirst(
                                listOf(
                                    Intent(
                                        "android.settings.SIM_SETTINGS",
                                    ),
                                    Intent(
                                        android.provider.Settings
                                            .ACTION_WIRELESS_SETTINGS,
                                    ),
                                ),
                                "SIM settings",
                            )
                        },
                    )
                }
            }
        }

        }

        item { SectionHeader(NitrogenIcons.Tune, "App") }
        item {
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NitrogenLogoPremium(52.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        NitrogenText(
                            "Nitrogen Tunnel",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        NitrogenText(
                            "Version ${BuildConfig.VERSION_NAME} " +
                                "(${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                PillButton(
                    text = if (availableUpdate != null) {
                        "Update v${availableUpdate.version} available"
                    } else {
                        "Check for updates"
                    },
                    icon = NitrogenIcons.Update,
                    kind = if (availableUpdate != null) {
                        PillKind.Filled
                    } else {
                        PillKind.Tonal
                    },
                    height = 56.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenUpdate,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MetaChip(NitrogenIcons.Info, "v${BuildConfig.VERSION_NAME}")
                    MetaChip(NitrogenIcons.Bolt, BuildConfig.ABI)
                    MetaChip(NitrogenIcons.Records, "36 record types")
                }
                HorizontalDivider(color = colors.outlineVariant)
                // About as scannable icon rows, not a text wall.
                AboutRow(
                    NitrogenIcons.Records,
                    "36 record types",
                    "Selected types are probed in parallel across your " +
                        "resolvers, favorites first.",
                )
                HorizontalDivider(color = colors.outlineVariant)
                CacheRow()
                HorizontalDivider(color = colors.outlineVariant)
                EngineSettingsRow(
                    tunnelActive = TunnelController.isAnyActive(),
                )
            }
        }
    }

}

/**
 * App cache size + clear (v0.8.27): in-app update APKs used to
 * accumulate in cache; they are now auto-cleaned, and this row
 * shows what remains and lets the owner clear it manually.
 */
@Composable
private fun CacheRow() {
    val context = LocalContext.current
    var cacheBytes by remember { mutableLongStateOf(-1L) }
    var cleared by remember { mutableStateOf(false) }
    LaunchedEffect(cleared) {
        cacheBytes = withContext(Dispatchers.IO) {
            com.trigco.nitrogen.core.Updater.cacheSizeBytes(context)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(NitrogenIcons.Tune, size = 38.dp, shapeKey = "cache")
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            NitrogenText(
                "App cache",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            NitrogenText(
                when {
                    cleared -> "Cleared"
                    cacheBytes < 0 -> "Calculating…"
                    cacheBytes < 1_000_000 ->
                        "${cacheBytes / 1_000} KB"
                    else -> "%.1f MB".format(cacheBytes / 1_000_000.0)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PillButton(
            text = "Clear",
            icon = NitrogenIcons.Tune,
            kind = PillKind.Tonal,
            height = 44.dp,
            onClick = {
                Thread {
                    com.trigco.nitrogen.core.Updater.clearCache(context)
                }.start()
                cleared = true
            },
        )
    }
}

/**
 * About entry: badge + headline/support row aligned with the
 * other SettingsCard rows (stock ListItem added its own 16dp
 * padding inside the card's 20dp, indenting it out of line).
 */
@Composable
private fun AboutRow(icon: ImageVector, title: String, body: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, size = 38.dp, shapeKey = title)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            NitrogenText(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            NitrogenText(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProfilesScreen(
    profiles: List<TunnelProfile>,
    activeProfileId: String,
    viewModel: MainViewModel,
    onDisconnect: () -> Unit,
    onAddProfile: () -> Unit,
) {
    var exportTarget by remember { mutableStateOf<TunnelProfile?>(null) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            ScreenHeader(
                title = "Profiles",
                subtitle = "Your DNS and OpenVPN profiles",
            )
        }
        item {
            ProfileLibraryCard(
                profiles = profiles,
                activeProfileId = activeProfileId,
                viewModel = viewModel,
                onDisconnect = onDisconnect,
                onAddProfile = onAddProfile,
                onExport = { exportTarget = it },
            )
        }
        exportTarget?.let { target ->
            item {
                ProfileFileCard(
                    activeProfile = target,
                    exportTarget = target,
                    onExportTargetConsumed = { exportTarget = null },
                    viewModel = viewModel,
                    onDisconnect = onDisconnect,
                    snackbarHostState = null,
                )
            }
        }
    }
}

/**
 * Profile library (v0.8.24): every saved profile as an expressive
 * card — kind/expiry pills, note preview, active badge — with
 * switch / rename / duplicate (plain only) / export / delete.
 * Locked entries stay hidden: no domain/resolver/record shown.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileLibraryCard(
    profiles: List<TunnelProfile>,
    activeProfileId: String,
    viewModel: MainViewModel,
    onDisconnect: () -> Unit,
    onAddProfile: () -> Unit,
    showAddProfile: Boolean = true,
    onExport: (TunnelProfile) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var renameTarget by remember { mutableStateOf<TunnelProfile?>(null) }
    var editTarget by remember { mutableStateOf<TunnelProfile?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<TunnelProfile?>(null) }

    // v0.8.52: default server selection is ephemeral, never
    // listed as a profile here.
    val visibleProfiles = profiles.filterNot {
        it.isDefaultEphemeral
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(
            NitrogenIcons.Shield,
            "Profiles (${visibleProfiles.size})",
        )
        if (visibleProfiles.isEmpty()) {
            SettingsCard {
                // No Add button here: Settings already carries
                // exactly one Add profile CTA (the onboarding
                // hero / the library footer below) — two on one
                // screen read as a duplicate.
                NitrogenText(
                    "No profiles yet. Add one to connect — importing " +
                        "another profile later adds it here instead " +
                        "of replacing this one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        visibleProfiles.forEach { entry ->
            val isActive = entry.id == activeProfileId
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.isVpnEngine) {
                        IconBadge(
                            when {
                                entry.locked -> NitrogenIcons.Lock
                                entry.isXray -> NitrogenIcons.Bolt
                                entry.isWireGuard ->
                                    NitrogenIcons.Shield
                                else -> NitrogenIcons.Globe
                            },
                            shapeKey = entry.id,
                        )
                    } else {
                        // DNS: Shield N disc + flag badge (locked
                        // state still reads from the kind chip).
                        ProfileIcon(profile = entry, size = 48.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        NitrogenText(
                            entry.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        NitrogenText(
                            when {
                                entry.locked ->
                                    "Details hidden · connect-only"
                                entry.isSsh -> sshSummary(entry)
                                entry.isOpenVpn -> ovpnSummary(entry)
                                entry.isXray -> xraySummary(entry)
                                entry.isWireGuard ->
                                    wireGuardSummary(entry)
                                entry.domain.isNotBlank() -> entry.domain
                                else -> "Not configured"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isActive) {
                        Surface(
                            shape = LocalPresetPersonality.current.chip(),
                            color = colors.primary,
                            contentColor = colors.onPrimary,
                        ) {
                            NitrogenText(
                                "Active",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(
                                    horizontal = 10.dp, vertical = 5.dp,
                                ),
                            )
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MetaChip(
                        if (entry.locked) NitrogenIcons.Lock else NitrogenIcons.Globe,
                        entry.kindLabel,
                        index = 0,
                    )
                    MetaChip(
                        NitrogenIcons.Sparkles,
                        when {
                            entry.expiresAtEpochMs <= 0L -> "Never expires"
                            entry.isExpired() -> "Expired"
                            else -> "Expires " + formatExpiry(entry.expiresAtEpochMs)
                        },
                        index = 1,
                    )
                    if (entry.boundHwid.isNotBlank()) {
                        MetaChip(NitrogenIcons.Shield, "HWID bound", index = 2)
                    }
                }
                if (entry.note.isNotBlank()) {
                    NitrogenText(
                        entry.note.replace(Regex("<[^>]*>"), " ")
                            .replace(Regex("\\s+"), " ").trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = if (isActive) "Active" else "Use",
                        icon = NitrogenIcons.Check,
                        kind = if (isActive) PillKind.Tonal else PillKind.Filled,
                        height = 48.dp,
                        enabled = !isActive,
                        modifier = Modifier.weight(1.2f),
                        onClick = {
                            onDisconnect()
                            viewModel.switchProfile(entry.id)
                        },
                    )
                    PillButton(
                        text = "Export",
                        icon = NitrogenIcons.Export,
                        kind = PillKind.Tonal,
                        height = 48.dp,
                        modifier = Modifier.weight(1f),
                        onClick = { onExport(entry) },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = "Edit",
                        icon = NitrogenIcons.Tune,
                        kind = PillKind.Outlined,
                        height = 56.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { editTarget = entry },
                    )
                    PillButton(
                        text = "Rename",
                        icon = NitrogenIcons.Tune,
                        kind = PillKind.Outlined,
                        height = 56.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            renameTarget = entry
                            renameText = entry.name
                        },
                    )
                    if (!entry.locked && entry.serverProfileId.isEmpty()) {
                        PillButton(
                            text = "Duplicate",
                            icon = NitrogenIcons.Copy,
                            kind = PillKind.Outlined,
                            height = 56.dp,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.duplicateProfile(entry.id) },
                        )
                    }
                    PillButton(
                        text = "Delete",
                        icon = NitrogenIcons.Delete,
                        kind = PillKind.Outlined,
                        height = 56.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { deleteTarget = entry },
                    )
                }
            }
        }
        if (showAddProfile &&
            (profiles.isNotEmpty() || visibleProfiles.isEmpty())
        ) {
            PillButton(
                text = "Add profile",
                icon = NitrogenIcons.Add,
                kind = PillKind.Tonal,
                height = 52.dp,
                modifier = Modifier.fillMaxWidth(),
                onClick = onAddProfile,
            )
        }
    }

    editTarget?.let { target ->
        EditProfileSheet(
            entry = target,
            isActive = target.id == activeProfileId,
            viewModel = viewModel,
            onDisconnect = onDisconnect,
            onDismiss = { editTarget = null },
        )
    }
    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.surfaceContainerHigh,
            icon = { IconBadge(NitrogenIcons.Tune, size = 44.dp) },
            title = { NitrogenText("Rename profile") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { NitrogenText("Profile name") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                PillButton(
                    text = "Save",
                    icon = NitrogenIcons.Check,
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        viewModel.renameProfile(target.id, renameText)
                        renameTarget = null
                    },
                )
            },
            dismissButton = {
                PillButton(
                    text = "Cancel",
                    kind = PillKind.Outlined,
                    onClick = { renameTarget = null },
                )
            },
        )
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.surfaceContainerHigh,
            icon = { IconBadge(NitrogenIcons.Delete, size = 44.dp) },
            title = { NitrogenText("Delete profile?") },
            text = {
                NitrogenText(
                    "\"${target.name}\" will be removed from this " +
                        "device. Exported .nit files are not affected.",
                )
            },
            confirmButton = {
                PillButton(
                    text = "Delete",
                    icon = NitrogenIcons.Delete,
                    onClick = {
                        if (target.id == activeProfileId) onDisconnect()
                        viewModel.deleteProfile(target.id)
                        deleteTarget = null
                    },
                )
            },
            dismissButton = {
                PillButton(
                    text = "Cancel",
                    kind = PillKind.Outlined,
                    onClick = { deleteTarget = null },
                )
            },
        )
    }
}


/**
 * Edit any saved profile in place (all profile types) —
 * same form as Add, prefilled, saved over the same library
 * entry. Locked profiles show only non-secret transport
 * options; secrets stay frozen and hidden.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditProfileSheet(
    entry: TunnelProfile,
    isActive: Boolean,
    viewModel: MainViewModel,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var error by remember(entry.id) { mutableStateOf<String?>(null) }
    val sshForm = remember(entry.id) { SshForm(entry) }
    val xrayForm = remember(entry.id) { XrayForm(entry) }
    val wgForm = remember(entry.id) { WireGuardForm(entry) }
    val ovpnForm = remember(entry.id) {
        OvpnForm.fromProfile(entry)
    }
    var dnsName by remember(entry.id) { mutableStateOf(entry.name) }
    var dnsDomain by remember(entry.id) {
        mutableStateOf(entry.domain)
    }
    var dnsKey by remember(entry.id) {
        mutableStateOf(entry.publicKey)
    }
    var dnsResolver by remember(entry.id) {
        mutableStateOf(entry.resolver)
    }
    var dnsMtu by remember(entry.id) {
        mutableStateOf(
            if (entry.mtu > 0) entry.mtu.toString() else "",
        )
    }
    val sheetMaxHeight =
        (LocalConfiguration.current.screenHeightDp * 0.92f).dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
        shape = RoundedCornerShape(
            topStart = LocalPresetPersonality.current.cardRadius(32.dp),
            topEnd = LocalPresetPersonality.current.cardRadius(32.dp),
        ),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = sheetMaxHeight)
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            NitrogenText(
                "Edit profile",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
            )
            NitrogenText(
                when {
                    entry.locked ->
                        "Locked profile — secrets stay hidden; " +
                            "transport options are editable."
                    entry.isVpnEngine ->
                        "${entry.typeLabel} · changes apply " +
                            "on next connect."
                    else -> "DNS tunnel · changes apply on " +
                        "next connect."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    entry.isXray -> XrayFormFields(
                        xrayForm, locked = entry.locked,
                    )
                    entry.isWireGuard -> WireGuardFormFields(
                        wgForm, locked = entry.locked,
                    )
                    entry.isSsh -> SshFormFields(
                        sshForm, locked = entry.locked,
                    )
                    entry.isOpenVpn -> OvpnFormFields(
                        ovpnForm,
                        showName = true,
                        showConfig = !entry.locked,
                        locked = entry.locked,
                    )
                    else -> {
                        OutlinedTextField(
                            value = dnsName,
                            onValueChange = { dnsName = it },
                            label = {
                                NitrogenText(
                                    "Profile name",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (!entry.locked) {
                            OutlinedTextField(
                                value = dnsDomain,
                                onValueChange = { dnsDomain = it },
                                label = {
                                    NitrogenText(
                                        "Tunnel domain",
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                },
                                singleLine = true,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = dnsKey,
                                onValueChange = { dnsKey = it },
                                label = {
                                    NitrogenText(
                                        "Public key",
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                },
                                singleLine = true,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = dnsResolver,
                                onValueChange = {
                                    dnsResolver = it
                                },
                                label = {
                                    NitrogenText(
                                        "Resolver",
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                },
                                singleLine = true,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        OutlinedTextField(
                            value = dnsMtu,
                            onValueChange = {
                                dnsMtu = it.filter { c ->
                                    c.isDigit()
                                }
                            },
                            label = {
                                NitrogenText(
                                    "MTU (blank = auto)",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            error?.let {
                NitrogenText(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    text = "Cancel",
                    kind = PillKind.Outlined,
                    height = 52.dp,
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
                PillButton(
                    text = "Save changes",
                    icon = NitrogenIcons.Check,
                    height = 52.dp,
                    modifier = Modifier.weight(1.4f),
                    onClick = {
                        val edited: TunnelProfile? = when {
                            entry.isXray -> {
                                val built = xrayForm.build(entry)
                                val validation = if (entry.locked) {
                                    null
                                } else {
                                    xrayForm.validationError()
                                }
                                if (validation != null) {
                                    error = validation
                                    null
                                } else {
                                    built
                                }
                            }
                            entry.isWireGuard -> {
                                val built = wgForm.build(entry)
                                val validation = if (entry.locked) {
                                    null
                                } else {
                                    wgForm.validationError()
                                }
                                if (validation != null) {
                                    error = validation
                                    null
                                } else {
                                    built
                                }
                            }
                            entry.isSsh -> {
                                val built = sshForm.build()
                                val validation = if (entry.locked) {
                                    null
                                } else {
                                    com.trigco.nitrogen.core
                                        .SshConfig.validate(built)
                                }
                                if (validation != null) {
                                    error = validation
                                    null
                                } else {
                                    built
                                }
                            }
                            entry.isOpenVpn -> {
                                val built = ovpnForm.build(entry.name)
                                if (built == null) {
                                    error = ovpnForm.visibleError()
                                }
                                built
                            }
                            else -> {
                                val mtuValue =
                                    dnsMtu.toIntOrNull() ?: 0
                                when {
                                    !entry.locked &&
                                        dnsDomain.isBlank() -> {
                                        error =
                                            "Enter the tunnel domain."
                                        null
                                    }
                                    !entry.locked &&
                                        !isValidPublicKey(
                                            dnsKey.trim(),
                                        ) -> {
                                        error = "Public key must " +
                                            "be 64 hex characters."
                                        null
                                    }
                                    dnsMtu.isNotBlank() &&
                                        mtuValue !in 512..1500 -> {
                                        error = "MTU must be blank " +
                                            "(auto) or 512–1500."
                                        null
                                    }
                                    else -> entry.copy(
                                        name = dnsName.trim()
                                            .ifEmpty { entry.name },
                                        domain = dnsDomain.trim(),
                                        publicKey = dnsKey.trim(),
                                        resolver = dnsResolver
                                            .trim()
                                            .ifEmpty { entry.resolver },
                                        mtu = mtuValue,
                                    )
                                }
                            }
                        }
                        if (edited != null) {
                            if (isActive) onDisconnect()
                            if (viewModel.editProfile(
                                    entry.id, edited,
                                )
                            ) {
                                onDismiss()
                            } else {
                                error = "Could not save — check " +
                                    "the fields and try again."
                            }
                        }
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Profile file (.nit) export / import
// ---------------------------------------------------------------------------

/**
 * Export / import the current profile as a `.nit` file.
 * Plain = readable JSON. Locked = AES-GCM encrypted, all info
 * hidden after import, not editable, never re-exportable unlocked
 * (locked re-export is allowed, with or without a new password).
 * Optional password (advanced) derives the key via PBKDF2; import
 * then prompts for it and a wrong password is rejected.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ProfileFileCard(
    activeProfile: TunnelProfile,
    exportTarget: TunnelProfile? = null,
    onExportTargetConsumed: () -> Unit = {},
    viewModel: MainViewModel,
    onDisconnect: () -> Unit,
    snackbarHostState: SnackbarHostState? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    // Export a specific library profile without switching to it.
    val profile = exportTarget ?: activeProfile

    var statusMessage by remember { mutableStateOf<String?>(null) }
    // Mirror status into a real M3 Snackbar as well as the inline
    // text (inline stays for persistence, snackbar for feedback).
    LaunchedEffect(statusMessage) {
        val message = statusMessage
        if (message != null) {
            snackbarHostState?.currentSnackbarData?.dismiss()
            snackbarHostState?.showSnackbar(
                message,
                withDismissAction = true,
            )
        }
    }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportLocked by remember(profile.locked) { mutableStateOf(profile.locked) }
    var exportServer by remember { mutableStateOf(false) }
    var exportAdminToken by remember { mutableStateOf("") }
    var exportBusy by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var pendingSave by remember { mutableStateOf<Pair<ByteArray, String>?>(null) }

    var showRemoveConfirm by remember { mutableStateOf(false) }
    var exportNote by remember { mutableStateOf("") }
    // Duration: preset index into ExportDuration.presets, or -1 for
    // custom days+hours+minutes (v0.8.14).
    var exportDurationPreset by remember { mutableIntStateOf(0) }
    var exportCustomDays by remember { mutableStateOf("1") }
    var exportCustomHours by remember { mutableStateOf("0") }
    var exportCustomMinutes by remember { mutableStateOf("0") }
    var exportBindHwid by remember { mutableStateOf("") }
    // Custom export file name (v0.8.19): suggested per kind, user
    // editable, .nit enforced by ProfileNit.sanitizeExportFileName.
    var exportFileNameInput by remember { mutableStateOf("") }
    var exportFileNameEdited by remember { mutableStateOf(false) }
    LaunchedEffect(exportTarget?.id) {
        if (exportTarget != null) {
            exportLocked = exportTarget.locked
            exportPassword = ""
            exportFileNameEdited = false
            showExportDialog = true
        }
    }
    fun exportDurationMs(): Long = if (exportDurationPreset >= 0) {
        ExportDuration.presets[exportDurationPreset].durationMs
    } else {
        ExportDuration.customMs(
            exportCustomDays.toIntOrNull() ?: 0,
            exportCustomHours.toIntOrNull() ?: 0,
            exportCustomMinutes.toIntOrNull() ?: 0,
        )
    }
    fun exportExpiryMs(): Long =
        ExportDuration.expiryMs(System.currentTimeMillis(), exportDurationMs())
    // Manual pick routes to the same Home import sheet as
    // open-with (v0.8.19) — no Settings dialogs, no main-thread
    // decode freeze.
    fun defaultExportFileName(): String = when {
        exportServer -> "nitrogen-server-profile.nit"
        exportLocked -> "nitrogen-locked-profile.nit"
        else -> {
            val base = profile.name.lowercase()
                .replace(Regex("[^a-z0-9]+"), "-").trim('-')
                .ifEmpty { "nitrogen-profile" }
            "$base.nit"
        }
    }

    fun exportFileName(): String = ProfileNit.sanitizeExportFileName(
        exportFileNameInput, defaultExportFileName(),
    )

    // Keep the suggestion in sync with the chosen kind until the
    // user types their own name.
    LaunchedEffect(exportLocked, exportServer, showExportDialog) {
        if (showExportDialog && !exportFileNameEdited) {
            exportFileNameInput = defaultExportFileName()
        }
    }

    fun buildExport(): Pair<ByteArray, String>? {
        if (profile.isDefaultEphemeral) {
            statusMessage =
                "Default server profiles cannot be exported."
            return null
        }
        if (!profile.isConfigured) {
            statusMessage = "Add a profile before exporting."
            return null
        }
        return try {
        val bytes = ProfileNit.encode(
            profile = profile,
            locked = exportLocked,
            password = exportPassword.takeIf { exportLocked && it.isNotEmpty() },
            note = exportNote,
            expiresAtEpochMs = exportExpiryMs(),
            boundHwid = exportBindHwid,
        )
        bytes to exportFileName()
    } catch (e: Exception) {
            statusMessage = e.message ?: "Export failed."
            null
        }
    }

    fun buildExportAsync(onBuilt: (Pair<ByteArray, String>) -> Unit) {
        if (!exportServer) {
            // Encode off the main thread: password export runs
            // 600k PBKDF2 iterations and froze the dialog.
            exportBusy = true
            scope.launch {
                val built = withContext(Dispatchers.Default) {
                    buildExport()
                }
                exportBusy = false
                built?.let(onBuilt)
            }
            return
        }
        val token = exportAdminToken.ifEmpty { ServerKeyClient.adminToken(context) }
        if (token.isEmpty()) {
            statusMessage = "Enter the owner admin token for server-locked export."
            return
        }
        exportBusy = true
        scope.launch {
            try {
                val expiryMs = exportExpiryMs()
                val bound = Hwid.normalize(exportBindHwid)
                    ?: throw ProfileNit.NitException(
                        "That HWID is not valid. Paste the full HWID from Settings.",
                    )
                val profileId = ServerKeyClient.newProfileId()
                val key = ServerKeyClient.newKey()
                withContext(Dispatchers.IO) {
                    ServerKeyClient.register(token, profileId, key, expiryMs, bound)
                }
                ServerKeyClient.saveAdminToken(context, token)
                val bytes = ProfileNit.encodeServer(
                    profile, profileId, key, exportNote, expiryMs, bound)
                key.fill(0)
                exportBusy = false
                onBuilt(bytes to exportFileName())
            } catch (e: Exception) {
                exportBusy = false
                statusMessage = e.message ?: "Server export failed."
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.nitrogen.profile"),
    ) { uri ->
        val pending = pendingSave
        pendingSave = null
        if (uri != null && pending != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)
                            ?.use { it.write(pending.first) }
                            ?: throw IllegalStateException("Could not open file")
                    }
                    statusMessage = "Saved ${pending.second}"
                    AppLog.add("profile", "Exported profile file (saved)")
                } catch (e: Exception) {
                    statusMessage = "Save failed: ${e.message}"
                }
            }
        }
    }

    fun shareExport(bytes: ByteArray, fileName: String) {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                    // A plain export carries secrets: never let
                    // earlier shared files linger in cache.
                    dir.listFiles()?.forEach { it.delete() }
                    File(dir, fileName).apply { writeBytes(bytes) }
                }
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/vnd.nitrogen.profile"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, fileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Share profile"))
                AppLog.add("profile", "Exported profile file (share sheet)")
            } catch (e: Exception) {
                statusMessage = "Share failed: ${e.message}"
            }
        }
    }

    // Multi-pick: .nit/.ovpn/.conf/.zip/link files, content-
    // detected, queued into the Home import sheet in pick order.
    // Capped reads + zip expansion on IO — no main-thread freeze,
    // no unbounded readBytes() OOM on a huge pick.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    for (uri in uris) {
                        val doc = readImportDocument(context, uri)
                        if (doc == null) {
                            PendingNitImport.postError(
                                null, "Could not read that file.",
                            )
                            continue
                        }
                        val (bytes, name, mime) = doc
                        if (bytes.size >
                            ProfileImport.MAX_CONTAINER_BYTES
                        ) {
                            PendingNitImport.postError(
                                name,
                                "That file is too large to be a profile.",
                            )
                        } else if (PendingNitImport.postExpanded(
                                bytes, name, mime,
                            ) == 0
                        ) {
                            PendingNitImport.postError(
                                name,
                                "That file is not a .nit, .ovpn, " +
                                    ".conf, .zip, link or JSON profile.",
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                statusMessage = e.message ?: "Import failed."
                AppLog.add(
            "profile",
            "Import failed: " +
                com.trigco.nitrogen.core.SafeError
                    .sanitize(e.message),
        )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(NitrogenIcons.Share, "Profile file (.nit)")
        SettingsCard {
            NitrogenText(
                if (!profile.isConfigured) {
                    "No profile to export yet. Add a profile above " +
                        "or import a .nit file — export unlocks once " +
                        "a profile exists."
                } else if (profile.locked) {
                    "This locked profile can be exported locked again " +
                        "(never unlocked), or replaced by importing " +
                        "another .nit file."
                } else {
                    if (profile.isOpenVpn) {
                        "Export this OpenVPN profile to a .nit " +
                            "file, or import a .nit / .ovpn file. " +
                            "Locked export hides the config, " +
                            "server and credentials after import."
                    } else {
                        "Export this profile to a .nit file, or " +
                            "import one. Locked export hides " +
                            "every setting after import: the " +
                            "receiver can connect but cannot see " +
                            "or edit the domain, resolvers or " +
                            "record types."
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            // Expressive split button: Export main action + attached
            // menu segment (plain/locked shortcuts), Import tonal.
            var exportMenuOpen by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.weight(1.3f),
                ) {
                    PillButton(
                        text = "Export",
                        icon = NitrogenIcons.Export,
                        height = 54.dp,
                        enabled = profile.isConfigured,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            exportLocked = profile.locked
                            exportPassword = ""
                            exportFileNameEdited = false
                            showExportDialog = true
                        },
                    )
                    Box {
                        FilledTonalIconButton(
                            onClick = { exportMenuOpen = true },
                            enabled = profile.isConfigured,
                            shape = RoundedCornerShape(
                                topStart = 10.dp, bottomStart = 10.dp,
                                topEnd = 27.dp, bottomEnd = 27.dp,
                            ),
                            modifier = Modifier
                                .width(44.dp)
                                .height(54.dp),
                        ) {
                            Icon(
                                NitrogenIcons.Share,
                                contentDescription = "Export options",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = exportMenuOpen,
                            onDismissRequest = { exportMenuOpen = false },
                        ) {
                            if (!profile.locked) {
                                DropdownMenuItem(
                                    text = { NitrogenText("Export plain") },
                                    leadingIcon = {
                                        Icon(
                                            NitrogenIcons.Export,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        exportMenuOpen = false
                                        exportLocked = false
                                        exportPassword = ""
                                        exportFileNameEdited = false
                                        showExportDialog = true
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { NitrogenText("Export locked") },
                                leadingIcon = {
                                    Icon(
                                        NitrogenIcons.Lock,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    exportMenuOpen = false
                                    exportLocked = true
                                    exportPassword = ""
                                    exportFileNameEdited = false
                                    showExportDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { NitrogenText("Import .nit / .ovpn") },
                                leadingIcon = {
                                    Icon(
                                        NitrogenIcons.Import,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    exportMenuOpen = false
                                    importLauncher.launch(arrayOf("*/*"))
                                },
                            )
                        }
                    }
                }
                PillButton(
                    text = "Import",
                    icon = NitrogenIcons.Import,
                    kind = PillKind.Tonal,
                    height = 54.dp,
                    modifier = Modifier.weight(1f),
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                )
            }
            if (profile.expiresAtEpochMs > 0) {
                NitrogenText(
                    if (profile.isExpired()) "Profile expired ${formatExpiry(profile.expiresAtEpochMs)} — connect is refused."
                    else "Profile expires ${formatExpiry(profile.expiresAtEpochMs)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (profile.isExpired()) {
                        colors.error
                    } else {
                        colors.primary
                    },
                )
            }
            ProfileNoteView(profile.note)
            if (profile.locked && exportTarget == null) {
                PillButton(
                    text = "Remove locked profile",
                    icon = NitrogenIcons.Delete,
                    kind = PillKind.Outlined,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showRemoveConfirm = true },
                )
            }
            if (statusMessage != null) {
                NitrogenText(
                    statusMessage!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primary,
                )
            }
        }
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = {
                showExportDialog = false
                onExportTargetConsumed()
            },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.surfaceContainerHigh,
            icon = { IconBadge(NitrogenIcons.Export, size = 44.dp) },
            title = { NitrogenText("Export profile (.nit)") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = exportFileNameInput,
                        onValueChange = {
                            exportFileNameInput = it
                            exportFileNameEdited = true
                        },
                        label = { NitrogenText("File name") },
                        supportingText = {
                            NitrogenText(
                                "Saved/shared as " + exportFileName() +
                                    " — .nit is added automatically.",
                            )
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!profile.locked) {
                        val plainSelected = !exportLocked && !exportServer
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    if (plainSelected) {
                                        colors.primaryContainer
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .clickable {
                                    exportLocked = false
                                    exportServer = false
                                }
                                .padding(end = 12.dp)
                                .semantics {
                                    selected = plainSelected
                                },
                        ) {
                            RadioButton(
                                selected = plainSelected,
                                onClick = { exportLocked = false; exportServer = false },
                            )
                            Column(Modifier.weight(1f)) {
                                NitrogenText(
                                    "Plain",
                                    fontWeight = FontWeight.Bold,
                                )
                                NitrogenText(
                                    when {
                                        profile.isOpenVpn ->
                                            "Readable file. Anyone " +
                                                "can see the full " +
                                                ".ovpn config, " +
                                                "private key and " +
                                                "saved password. " +
                                                "Use Locked to " +
                                                "hide them."
                                        profile.isSsh ->
                                            "Readable file. Anyone " +
                                                "can see the SSH " +
                                                "server, username, " +
                                                "password and " +
                                                "private key. Use " +
                                                "Locked to hide " +
                                                "them."
                                        profile.isXray ->
                                            "Readable file. Anyone " +
                                                "can see the Xray " +
                                                "link/config and " +
                                                "its credentials. " +
                                                "Use Locked to " +
                                                "hide them."
                                        profile.isWireGuard ->
                                            "Readable file. Anyone " +
                                                "can see the " +
                                                "WireGuard config " +
                                                "including the " +
                                                "private key. Use " +
                                                "Locked to hide it."
                                        else ->
                                            "Readable file. Anyone " +
                                                "can see the " +
                                                "domain, key, " +
                                                "resolvers and " +
                                                "settings. Use " +
                                                "Locked to hide " +
                                                "them."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    val lockedSelected = exportLocked && !exportServer
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (lockedSelected) {
                                    colors.primaryContainer
                                } else {
                                    Color.Transparent
                                },
                            )
                            .clickable {
                                exportLocked = true
                                exportServer = false
                            }
                            .padding(end = 12.dp)
                            .semantics { selected = lockedSelected },
                    ) {
                        RadioButton(
                            selected = lockedSelected,
                            onClick = { exportLocked = true; exportServer = false },
                        )
                        Column(Modifier.weight(1f)) {
                            NitrogenText(
                                "Locked",
                                fontWeight = FontWeight.Bold,
                            )
                            NitrogenText(
                                "Opaque binary file. After import all info " +
                                    "is hidden, nothing is editable, and it " +
                                    "cannot be re-exported unlocked. Honest " +
                                    "note: without a password or server lock " +
                                    "this only hides settings — a determined " +
                                    "person with the app can reverse it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    if (exportLocked && !exportServer) {
                        SecretTextField(
                            value = exportPassword,
                            onValueChange = { exportPassword = it },
                            label = "Password (optional, advanced)",
                            secretName = "export password",
                            identityKey = profile.id
                                .ifEmpty { profile.name },
                            supportingText = {
                                NitrogenText(
                                    "Leave empty to import without a " +
                                        "password. With a password, import " +
                                        "asks for it and a wrong password " +
                                        "is rejected.",
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        NitrogenText(
                            "Password = strong protection. Without a " +
                                "password, locked is an opaque binary " +
                                "file that hides settings, but the app " +
                                "key inside Nitrogen can still reverse " +
                                "it — use a password or server lock for " +
                                "real protection.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (exportServer) {
                                    colors.primaryContainer
                                } else {
                                    Color.Transparent
                                },
                            )
                            .clickable {
                                exportServer = true
                                exportLocked = true
                            }
                            .padding(end = 12.dp)
                            .semantics { selected = exportServer },
                    ) {
                        RadioButton(
                            selected = exportServer,
                            onClick = { exportServer = true; exportLocked = true },
                        )
                        Column(Modifier.weight(1f)) {
                            NitrogenText("Locked (server) — strongest",
                                fontWeight = FontWeight.Bold)
                            NitrogenText(
                                "Key stays on the server, never in the file. " +
                                    "Receiver needs internet on first import; " +
                                    "profile binds to their device and can be " +
                                    "revoked. On a fully rooted/compromised " +
                                    "phone nothing is absolute — this raises " +
                                    "the cost and lets you detect and revoke.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant)
                        }
                    }
                    if (exportServer) {
                        SecretTextField(
                            value = exportAdminToken,
                            onValueChange = { exportAdminToken = it },
                            label = "Owner admin token",
                            secretName = "admin token",
                            identityKey = profile.id
                                .ifEmpty { profile.name },
                            supportingText = { NitrogenText(
                                "From the server token file. Stored encrypted " +
                                    "on this phone only, never in the profile.") },
                            modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(
                        value = exportNote,
                        onValueChange = { exportNote = it },
                        label = { NitrogenText("Note for receiver (optional)") },
                        placeholder = { NitrogenText("Text, or HTML/CSS/JS — renders on import") },
                        minLines = 2, maxLines = 5,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    NitrogenText("Valid for", fontWeight = FontWeight.Bold)
                    // Duration presets (v0.8.14): exact expiry
                    // timestamp = export time + duration.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ExportDuration.presets.forEachIndexed { index, preset ->
                            FilterChip(
                                selected = exportDurationPreset == index,
                                onClick = { exportDurationPreset = index },
                                colors = FilterChipDefaults
                                    .filterChipColors(
                                        selectedContainerColor =
                                            colors.primary,
                                        selectedLabelColor =
                                            colors.onPrimary,
                                        selectedLeadingIconColor =
                                            colors.onPrimary,
                                        containerColor =
                                            colors.surfaceContainerLowest,
                                        labelColor =
                                            colors.onSurfaceVariant,
                                    ),
                                label = {
                                    NitrogenText(
                                        preset.label,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                },
                                leadingIcon = if (exportDurationPreset == index) {
                                    {
                                        Icon(
                                            NitrogenIcons.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                shape = NitrogenPillShape,
                            )
                        }
                        FilterChip(
                            selected = exportDurationPreset < 0,
                            onClick = { exportDurationPreset = -1 },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.primary,
                                selectedLabelColor = colors.onPrimary,
                                containerColor =
                                    colors.surfaceContainerLowest,
                                labelColor = colors.onSurfaceVariant,
                            ),
                            label = {
                                NitrogenText(
                                    "Custom",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                            shape = NitrogenPillShape,
                        )
                    }
                    if (exportDurationPreset < 0) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                Triple("Days", exportCustomDays) { v: String ->
                                    exportCustomDays = v.filter { it.isDigit() }.take(4)
                                },
                                Triple("Hours", exportCustomHours) { v: String ->
                                    exportCustomHours = v.filter { it.isDigit() }.take(2)
                                },
                                Triple("Minutes", exportCustomMinutes) { v: String ->
                                    exportCustomMinutes = v.filter { it.isDigit() }.take(2)
                                },
                            ).forEach { (label, value, onChange) ->
                                OutlinedTextField(
                                    value = value,
                                    onValueChange = onChange,
                                    label = { NitrogenText(label) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                    ),
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    NitrogenText(
                        if (exportDurationMs() <= 0L) {
                            "Never expires."
                        } else {
                            "Valid ${ExportDuration.label(exportDurationMs())} — " +
                                "expires ${formatExpiry(exportExpiryMs())} " +
                                "(exact time, from export)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    OutlinedTextField(
                        value = exportBindHwid,
                        onValueChange = { exportBindHwid = it },
                        label = { NitrogenText("Bind to HWID (optional)") },
                        placeholder = { NitrogenText("XXXX-XXXX-XXXX-…") },
                        supportingText = {
                            NitrogenText(
                                "Paste the receiver's HWID (their Settings → " +
                                    "Device HWID) and this profile will only " +
                                    "import/connect on that device. Leave " +
                                    "empty for any device. Note: HWID " +
                                    "changes after a factory reset.",
                            )
                        },
                        isError = exportBindHwid.isNotBlank() &&
                            !Hwid.isValid(exportBindHwid),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = "Save", icon = NitrogenIcons.Download,
                        kind = PillKind.Tonal, height = 48.dp,
                        onClick = {
                            buildExportAsync { built ->
                                showExportDialog = false
                                onExportTargetConsumed()
                                pendingSave = built
                                saveLauncher.launch(built.second)
                            }
                        },
                    )
                    PillButton(
                        text = "Share", icon = NitrogenIcons.Share,
                        height = 48.dp,
                        onClick = {
                            buildExportAsync { built ->
                                showExportDialog = false
                                onExportTargetConsumed()
                                shareExport(built.first, built.second)
                            }
                        },
                    )
                }
            },
            dismissButton = {
                PillButton(
                    text = "Cancel", kind = PillKind.Outlined, height = 48.dp,
                    onClick = { showExportDialog = false; onExportTargetConsumed() },
                )
            },
        )
    }

    if (showRemoveConfirm) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.surfaceContainerHigh,
            icon = {
                IconBadge(
                    NitrogenIcons.Delete, size = 44.dp,
                    container = colors.errorContainer,
                    content = colors.onErrorContainer,
                    accent = colors.error,
                )
            },
            title = { NitrogenText("Remove locked profile?") },
            text = {
                NitrogenText(
                    "The locked profile is deleted and the default " +
                        "unlocked profile is restored. This cannot be undone.",
                )
            },
            confirmButton = {
                PillButton(text = "Remove", icon = NitrogenIcons.Delete, height = 48.dp, onClick = {
                    showRemoveConfirm = false
                    onDisconnect()
                    viewModel.resetToDefaultProfile()
                    statusMessage = "Locked profile removed."
                    AppLog.add("profile", "Locked profile removed")
                })
            },
            dismissButton = {
                PillButton(
                    text = "Cancel", kind = PillKind.Outlined, height = 48.dp,
                    onClick = { showRemoveConfirm = false },
                )
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Logs
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// Logs: parsed, grouped and color-coded by source/level.
// App lines arrive as "HH:mm:ss.SSS  [tag] message" (AppLog);
// engine lines are prefixed "[engine] " over the raw engine ring.
// Copy/share always export the original raw lines untouched, and
// locked profiles never see engine lines (redaction unchanged).
// ---------------------------------------------------------------------------

private object LogFilter {
    const val All = 0
    const val Tunnel = 1
    const val Engine = 2
    const val Errors = 3
    val titles = listOf("All", "Tunnel", "Engine", "Errors")
}

private data class LogEntry(
    val time: String,
    val source: String,
    val message: String,
    val isError: Boolean,
    val count: Int = 1,
)

// Milliseconds stay visible (v0.8.92): connect stages land
// tens of ms apart and HH:mm:ss alone hid their order.
private val logLinePattern = Regex(
    """^(\d{2}:\d{2}:\d{2}(?:\.\d{3})?)\s+\[(\w+)]\s*(.*)$""",
)
private val logTimePattern = Regex(
    """^(\d{2}:\d{2}:\d{2}(?:\.\d{3})?)\s+(.*)$""",
)
private val logErrorPattern = Regex(
    """(?i)\b(error|failed|failure|exception|timed out|""" +
        """refused|unreachable|panic|fatal)\b""",
)
// key=value diagnostics are not errors by keyword: a healthy
// line carrying timeout=20s / stageMs=.. must not read ERROR.
private val logKvPattern = Regex(
    """\b\w+(?:Ms|ms|timeout|attempt|attempts|count|bytes|""" +
        """port|mtu|routes|groups|results|ok|dead)=\S+""",
)

/** Error level: explicit result first, keywords second. */
private fun isLogError(message: String): Boolean {
    val lower = message.lowercase()
    if ("result=error" in lower || "result=failed" in lower ||
        "stage=failed" in lower || message.startsWith("ERROR")
    ) {
        return true
    }
    if ("result=ok" in lower || "result=start" in lower ||
        "result=done" in lower || "result=fired" in lower
    ) {
        return false
    }
    return logErrorPattern.containsMatchIn(
        message.replace(logKvPattern, " "),
    )
}

/** Milliseconds-of-day for interleave sorting; -1 when absent. */
private fun logTimeMs(time: String): Long {
    val parts = time.split(":", ".")
    if (parts.size < 3) return -1L
    val h = parts[0].toLongOrNull() ?: return -1L
    val m = parts[1].toLongOrNull() ?: return -1L
    val sec = parts[2].toLongOrNull() ?: return -1L
    val ms = parts.getOrNull(3)?.toLongOrNull() ?: 0L
    return ((h * 60 + m) * 60 + sec) * 1000 + ms
}

/**
 * App + engine lines interleaved by timestamp (stable: equal
 * or missing times keep source order, missing times inherit
 * the previous line's time within their own source).
 */
private fun mergeLogEntries(
    appLines: List<String>,
    engineLines: List<String>,
): List<LogEntry> {
    fun timed(lines: List<String>): List<Pair<Long, LogEntry>> {
        var last = 0L
        return lines.map { line ->
            val entry = parseLogLine(line)
            val at = logTimeMs(entry.time)
            if (at >= 0) last = at
            last to entry
        }
    }
    return (timed(appLines) +
        timed(engineLines.map { "[engine] $it" }))
        .sortedBy { it.first }
        .map { it.second }
}

/** Engine "stream ... ready" chatter: one line per stream/pipe. */
private fun isStreamReady(message: String): Boolean {
    val lower = message.lowercase()
    return "stream" in lower && "ready" in lower
}

private fun parseLogLine(line: String): LogEntry {
    logLinePattern.matchEntire(line)?.let { match ->
        val (time, source, message) = match.destructured
        return LogEntry(
            time = time,
            source = source.lowercase(),
            message = message,
            isError = isLogError(message),
        )
    }
    if (line.startsWith("[engine] ")) {
        val raw = line.removePrefix("[engine] ").trim()
        val timed = logTimePattern.matchEntire(raw)
        val message = timed?.groupValues?.get(2) ?: raw
        return LogEntry(
            time = timed?.groupValues?.get(1) ?: "",
            source = "engine",
            message = message,
            isError = isLogError(message),
        )
    }
    return LogEntry(
        time = "",
        source = "app",
        message = line,
        isError = isLogError(line),
    )
}

/**
 * Collapse noise into counted summaries: every engine
 * "stream ... ready" line folds into one "Streams ready ×N"
 * entry (kept at the first occurrence, timestamp of the last),
 * and consecutive identical lines fold into "message ×N".
 */
private fun collapseLogEntries(entries: List<LogEntry>): List<LogEntry> {
    val ready = entries.filter {
        it.source == "engine" && isStreamReady(it.message)
    }
    val result = mutableListOf<LogEntry>()
    var readyInserted = false
    for (entry in entries) {
        if (entry.source == "engine" && isStreamReady(entry.message)) {
            if (!readyInserted) {
                readyInserted = true
                result += LogEntry(
                    time = ready.last().time,
                    source = "engine",
                    message = "Streams ready",
                    isError = false,
                    count = ready.size,
                )
            }
            continue
        }
        val last = result.lastOrNull()
        if (last != null &&
            last.source == entry.source &&
            last.message == entry.message &&
            last.isError == entry.isError
        ) {
            result[result.lastIndex] = last.copy(
                time = entry.time,
                count = last.count + 1,
            )
        } else {
            result += entry
        }
    }
    return result
}

@Composable
private fun LogsScreen(
    locked: Boolean = false,
    protocol: String = "",
    snackbarHostState: SnackbarHostState? = null,
) {
    val logScope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val appLines by AppLog.lines.collectAsState()
    // Engine log ring (Mobile.logs). Hidden for locked profiles:
    // engine lines can name resolvers/records.
    var engineLines by remember { mutableStateOf<List<String>>(emptyList()) }
    // Smart telemetry card data (sent/recv qps, retransmits,
    // avg payload) — hidden for locked profiles like engine logs.
    var telemetry by remember {
        mutableStateOf<com.trigco.nitrogen.core.SessionDiag?>(null)
    }
    LaunchedEffect(locked) {
        if (locked) {
            engineLines = emptyList()
            telemetry = null
            return@LaunchedEffect
        }
        while (true) {
            engineLines = withContext(Dispatchers.IO) {
                EngineDiagnostics.engineLogs()
            }
            telemetry = withContext(Dispatchers.IO) {
                EngineDiagnostics.sessions()
                    .firstOrNull { it.sentQps > 0 || it.recvQps > 0 }
            }
            delay(3_000)
        }
    }
    // Clear hides the engine ring too (no Go clear API): the
    // cleared snapshot is a cutoff prefix; lines after it are
    // new and show. Undo restores both buffers.
    var clearedEngine by remember {
        mutableStateOf<List<String>>(emptyList())
    }
    val visibleEngineLines = if (clearedEngine.isNotEmpty() &&
        engineLines.size >= clearedEngine.size &&
        engineLines.subList(0, clearedEngine.size) == clearedEngine
    ) {
        engineLines.drop(clearedEngine.size)
    } else if (clearedEngine.isNotEmpty() &&
        engineLines == clearedEngine
    ) {
        emptyList()
    } else {
        engineLines
    }
    val lines = appLines +
        visibleEngineLines.map { "[engine] $it" }
    // Copy/share: header (version/date/api/proto/locked, no
    // host or credential) + interleaved raw lines.
    fun dumpAll(): String {
        val date = java.text.SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", java.util.Locale.US,
        ).format(java.util.Date())
        val header = "Nitrogen Tunnel logs\n" +
            "version=${BuildConfig.VERSION_NAME} " +
            "code=${BuildConfig.VERSION_CODE} date=$date " +
            "api=${Build.VERSION.SDK_INT} " +
            "proto=${protocol.lowercase()} " +
            "locked=${if (locked) "yes" else "no"}\n---"
        val merged = mergeLogEntries(appLines, visibleEngineLines)
        val body = merged.joinToString("\n") { entry ->
            val time = entry.time.ifEmpty { "--:--:--.---" }
            "$time  [${entry.source}] ${entry.message}"
        }
        return header + "\n" + body
    }
    val colors = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(LogFilter.All) }
    val entries = remember(appLines, visibleEngineLines) {
        collapseLogEntries(
            mergeLogEntries(appLines, visibleEngineLines),
        )
    }
    val visible = remember(entries, filter) {
        when (filter) {
            LogFilter.All -> entries
            LogFilter.Tunnel -> entries.filter {
                it.source != "engine" && !it.isError
            }
            LogFilter.Engine -> entries.filter {
                it.source == "engine" && !it.isError
            }
            LogFilter.Errors -> entries.filter { it.isError }
            else -> entries
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(
                start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ScreenHeader(
                title = "Logs",
                subtitle = "Grouped by source · no secrets logged",
            )
            telemetry?.let { t ->
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        NitrogenText(
                            "Smart telemetry · ${t.record}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        NitrogenText(
                            "Sent ${t.sentQps} qps · Received ${t.recvQps} qps",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        NitrogenText(
                            "Retransmits ${t.retransmits} · " +
                                "Avg payload ${t.avgPayloadBytes} B/response",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            // Expressive floating toolbar: tonal pill container
            // holding the log actions as one connected group.
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = colors.surfaceContainerHigh,
                contentColor = colors.onSurface,
                tonalElevation = 2.dp,
                shadowElevation = 3.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(8.dp),
            ) {
                PillButton(
                    text = if (copied) "Copied" else "Copy logs",
                    icon = if (copied) {
                        NitrogenIcons.CheckCircle
                    } else {
                        NitrogenIcons.Copy
                    },
                    modifier = Modifier.weight(1.3f),
                    onClick = {
                        clipboard.setText(AnnotatedString(dumpAll()))
                        copied = true
                        logScope.launch {
                            snackbarHostState?.currentSnackbarData?.dismiss()
                            snackbarHostState?.showSnackbar(
                                "Logs copied",
                                withDismissAction = true,
                            )
                        }
                    },
                )
                PillButton(
                    text = "Share",
                    icon = NitrogenIcons.Share,
                    kind = PillKind.Tonal,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Nitrogen Tunnel logs")
                            putExtra(Intent.EXTRA_TEXT, dumpAll())
                        }
                        context.startActivity(
                            Intent.createChooser(intent, "Share logs"),
                        )
                    },
                )
                FilledTonalIconButton(
                    onClick = {
                        // Snapshot first so Undo can restore both
                        // buffers (engine ring via cutoff prefix).
                        val clearedLines = AppLog.lines.value
                        val clearedEngineSnapshot = engineLines
                        clearedEngine = engineLines
                        AppLog.clear()
                        copied = false
                        logScope.launch {
                            snackbarHostState?.currentSnackbarData?.dismiss()
                            val result = snackbarHostState?.showSnackbar(
                                "Logs cleared",
                                actionLabel = "Undo",
                                withDismissAction = true,
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                AppLog.restore(clearedLines)
                                if (clearedEngine ==
                                    clearedEngineSnapshot
                                ) {
                                    clearedEngine = emptyList()
                                }
                            }
                        }
                    },
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(
                        NitrogenIcons.Delete,
                        contentDescription = "Clear logs",
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            }
            // Filter chips: All / Tunnel / Engine / Errors, with
            // live counts so an empty Errors tab reads as good news.
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(
                    rememberScrollState(),
                ),
            ) {
                listOf(LogFilter.All, LogFilter.Tunnel, LogFilter.Engine, LogFilter.Errors).forEach { option ->
                    val count = when (option) {
                        LogFilter.All -> entries.size
                        LogFilter.Tunnel -> entries.count {
                            it.source != "engine" && !it.isError
                        }
                        LogFilter.Engine -> entries.count {
                            it.source == "engine" && !it.isError
                        }
                        LogFilter.Errors -> entries.count { it.isError }
                        else -> 0
                    }
                    FilterChip(
                        selected = filter == option,
                        onClick = { filter = option },
                        shape = NitrogenPillShape,
                        leadingIcon = {
                            AnimatedVisibility(
                                visible = filter == option,
                                enter = expandHorizontally(expressiveSpring()) +
                                    fadeIn(effectsSpring()),
                                exit = shrinkHorizontally(expressiveSpring()) +
                                    fadeOut(effectsSpring()),
                            ) {
                                Icon(
                                    NitrogenIcons.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colors.primary,
                            selectedLabelColor = colors.onPrimary,
                            containerColor = colors.surfaceContainerLow,
                            labelColor = colors.onSurfaceVariant,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = filter == option,
                            borderColor = colors.outline.copy(
                                alpha = 0.5f,
                            ),
                            selectedBorderColor = colors.primary,
                        ),
                        label = {
                            NitrogenText(
                                "${LogFilter.titles[option]} · $count",
                                style = MaterialTheme.typography
                                    .labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                    )
                }
            }
        }
        if (visible.isEmpty()) {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                EmptyState(
                    if (filter == LogFilter.Errors) {
                        NitrogenIcons.CheckCircle
                    } else {
                        NitrogenIcons.Logs
                    },
                    when {
                        lines.isEmpty() -> "No log events yet"
                        filter == LogFilter.Errors -> "No errors logged"
                        else -> "No ${LogFilter.titles[filter].lowercase()} events yet"
                    },
                    if (lines.isEmpty()) {
                        "Connect, or check for updates, and events " +
                            "will appear here."
                    } else {
                        "Switch filters above to see other events."
                    },
                )
            }
        } else {
            val listState = androidx.compose.foundation.lazy
                .rememberLazyListState()
            // Follow the tail only while already near it, so
            // reading older entries is never yanked away.
            LaunchedEffect(visible.size, filter) {
                if (visible.isEmpty()) return@LaunchedEffect
                val lastVisible = listState.layoutInfo
                    .visibleItemsInfo.lastOrNull()?.index ?: -1
                if (lastVisible >= visible.lastIndex - 3) {
                    listState.scrollToItem(visible.lastIndex)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.surfaceContainerLow)
                    .border(
                        1.dp,
                        colors.outline.copy(alpha = 0.35f),
                        RoundedCornerShape(20.dp),
                    ),
                contentPadding = PaddingValues(
                    horizontal = 12.dp, vertical = 10.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(visible) { _, entry ->
                    LogEntryRow(entry)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** One log entry: time · source chip · message, color by source. */
@Composable
private fun LogEntryRow(entry: LogEntry) {
    val colors = MaterialTheme.colorScheme
    val (chipContainer, chipContent, accent) = when {
        entry.isError -> Triple(
            colors.errorContainer,
            colors.onErrorContainer,
            colors.error,
        )
        entry.source == "tunnel" -> Triple(
            colors.primaryContainer,
            colors.onPrimaryContainer,
            colors.primary,
        )
        entry.source == "engine" -> Triple(
            colors.tertiaryContainer,
            colors.onTertiaryContainer,
            colors.tertiary,
        )
        entry.source == "update" -> Triple(
            colors.secondaryContainer,
            colors.onSecondaryContainer,
            colors.secondary,
        )
        else -> Triple(
            colors.surfaceContainerHighest,
            colors.onSurfaceVariant,
            colors.outline,
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (entry.isError) {
                    colors.errorContainer.copy(alpha = 0.6f)
                } else {
                    Color.Transparent
                },
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(width = 3.dp, height = 28.dp)
                .background(accent, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(10.dp))
        NitrogenText(
            entry.time.ifEmpty { "--:--:--.---" },
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
            ),
            color = colors.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .widthIn(min = 82.dp)
                .padding(top = 2.dp),
        )
        Surface(
            shape = NitrogenPillShape,
            color = chipContainer,
            contentColor = chipContent,
            modifier = Modifier.widthIn(max = 96.dp),
        ) {
            NitrogenText(
                if (entry.isError) {
                    "ERROR"
                } else {
                    entry.source.uppercase()
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    letterSpacing = 0.4.sp,
                ),
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(
                    horizontal = 7.dp, vertical = 3.dp,
                ),
            )
        }
        Spacer(Modifier.width(10.dp))
        NitrogenText(
            buildString {
                append(entry.message)
                if (entry.count > 1) append("  ×${entry.count}")
            },
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                lineHeight = 17.sp,
            ),
            color = if (entry.isError) {
                colors.onErrorContainer
            } else {
                colors.onSurface
            },
            modifier = Modifier
                .weight(1f)
                .padding(top = 1.dp),
        )
    }
}

/**
 * Compact Settings section chip: premium tonal chip with the
 * section's IconBadge disc; selected (section open) fills
 * primaryContainer with a primary ring. Tap expands the
 * section and scrolls to it; tapping the selected chip again
 * closes it. Laid out two-per-row by the caller so the label
 * always fits whole — never ellipsized.
 */
@Composable
private fun SettingsJumpChip(
    text: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val container by animateColorAsState(
        targetValue = if (selected) {
            colors.primaryContainer
        } else {
            colors.surfaceContainer
        },
        animationSpec = effectsSpring(),
        label = "jumpChipContainer",
    )
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(50),
        color = container,
        contentColor = if (selected) {
            colors.onPrimaryContainer
        } else {
            colors.onSurface
        },
        border = BorderStroke(
            if (selected) 1.5.dp else 1.dp,
            if (selected) {
                colors.primary.copy(alpha = 0.55f)
            } else {
                colors.outline.copy(alpha = 0.4f)
            },
        ),
        modifier = modifier.height(52.dp).pressScale(interaction)
            .semantics { this.selected = selected },
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            IconBadge(icon, size = 26.dp, shapeKey = text)
            Spacer(Modifier.width(6.dp))
            NitrogenText(
                text,
                style = MaterialTheme.typography.labelLarge
                    .copy(letterSpacing = 0.sp),
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ExpandableSectionHeader(
    icon: ImageVector,
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = expressiveSpring(),
        label = "sectionChevron",
    )
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.4f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(icon, size = 38.dp, shapeKey = title)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                NitrogenText(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Real vector chevron in a tonal disc, spring-rotated
            // — never a ^/v font glyph.
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(
                        if (expanded) {
                            colors.primaryContainer
                        } else {
                            colors.surfaceContainerHighest
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    NitrogenIcons.ChevronDown,
                    contentDescription =
                        if (expanded) "Collapse" else "Expand",
                    tint = if (expanded) {
                        colors.onPrimaryContainer
                    } else {
                        colors.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp).graphicsLayer {
                        rotationZ = chevronRotation
                    },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, size = 38.dp, shapeKey = title)
        Spacer(Modifier.width(12.dp))
        NitrogenText(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    OutlinedCard(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
        ),
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            content()
        }
    }
}

// ---------------------------------------------------------------------------
// Add Profile wizard (v0.8.15): no default profile, so first run (and
// every empty state) leads here. Welcome hero with assembling logo,
// Import .nit / Enter manually choices, expressive manual form with
// validation + help, resolver/record quick pick, summary card,
// spring step transitions, shape-morph progress, success animation.
// ---------------------------------------------------------------------------

private enum class WizardStep {
    Welcome, Manual, QuickPick, Summary, Success, OpenVpn, Ssh,
    Xray, WireGuard,
}
private fun wizardStepIndex(step: WizardStep): Int = when (step) {
    WizardStep.Welcome -> 0
    WizardStep.Manual -> 1
    WizardStep.QuickPick -> 2
    WizardStep.Summary -> 3
    WizardStep.Success -> 4
    WizardStep.OpenVpn -> 5
    WizardStep.Ssh -> 6
    WizardStep.Xray -> 7
    WizardStep.WireGuard -> 8
}

@Composable
private fun AddProfileWizard(
    profile: TunnelProfile,
    viewModel: MainViewModel,
    initialSshLink: String? = null,
    initialProfileLink: String? = null,
    onDisconnect: () -> Unit,
    onClose: () -> Unit,
    onDone: () -> Unit,
    onDefaultServers: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(WizardStep.Welcome) }
    var domain by remember { mutableStateOf(profile.domain) }
    var publicKey by remember { mutableStateOf(profile.publicKey) }
    var resolverPick by remember { mutableStateOf(profile.resolver) }
    var recordPick by remember { mutableIntStateOf(0) } // 0 rec, 1 all, 2 keep
    var enginePick by remember { mutableIntStateOf(0) } // 0 legacy, 1 smart, 2 quic
    var smartRecordPick by remember { mutableStateOf("TXT") }
    var error by remember { mutableStateOf<String?>(null) }
    var importedName by remember { mutableStateOf<String?>(null) }
    // Unified Add/Import (v0.8.48): one entry, type selector,
    // form swaps by type.
    var profileType by remember { mutableStateOf(ProfileType.DNS) }
    val ovpnForm = remember { OvpnForm() }
    val sshForm = remember { SshForm() }
    val xrayForm = remember { XrayForm() }
    val wgForm = remember { WireGuardForm() }
    LaunchedEffect(initialSshLink) {
        if (!initialSshLink.isNullOrBlank() &&
            sshForm.applyLink(initialSshLink)
        ) {
            profileType = ProfileType.SSH
            step = WizardStep.Ssh
            PendingSshLink.consume()
        }
    }
    // vless/vmess/trojan/ss/hysteria2 -> Xray step;
    // wireguard/wg -> WireGuard step. Prefill only, never
    // auto-import or auto-connect.
    LaunchedEffect(initialProfileLink) {
        val link = initialProfileLink?.takeIf { it.isNotBlank() }
            ?: return@LaunchedEffect
        when {
            com.trigco.nitrogen.core.WireGuardConfig
                .looksLikeLink(link) -> {
                if (wgForm.applyText(link)) {
                    profileType = ProfileType.WIREGUARD
                    step = WizardStep.WireGuard
                } else {
                    error = "That WireGuard link could not " +
                        "be parsed."
                }
                PendingProfileLink.consume()
            }
            xrayForm.applyText(link) -> {
                profileType = ProfileType.XRAY
                step = WizardStep.Xray
                PendingProfileLink.consume()
            }
            else -> {
                error = "That profile link could not be parsed."
                PendingProfileLink.consume()
            }
        }
    }

    fun succeed(name: String?) {
        importedName = name
        error = null
        step = WizardStep.Success
    }

    // Import goes to the Home sheet (v0.8.19): close the wizard,
    // root effect switches to Home and opens the sheet.
    // Multi-pick + .zip expansion queue every profile in order.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    for (uri in uris) {
                        val doc = readImportDocument(context, uri)
                        if (doc == null) {
                            PendingNitImport.postError(
                                null, "Could not read that file.",
                            )
                            continue
                        }
                        val (bytes, name, mime) = doc
                        if (bytes.size >
                            ProfileImport.MAX_CONTAINER_BYTES
                        ) {
                            PendingNitImport.postError(
                                name,
                                "That file is too large to be a profile.",
                            )
                        } else if (PendingNitImport.postExpanded(
                                bytes, name, mime,
                            ) == 0
                        ) {
                            PendingNitImport.postError(
                                name,
                                "That file is not a .nit, .ovpn, " +
                                    ".conf, .zip, link or JSON profile.",
                            )
                        }
                    }
                }
                onClose()
            } catch (e: Exception) {
                error = e.message ?: "Import failed."
            }
        }
    }

    BackHandler {
        when (step) {
            WizardStep.Welcome, WizardStep.Success -> onClose()
            WizardStep.Manual, WizardStep.OpenVpn,
            WizardStep.Ssh, WizardStep.Xray,
            WizardStep.WireGuard,
            -> step = WizardStep.Welcome
            WizardStep.QuickPick -> step = WizardStep.Manual
            WizardStep.Summary -> step = WizardStep.QuickPick
        }
    }

    val stepIndex = when (step) {
        WizardStep.Welcome -> 0
        WizardStep.Manual -> 1
        WizardStep.QuickPick -> 2
        WizardStep.Summary -> 3
        WizardStep.Success -> 4
        WizardStep.OpenVpn -> 1
        WizardStep.Ssh -> 1
        WizardStep.Xray -> 1
        WizardStep.WireGuard -> 1
    }

    Surface(
        Modifier.fillMaxSize(),
        color = colors.background,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            richStop(colors.primaryContainer, colors.primary).copy(
                                alpha = (personality.backgroundTint + 0.22f).coerceAtMost(0.72f),
                            ),
                            colors.background,
                        ),
                        endY = 1000f,
                    ),
                ),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Header: close + shape-morph progress.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(
                        onClick = onClose,
                        shape = personality.chip(),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            NitrogenIcons.Close,
                            contentDescription = "Close add profile",
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        NitrogenText(
                            "Add profile",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        NitrogenText(
                            when (step) {
                                WizardStep.Welcome -> "Choose how to start"
                                WizardStep.Manual -> "Your domain and key"
                                WizardStep.QuickPick -> "Resolver and records"
                                WizardStep.Summary -> "Check and create"
                                WizardStep.Success -> "All set"
                                WizardStep.OpenVpn ->
                                    "Your .ovpn config"
                                WizardStep.Ssh -> "Your SSH server"
                                WizardStep.Xray -> "Your Xray link"
                                WizardStep.WireGuard ->
                                    "Your WireGuard config"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    MetaChip(
                        NitrogenIcons.Sparkles,
                        "Step ${stepIndex + 1}/5",
                        index = stepIndex,
                    )
                }
                // Progress: segments morph shape/width on springs.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    repeat(5) { index ->
                        val active = index <= stepIndex
                        val weight by animateFloatAsState(
                            targetValue = if (index == stepIndex) 2.2f else 1f,
                            animationSpec = expressiveSpring(),
                            label = "wizardProgressWeight",
                        )
                        val segmentColor by animateColorAsState(
                            targetValue = if (active) {
                                colors.primary
                            } else {
                                colors.surfaceContainerHighest
                            },
                            animationSpec = effectsSpring(),
                            label = "wizardProgressColor",
                        )
                        Box(
                            Modifier
                                .weight(weight)
                                .height(10.dp)
                                .clip(personality.chip())
                                .background(segmentColor),
                        )
                    }
                }

                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val forward =
                            wizardStepIndex(targetState) >= wizardStepIndex(initialState)
                        (fadeIn(effectsSpring()) +
                            slideInHorizontally(expressiveSpring()) {
                                if (forward) it / 5 else -it / 5
                            } +
                            scaleIn(
                                expressiveSpring(), initialScale = 0.98f,
                            )).togetherWith(
                            fadeOut(effectsSpring()) +
                                slideOutHorizontally(
                                    expressiveSpring(),
                                ) { if (forward) -it / 6 else it / 6 },
                        )
                    },
                    label = "wizardStep",
                    modifier = Modifier.weight(1f),
                ) { current ->
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        when (current) {
                            WizardStep.Welcome -> WizardWelcome(
                                error = error,
                                profileType = profileType,
                                onProfileType = { profileType = it },
                                onImport = {
                                    error = null
                                    importLauncher.launch(arrayOf("*/*"))
                                },
                                onManual = {
                                    error = null
                                    step = WizardStep.Manual
                                },
                                onOpenVpnPaste = {
                                    error = null
                                    step = WizardStep.OpenVpn
                                },
                                onSsh = {
                                    error = null
                                    step = WizardStep.Ssh
                                },
                                onXray = {
                                    error = null
                                    step = WizardStep.Xray
                                },
                                onWireGuard = {
                                    error = null
                                    step = WizardStep.WireGuard
                                },
                                onDefaultServers = onDefaultServers,
                            )
                            WizardStep.OpenVpn -> Column(
                                verticalArrangement =
                                    Arrangement.spacedBy(14.dp),
                            ) {
                                OvpnFormFields(ovpnForm)
                                PillButton(
                                    text = "Import .ovpn / .zip / cert files",
                                    icon = NitrogenIcons.Import,
                                    kind = PillKind.Tonal,
                                    height = 52.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        importLauncher.launch(
                                            arrayOf("*/*"),
                                        )
                                    },
                                )
                                Row(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(10.dp),
                                ) {
                                    PillButton(
                                        text = "Back",
                                        kind = PillKind.Outlined,
                                        height = 54.dp,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            step = WizardStep.Welcome
                                        },
                                    )
                                    PillButton(
                                        text = "Create profile",
                                        icon = NitrogenIcons.Check,
                                        height = 54.dp,
                                        modifier = Modifier.weight(1.4f),
                                        onClick = {
                                            val built = ovpnForm.build(
                                                "OpenVPN profile",
                                            )
                                            if (built != null) {
                                                onDisconnect()
                                                viewModel.importProfile(
                                                    built,
                                                )
                                                succeed(built.name)
                                            }
                                        },
                                    )
                                }
                            }
                            WizardStep.Ssh -> Column(
                                verticalArrangement =
                                    Arrangement.spacedBy(14.dp),
                            ) {
                                SshFormFields(sshForm)
                                if (error != null) {
                                    NitrogenText(
                                        error!!,
                                        style = MaterialTheme
                                            .typography.bodyMedium,
                                        color = colors.error,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Row(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(10.dp),
                                ) {
                                    PillButton(
                                        text = "Back",
                                        kind = PillKind.Outlined,
                                        height = 54.dp,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            step = WizardStep.Welcome
                                        },
                                    )
                                    PillButton(
                                        text = "Create profile",
                                        icon = NitrogenIcons.Check,
                                        height = 54.dp,
                                        modifier =
                                            Modifier.weight(1.4f),
                                        onClick = {
                                            val validation =
                                                sshForm
                                                    .validationError()
                                            if (validation != null) {
                                                error = validation
                                            } else if (
                                                viewModel
                                                    .createSshProfile(
                                                        sshForm.build(),
                                                    )
                                            ) {
                                                onDisconnect()
                                                succeed(
                                                    sshForm.build().name,
                                                )
                                            } else {
                                                error =
                                                    "Could not create " +
                                                        "the SSH profile."
                                            }
                                        },
                                    )
                                }
                            }
                            WizardStep.Xray -> Column(
                                verticalArrangement =
                                    Arrangement.spacedBy(14.dp),
                            ) {
                                XrayFormFields(xrayForm)
                                PillButton(
                                    text = "Import link / JSON file instead",
                                    icon = NitrogenIcons.Import,
                                    kind = PillKind.Tonal,
                                    height = 52.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        importLauncher.launch(
                                            arrayOf("*/*"),
                                        )
                                    },
                                )
                                if (error != null) {
                                    NitrogenText(
                                        error!!,
                                        style = MaterialTheme
                                            .typography.bodyMedium,
                                        color = colors.error,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Row(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(10.dp),
                                ) {
                                    PillButton(
                                        text = "Back",
                                        kind = PillKind.Outlined,
                                        height = 54.dp,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            step = WizardStep.Welcome
                                        },
                                    )
                                    PillButton(
                                        text = "Create profile",
                                        icon = NitrogenIcons.Check,
                                        height = 54.dp,
                                        modifier =
                                            Modifier.weight(1.4f),
                                        onClick = {
                                            val validation =
                                                xrayForm
                                                    .validationError()
                                            if (validation != null) {
                                                error = validation
                                            } else if (
                                                viewModel
                                                    .createXrayProfile(
                                                        xrayForm.build(),
                                                    )
                                            ) {
                                                onDisconnect()
                                                succeed(
                                                    xrayForm.build().name,
                                                )
                                            } else {
                                                error =
                                                    "Could not create " +
                                                        "the Xray profile."
                                            }
                                        },
                                    )
                                }
                            }
                            WizardStep.WireGuard -> Column(
                                verticalArrangement =
                                    Arrangement.spacedBy(14.dp),
                            ) {
                                WireGuardFormFields(wgForm)
                                PillButton(
                                    text = "Import .conf file instead",
                                    icon = NitrogenIcons.Import,
                                    kind = PillKind.Tonal,
                                    height = 52.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        importLauncher.launch(
                                            arrayOf("*/*"),
                                        )
                                    },
                                )
                                if (error != null) {
                                    NitrogenText(
                                        error!!,
                                        style = MaterialTheme
                                            .typography.bodyMedium,
                                        color = colors.error,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Row(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(10.dp),
                                ) {
                                    PillButton(
                                        text = "Back",
                                        kind = PillKind.Outlined,
                                        height = 54.dp,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            step = WizardStep.Welcome
                                        },
                                    )
                                    PillButton(
                                        text = "Create profile",
                                        icon = NitrogenIcons.Check,
                                        height = 54.dp,
                                        modifier =
                                            Modifier.weight(1.4f),
                                        onClick = {
                                            val validation =
                                                wgForm
                                                    .validationError()
                                            if (validation != null) {
                                                error = validation
                                            } else if (
                                                viewModel
                                                    .createWireGuardProfile(
                                                        wgForm.build(),
                                                    )
                                            ) {
                                                onDisconnect()
                                                succeed(
                                                    wgForm.build().name,
                                                )
                                            } else {
                                                error =
                                                    "Could not create " +
                                                        "the WireGuard " +
                                                        "profile."
                                            }
                                        },
                                    )
                                }
                            }
                            WizardStep.Manual -> WizardManual(
                                domain = domain,
                                onDomain = { domain = it },
                                publicKey = publicKey,
                                onPublicKey = { publicKey = it },
                                onBack = { step = WizardStep.Welcome },
                                onNext = { step = WizardStep.QuickPick },
                            )
                            WizardStep.QuickPick -> WizardQuickPick(
                                resolverPick = resolverPick,
                                onResolver = { resolverPick = it },
                                recordPick = recordPick,
                                onRecordPick = { recordPick = it },
                                enginePick = enginePick,
                                onEnginePick = { enginePick = it },
                                smartRecordPick = smartRecordPick,
                                onSmartRecordPick = { smartRecordPick = it },
                                onBack = { step = WizardStep.Manual },
                                onNext = { step = WizardStep.Summary },
                            )
                            WizardStep.Summary -> WizardSummary(
                                domain = domain.trim().lowercase(),
                                resolver = resolverPick,
                                recordPick = recordPick,
                                enginePick = enginePick,
                                smartRecordPick = smartRecordPick,
                                error = error,
                                onBack = { step = WizardStep.QuickPick },
                                onCreate = {
                                    onDisconnect()
                                    val records = when (recordPick) {
                                        0 -> RecordTypes.recommended
                                        1 -> RecordTypes.all
                                            .map { it.name }.toSet()
                                        else -> null
                                    }
                                    if (viewModel.createManualProfile(
                                            domain = domain,
                                            publicKey = publicKey,
                                            resolver = resolverPick,
                                            recordTypes = records,
                                            smartTransport = enginePick == 1,
                                            quicTransport = enginePick == 2,
                                            smartRecord = smartRecordPick,
                                        )
                                    ) {
                                        succeed("My profile")
                                    } else {
                                        error = "Domain or key is not " +
                                            "valid — go back and check."
                                    }
                                },
                            )
                            WizardStep.Success -> WizardSuccess(
                                name = importedName,
                                onDone = onDone,
                            )
                        }
                    }
                }
            }
        }
    }

}

@Composable
private fun WizardWelcome(
    error: String?,
    profileType: ProfileType,
    onProfileType: (ProfileType) -> Unit,
    onImport: () -> Unit,
    onManual: () -> Unit,
    onOpenVpnPaste: () -> Unit,
    onDefaultServers: () -> Unit = {},
    onSsh: () -> Unit = {},
    onXray: () -> Unit = {},
    onWireGuard: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val assemble by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow,
        ),
        label = "wizardLogoAssemble",
    )
    val heroScale by animateFloatAsState(
        targetValue = if (started) 1f else 0.92f,
        animationSpec = expressiveSpring(),
        label = "wizardHeroScale",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = heroScale
                scaleY = heroScale
            }
            .clip(personality.heroShape())
            .background(heroBrush(active = true))
            .border(
                1.dp, colors.outline.copy(alpha = 0.30f),
                personality.heroShape(),
            ),
    ) {
        HeroPatternOverlay()
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NitrogenLogoPremium(size = 96.dp, assemble = assemble)
            NitrogenText(
                "Welcome to Nitrogen",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                color = heroForeground(),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            NitrogenText(
                "Nitrogen ships with no default profile. Add your " +
                    "own — DNS, OpenVPN, SSH, Xray or WireGuard.",
                style = MaterialTheme.typography.bodyMedium,
                color = heroForeground().copy(alpha = 0.88f),
                textAlign = TextAlign.Center,
            )
        }
    }
    if (error != null) {
        Surface(
            shape = RoundedCornerShape(personality.cardRadius(20.dp)),
            color = colors.errorContainer,
            contentColor = colors.onErrorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            NitrogenText(
                error,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
    // One Add/Import system: pick the profile type, the form
    // below swaps to match. Adaptive equal-geometry grid: as
    // many columns as fit the LONGEST label whole, never a
    // fixed 3. Measured on the bundled font: "WireGuard" is
    // 80.9dp at labelLarge (15sp ExtraBold) and FilterChip
    // chrome (8 start + 18 icon + 8 gap + 16 end) adds 50dp,
    // so a chip needs ~131dp at fontScale 1. The old fixed
    // 3-column rows gave each chip only 88-124dp on 320-430dp
    // screens and clipped OpenVPN/WireGuard (Md screenshot).
    // Spare slots in the last row keep every chip the same
    // width; heightIn keeps one height that grows with the
    // font instead of clipping it.
    @Composable
    fun TypeChip(
        type: ProfileType,
        label: String,
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        modifier: Modifier,
    ) {
        FilterChip(
            selected = profileType == type,
            onClick = { onProfileType(type) },
            label = { NitrogenText(label, maxLines = 1, softWrap = false) },
            leadingIcon = {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            modifier = modifier.heightIn(min = 44.dp),
        )
    }
    val typeOptions = listOf(
        Triple(ProfileType.DNS, "DNS", NitrogenIcons.Globe),
        Triple(
            ProfileType.OPENVPN, "OpenVPN", NitrogenIcons.Shield,
        ),
        Triple(ProfileType.SSH, "SSH", NitrogenIcons.Lock),
        Triple(ProfileType.XRAY, "Xray", NitrogenIcons.Bolt),
        Triple(
            ProfileType.WIREGUARD, "WireGuard",
            NitrogenIcons.Shield,
        ),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fontScale =
            androidx.compose.ui.platform.LocalDensity.current
                .fontScale
        // 84dp label allowance (80.9dp measured + slack) scales
        // with the font; the 50dp chip chrome does not.
        val minChipWidth = 50.dp + 84.dp * fontScale
        val columns = ((maxWidth + 8.dp) / (minChipWidth + 8.dp))
            .toInt().coerceIn(1, 3)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            typeOptions.chunked(columns).forEach { rowOptions ->
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    rowOptions.forEach { (type, label, icon) ->
                        TypeChip(
                            type, label, icon,
                            Modifier.weight(1f),
                        )
                    }
                    repeat(columns - rowOptions.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
    if (profileType == ProfileType.DNS) {
        WizardChoiceCard(
            icon = NitrogenIcons.Import,
            title = "Import .nit profile",
            body = "Pick a profile file. Locked profiles stay " +
                "hidden and connect-only, exactly as exported.",
            index = 0,
            onClick = onImport,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Globe,
            title = "Enter manually",
            body = "Type your tunnel domain and server public " +
                "key, then quick-pick resolver and record types.",
            index = 1,
            onClick = onManual,
        )
    } else if (profileType == ProfileType.SSH) {
        WizardChoiceCard(
            icon = NitrogenIcons.Lock,
            title = "Add SSH server",
            body = "Any host, any port. Direct, HTTP proxy, " +
                "payload (101), SOCKS, SSL/SNI, WebSocket, " +
                "SlowDNS, udpgw — password or private key.",
            index = 0,
            onClick = onSsh,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Import,
            title = "Import .nit profile",
            body = "Pick a profile file. Locked SSH profiles " +
                "stay hidden and connect-only, exactly as " +
                "exported.",
            index = 1,
            onClick = onImport,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Globe,
            title = "Default servers",
            body = "Panel SSH servers, when published, " +
                "connect in one tap from Servers.",
            index = 2,
            onClick = onDefaultServers,
        )
    } else if (profileType == ProfileType.XRAY) {
        WizardChoiceCard(
            icon = NitrogenIcons.Bolt,
            title = "Add Xray link",
            body = "vless, vmess, trojan, Shadowsocks or " +
                "Hysteria2 link, or a JSON config. Proxy, " +
                "payload, SNI and WS combinations included.",
            index = 0,
            onClick = onXray,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Import,
            title = "Import link / JSON file",
            body = "Pick a file — link, JSON or .nit is " +
                "detected automatically. Locked profiles " +
                "stay hidden and connect-only.",
            index = 1,
            onClick = onImport,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Globe,
            title = "Default servers",
            body = "Panel Xray servers, when published, " +
                "connect in one tap from Servers.",
            index = 2,
            onClick = onDefaultServers,
        )
    } else if (profileType == ProfileType.WIREGUARD) {
        WizardChoiceCard(
            icon = NitrogenIcons.Shield,
            title = "Add WireGuard config",
            body = "Paste your .conf — endpoint, AllowedIPs " +
                "and keys are read from it. Scripts are " +
                "never run.",
            index = 0,
            onClick = onWireGuard,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Import,
            title = "Import .conf file",
            body = "Pick a .conf (or .nit) file — the type " +
                "is detected automatically. Locked " +
                "profiles stay hidden and connect-only.",
            index = 1,
            onClick = onImport,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Globe,
            title = "Default servers",
            body = "Panel WireGuard servers, when " +
                "published, connect in one tap from Servers.",
            index = 2,
            onClick = onDefaultServers,
        )
    } else {
        WizardChoiceCard(
            icon = NitrogenIcons.Import,
            title = "Import .ovpn file",
            body = "Pick your OpenVPN config. Direct, HTTP " +
                "proxy + payload, SOCKS5 and SSL/SNI modes " +
                "are set in the next sheet.",
            index = 0,
            onClick = onImport,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Globe,
            title = "Default servers",
            body = "170 servers in 103 countries. Pick a " +
                "country or city, connect in one tap.",
            index = 1,
            onClick = onDefaultServers,
        )
        WizardChoiceCard(
            icon = NitrogenIcons.Shield,
            title = "Paste .ovpn config",
            body = "Paste the config text and set mode, proxy, " +
                "payload, SNI and credentials here.",
            index = 2,
            onClick = onOpenVpnPaste,
        )
    }
    NitrogenText(
        "Your profile is stored only on this device.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun WizardChoiceCard(
    icon: ImageVector,
    title: String,
    body: String,
    index: Int,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(personality.cardRadius(26.dp)),
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.4f)),
        shadowElevation = 3.dp,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .appear(index)
            .pressScale(interaction),
    ) {
        Row(
            Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            IconBadge(icon, size = 52.dp, shapeKey = title)
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                NitrogenText(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Icon(
                NitrogenIcons.Sparkles,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun WizardManual(
    domain: String,
    onDomain: (String) -> Unit,
    publicKey: String,
    onPublicKey: (String) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val domainClean = domain.trim()
    val keyClean = publicKey.trim()
    val domainValid = isValidTunnelDomain(domainClean)
    val keyValid = isValidPublicKey(keyClean)
    var showHelp by remember { mutableStateOf(false) }
    SettingsCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IconBadge(NitrogenIcons.Globe, size = 46.dp, shapeKey = "wizard-domain")
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    "Your server",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                NitrogenText(
                    "Domain + key must match the same server.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        OutlinedTextField(
            value = domain,
            onValueChange = { onDomain(it.trimStart()) },
            label = { NitrogenText("Tunnel domain") },
            placeholder = { NitrogenText("e.g. tunnel.example.com") },
            singleLine = true,
            isError = domainClean.isNotEmpty() && !domainValid,
            supportingText = {
                NitrogenText(
                    when {
                        domainClean.isEmpty() ->
                            "The domain delegated to your tunnel server."
                        domainValid -> "Domain looks valid."
                        else -> "Enter a domain like tunnel.example.com " +
                            "(no https://, no spaces)."
                    },
                )
            },
            leadingIcon = {
                Icon(NitrogenIcons.Globe, contentDescription = null)
            },
            trailingIcon = if (domainValid) {
                {
                    Icon(
                        NitrogenIcons.CheckCircle,
                        contentDescription = "Valid",
                        tint = colors.primary,
                    )
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
            ),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = publicKey,
            onValueChange = { onPublicKey(it.filter { c -> !c.isWhitespace() }) },
            label = { NitrogenText("Server public key (hex)") },
            placeholder = { NitrogenText("64 hex characters") },
            singleLine = true,
            isError = keyClean.isNotEmpty() && !keyValid,
            supportingText = {
                NitrogenText(
                    when {
                        keyClean.isEmpty() ->
                            "Paste the 64-character hex key for this domain."
                        keyValid -> "Key looks valid (64 hex)."
                        else -> "${keyClean.length}/64 characters — " +
                            "hex only (0-9, a-f)."
                    },
                )
            },
            leadingIcon = {
                Icon(NitrogenIcons.Lock, contentDescription = null)
            },
            trailingIcon = if (keyValid) {
                {
                    Icon(
                        NitrogenIcons.CheckCircle,
                        contentDescription = "Valid",
                        tint = colors.primary,
                    )
                }
            } else {
                null
            },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        )
        PillButton(
            text = if (showHelp) "Hide help" else "Where do I get these?",
            icon = NitrogenIcons.Info,
            kind = PillKind.Outlined,
            height = 46.dp,
            modifier = Modifier.fillMaxWidth(),
            onClick = { showHelp = !showHelp },
        )
        AnimatedVisibility(
            visible = showHelp,
            enter = fadeIn(effectsSpring()) +
                expandVertically(expressiveSpring()),
            exit = fadeOut(effectsSpring()) +
                shrinkVertically(expressiveSpring()),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WizardHelpRow(
                    NitrogenIcons.Globe,
                    "Domain",
                    "Whoever runs your tunnel server gives you a " +
                        "domain delegated to it (NS records point at " +
                        "the server). It is not a website address — " +
                        "no https://, no port, no path.",
                )
                WizardHelpRow(
                    NitrogenIcons.Lock,
                    "Public key",
                    "The server prints a 64-character hex public " +
                        "key when it starts. Paste it exactly; it " +
                        "proves you are talking to your server, " +
                        "not an impostor resolver.",
                )
                WizardHelpRow(
                    NitrogenIcons.Import,
                    "Got a .nit file instead?",
                    "Go back and choose Import — the file already " +
                        "carries domain, key, resolvers and records.",
                )
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(
            text = "Back",
            kind = PillKind.Outlined,
            height = 54.dp,
            modifier = Modifier.weight(1f),
            onClick = onBack,
        )
        PillButton(
            text = "Continue",
            icon = NitrogenIcons.Check,
            height = 54.dp,
            enabled = domainValid && keyValid,
            modifier = Modifier.weight(1.4f),
            onClick = onNext,
        )
    }
}

@Composable
private fun WizardHelpRow(icon: ImageVector, title: String, body: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        IconBadge(icon, size = 38.dp, shapeKey = title)
        Column(Modifier.weight(1f)) {
            NitrogenText(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            NitrogenText(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WizardQuickPick(
    resolverPick: String,
    onResolver: (String) -> Unit,
    recordPick: Int,
    onRecordPick: (Int) -> Unit,
    enginePick: Int,
    onEnginePick: (Int) -> Unit,
    smartRecordPick: String,
    onSmartRecordPick: (String) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    val resolvers = listOf(
        "8.8.8.8" to "Google",
        "1.1.1.1" to "Cloudflare",
        "9.9.9.9" to "Quad9",
        "58.145.191.174" to "Robi1",
    )
    SettingsCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IconBadge(
                NitrogenIcons.Resolvers, size = 46.dp,
                shapeKey = "wizard-resolver",
            )
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    "Primary resolver",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                NitrogenText(
                    "First tried on connect; change anytime in " +
                        "the Resolvers tab.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            resolvers.forEachIndexed { index, (address, name) ->
                val selected = resolverPick == address
                FilterChip(
                    selected = selected,
                    onClick = { onResolver(address) },
                    shape = personality.chip(),
                    modifier = Modifier.appear(index),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.primaryContainer,
                        selectedLabelColor = colors.onPrimaryContainer,
                        selectedLeadingIconColor =
                            colors.onPrimaryContainer,
                        containerColor = colors.surfaceContainerLowest,
                        labelColor = colors.onSurfaceVariant,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = colors.outline.copy(alpha = 0.5f),
                        selectedBorderColor = colors.primary,
                    ),
                    label = {
                        NitrogenText(
                            "$name · $address",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    leadingIcon = if (selected) {
                        {
                            Icon(
                                NitrogenIcons.Check,
                                contentDescription = "Selected",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
    SettingsCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IconBadge(
                NitrogenIcons.Records, size = 46.dp,
                shapeKey = "wizard-records",
            )
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    "Record types",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                NitrogenText(
                    "Which DNS records carry the tunnel.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        ExpressiveSegmented(
            options = listOf("Recommended", "All types", "Keep mine"),
            selectedIndex = recordPick,
            onSelect = onRecordPick,
        )
        NitrogenText(
            when (recordPick) {
                0 -> "Recommended set (${RecordTypes.recommended.size} " +
                    "types) — best balance of speed and reach."
                1 -> "Every type (${RecordTypes.all.size}) — widest " +
                    "fallback, slower first connect."
                else -> "Keep your current Records tab selection."
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
    SettingsCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IconBadge(
                NitrogenIcons.Bolt, size = 46.dp,
                shapeKey = "wizard-engine",
            )
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    "Engine",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                NitrogenText(
                    "Legacy is proven; Smart and QUIC are " +
                        "experimental (fall back to legacy if they " +
                        "cannot connect).",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        ExpressiveSegmented(
            options = listOf("Legacy", "Smart", "QUIC"),
            selectedIndex = enginePick,
            onSelect = onEnginePick,
            icons = listOf(
                NitrogenIcons.Shield,
                NitrogenIcons.Bolt,
                NitrogenIcons.Speed,
            ),
        )
        if (enginePick != 0) {
            NitrogenText(
                if (enginePick == 2) {
                    "QUIC record — TXT or NULL (change anytime " +
                        "on the Records page)"
                } else {
                    "Smart record (change anytime on the Records page)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (enginePick == 2) {
                    listOf("TXT", "NULL")
                } else {
                    listOf(
                        "TXT", "NULL", "CAA", "HTTPS",
                        "SRV", "MX", "NAPTR", "DHCID",
                    )
                }
                    .forEachIndexed { index, name ->
                        val selected = smartRecordPick == name
                        FilterChip(
                            selected = selected,
                            onClick = { onSmartRecordPick(name) },
                            shape = personality.chip(),
                            modifier = Modifier.appear(index),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.primaryContainer,
                                selectedLabelColor = colors.onPrimaryContainer,
                                containerColor = colors.surfaceContainerLowest,
                                labelColor = colors.onSurfaceVariant,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = colors.outline.copy(alpha = 0.5f),
                                selectedBorderColor = colors.primary,
                            ),
                            label = {
                                NitrogenText(
                                    name,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(
            text = "Back",
            kind = PillKind.Outlined,
            height = 54.dp,
            modifier = Modifier.weight(1f),
            onClick = onBack,
        )
        PillButton(
            text = "Review",
            icon = NitrogenIcons.Check,
            height = 54.dp,
            modifier = Modifier.weight(1.4f),
            onClick = onNext,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WizardSummary(
    domain: String,
    resolver: String,
    recordPick: Int,
    enginePick: Int,
    smartRecordPick: String,
    error: String?,
    onBack: () -> Unit,
    onCreate: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(personality.heroShape())
            .background(heroBrush(active = true))
            .border(
                1.dp, colors.outline.copy(alpha = 0.30f),
                personality.heroShape(),
            ),
    ) {
        HeroPatternOverlay()
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                NitrogenLogoPremium(52.dp)
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        "My profile",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = heroForeground(),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NitrogenText(
                        "Ready to create",
                        style = MaterialTheme.typography.bodySmall,
                        color = heroForeground().copy(alpha = 0.85f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconBadge(
                    NitrogenIcons.CheckCircle, size = 44.dp,
                    shapeKey = "wizard-summary",
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetaChip(NitrogenIcons.Globe, domain, index = 0)
                MetaChip(NitrogenIcons.Resolvers, resolver, index = 1)
                MetaChip(
                    NitrogenIcons.Records,
                    when (recordPick) {
                        0 -> "Recommended records"
                        1 -> "All record types"
                        else -> "Current records"
                    },
                    index = 2,
                )
                MetaChip(
                    NitrogenIcons.Bolt,
                    when (enginePick) {
                        1 -> "Smart · $smartRecordPick"
                        2 -> "QUIC · $smartRecordPick"
                        else -> "Legacy engine"
                    },
                    index = 3,
                )
                MetaChip(NitrogenIcons.Lock, "Key set", index = 4)
            }
        }
    }
    SettingsCard {
        WizardHelpRow(
            NitrogenIcons.Shield,
            "What happens next",
            "The profile is saved on this device and Connect " +
                "unlocks on Home. You can edit domain/key, " +
                "resolvers and records anytime in Settings, or " +
                "export it as a .nit file.",
        )
    }
    if (error != null) {
        NitrogenText(
            error,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = colors.error,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(
            text = "Back",
            kind = PillKind.Outlined,
            height = 56.dp,
            modifier = Modifier.weight(1f),
            onClick = onBack,
        )
        PillButton(
            text = "Create profile",
            icon = NitrogenIcons.Check,
            height = 56.dp,
            modifier = Modifier.weight(1.6f),
            onClick = onCreate,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WizardSuccess(name: String?, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val assemble by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow,
        ),
        label = "wizardSuccessAssemble",
    )
    val checkScale by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow,
        ),
        label = "wizardSuccessCheck",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .clip(personality.heroShape())
            .background(heroBrush(active = true))
            .border(
                1.dp, colors.outline.copy(alpha = 0.30f),
                personality.heroShape(),
            ),
    ) {
        HeroPatternOverlay()
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(contentAlignment = Alignment.BottomEnd) {
                NitrogenLogoPremium(size = 104.dp, assemble = assemble)
                Box(
                    Modifier
                        .offset(x = 10.dp, y = 10.dp)
                        .size(42.dp)
                        .graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                        }
                        .clip(personality.nav())
                        .background(colors.primary)
                        .border(
                            2.dp, heroForeground(), personality.nav(),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NitrogenIcons.Check,
                        contentDescription = "Profile created",
                        tint = colors.onPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            NitrogenText(
                "Profile ready",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                color = heroForeground(),
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            NitrogenText(
                (name?.let { "$it is saved. " } ?: "") +
                    "Tap Connect on Home to start the tunnel.",
                style = MaterialTheme.typography.bodyMedium,
                color = heroForeground().copy(alpha = 0.88f),
                textAlign = TextAlign.Center,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetaChip(NitrogenIcons.Shield, "Saved on device", index = 0)
                MetaChip(NitrogenIcons.Bolt, "Connect unlocked", index = 1)
            }
        }
    }
    PillButton(
        text = "Done",
        icon = NitrogenIcons.Check,
        height = 56.dp,
        modifier = Modifier.fillMaxWidth(),
        onClick = onDone,
    )
}

// ---------------------------------------------------------------------------
// In-app updater sheet
// ---------------------------------------------------------------------------

private sealed interface UpdateUiState {
    data object Checking : UpdateUiState
    data class Available(val info: UpdateInfo) : UpdateUiState
    /** [info] null = nothing published yet (both channels 404). */
    data class UpToDate(val info: UpdateInfo?) : UpdateUiState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateUiState
    /**
     * Downloaded, but signed with a different key than the installed
     * app (production vs CI channel) — Android cannot install it over
     * the current build, so the installer is never launched.
     */
    data class CertMismatch(val info: UpdateInfo) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateSheet(
    initialInfo: UpdateInfo? = null,
    onDismiss: () -> Unit,
    /** The cached offer turned out stale (already installed). */
    onStaleOffer: () -> Unit = {},
    /** Installer launched: parent clears the pill, re-checks on resume. */
    onInstallLaunched: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    // Stale-offer guard: never present a cached offer without
    // re-running isNewer against the installed build. A pill fetched
    // before an install (same version now installed) opens as
    // "up to date" and clears itself instead of offering itself again.
    val initialIsFresh = initialInfo != null && Updater.isNewer(
        initialInfo,
        BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE,
    )
    var state by remember {
        mutableStateOf<UpdateUiState>(
            when {
                initialInfo == null -> UpdateUiState.Checking
                initialIsFresh -> UpdateUiState.Available(initialInfo)
                else -> UpdateUiState.UpToDate(initialInfo)
            },
        )
    }
    var retryKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        if (initialInfo != null && !initialIsFresh) onStaleOffer()
    }
    LaunchedEffect(retryKey) {
        if (retryKey == 0 && initialInfo != null) {
            // Shown instantly from cache; silently re-validate against
            // the channels and swap in fresher data (or clear a stale
            // offer) — but never yank the sheet from under a download.
            if (initialIsFresh) {
                try {
                    val fresh = Updater.checkLatest()
                    if (state is UpdateUiState.Available) {
                        when {
                            fresh == null -> Unit // keep cached offer
                            Updater.isNewer(
                                fresh,
                                BuildConfig.VERSION_NAME,
                                BuildConfig.VERSION_CODE,
                            ) -> state = UpdateUiState.Available(fresh)
                            else -> {
                                state = UpdateUiState.UpToDate(fresh)
                                onStaleOffer()
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Offline re-validation failure keeps the cached offer.
                }
            }
            return@LaunchedEffect
        }
        state = UpdateUiState.Checking
        state = try {
            val info = Updater.checkLatest()
            when {
                info == null -> UpdateUiState.UpToDate(null)
                Updater.isNewer(
                    info, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                ) -> UpdateUiState.Available(info)
                else -> {
                    onStaleOffer()
                    UpdateUiState.UpToDate(info)
                }
            }
        } catch (e: Exception) {
            UpdateUiState.Error(e.message ?: "Could not check for updates")
        }
    }

    // Scrollable sheet with sticky footer (v0.8.11): previously the
    // whole sheet was one non-scrolling Column, so a long What's New
    // list pushed Allow installs / Download & Install / Later below
    // the screen with no way to reach them (owner screenshot). Now
    // header + chips + What's New scroll in the middle, the action
    // footer is always visible, and the sheet is capped at 92% of
    // the screen height so small screens / large font scales work.
    val sheetMaxHeight = (LocalConfiguration.current.screenHeightDp * 0.92f).dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(
            topStart = LocalPresetPersonality.current.cardRadius(32.dp),
            topEnd = LocalPresetPersonality.current.cardRadius(32.dp),
        ),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = sheetMaxHeight),
        ) {
            Box(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    AnimatedContent(
                        targetState = state,
                        transitionSpec = {
                            (fadeIn(effectsSpring()) +
                                slideInVertically(expressiveSpring()) { it / 10 } +
                                scaleIn(expressiveSpring(), initialScale = 0.98f))
                                .togetherWith(fadeOut(effectsSpring()))
                        },
                        // Key by state type: Downloading ticks must not
                        // re-run the entrance transition on every percent.
                        contentKey = { it::class },
                        label = "updateSheetState",
                    ) { current ->
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            when (current) {
                                is UpdateUiState.Checking -> {
                                    UpdateHero(
                                        title = "Checking for updates",
                                        subtitle = "Installed version " +
                                            BuildConfig.VERSION_NAME,
                                        pills = listOf(
                                            NitrogenIcons.Update to
                                                "v${BuildConfig.VERSION_NAME}",
                                            NitrogenIcons.Refresh to
                                                "Both channels",
                                        ),
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        MorphingLoadingIndicator(size = 46.dp)
                                        NitrogenText(
                                            "Asking both update channels…",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = colors.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                is UpdateUiState.UpToDate -> {
                                    UpdateHero(
                                        title = "You're up to date",
                                        subtitle = "Installed version " +
                                            BuildConfig.VERSION_NAME,
                                        badgeIcon = NitrogenIcons.CheckCircle,
                                        pills = listOf(
                                            NitrogenIcons.Check to
                                                "v${BuildConfig.VERSION_NAME}",
                                            NitrogenIcons.Shield to
                                                "Latest build",
                                        ),
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        modifier = Modifier.appear(1),
                                    ) {
                                        IconBadge(
                                            NitrogenIcons.CheckCircle,
                                            size = 44.dp,
                                        )
                                        NitrogenText(
                                            if (current.info == null) {
                                                "No updates published yet — this is " +
                                                    "the latest build."
                                            } else {
                                                "Latest release is " +
                                                    "${current.info.tagName}. " +
                                                    "Nothing newer to install."
                                            },
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = colors.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                is UpdateUiState.Error -> {
                                    UpdateHero(
                                        title = "Update check failed",
                                        subtitle = "Installed version " +
                                            BuildConfig.VERSION_NAME,
                                        badgeIcon = NitrogenIcons.Error,
                                        pills = listOf(
                                            NitrogenIcons.Update to
                                                "v${BuildConfig.VERSION_NAME}",
                                        ),
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        IconBadge(
                                            NitrogenIcons.Error,
                                            size = 44.dp,
                                            container = colors.errorContainer,
                                            content = colors.onErrorContainer,
                                            accent = colors.error,
                                        )
                                        NitrogenText(
                                            current.message,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = colors.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                is UpdateUiState.Available -> {
                                    UpdateDetails(current.info)
                                    if (current.info.asset == null) {
                                        NitrogenText(
                                            "No installable APK for this device " +
                                                "in this release.",
                                            color = colors.error,
                                            style = MaterialTheme.typography.bodyLarge,
                                        )
                                    } else if (!Updater.canInstall(context)) {
                                        Row(
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                            horizontalArrangement =
                                                Arrangement.spacedBy(14.dp),
                                        ) {
                                            IconBadge(
                                                NitrogenIcons.Shield,
                                                size = 44.dp,
                                            )
                                            NitrogenText(
                                                "Allow Nitrogen Tunnel to install " +
                                                    "apps, then come back and tap " +
                                                    "Download & Install.",
                                                style = MaterialTheme.typography
                                                    .bodyMedium,
                                                color = colors.onSurfaceVariant,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                                is UpdateUiState.Downloading -> {
                                    UpdateDetails(current.info)
                                    DownloadProgressExpressive(
                                        progress = current.progress,
                                        sizeBytes = current.info.asset?.sizeBytes ?: 0L,
                                        version = current.info.version,
                                    )
                                }
                                is UpdateUiState.CertMismatch -> {
                                    UpdateDetails(current.info)
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        IconBadge(
                                            NitrogenIcons.Error,
                                            size = 44.dp,
                                            container = colors.errorContainer,
                                            content = colors.onErrorContainer,
                                            accent = colors.error,
                                        )
                                        NitrogenText(
                                            "This build is signed with a different " +
                                                "key than the app on your phone " +
                                                "(production vs CI channel), so " +
                                                "Android cannot install it as an " +
                                                "update. Uninstall the current app " +
                                                "first, then install this build — " +
                                                "or wait for an update on your " +
                                                "installed channel.",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = colors.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // Sticky footer: actions stay reachable however long the
            // What's New list is. Checking/Downloading have no footer
            // (progress lives in the scroll area above).
            val current = state
            if (current !is UpdateUiState.Checking &&
                current !is UpdateUiState.Downloading
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(top = 12.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (current) {
                        is UpdateUiState.UpToDate -> PillButton(
                            text = "Done",
                            icon = NitrogenIcons.Check,
                            height = 56.dp,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onDismiss,
                        )
                        is UpdateUiState.Error -> Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PillButton(
                                text = "Close",
                                kind = PillKind.Outlined,
                                modifier = Modifier.weight(1f),
                                onClick = onDismiss,
                            )
                            PillButton(
                                text = "Retry",
                                icon = NitrogenIcons.Refresh,
                                modifier = Modifier.weight(1f),
                                onClick = { retryKey += 1 },
                            )
                        }
                        is UpdateUiState.Available -> {
                            val asset = current.info.asset
                            if (asset != null && !Updater.canInstall(context)) {
                                PillButton(
                                    text = "Allow installs",
                                    icon = NitrogenIcons.Shield,
                                    kind = PillKind.Tonal,
                                    height = 54.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        Updater.openInstallPermissionSettings(
                                            context,
                                        )
                                    },
                                )
                            }
                            PillButton(
                                text = "Download & Install",
                                icon = NitrogenIcons.Download,
                                height = 58.dp,
                                enabled = asset != null,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (asset == null) return@PillButton
                                    scope.launch {
                                        state = UpdateUiState.Downloading(
                                            current.info,
                                            0f,
                                        )
                                        try {
                                            val apk = Updater.download(
                                                context,
                                                asset,
                                            ) { progress ->
                                                state =
                                                    UpdateUiState.Downloading(
                                                        current.info,
                                                        progress,
                                                    )
                                            }
                                            // Complete beat: cookie
                                            // indicator morphs download
                                            // icon -> check at 100%.
                                            state = UpdateUiState.Downloading(
                                                current.info, 1f,
                                            )
                                            delay(750)
                                            if (Updater.signingCertMatches(
                                                    context,
                                                    apk,
                                                ) == false
                                            ) {
                                                AppLog.add(
                                                    "update",
                                                    "Downloaded " +
                                                        "v${current.info.version} " +
                                                        "(${current.info.channel} " +
                                                        "channel) but its " +
                                                        "signing key differs " +
                                                        "from the installed " +
                                                        "app; not launching " +
                                                        "installer",
                                                )
                                                state = UpdateUiState
                                                    .CertMismatch(current.info)
                                            } else {
                                                AppLog.add(
                                                    "update",
                                                    "Downloaded " +
                                                        "v${current.info.version}, " +
                                                        "opening installer",
                                                )
                                                Updater.install(context, apk)
                                                onInstallLaunched()
                                                onDismiss()
                                            }
                                        } catch (e: Exception) {
                                            state = UpdateUiState.Error(
                                                e.message
                                                    ?: "Download failed",
                                            )
                                        }
                                    }
                                },
                            )
                            PillButton(
                                text = "Later",
                                kind = PillKind.Outlined,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = onDismiss,
                            )
                        }
                        is UpdateUiState.CertMismatch -> PillButton(
                            text = "Close",
                            height = 56.dp,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onDismiss,
                        )
                        else -> Unit
                    }
                }
            } else {
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

/**
 * M3 Expressive download progress (v0.8.14): cookie shape-morph
 * indicator (rotating scalloped blob, download icon morphs to a
 * check at 100%), spring-animated percent, and a wave progress
 * bar whose filled edge ripples while downloading and settles
 * flat on completion. Indeterminate (progress < 0) shows the
 * cookie + travelling wave without a percent.
 */
@Composable
private fun DownloadProgressExpressive(
    progress: Float,
    sizeBytes: Long,
    version: String,
) {
    val colors = MaterialTheme.colorScheme
    val known = progress >= 0f
    val complete = known && progress >= 1f
    val animatedProgress by animateFloatAsState(
        targetValue = if (known) progress.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(
            dampingRatio = 0.85f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "downloadProgressSpring",
    )
    val transition = rememberInfiniteTransition(label = "downloadMotion")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "downloadCookieRotation",
    )
    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "downloadWavePhase",
    )
    val cookieScale by animateFloatAsState(
        targetValue = if (complete) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "downloadCookieScale",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            Modifier.size(64.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(64.dp)
                    .graphicsLayer {
                        rotationZ = if (complete) 0f else rotation
                        scaleX = cookieScale
                        scaleY = cookieScale
                    }
                    .background(
                        if (complete) colors.primary else colors.primaryContainer,
                        CookieShape,
                    ),
            )
            AnimatedContent(
                targetState = complete,
                transitionSpec = {
                    (scaleIn(
                        spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
                        initialScale = 0.4f,
                    ) + fadeIn(effectsSpring()))
                        .togetherWith(
                            scaleOut(effectsSpring(), targetScale = 0.4f) +
                                fadeOut(effectsSpring()),
                        )
                },
                label = "downloadIconMorph",
            ) { done ->
                Icon(
                    if (done) NitrogenIcons.Check else NitrogenIcons.Download,
                    contentDescription = if (done) "Download complete" else "Downloading",
                    tint = if (done) {
                        colors.onPrimary
                    } else {
                        colors.onPrimaryContainer
                    },
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.fillMaxWidth(),
            ) {
                AnimatedContent(
                    targetState = when {
                        complete -> "Done"
                        known -> "${(animatedProgress * 100).toInt()}%"
                        else -> "Downloading"
                    },
                    transitionSpec = {
                        (fadeIn(effectsSpring()) +
                            slideInVertically(expressiveSpring()) { it / 3 })
                            .togetherWith(fadeOut(effectsSpring()))
                    },
                    label = "downloadPercent",
                    modifier = Modifier.weight(1f),
                ) { text ->
                    NitrogenText(
                        text,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                NitrogenText(
                    if (sizeBytes > 0 && known) {
                        "%.1f of %.1f MB".format(
                            animatedProgress * sizeBytes / 1024.0 / 1024.0,
                            sizeBytes / 1024.0 / 1024.0,
                        )
                    } else {
                        "Keep the app open"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            WaveProgressBar(
                progress = if (known) animatedProgress else -1f,
                wavePhase = wavePhase,
                complete = complete,
            )
        }
    }
    NitrogenText(
        if (complete) {
            "Download complete — opening the installer…"
        } else {
            "Downloading v$version — the installer opens " +
                "automatically when it finishes."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onSurfaceVariant,
    )
}

/** Wave-edged progress bar: rippling fill while active, flat when done. */
@Composable
private fun WaveProgressBar(
    progress: Float,
    wavePhase: Float,
    complete: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val track = colors.surfaceContainerHighest
    val fill = colors.primary
    val fillEnd = colors.tertiary
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(16.dp),
    ) {
        val radius = size.height / 2f
        // Track
        drawRoundRect(
            color = track,
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
        )
        val fraction = if (progress < 0f) {
            // Indeterminate: travelling wave segment.
            0.35f
        } else {
            progress.coerceIn(0f, 1f)
        }
        if (fraction <= 0f) return@Canvas
        val startX = if (progress < 0f) {
            ((wavePhase / (2 * Math.PI).toFloat()) * 1.4f - 0.2f) * size.width
        } else {
            0f
        }
        val endX = (startX + fraction * size.width).coerceAtMost(size.width)
        val amplitude = if (complete) 0f else size.height * 0.16f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(startX.coerceAtLeast(0f), radius)
            val steps = 48
            for (i in 0..steps) {
                val x = startX + (endX - startX) * i / steps
                val wave = kotlin.math.sin(
                    wavePhase + x / size.width * (4 * Math.PI).toFloat(),
                ) * amplitude
                lineTo(x.coerceIn(0f, size.width), radius + wave)
            }
            lineTo(endX, size.height)
            lineTo(startX.coerceAtLeast(0f), size.height)
            close()
        }
        clipPath(
            androidx.compose.ui.graphics.Path().apply {
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = 0f, top = 0f,
                        right = size.width, bottom = size.height,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                            radius, radius,
                        ),
                    ),
                )
            },
        ) {
            drawPath(
                path = path,
                brush = Brush.horizontalGradient(
                    colors = listOf(fill, fillEnd),
                    startX = 0f,
                    endX = size.width,
                ),
            )
            // Bright leading edge dot while downloading.
            if (!complete && progress >= 0f) {
                drawCircle(
                    color = fillEnd,
                    radius = radius * 0.55f,
                    center = Offset(endX, radius),
                )
            }
        }
    }
}

/** Gradient hero for the updater sheet: logo, title, version line. */
/**
 * Premium updater hero (v0.8.15): personality gradient + pattern,
 * assembling logo, expressive update badge that springs/morphs in,
 * and fact pills under the title. Used by every sheet state
 * (checking / up-to-date / available / error) so manual check
 * feels like the same premium surface, not a plain dialog.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateHero(
    title: String,
    subtitle: String,
    badgeIcon: ImageVector = NitrogenIcons.Update,
    pills: List<Pair<ImageVector, String>> = emptyList(),
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val badgeScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.4f,
        animationSpec = spring(
            dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow,
        ),
        label = "updateBadgePop",
    )
    val badgeRotation by animateFloatAsState(
        targetValue = if (entered) 0f else -28f,
        animationSpec = expressiveSpring(),
        label = "updateBadgeTilt",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .appear(0)
            .clip(personality.heroShape())
            .background(heroBrush(active = true))
            .border(
                1.dp, colors.outline.copy(alpha = 0.30f),
                personality.heroShape(),
            ),
    ) {
        HeroPatternOverlay()
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NitrogenLogoPremium(56.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = heroForeground(),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NitrogenText(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = heroForeground().copy(alpha = 0.85f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                // Expressive badge: personality shape, primary disc,
                // spring pop + tilt-in.
                Box(
                    Modifier
                        .size(52.dp)
                        .graphicsLayer {
                            scaleX = badgeScale
                            scaleY = badgeScale
                            rotationZ = badgeRotation
                        }
                        .clip(personality.nav())
                        .background(heroForeground().copy(alpha = 0.18f))
                        .border(
                            1.dp,
                            heroForeground().copy(alpha = 0.25f),
                            personality.nav(),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        badgeIcon,
                        contentDescription = null,
                        tint = heroForeground(),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            if (pills.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pills.forEachIndexed { index, (icon, text) ->
                        MetaChip(icon, text, index = index)
                    }
                }
            }
        }
    }
}

/** Manifest icon name -> glyph. Unknown names fall back to sparkles. */
private fun whatsNewIcon(name: String): ImageVector = when (name.lowercase()) {
    "speed" -> NitrogenIcons.Speed
    "shield" -> NitrogenIcons.Shield
    "palette" -> NitrogenIcons.Palette
    "bug" -> NitrogenIcons.Bug
    "update" -> NitrogenIcons.Update
    "split" -> NitrogenIcons.Split
    "lock" -> NitrogenIcons.Lock
    "logs" -> NitrogenIcons.Logs
    else -> NitrogenIcons.Sparkles // "sparkles" + unknown
}

/**
 * Notes fallback for older manifests without a whatsNew array: split
 * the plain notes into icon rows (bullet/line/sentence split, keyword
 * icon, "Title — body" / "Title: body" split when present).
 */
private fun whatsNewFromNotes(notes: String): List<WhatsNewItem> {
    val lines = notes.lines()
        .map { it.trim().trimStart('-', '•', '*', ' ').trim() }
        .filter { it.length > 3 }
    val chunks = if (lines.size >= 2) {
        lines
    } else {
        notes.split(Regex("(?<=[.!])\\s+"))
            .map { it.trim() }
            .filter { it.length > 3 }
    }
    return chunks.take(6).map { chunk ->
        val lower = chunk.lowercase()
        val icon = when {
            "speed" in lower || "faster" in lower || "fast" in lower -> "speed"
            "fix" in lower || "bug" in lower -> "bug"
            "ui" in lower || "design" in lower || "material" in lower ||
                "animation" in lower || "motion" in lower -> "palette"
            "lock" in lower || "password" in lower -> "lock"
            "log" in lower -> "logs"
            "split" in lower || "arm" in lower -> "split"
            "security" in lower || "shield" in lower ||
                "dnssec" in lower -> "shield"
            "update" in lower || "install" in lower -> "update"
            else -> "sparkles"
        }
        val splitAt = listOf(" — ", " – ", ": ")
            .map { chunk.indexOf(it) }
            .firstOrNull { it in 4..60 }
        if (splitAt != null) {
            val sepLen = if (chunk[splitAt] == ':') 2 else 3
            WhatsNewItem(
                icon = icon,
                title = chunk.substring(0, splitAt).trim(),
                body = chunk.substring(splitAt + sepLen).trim()
                    .replaceFirstChar { it.uppercase() },
            )
        } else {
            WhatsNewItem(icon = icon, title = chunk, body = "")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateDetails(info: UpdateInfo) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        UpdateHero(
            title = info.releaseName.ifBlank {
                "Nitrogen Tunnel ${info.version}"
            },
            subtitle = "New version ${info.version} · installed " +
                BuildConfig.VERSION_NAME,
        )
        // Fact chips instead of one long wrapping metadata line.
        // FlowRow wraps to a second line instead of scrolling, so a
        // chip can never sit clipped at the sheet edge (v0.8.11).
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            MetaChip(
                NitrogenIcons.Update,
                "v${info.version}",
                index = 0,
            )
            MetaChip(
                NitrogenIcons.Refresh,
                if (info.channel == Updater.CHANNEL_CI) {
                    "CI channel"
                } else {
                    "Production"
                },
                index = 1,
            )
            info.asset?.let { asset ->
                if (asset.abi.isNotBlank()) {
                    MetaChip(NitrogenIcons.Bolt, asset.abi, index = 2)
                }
                if (asset.sizeBytes > 0) {
                    MetaChip(
                        NitrogenIcons.Download,
                        "%.1f MB".format(asset.sizeBytes / 1024.0 / 1024.0),
                        index = 3,
                    )
                }
            }
        }
        // What's New: manifest items when published, notes-derived
        // rows otherwise. Never a raw text wall.
        val items = info.whatsNew.ifEmpty { whatsNewFromNotes(info.notes) }
        if (items.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        NitrogenIcons.Sparkles,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    NitrogenText(
                        "What's new",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                Spacer(Modifier.height(6.dp))
                items.forEachIndexed { index, item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .appear(index)
                            .clip(RoundedCornerShape(20.dp))
                            .background(colors.surfaceContainer)
                            .border(
                                1.dp,
                                colors.outline.copy(alpha = 0.3f),
                                RoundedCornerShape(20.dp),
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        IconBadge(whatsNewIcon(item.icon), size = 42.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            NitrogenText(
                                item.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.body.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                NitrogenText(
                                    item.body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (index < items.lastIndex) {
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}
