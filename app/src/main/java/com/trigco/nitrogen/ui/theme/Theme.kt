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
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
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
 * Expressive tone mapping (v0.8.22 audit): light containers sit at
 * L*82 with saturation boosted (capped, so emerald/teal don't go
 * neon) instead of the pale T90 wash; dark containers L*33.
 * Surface containers step >=3.1 L* apart (light 100/96/92.5/89/
 * 85.5, dark 3/9/13.5/19/25) so the hierarchy reads at a glance.
 * All 48 roles are set explicitly, including the 12 *Fixed roles
 * (previously unset, so they fell back to the M3 baseline purple).
 * Every on*/container/surface/inverse/fixed pair is script-verified
 * WCAG AA across brand + all 12 preset schemes, light and dark
 * (worst pair 4.77:1; outline >= 4.13:1).
 *
 * Dynamic (wallpaper) color is ON by default on Android 12+
 * (API 31+); older Android uses the brand scheme. A persisted
 * Settings choice always overrides the default. Raw OEM dynamic
 * color (notably vivo) arrives washed-out with near-white
 * containers and white onPrimary on a pale primary, so the dynamic
 * scheme is harmonized toward the brand seed (hue 12% toward
 * H161), saturation-boosted, given a re-derived surface hierarchy,
 * and contrast-enforced pair by pair (see vividExpressive) — no
 * white-on-light can survive it.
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
    primary = Color(0xFF74D9A0),
    onPrimary = Color(0xFF003921),
    primaryContainer = Color(0xFF0C593B),
    onPrimaryContainer = Color(0xFF9BF5C0),
    secondary = Color(0xFFA1CFC0),
    onSecondary = Color(0xFF0E372E),
    secondaryContainer = Color(0xFF27564A),
    onSecondaryContainer = Color(0xFFC2EBDE),
    tertiary = Color(0xFF7CD2D8),
    onTertiary = Color(0xFF003739),
    tertiaryContainer = Color(0xFF0D565A),
    onTertiaryContainer = Color(0xFFA2F0F4),
    error = Color(0xFFFFABA1),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF9B151F),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0A150D),
    onBackground = Color(0xFFDDE4DD),
    surface = Color(0xFF0A150D),
    onSurface = Color(0xFFDDE4DD),
    surfaceVariant = Color(0xFF384E40),
    onSurfaceVariant = Color(0xFFB9CBBD),
    surfaceContainerLowest = Color(0xFF080B09),
    surfaceContainerLow = Color(0xFF131C17),
    surfaceContainer = Color(0xFF1B251E),
    surfaceContainerHigh = Color(0xFF253129),
    surfaceContainerHighest = Color(0xFF343E35),
    surfaceDim = Color(0xFF0F1511),
    surfaceBright = Color(0xFF3F4440),
    surfaceTint = Color(0xFF74D9A0),
    outline = Color(0xFF849588),
    outlineVariant = Color(0xFF3B4A40),
    inverseSurface = Color(0xFFDDE4DD),
    inverseOnSurface = Color(0xFF2B322D),
    inversePrimary = Color(0xFF006D44),
    scrim = Color(0xFF000000),
    primaryFixed = Color(0xFF57E692),
    primaryFixedDim = Color(0xFF3BCD76),
    onPrimaryFixed = Color(0xFF023320),
    onPrimaryFixedVariant = Color(0xFF024B2F),
    secondaryFixed = Color(0xFF56E3B7),
    secondaryFixedDim = Color(0xFF3AC99C),
    onSecondaryFixed = Color(0xFF16302A),
    onSecondaryFixedVariant = Color(0xFF24483F),
    tertiaryFixed = Color(0xFF57DEE5),
    tertiaryFixedDim = Color(0xFF3BC4CC),
    onTertiaryFixed = Color(0xFF023133),
    onTertiaryFixedVariant = Color(0xFF02494C),
)

