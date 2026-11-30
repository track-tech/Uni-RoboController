package com.urc.controller.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.urc.controller.input.GamepadState

/** 三页轻量导航，不引入 Navigation 库：连接 → 驾驶 ⇄ 模型。 */
enum class AppScreen {
    Connect,
    Drive,
    Model,
}

@Composable
fun UrcApp(pad: GamepadState) {
    var screenName by rememberSaveable { mutableStateOf(AppScreen.Connect.name) }
    val screen = AppScreen.valueOf(screenName)

    BackHandler(enabled = screen != AppScreen.Connect) {
        screenName = when (screen) {
            AppScreen.Model -> AppScreen.Drive.name
            else -> AppScreen.Connect.name
        }
    }

    when (screen) {
        AppScreen.Connect -> ConnectScreen(
            onConnect = { screenName = AppScreen.Drive.name },
        )
        AppScreen.Drive -> DriveScreen(
            pad = pad,
            onBack = { screenName = AppScreen.Connect.name },
            onOpenModel = { screenName = AppScreen.Model.name },
        )
        AppScreen.Model -> ModelScreen(
            pad = pad,
            onBack = { screenName = AppScreen.Drive.name },
        )
    }
}
