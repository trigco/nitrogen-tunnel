package com.trigco.nitrogen.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val NitrogenDark = darkColorScheme(
    primary = Color(0xFF7FD4C1),
    secondary = Color(0xFF9CC8FF),
    tertiary = Color(0xFFD0BCFF),
)
private val NitrogenLight = lightColorScheme(
    primary = Color(0xFF006B5E),
    secondary = Color(0xFF3A5F8A),
    tertiary = Color(0xFF6B5CA5),
)

@Composable
fun NitrogenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> NitrogenDark
        else -> NitrogenLight
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}
