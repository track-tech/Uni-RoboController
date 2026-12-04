package com.urc.controller.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.urc.controller.input.GamepadState
import com.urc.controller.robot.LinkStatus
import com.urc.controller.robot.RobotLink
import com.urc.controller.robot.SecretStore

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
    val context = LocalContext.current
    val saved = remember { SecretStore.load(context) }

    // intent 参数用于自动化；否则用本机加密保存的上次配对自动重连。
    // 进程被杀后 Agent 侧 controller 会话可能还没过期，启动时重试直到可 claim。
    LaunchedEffect(Unit) {
        val secret = linkSecret?.let(RobotLink::parsePairingCode)
        val host = linkHost?.takeIf { it.isNotBlank() }
        val port = linkPort
        val profile = if (host != null && port > 0 && secret != null) {
            Pair(host, port to secret)
        } else if (saved != null) {
            Pair(saved.host, saved.port to saved.secret)
        } else {
            null
        }
        profile ?: return@LaunchedEffect
        repeat(4) { attempt ->
            RobotLink.connectController(profile.first, profile.second.first, profile.second.second)
            val outcome = withTimeoutOrNull(7_000) {
                RobotLink.status.first { it == LinkStatus.Connected || it == LinkStatus.Error }
            }
            if (outcome == LinkStatus.Connected) return@LaunchedEffect
            val err = RobotLink.error.value.orEmpty()
            val transient = err.contains("occupied") || err.contains("占用") ||
                err.contains("CAPS") || err.contains("超时") || err.contains("timeout")
            if (!transient || attempt >= 3) return@LaunchedEffect
            delay(1_200L * (attempt + 1))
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
            initialHost = linkHost ?: saved?.host,
            initialPort = if (linkPort > 0) linkPort else saved?.port ?: 0,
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
            autoPairingCode = linkSecret,
        )
    }
}