private val NitrogenLight = lightColorScheme(
    primary = Color(0xFF036C45),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF57E692),
    onPrimaryContainer = Color(0xFF005232),
    secondary = Color(0xFF376558),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF56E3B7),
    onSecondaryContainer = Color(0xFF274E44),
    tertiary = Color(0xFF03686D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF57DEE5),
    onTertiaryContainer = Color(0xFF004F53),
    error = Color(0xFFB80606),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFBCB4),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF1FBEF),
    onBackground = Color(0xFF161D19),
    surface = Color(0xFFF1FBEF),
    onSurface = Color(0xFF161D19),
    surfaceVariant = Color(0xFFC0DEC5),
    onSurfaceVariant = Color(0xFF3B4A40),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEBF7EA),
    surfaceContainer = Color(0xFFE0EEDE),
    surfaceContainerHigh = Color(0xFFD6E3D4),
    surfaceContainerHighest = Color(0xFFCBDACB),
    surfaceDim = Color(0xFFC2CFC0),
    surfaceBright = Color(0xFFF5FDF4),
    surfaceTint = Color(0xFF036C45),
    outline = Color(0xFF6A7B6F),
    outlineVariant = Color(0xFFB9CBBD),
    inverseSurface = Color(0xFF2B322D),
    inverseOnSurface = Color(0xFFECF3EB),
    inversePrimary = Color(0xFF7FD9A6),
    scrim = Color(0xFF000000),
    primaryFixed = Color(0xFF57E692),
    primaryFixedDim = Color(0xFF3BCD76),
    onPrimaryFixed = Color(0xFF023320),
    onPrimaryFixedVariant = Color(0xFF024B2F),
    secondaryFixed = Color(0xFF56E3B7),
    secondaryFixedDim = Color(0xFF3AC99C),
    onSecondaryFixed = Color(0xFF16302A),
    onSecondaryFixedVariant = Color(0xFF24483F),
    tertiaryFixed = Color(0xFF57DEE5),
    tertiaryFixedDim = Color(0xFF3BC4CC),
    onTertiaryFixed = Color(0xFF023133),
    onTertiaryFixedVariant = Color(0xFF02494C),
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
    displayLarge = textStyle(57.0, 64.0, FontWeight.ExtraBold, -0.5),
    displayMedium = textStyle(45.0, 52.0, FontWeight.ExtraBold),
    displaySmall = textStyle(36.0, 44.0, FontWeight.Bold),
    headlineLarge = textStyle(32.0, 40.0, FontWeight.Bold),
    headlineMedium = textStyle(28.0, 36.0, FontWeight.Bold),
    headlineSmall = textStyle(24.0, 32.0, FontWeight.Bold),
    titleLarge = textStyle(22.0, 28.0, FontWeight.ExtraBold),
    titleMedium = textStyle(16.0, 24.0, FontWeight.SemiBold, 0.15),
    titleSmall = textStyle(14.0, 20.0, FontWeight.SemiBold, 0.1),
    bodyLarge = textStyle(16.0, 24.0, FontWeight.Medium, 0.5),
    bodyMedium = textStyle(14.0, 20.0, FontWeight.Normal, 0.25),
    bodySmall = textStyle(12.0, 16.0, FontWeight.Medium, 0.4),
    labelLarge = textStyle(15.0, 20.0, FontWeight.ExtraBold, 0.1),
    labelMedium = textStyle(12.0, 16.0, FontWeight.Bold, 0.5),
    labelSmall = textStyle(11.0, 16.0, FontWeight.Bold, 0.5),
)

/** Full-radius pill for buttons, chips and status pills (M3 default
 *  button/chip shape). One token so every pill matches. */
val NitrogenPillShape = RoundedCornerShape(percent = 50)

/**
 * M3 Expressive shape scale, one radius per role:
 * extraSmall 10 (badges) · small 14 (icon containers, inner rows) ·
 * medium 18 (text fields, pipe rows) · large 28 (cards, tiles) ·
 * extraLarge 36 (hero, bottom sheets) · pill (buttons, chips).
 * Personality scales it within 0.7–1.25×.
 */
