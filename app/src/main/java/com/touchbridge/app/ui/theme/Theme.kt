package com.touchbridge.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.touchbridge.app.core.model.ThemeMode

@Immutable
data class TouchBridgeSemanticColors(
    val elevatedSurface: Color,
    val selectedSurface: Color,
    val border: Color,
    val connected: Color,
    val error: Color,
    val secondaryText: Color,
)

val LocalTouchBridgeColors = staticCompositionLocalOf {
    TouchBridgeSemanticColors(
        elevatedSurface = TouchBridgeColors.DarkElevatedSurface,
        selectedSurface = TouchBridgeColors.DarkSelectedSurface,
        border = TouchBridgeColors.DarkBorder,
        connected = TouchBridgeColors.DarkSuccess,
        error = TouchBridgeColors.DarkError,
        secondaryText = TouchBridgeColors.DarkSecondaryText,
    )
}

private val DarkColorScheme = darkColorScheme(
    primary = TouchBridgeColors.DarkPrimary,
    onPrimary = Color(0xFF101014),
    primaryContainer = TouchBridgeColors.DarkSelectedSurface,
    onPrimaryContainer = TouchBridgeColors.DarkPrimaryText,
    background = TouchBridgeColors.DarkBackground,
    onBackground = TouchBridgeColors.DarkPrimaryText,
    surface = TouchBridgeColors.DarkSurface,
    onSurface = TouchBridgeColors.DarkPrimaryText,
    surfaceVariant = TouchBridgeColors.DarkElevatedSurface,
    onSurfaceVariant = TouchBridgeColors.DarkSecondaryText,
    outline = TouchBridgeColors.DarkBorder,
    error = TouchBridgeColors.DarkError,
    onError = Color(0xFF101014),
)

private val LightColorScheme = lightColorScheme(
    primary = TouchBridgeColors.LightPrimary,
    onPrimary = Color.White,
    primaryContainer = TouchBridgeColors.LightSelectedSurface,
    onPrimaryContainer = TouchBridgeColors.LightPrimaryText,
    background = TouchBridgeColors.LightBackground,
    onBackground = TouchBridgeColors.LightPrimaryText,
    surface = TouchBridgeColors.LightSurface,
    onSurface = TouchBridgeColors.LightPrimaryText,
    surfaceVariant = TouchBridgeColors.LightElevatedSurface,
    onSurfaceVariant = TouchBridgeColors.LightSecondaryText,
    outline = TouchBridgeColors.LightBorder,
    error = TouchBridgeColors.LightError,
    onError = Color.White,
)

@Composable
fun TouchBridgeTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val colorScheme = if (isDark) DarkColorScheme else LightColorScheme
    val semanticColors = if (isDark) {
        TouchBridgeSemanticColors(
            elevatedSurface = TouchBridgeColors.DarkElevatedSurface,
            selectedSurface = TouchBridgeColors.DarkSelectedSurface,
            border = TouchBridgeColors.DarkBorder,
            connected = TouchBridgeColors.DarkSuccess,
            error = TouchBridgeColors.DarkError,
            secondaryText = TouchBridgeColors.DarkSecondaryText,
        )
    } else {
        TouchBridgeSemanticColors(
            elevatedSurface = TouchBridgeColors.LightElevatedSurface,
            selectedSurface = TouchBridgeColors.LightSelectedSurface,
            border = TouchBridgeColors.LightBorder,
            connected = TouchBridgeColors.LightSuccess,
            error = TouchBridgeColors.LightError,
            secondaryText = TouchBridgeColors.LightSecondaryText,
        )
    }

    CompositionLocalProvider(LocalTouchBridgeColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = TouchBridgeTypography,
            content = content,
        )
    }
}
