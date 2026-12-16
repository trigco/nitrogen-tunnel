package com.trigco.nitrogen.ui.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ColorScheme
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trigco.nitrogen.R

/**
 * Brand palette, seeded from the Shield N logo (emerald/teal on charcoal). The M3 schemes below are
 * tonal derivations of these hues (primary = Teal/Emerald family,
 * secondary = desaturated sage-teal, tertiary = deep cyan-teal), and
 * the hero / logo gradient uses the raw values.
 *
 * Schemes are real HCT tonal palettes (material-color-utilities,
 * computed offline, tones baked in below):
 *   primary   H161 C44 (seed emerald #00A86B = H160.9 C56.7 T60.8,
 *             chroma capped so tone-90 containers don't go neon)
 *   secondary H178 C22 (sage-teal), tertiary H202 C34 (cyan-teal —
 *             container variety, not all mint), neutral H161 C7,
 *             neutral-variant H161 C13, error H25 C84.
 * Standard M3 tone mapping (light primary T40 / container T90 /
 * on-container T30; dark T80 / T30 / T90; surface containers
 * lowest→highest T100/96/94/92/90 light, T4/10/12/17/22 dark).
 * Every text/icon pair verified WCAG AA programmatically (worst
 * text pair 5.80:1 light, 9.55:1 dark; outline 4.26/5.85:1).
 *
 * Dynamic (wallpaper) color is ON by default on Android 12+
 * (API 31+); older Android uses the brand scheme. A persisted
 * Settings choice always overrides the default. When on, the
 * dynamic scheme is harmonized toward the brand seed
 * (hue shifted 35% toward H161) so wallpaper surfaces never fight
 * the Shield N hero/logo the way raw dynamic color did.
 */
object NitrogenBrand {
    val DeepTeal = Color(0xFF04332C)
    val Teal = Color(0xFF006B5E)
    val Emerald = Color(0xFF00A86B)
    val Mint = Color(0xFF3ED6A5)
    val Glow = Color(0xFF8FF0CE)
    /** Bright mark tones: the connect-disc logo must never wash out. */
    val MarkEmerald = Color(0xFF00E07A)
    val MarkCyan = Color(0xFF2FE0D0)
}

private val NitrogenDark = darkColorScheme(
    primary = Color(0xFF7FD9A6),
    onPrimary = Color(0xFF003921),
    primaryContainer = Color(0xFF005232),
    onPrimaryContainer = Color(0xFF9BF5C0),
    secondary = Color(0xFFA6CFC2),
    onSecondary = Color(0xFF0E372E),
    secondaryContainer = Color(0xFF274E44),
    onSecondaryContainer = Color(0xFFC2EBDE),
    tertiary = Color(0xFF86D3D8),
    onTertiary = Color(0xFF003739),
    tertiaryContainer = Color(0xFF004F53),
    onTertiaryContainer = Color(0xFFA2F0F4),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0E1510),
    onBackground = Color(0xFFDDE4DD),
    surface = Color(0xFF0E1510),
    onSurface = Color(0xFFDDE4DD),
    surfaceVariant = Color(0xFF3B4A40),
    onSurfaceVariant = Color(0xFFB9CBBD),
    surfaceContainerLowest = Color(0xFF09100B),
    surfaceContainerLow = Color(0xFF161D19),
    surfaceContainer = Color(0xFF1A211C),
    surfaceContainerHigh = Color(0xFF252C27),
    surfaceContainerHighest = Color(0xFF303631),
    surfaceDim = Color(0xFF0E1510),
    surfaceBright = Color(0xFF343B36),
    surfaceTint = Color(0xFF7FD9A6),
    outline = Color(0xFF849588),
    outlineVariant = Color(0xFF3B4A40),
    inverseSurface = Color(0xFFDDE4DD),
    inverseOnSurface = Color(0xFF2B322D),
    inversePrimary = Color(0xFF006D44),
    scrim = Color(0xFF000000),
)

