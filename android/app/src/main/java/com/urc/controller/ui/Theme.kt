package com.urc.controller.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val UrcColors = lightColorScheme(
    primary = UrcOrange,
    onPrimary = Color.White,
    secondary = UrcGreen,
    background = UrcBg,
    onBackground = UrcInk,
    surface = UrcScreen,
    onSurface = UrcInk,
    surfaceVariant = UrcSoft,
    onSurfaceVariant = UrcMuted,
    outline = UrcLine,
    error = UrcRed,
)

@Composable
fun UrcTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = UrcColors, content = content)
}
