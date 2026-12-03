package com.urc.controller.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** 双主题调色板，字段与 design/mockups/theme.css 的令牌一一对应。 */
data class UrcPalette(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val line: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val accentInk: Color,
    val green: Color,
    val greenInk: Color,
    val greenBg: Color,
    val amber: Color,
    val amberBg: Color,
    val red: Color,
    val redBg: Color,
    val monoInk: Color,
    val viewport: Color,
    val chipBg: Color,
    val chipLine: Color,
)

val LightPalette = UrcPalette(
    dark = false,
    bg = Color(0xFFF2F1ED), surface = Color(0xFFFBFAF7), surface2 = Color(0xFFFFFFFF),
    line = Color(0xFFE4E2DC), ink = Color(0xFF16150F), muted = Color(0xFF8C8B86),
    faint = Color(0xFFA9A79F), accent = Color(0xFFFF5A1F), accentInk = Color(0xFFE44E17),
    green = Color(0xFF1C9A5B), greenInk = Color(0xFF1C7B4B), greenBg = Color(0xFFE7F5EC),
    amber = Color(0xFFB46A14), amberBg = Color(0xFFFFF1E2),
    red = Color(0xFFD63A2C), redBg = Color(0xFFFCE9E6),
    monoInk = Color(0xFF2E2D2A), viewport = Color(0xFFEDECE7),
    chipBg = Color(0xF2FFFFFF), chipLine = Color(0xFFE4E2DC),
)

val DarkPalette = UrcPalette(
    dark = true,
    bg = Color(0xFF0B0E13), surface = Color(0xFF12161D), surface2 = Color(0xFF171C25),
    line = Color(0xFF232B38), ink = Color(0xFFE9EDF4), muted = Color(0xFF8A94A6),
    faint = Color(0xFF5A6577), accent = Color(0xFFFF5A1F), accentInk = Color(0xFFFF7A45),
    green = Color(0xFF25B36B), greenInk = Color(0xFF3FD68A), greenBg = Color(0x2425B36B),
    amber = Color(0xFFFFA53D), amberBg = Color(0x24FFA53D),
    red = Color(0xFFFF5A4D), redBg = Color(0x29FF5A4D),
    monoInk = Color(0xFFC7D2E2), viewport = Color(0xFF0A0D12),
    chipBg = Color(0xB812161D), chipLine = Color(0x14FFFFFF),
)

val LocalUrcPalette = staticCompositionLocalOf { LightPalette }
val LocalDarkTheme = staticCompositionLocalOf { false }
val LocalToggleTheme = staticCompositionLocalOf<() -> Unit> { {} }

object UrcColors {
    val current: UrcPalette
        @Composable get() = LocalUrcPalette.current
}

// 兼容旧组件的浅色常量（新代码用 UrcColors.current）
val UrcBg = LightPalette.bg
val UrcScreen = LightPalette.surface
val UrcInk = LightPalette.ink
val UrcMuted = LightPalette.muted
val UrcLine = LightPalette.line
val UrcSoft = LightPalette.surface2
val UrcOrange = LightPalette.accent
val UrcRed = LightPalette.red
val UrcGreen = LightPalette.green
val UrcGreenSoft = LightPalette.greenBg
val UrcGreenInk = LightPalette.greenInk
val UrcBlueSoft = Color(0xFFEAF3FD)
val UrcBlue = Color(0xFF2F6EB5)
val UrcWarnSoft = LightPalette.amberBg