private val NitrogenLight = lightColorScheme(
    primary = Color(0xFF006D44),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9BF5C0),
    onPrimaryContainer = Color(0xFF005232),
    secondary = Color(0xFF3F665B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC2EBDE),
    onSecondaryContainer = Color(0xFF274E44),
    tertiary = Color(0xFF07696E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFA2F0F4),
    onTertiaryContainer = Color(0xFF004F53),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF4FBF3),
    onBackground = Color(0xFF161D19),
    surface = Color(0xFFF4FBF3),
    onSurface = Color(0xFF161D19),
    surfaceVariant = Color(0xFFD5E7D8),
    onSurfaceVariant = Color(0xFF3B4A40),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF5EE),
    surfaceContainer = Color(0xFFE9F0E8),
    surfaceContainerHigh = Color(0xFFE3EAE2),
    surfaceContainerHighest = Color(0xFFDDE4DD),
    surfaceDim = Color(0xFFD5DCD4),
    surfaceBright = Color(0xFFF4FBF3),
    surfaceTint = Color(0xFF006D44),
    outline = Color(0xFF6A7B6F),
    outlineVariant = Color(0xFFB9CBBD),
    inverseSurface = Color(0xFF2B322D),
    inverseOnSurface = Color(0xFFECF3EB),
    inversePrimary = Color(0xFF7FD9A6),
    scrim = Color(0xFF000000),
)

/**
 * Bundled Baloo Da 2 (OFL), Bengali-block subset — used only for
 * Bangla runs inside profile notes; everything else keeps
 * [NitrogenFontFamily] / Google Sans fallback.
 */
val BalooDa2FontFamily = FontFamily(
    Font(R.font.baloo_da_2_regular, FontWeight.Normal),
    Font(R.font.baloo_da_2_bold, FontWeight.Bold),
)

/** Bundled Plus Jakarta Sans (OFL) — the app's typeface everywhere. */
val NitrogenFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans_extrabold, FontWeight.ExtraBold),
)

private fun textStyle(
    size: Double,
    lineHeight: Double,
    weight: FontWeight,
    letterSpacing: Double = 0.0,
) = TextStyle(
    fontFamily = NitrogenFontFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
)

private val NitrogenTypography = Typography(
    displayLarge = textStyle(57.0, 64.0, FontWeight.ExtraBold, -0.25),
    displayMedium = textStyle(45.0, 52.0, FontWeight.ExtraBold),
    displaySmall = textStyle(36.0, 44.0, FontWeight.Bold),
    headlineLarge = textStyle(32.0, 40.0, FontWeight.Bold),
    headlineMedium = textStyle(28.0, 36.0, FontWeight.Bold),
    headlineSmall = textStyle(24.0, 32.0, FontWeight.Bold),
    titleLarge = textStyle(22.0, 28.0, FontWeight.ExtraBold),
    titleMedium = textStyle(16.0, 24.0, FontWeight.SemiBold, 0.15),
    titleSmall = textStyle(14.0, 20.0, FontWeight.SemiBold, 0.1),
    bodyLarge = textStyle(16.0, 24.0, FontWeight.Normal, 0.5),
    bodyMedium = textStyle(14.0, 20.0, FontWeight.Normal, 0.25),
    bodySmall = textStyle(12.0, 16.0, FontWeight.Normal, 0.4),
    labelLarge = textStyle(15.0, 20.0, FontWeight.ExtraBold, 0.1),
    labelMedium = textStyle(12.0, 16.0, FontWeight.SemiBold, 0.5),
    labelSmall = textStyle(11.0, 16.0, FontWeight.SemiBold, 0.5),
)

/** Full-radius pill for buttons, chips and status pills (M3 default
 *  button/chip shape). One token so every pill matches. */
val NitrogenPillShape = RoundedCornerShape(percent = 50)

/**
 * M3 shape scale, one radius per role, used consistently everywhere:
 * extraSmall 8 (badges) · small 12 (icon containers, inner rows) ·
 * medium 16 (text fields, pipe rows) · large 24 (cards, tiles) ·
 * extraLarge 32 (hero, bottom sheets) · pill (buttons, chips).
 */
/** Typography emphasis follows the preset personality (v0.8.15). */
private fun typographyFor(personality: PresetPersonality): Typography {
    val h = personality.headlineWeight
    val l = personality.labelWeight
    val t = personality.headlineTracking
    return Typography(
        displayLarge = textStyle(57.0, 64.0, h, -0.25 + t),
        displayMedium = textStyle(45.0, 52.0, h, t.toDouble()),
        displaySmall = textStyle(36.0, 44.0, h, t.toDouble()),
        headlineLarge = textStyle(32.0, 40.0, h, t.toDouble()),
        headlineMedium = textStyle(28.0, 36.0, h, t.toDouble()),
        headlineSmall = textStyle(24.0, 32.0, h, t.toDouble()),
        titleLarge = textStyle(22.0, 28.0, h),
        titleMedium = textStyle(16.0, 24.0, l, 0.15),
        titleSmall = textStyle(14.0, 20.0, l, 0.1),
        bodyLarge = textStyle(16.0, 24.0, FontWeight.Normal, 0.5),
        bodyMedium = textStyle(14.0, 20.0, FontWeight.Normal, 0.25),
        bodySmall = textStyle(12.0, 16.0, FontWeight.Normal, 0.4),
        labelLarge = textStyle(15.0, 20.0, l, 0.1),
        labelMedium = textStyle(12.0, 16.0, l, 0.5),
        labelSmall = textStyle(11.0, 16.0, l, 0.5),
    )
}

