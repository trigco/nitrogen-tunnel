package com.trigco.nitrogen.ui.theme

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
 * Dynamic (wallpaper) color is OFF by default: on Android 12+ it
 * recolored every surface/chip/nav indicator from the user's wallpaper
 * while the hero and logo stayed teal, which is exactly the mismatched
 * "not Material 3 / colors look off" result the owner reported. The
 * brand scheme is the design system; [NitrogenTheme] still accepts
 * dynamicColor = true if a settings toggle is ever added.
 */
object NitrogenBrand {
    val DeepTeal = Color(0xFF04332C)
    val Teal = Color(0xFF006B5E)
    val Emerald = Color(0xFF00A86B)
    val Mint = Color(0xFF3ED6A5)
    val Glow = Color(0xFF8FF0CE)
}

private val NitrogenDark = darkColorScheme(
    primary = Color(0xFF5FD8BC),
    onPrimary = Color(0xFF00382E),
    primaryContainer = Color(0xFF005143),
    onPrimaryContainer = Color(0xFF8FF0CE),
    secondary = Color(0xFFA8CDBF),
    onSecondary = Color(0xFF12362C),
    secondaryContainer = Color(0xFF274A3F),
    onSecondaryContainer = Color(0xFFC4E8DA),
    tertiary = Color(0xFFA3CBDB),
    onTertiary = Color(0xFF07333F),
    tertiaryContainer = Color(0xFF234E5C),
    onTertiaryContainer = Color(0xFFC2E8F2),
    background = Color(0xFF0C1210),
    onBackground = Color(0xFFDFE8E3),
    surface = Color(0xFF0C1210),
    onSurface = Color(0xFFDFE8E3),
    surfaceVariant = Color(0xFF2B3531),
    onSurfaceVariant = Color(0xFFBCC9C2),
    surfaceContainerLowest = Color(0xFF070B0A),
    surfaceContainerLow = Color(0xFF141B18),
    surfaceContainer = Color(0xFF182019),
    surfaceContainerHigh = Color(0xFF222B26),
    surfaceContainerHighest = Color(0xFF2D3832),
    outline = Color(0xFF8A9890),
    outlineVariant = Color(0xFF3D4A43),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceDim = Color(0xFF0C1210),
    surfaceBright = Color(0xFF333D37),
    surfaceTint = Color(0xFF5FD8BC),
    inverseSurface = Color(0xFFDFE8E3),
    inverseOnSurface = Color(0xFF2B3531),
    inversePrimary = Color(0xFF006B5E),
    scrim = Color(0xFF000000),
)

private val NitrogenLight = lightColorScheme(
    primary = Color(0xFF006B5E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9CF2D8),
    onPrimaryContainer = Color(0xFF00241B),
    secondary = Color(0xFF3E5F54),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC4E8DA),
    onSecondaryContainer = Color(0xFF0A241C),
    tertiary = Color(0xFF386A7D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC2E8F2),
    onTertiaryContainer = Color(0xFF001F28),
    background = Color(0xFFF4F8F5),
    onBackground = Color(0xFF161D1A),
    surface = Color(0xFFF4F8F5),
    onSurface = Color(0xFF161D1A),
    surfaceVariant = Color(0xFFDCE7E0),
    onSurfaceVariant = Color(0xFF3F4C46),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEEF4F0),
    surfaceContainer = Color(0xFFE8F0EA),
    surfaceContainerHigh = Color(0xFFE1EBE3),
    surfaceContainerHighest = Color(0xFFD8E4DC),
    outline = Color(0xFF6F7E76),
    outlineVariant = Color(0xFFBECFC5),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surfaceDim = Color(0xFFD3DDD6),
    surfaceBright = Color(0xFFF4F8F5),
    surfaceTint = Color(0xFF006B5E),
    inverseSurface = Color(0xFF2B3531),
    inverseOnSurface = Color(0xFFEDF2EE),
    inversePrimary = Color(0xFF5FD8BC),
    scrim = Color(0xFF000000),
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
    titleLarge = textStyle(22.0, 28.0, FontWeight.Bold),
    titleMedium = textStyle(16.0, 24.0, FontWeight.SemiBold, 0.15),
    titleSmall = textStyle(14.0, 20.0, FontWeight.SemiBold, 0.1),
    bodyLarge = textStyle(16.0, 24.0, FontWeight.Normal, 0.5),
    bodyMedium = textStyle(14.0, 20.0, FontWeight.Normal, 0.25),
    bodySmall = textStyle(12.0, 16.0, FontWeight.Normal, 0.4),
    labelLarge = textStyle(14.0, 20.0, FontWeight.SemiBold, 0.1),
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
private val NitrogenShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun NitrogenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> NitrogenDark
        else -> NitrogenLight
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = NitrogenTypography,
        shapes = NitrogenShapes,
    ) {
        // Root cause of "custom font not applied": the typography
        // styles above carry Plus Jakarta Sans, but every Text()
        // without an explicit style (button/chip/nav labels, plain
        // Text("...") calls) falls back to LocalTextStyle, whose
        // default fontFamily is the system font. Providing a
        // LocalTextStyle with the brand family makes the WHOLE UI
        // use Plus Jakarta Sans, styled or not.
        CompositionLocalProvider(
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
