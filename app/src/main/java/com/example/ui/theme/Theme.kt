package com.example.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val VoxDarkColorScheme = darkColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFFFF8457),
    onPrimary = VoxBackground,
    primaryContainer = VoxPurpleDark,
    onPrimaryContainer = VoxPurpleLight,
    secondary = androidx.compose.ui.graphics.Color(0xFFEDCEA3),
    onSecondary = VoxBackground,
    secondaryContainer = VoxSurfaceElevated,
    onSecondaryContainer = VoxBlueLight,
    tertiary = VoxIndigo,
    onTertiary = VoxTextPrimary,
    background = VoxBackground,
    onBackground = VoxTextPrimary,
    surface = androidx.compose.ui.graphics.Color(0xFF22221F),
    onSurface = VoxTextPrimary,
    surfaceVariant = VoxSurfaceVariant,
    onSurfaceVariant = VoxTextSecondary,
    outline = VoxGlassBorder,
    outlineVariant = VoxDivider,
    error = VoxTransmittingRed,
    onError = VoxTextPrimary
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = VoxDarkColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                window.statusBarColor = VoxBackground.toArgb()
                window.navigationBarColor = VoxBackground.toArgb()
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = false
                insetsController.isAppearanceLightNavigationBars = false
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}