private fun shapesFor(radiusScale: Float) = Shapes(
    extraSmall = RoundedCornerShape(10.dp * radiusScale),
    small = RoundedCornerShape(14.dp * radiusScale),
    medium = RoundedCornerShape(18.dp * radiusScale),
    large = RoundedCornerShape(26.dp * radiusScale),
    extraLarge = RoundedCornerShape(32.dp * radiusScale),
)

private val NitrogenShapes = Shapes(
    // M3 Expressive-leaning scale: rounder cards/tiles/sheets, pill
    // buttons/chips via NitrogenPillShape.
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Appearance choice from Settings: follow system, or force. */
enum class ThemeMode { System, Light, Dark }

/**
 * Appearance persistence in the app's existing `nitrogen_ui`
 * SharedPreferences (same file the battery-prompt flag uses).
 * Synchronous so MainActivity can apply the saved theme on the
 * first frame — no light/dark flash. Profile data stays in
 * DataStore (ProfileStore); appearance is UI-only state.
 */
object ThemePrefs {
    private const val PREFS = "nitrogen_ui"
    private const val KEY_MODE = "theme_mode"
    private const val KEY_DYNAMIC = "dynamic_color"
    private const val KEY_PRESET = "color_preset"

    fun loadMode(context: Context): ThemeMode {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, null)
        // Default appearance is Dark (owner direction v0.8.17):
        // only an explicitly persisted Settings choice overrides it.
        return ThemeMode.entries.firstOrNull { it.name == raw }
            ?: ThemeMode.Dark
    }

    /**
     * Dynamic color defaults ON where the platform supports it
     * (API 31+). Only an explicitly persisted Settings choice
     * overrides that default; a missing key means "never chosen",
     * not "off". Read synchronously in MainActivity before the
     * first frame, so there is no brand->dynamic flash.
     */
    fun loadDynamic(context: Context): Boolean {
        val prefs = context.getSharedPreferences(
            PREFS, Context.MODE_PRIVATE,
        )
        return if (prefs.contains(KEY_DYNAMIC)) {
            prefs.getBoolean(KEY_DYNAMIC, false)
        } else {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        }
    }

    fun save(context: Context, mode: ThemeMode, dynamicColor: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.name)
            .putBoolean(KEY_DYNAMIC, dynamicColor)
            .apply()
    }

    /**
     * Color preset choice. Migration: no preset key yet -> the old
     * dynamic-color boolean decides (on = Dynamic wallpaper, off =
     * Nitrogen Emerald brand), preserving the v0.8.10 default
     * (dynamic on Android 12+).
     */
    fun loadPreset(context: Context): ColorPreset {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PRESET, null)
        return ColorPreset.entries.firstOrNull { it.name == raw }
            ?: if (loadDynamic(context)) {
                ColorPreset.Dynamic
            } else {
                ColorPreset.NitrogenEmerald
            }
    }

    fun savePreset(context: Context, preset: ColorPreset) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRESET, preset.name)
            .putBoolean(KEY_DYNAMIC, preset == ColorPreset.Dynamic)
            .apply()
    }
}

/** Brand seed hue (HCT H161, emerald) dynamic color harmonizes to. */
private const val BRAND_HUE = 161f

/**
 * M3 color harmonization: shift a color's hue 35% of the shortest
 * arc toward the brand seed hue, keeping its lightness/saturation
 * (and therefore its contrast role). Applied to the dynamic
 * scheme's primary/secondary/tertiary families so wallpaper color
 * sits next to the teal Shield N hero instead of clashing with it.
 */
private fun Color.harmonizedToBrand(): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    if (hsv[1] < 0.04f) return this // near-neutral: leave alone
    var delta = BRAND_HUE - hsv[0]
    if (delta > 180f) delta -= 360f
    if (delta < -180f) delta += 360f
    hsv[0] = (hsv[0] + delta * 0.35f + 360f) % 360f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