/** Typography emphasis follows the preset personality (v0.8.15). */
private fun typographyFor(personality: PresetPersonality): Typography {
    // Expressive floors: a personality may soften emphasis, never
    // below Bold — SemiBold display/label type read washed-out.
    val h = if (personality.headlineWeight.weight >= FontWeight.Bold.weight) {
        personality.headlineWeight
    } else {
        FontWeight.Bold
    }
    val l = if (personality.labelWeight.weight >= FontWeight.Bold.weight) {
        personality.labelWeight
    } else {
        FontWeight.Bold
    }
    val t = personality.headlineTracking
    return Typography(
        displayLarge = textStyle(57.0, 64.0, h, -0.5 + t),
        displayMedium = textStyle(45.0, 52.0, h, t.toDouble()),
        displaySmall = textStyle(36.0, 44.0, h, t.toDouble()),
        headlineLarge = textStyle(32.0, 40.0, h, t.toDouble()),
        headlineMedium = textStyle(28.0, 36.0, h, t.toDouble()),
        headlineSmall = textStyle(24.0, 32.0, h, t.toDouble()),
        titleLarge = textStyle(22.0, 28.0, FontWeight.ExtraBold),
        titleMedium = textStyle(16.0, 24.0, l, 0.15),
        titleSmall = textStyle(14.0, 20.0, l, 0.1),
        bodyLarge = textStyle(16.0, 24.0, FontWeight.Medium, 0.5),
        bodyMedium = textStyle(14.0, 20.0, FontWeight.Normal, 0.25),
        bodySmall = textStyle(12.0, 16.0, FontWeight.Medium, 0.4),
        labelLarge = textStyle(15.0, 20.0, FontWeight.ExtraBold, 0.1),
        labelMedium = textStyle(12.0, 16.0, l, 0.5),
        labelSmall = textStyle(11.0, 16.0, l, 0.5),
    )
}

private fun shapesFor(radiusScale: Float): Shapes {
    // Clamp personality scale so sheets/cards stay in the
    // expressive band (never sharp, never balloon).
    val scale = radiusScale.coerceIn(0.7f, 1.25f)
    return Shapes(
        extraSmall = RoundedCornerShape(10.dp * scale),
        small = RoundedCornerShape(14.dp * scale),
        medium = RoundedCornerShape(18.dp * scale),
        large = RoundedCornerShape(28.dp * scale),
        extraLarge = RoundedCornerShape(36.dp * scale),
    )
}

private val NitrogenShapes = Shapes(
    // M3 Expressive-leaning scale: rounder cards/tiles/sheets, pill
    // buttons/chips via NitrogenPillShape.
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

/** M3 Expressive motion tokens (material3 1.3.1 has no MotionScheme,
 *  so the tokens live here): spatial springs move/size with a soft
 *  overshoot, effects springs (color/alpha) never overshoot. */
object NitrogenMotion {
    /** Emphasized easing for tween-based transitions. */
    val emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val emphasizedDecelerate: Easing =
        CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val emphasizedAccelerate: Easing =
        CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    const val DURATION_SHORT = 200
    const val DURATION_MEDIUM = 400
    const val DURATION_LONG = 600

    /** Spatial: position/size/shape, slight overshoot. */
    fun <T> spatial(dampingRatio: Float = 0.8f) = spring<T>(
        dampingRatio = dampingRatio,
        stiffness = 380f,
    )

    fun <T> spatialFast(dampingRatio: Float = 0.8f) = spring<T>(
        dampingRatio = dampingRatio,
        stiffness = 800f,
    )

    fun <T> spatialSlow(dampingRatio: Float = 0.8f) = spring<T>(
        dampingRatio = dampingRatio,
        stiffness = 200f,
    )

    /** Effects: color/alpha, critically damped (no overshoot). */
    fun <T> effects() = spring<T>(dampingRatio = 1f, stiffness = 1600f)

    fun <T> effectsFast() = spring<T>(dampingRatio = 1f, stiffness = 3800f)

    /** Whole-scheme preset morph: slow effects spring. */
    fun colorMorph() = spring<Color>(
        dampingRatio = 0.9f,
        stiffness = Spring.StiffnessLow,
    )
}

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
 * M3 color harmonization: shift a color's hue 12% of the shortest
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
    hsv[0] = (hsv[0] + delta * 0.12f + 360f) % 360f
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
    primaryFixed = primaryFixed.harmonizedToBrand(),
    primaryFixedDim = primaryFixedDim.harmonizedToBrand(),
    onPrimaryFixed = onPrimaryFixed.harmonizedToBrand(),
    onPrimaryFixedVariant = onPrimaryFixedVariant.harmonizedToBrand(),
    secondaryFixed = secondaryFixed.harmonizedToBrand(),
    secondaryFixedDim = secondaryFixedDim.harmonizedToBrand(),
    onSecondaryFixed = onSecondaryFixed.harmonizedToBrand(),
    onSecondaryFixedVariant = onSecondaryFixedVariant.harmonizedToBrand(),
    tertiaryFixed = tertiaryFixed.harmonizedToBrand(),
    tertiaryFixedDim = tertiaryFixedDim.harmonizedToBrand(),
    onTertiaryFixed = onTertiaryFixed.harmonizedToBrand(),
    onTertiaryFixedVariant = onTertiaryFixedVariant.harmonizedToBrand(),
)

