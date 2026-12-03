package com.urc.controller.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.urc.controller.input.GamepadState
import com.urc.controller.robot.RobotLink

/** 轻量导航，不引入 Navigation 库：连接 → 驾驶 ⇄ 模型 → 3D 模型查看。 */
enum class AppScreen {
    Connect,
    Drive,
    Model,
    Viewer,
}

@Composable
fun UrcApp(
    pad: GamepadState,
    initialScreen: String? = null,
    linkHost: String? = null,
    linkPort: Int = 0,
    linkSecret: String? = null,
) {
    var screenName by rememberSaveable {
        mutableStateOf(
            initialScreen?.takeIf { it in AppScreen.entries.map(AppScreen::name) }
                ?: AppScreen.Connect.name,
        )
    }
    val screen = AppScreen.valueOf(screenName)
    val status by RobotLink.status.collectAsState()

    // 调试/自动化入口：仅首次进入 App 时按 intent 参数自动连接 controller。
    LaunchedEffect(Unit) {
        val secret = linkSecret?.let(RobotLink::parseSecretHex)
        if (!linkHost.isNullOrBlank() && linkPort > 0 && secret != null) {
            RobotLink.connectController(linkHost, linkPort, secret)
        }
    }

    BackHandler(enabled = screen != AppScreen.Connect) {
        screenName = when (screen) {
            AppScreen.Viewer -> AppScreen.Model.name
            AppScreen.Model -> AppScreen.Drive.name
            else -> AppScreen.Connect.name
        }
    }

    when (screen) {
        AppScreen.Connect -> ConnectScreen(
            initialHost = linkHost,
            initialPort = linkPort,
            initialSecret = linkSecret,
            onConnected = { screenName = AppScreen.Drive.name },
        )
        AppScreen.Drive -> DriveScreen(
            pad = pad,
            onBack = {
                RobotLink.disconnect()
                screenName = AppScreen.Connect.name
            },
            onOpenModel = { screenName = AppScreen.Model.name },
        )
        AppScreen.Model -> ModelScreen(
            pad = pad,
            onBack = { screenName = AppScreen.Drive.name },
            onOpenViewer = { screenName = AppScreen.Viewer.name },
        )
        AppScreen.Viewer -> ModelViewerScreen(
            onBack = { screenName = AppScreen.Model.name },
            autoHost = linkHost,
            autoPort = linkPort,
            autoSecretHex = linkSecret,
        )
    }
}