private fun ColorScheme.harmonizedToBrand(): ColorScheme = copy(
    primary = primary.harmonizedToBrand(),
    onPrimary = onPrimary.harmonizedToBrand(),
    primaryContainer = primaryContainer.harmonizedToBrand(),
    onPrimaryContainer = onPrimaryContainer.harmonizedToBrand(),
    secondary = secondary.harmonizedToBrand(),
    onSecondary = onSecondary.harmonizedToBrand(),
    secondaryContainer = secondaryContainer.harmonizedToBrand(),
    onSecondaryContainer = onSecondaryContainer.harmonizedToBrand(),
    tertiary = tertiary.harmonizedToBrand(),
    onTertiary = onTertiary.harmonizedToBrand(),
    tertiaryContainer = tertiaryContainer.harmonizedToBrand(),
    onTertiaryContainer = onTertiaryContainer.harmonizedToBrand(),
    inversePrimary = inversePrimary.harmonizedToBrand(),
    surfaceTint = surfaceTint.harmonizedToBrand(),
)

/**
 * Whole-scheme color morph: every role animates to the new preset
 * on a soft spring, so picking a preset sweeps the entire app
 * (hero, chips, nav, sheets, snackbars) through the new palette
 * instead of snapping. First composition starts at the target
 * (animateColorAsState initial = target), so no launch animation.
 */
@Composable
private fun ColorScheme.animated(): ColorScheme {
    val spec = spring<Color>(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessLow,
    )
    @Composable
    fun role(target: Color): Color =
        animateColorAsState(target, spec, label = "presetMorph").value
    return copy(
        primary = role(primary), onPrimary = role(onPrimary),
        primaryContainer = role(primaryContainer),
        onPrimaryContainer = role(onPrimaryContainer),
        secondary = role(secondary), onSecondary = role(onSecondary),
        secondaryContainer = role(secondaryContainer),
        onSecondaryContainer = role(onSecondaryContainer),
        tertiary = role(tertiary), onTertiary = role(onTertiary),
        tertiaryContainer = role(tertiaryContainer),
        onTertiaryContainer = role(onTertiaryContainer),
        error = role(error), onError = role(onError),
        errorContainer = role(errorContainer),
        onErrorContainer = role(onErrorContainer),
        background = role(background), onBackground = role(onBackground),
        surface = role(surface), onSurface = role(onSurface),
        surfaceVariant = role(surfaceVariant),
        onSurfaceVariant = role(onSurfaceVariant),
        surfaceContainerLowest = role(surfaceContainerLowest),
        surfaceContainerLow = role(surfaceContainerLow),
        surfaceContainer = role(surfaceContainer),
        surfaceContainerHigh = role(surfaceContainerHigh),
        surfaceContainerHighest = role(surfaceContainerHighest),
        surfaceDim = role(surfaceDim), surfaceBright = role(surfaceBright),
        surfaceTint = role(surfaceTint),
        outline = role(outline), outlineVariant = role(outlineVariant),
        inverseSurface = role(inverseSurface),
        inverseOnSurface = role(inverseOnSurface),
        inversePrimary = role(inversePrimary), scrim = role(scrim),
    )
}

@Composable
fun NitrogenTheme(
    mode: ThemeMode = ThemeMode.Dark,
    preset: ColorPreset = ColorPreset.Dynamic,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val context = LocalContext.current
    val targetScheme = presetScheme(preset, darkTheme) ?: when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            (if (darkTheme) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }).harmonizedToBrand()
        darkTheme -> NitrogenDark
        else -> NitrogenLight
    }
    val colorScheme = targetScheme.animated()
    // Personality morphs with the palette: card radii spring to the
    // new preset's scale while colors sweep (transition retained).
    val personality = personalityFor(preset)
    val radiusScale by animateFloatAsState(
        targetValue = personality.cardRadiusScale,
        animationSpec = spring(
            dampingRatio = 0.82f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "personalityRadius",
    )
    // Keep system-bar icons readable when the user forces Light/Dark
    // against the system setting (edge-to-edge draws behind them).
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !darkTheme
        controller.isAppearanceLightNavigationBars = !darkTheme
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = typographyFor(personality),
        shapes = shapesFor(radiusScale),
    ) {
        // Root cause of "custom font not applied": the typography
        // styles above carry Plus Jakarta Sans, but every Text()
        // without an explicit style (button/chip/nav labels, plain
        // Text("...") calls) falls back to LocalTextStyle, whose
        // default fontFamily is the system font. Providing a
        // LocalTextStyle with the brand family makes the WHOLE UI
        // use Plus Jakarta Sans, styled or not.
        CompositionLocalProvider(
            LocalPresetPersonality provides personality,
            LocalTextStyle provides TextStyle(
                fontFamily = NitrogenFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.5.sp,
            ),
            content = content,
        )
    }
}