/** WCAG contrast ratio between two opaque colors. */
private fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

/** Saturation boost in HSV, capped so vivid hues don't go neon. */
private fun Color.saturated(
    multiplier: Float,
    cap: Float = 0.9f,
    add: Float = 0f,
): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    if (hsv[1] < 0.03f) return this // near-neutral stays neutral
    hsv[1] = (hsv[1] * multiplier + add).coerceAtMost(cap)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/**
 * Guarantee an on/background pair meets WCAG AA (4.5:1). If the
 * OEM pair already passes it is untouched; otherwise the on-color
 * flips to whichever of black/white reads better, and if the
 * background is a mid-tone where neither passes, the background
 * itself is pushed away from the on-color until it does. This is
 * the white-on-light killer for washed OEM dynamic schemes.
 */
private fun ensurePair(background: Color, on: Color): Pair<Color, Color> {
    if (contrastRatio(background, on) >= 4.5f) return background to on
    // Hue-tinted extremes, not pure black/white, so a flipped
    // on-color still belongs to the wallpaper family.
    val darkOn = lerp(background, Color.Black, 0.85f)
    val lightOn = lerp(background, Color.White, 0.92f)
    val fixedOn = if (
        contrastRatio(background, lightOn) >=
        contrastRatio(background, darkOn)
    ) {
        lightOn
    } else {
        darkOn
    }
    var bg = background
    repeat(16) {
        if (contrastRatio(bg, fixedOn) >= 4.5f) return bg to fixedOn
        bg = if (fixedOn == lightOn) {
            lerp(bg, Color.Black, 0.12f)
        } else {
            lerp(bg, Color.White, 0.12f)
        }
    }
    return bg to fixedOn
}

/**
 * De-wash an OEM dynamic scheme (vivo et al.): boost saturation of
 * the chromatic families, deepen light containers / lift dark ones
 * out of the pale zone, re-derive the surface-container hierarchy
 * from the dynamic surface so every step is visibly distinct, then
 * contrast-enforce every on* pair. Hue identity stays the
 * wallpaper's; only richness and legibility are imposed.
 */
