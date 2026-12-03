package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val DrexLightColorScheme = lightColorScheme(
    primary = InkBlack,
    onPrimary = CreamBackground,
    primaryContainer = CreamSurfaceContainer,
    onPrimaryContainer = InkBlack,
    secondary = TerracottaAccent,
    onSecondary = Color.White,
    secondaryContainer = TerracottaContainer,
    onSecondaryContainer = TerracottaOnContainer,
    tertiary = TerracottaAccent,
    onTertiary = Color.White,
    background = CreamBackground,
    onBackground = InkBlack,
    surface = CreamSurface,
    onSurface = InkBlack,
    surfaceVariant = CreamSurfaceLow,
    onSurfaceVariant = WarmStone,
    surfaceContainerLowest = CreamSurfaceHigh,
    surfaceContainerLow = CreamSurfaceLow,
    surfaceContainer = CreamSurfaceContainer,
    surfaceContainerHigh = CreamSurfaceHigh,
    outline = ParchmentOutline,
    outlineVariant = ParchmentOutlineSubtle,
    error = EditorialErrorLight,
    onError = Color.White,
    errorContainer = EditorialErrorContainerLight,
    onErrorContainer = EditorialErrorLight,
)

private val DrexDarkColorScheme = darkColorScheme(
    primary = WarmCreamText,
    onPrimary = ObsidianBackground,
    primaryContainer = ObsidianSurfaceContainer,
    onPrimaryContainer = WarmCreamText,
    secondary = TerracottaAccentDark,
    onSecondary = ObsidianBackground,
    secondaryContainer = TerracottaContainerDark,
    onSecondaryContainer = TerracottaOnContainerDark,
    tertiary = TerracottaAccentDark,
    onTertiary = ObsidianBackground,
    background = ObsidianBackground,
    onBackground = WarmCreamText,
    surface = ObsidianSurface,
    onSurface = WarmCreamText,
    surfaceVariant = ObsidianSurfaceLow,
    onSurfaceVariant = WarmAshText,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = ObsidianSurfaceLow,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineSubtle,
    error = EditorialErrorDark,
    onError = ObsidianBackground,
    errorContainer = EditorialErrorContainerDark,
    onErrorContainer = EditorialErrorDark,
)

val DrexShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun DrexAiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DrexDarkColorScheme else DrexLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = DrexTypography,
        shapes = DrexShapes,
        content = content,
    )
}
