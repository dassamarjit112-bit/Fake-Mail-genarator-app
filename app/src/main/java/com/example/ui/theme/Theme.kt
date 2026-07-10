package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = BentoDarkPrimary,
    onPrimary = Color.White,
    secondary = BentoDarkSecondary,
    onSecondary = BentoDarkTextPrimary,
    tertiary = BentoDarkTertiary,
    background = BentoDarkBg,
    onBackground = BentoDarkTextPrimary,
    surface = BentoDarkSurface,
    onSurface = BentoDarkTextPrimary,
    surfaceVariant = BentoDarkSurfaceVariant,
    onSurfaceVariant = BentoDarkTextSecondary,
    outline = BentoDarkBorder,
    error = BentoDarkError
)

private val LightColorScheme = lightColorScheme(
    primary = BentoLightPrimary,
    onPrimary = Color.White,
    secondary = BentoLightSecondary,
    onSecondary = BentoLightTextPrimary,
    tertiary = BentoLightTertiary,
    background = BentoLightBg,
    onBackground = BentoLightTextPrimary,
    surface = BentoLightSurface,
    onSurface = BentoLightTextPrimary,
    surfaceVariant = BentoLightSurfaceVariant,
    onSurfaceVariant = BentoLightTextSecondary,
    outline = BentoLightBorder,
    error = Color(0xFFEF4444)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(), // Follow system theme to show the gorgeous Light & Dark Bento Grid design
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