private fun ColorScheme.vividExpressive(dark: Boolean): ColorScheme {
    fun container(c: Color): Color {
        val rich = c.saturated(1.55f, cap = 0.72f, add = 0.10f)
        return if (dark) lerp(rich, Color.White, 0.05f)
        else lerp(rich, Color.Black, 0.08f)
    }
    fun fixed(c: Color): Color = lerp(
        c.saturated(1.55f, cap = 0.72f, add = 0.10f), Color.Black, 0.06f,
    )
    val surf = surface.saturated(1.35f, cap = 0.35f)
    val raised = if (dark) Color.White else Color.Black
    val lowered = if (dark) Color.Black else Color.White
    var scheme = copy(
        primary = primary.saturated(1.35f),
        secondary = secondary.saturated(1.4f),
        tertiary = tertiary.saturated(1.4f),
        error = error.saturated(1.2f),
        primaryContainer = container(primaryContainer),
        secondaryContainer = container(secondaryContainer),
        tertiaryContainer = container(tertiaryContainer),
        errorContainer = container(errorContainer),
        primaryFixed = fixed(primaryFixed),
        primaryFixedDim = fixed(primaryFixedDim),
        secondaryFixed = fixed(secondaryFixed),
        secondaryFixedDim = fixed(secondaryFixedDim),
        tertiaryFixed = fixed(tertiaryFixed),
        tertiaryFixedDim = fixed(tertiaryFixedDim),
        surface = surf,
        background = background.saturated(1.35f, cap = 0.35f),
        surfaceVariant = surfaceVariant.saturated(1.6f, cap = 0.5f),
        surfaceContainerLowest = lerp(surf, lowered, 0.55f),
        surfaceContainerLow = lerp(surf, raised, 0.03f),
        surfaceContainer = lerp(surf, raised, 0.07f),
        surfaceContainerHigh = lerp(surf, raised, 0.12f),
        surfaceContainerHighest = lerp(surf, raised, 0.18f),
        surfaceDim = if (dark) surf else lerp(surf, Color.Black, 0.16f),
        surfaceBright = lerp(surf, lowered, 0.35f),
        inversePrimary = inversePrimary.saturated(1.35f),
    )
    // Enforce every text pair; background role may move, on-role
    // flips only when the OEM pairing was already illegible.
    fun fix(bg: (ColorScheme) -> Color, on: (ColorScheme) -> Color,
            apply: ColorScheme.(Color, Color) -> ColorScheme) {
        val (b, o) = ensurePair(bg(scheme), on(scheme))
        scheme = scheme.apply(b, o)
    }
    fix({ it.primary }, { it.onPrimary }) { b, o -> copy(primary = b, onPrimary = o) }
    fix({ it.primaryContainer }, { it.onPrimaryContainer }) { b, o -> copy(primaryContainer = b, onPrimaryContainer = o) }
    fix({ it.secondary }, { it.onSecondary }) { b, o -> copy(secondary = b, onSecondary = o) }
    fix({ it.secondaryContainer }, { it.onSecondaryContainer }) { b, o -> copy(secondaryContainer = b, onSecondaryContainer = o) }
    fix({ it.tertiary }, { it.onTertiary }) { b, o -> copy(tertiary = b, onTertiary = o) }
    fix({ it.tertiaryContainer }, { it.onTertiaryContainer }) { b, o -> copy(tertiaryContainer = b, onTertiaryContainer = o) }
    fix({ it.error }, { it.onError }) { b, o -> copy(error = b, onError = o) }
    fix({ it.errorContainer }, { it.onErrorContainer }) { b, o -> copy(errorContainer = b, onErrorContainer = o) }
    fix({ it.surface }, { it.onSurface }) { b, o -> copy(surface = b, onSurface = o) }
    fix({ it.background }, { it.onBackground }) { b, o -> copy(background = b, onBackground = o) }
    fix({ it.surfaceVariant }, { it.onSurfaceVariant }) { b, o -> copy(surfaceVariant = b, onSurfaceVariant = o) }
    fix({ it.inverseSurface }, { it.inverseOnSurface }) { b, o -> copy(inverseSurface = b, inverseOnSurface = o) }
    fix({ it.primaryFixed }, { it.onPrimaryFixed }) { b, o -> copy(primaryFixed = b, onPrimaryFixed = o) }
    fix({ it.secondaryFixed }, { it.onSecondaryFixed }) { b, o -> copy(secondaryFixed = b, onSecondaryFixed = o) }
    fix({ it.tertiaryFixed }, { it.onTertiaryFixed }) { b, o -> copy(tertiaryFixed = b, onTertiaryFixed = o) }
    // onSurface must also read on the highest container step.
    val (_, onHighest) = ensurePair(
        scheme.surfaceContainerHighest, scheme.onSurface,
    )
    if (onHighest != scheme.onSurface &&
        contrastRatio(scheme.surface, onHighest) >= 4.5f
    ) {
        scheme = scheme.copy(onSurface = onHighest)
    }
    return scheme.copy(surfaceTint = scheme.primary)
}

/**
 * Whole-scheme color morph: every role animates to the new preset
 * on a soft spring, so picking a preset sweeps the entire app
 * (hero, chips, nav, sheets, snackbars) through the new palette
 * instead of snapping. First composition starts at the target
 * (animateColorAsState initial = target), so no launch animation.
 */
@Composable
private fun ColorScheme.animated(): ColorScheme {
    val spec = NitrogenMotion.colorMorph()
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
        primaryFixed = role(primaryFixed),
        primaryFixedDim = role(primaryFixedDim),
        onPrimaryFixed = role(onPrimaryFixed),
        onPrimaryFixedVariant = role(onPrimaryFixedVariant),
        secondaryFixed = role(secondaryFixed),
        secondaryFixedDim = role(secondaryFixedDim),
        onSecondaryFixed = role(onSecondaryFixed),
        onSecondaryFixedVariant = role(onSecondaryFixedVariant),
        tertiaryFixed = role(tertiaryFixed),
        tertiaryFixedDim = role(tertiaryFixedDim),
        onTertiaryFixed = role(onTertiaryFixed),
        onTertiaryFixedVariant = role(onTertiaryFixedVariant),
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
            }).harmonizedToBrand().vividExpressive(darkTheme)
        darkTheme -> NitrogenDark
        else -> NitrogenLight
    }
    val colorScheme = targetScheme.animated()
    // Personality morphs with the palette: card radii spring to the
    // new preset's scale while colors sweep (transition retained).
    val personality = personalityFor(preset)
    val radiusScale by animateFloatAsState(
        targetValue = personality.cardRadiusScale,
        animationSpec = NitrogenMotion.spatial(personality.motionDamping),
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
