package com.urc.controller.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

@Composable
fun UrcTheme(darkTheme: Boolean = false, content: @Composable () -> Unit) {
    val p = if (darkTheme) DarkPalette else LightPalette
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = p.accent, onPrimary = Color.White,
            secondary = p.green, background = p.bg, onBackground = p.ink,
            surface = p.surface, onSurface = p.ink, surfaceVariant = p.surface2,
            onSurfaceVariant = p.muted, outline = p.line, error = p.red,
        )
    } else {
        lightColorScheme(
            primary = p.accent, onPrimary = Color.White,
            secondary = p.green, background = p.bg, onBackground = p.ink,
            surface = p.surface, onSurface = p.ink, surfaceVariant = p.surface2,
            onSurfaceVariant = p.muted, outline = p.line, error = p.red,
        )
    }
    CompositionLocalProvider(LocalUrcPalette provides p, LocalDarkTheme provides darkTheme) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
