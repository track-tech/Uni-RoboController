package com.urc.controller.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.urc.controller.robot.DiscoveredRobot
import com.urc.controller.robot.LinkStatus
import com.urc.controller.robot.RobotDiscovery
import com.urc.controller.robot.RobotLink
import com.urc.controller.robot.SavedPairing
import com.urc.controller.robot.SecretStore
import androidx.compose.runtime.collectAsState

/**
 * 连接页：真实 UDP 链路参数 + controller claim。
 *
 * 连接成功后进入驾驶页；secret 为 32 B 的 hex（可带空格/冒号）。
 */
@Composable
fun ConnectScreen(
    initialHost: String?,
    initialPort: Int,
    initialSecret: String?,
    onConnected: () -> Unit,
) {
    val c = UrcColors.current
    val dark = LocalDarkTheme.current
    val toggle = LocalToggleTheme.current
    val status by RobotLink.status.collectAsState()
    val error by RobotLink.error.collectAsState()

    val context = LocalContext.current
    var saved by remember { mutableStateOf(SecretStore.load(context)) }
    var host by rememberSaveable {
        mutableStateOf(initialHost?.takeIf { it.isNotBlank() } ?: saved?.host ?: "10.0.2.2")
    }
    var port by rememberSaveable {
        mutableStateOf(if (initialPort > 0) initialPort.toString() else saved?.port?.toString() ?: "47800")
    }
    var secret by rememberSaveable { mutableStateOf(initialSecret ?: "") }
    var validation by remember { mutableStateOf<String?>(null) }
    var nearby by remember { mutableStateOf(emptyList<DiscoveredRobot>()) }
    var scanning by remember { mutableStateOf(false) }
    var nearbyExpanded by remember { mutableStateOf(true) }
    var selectedName by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        scanning = true
        nearby = RobotDiscovery.scan()
        scanning = false
    }

    LaunchedEffect(status) {
        if (status == LinkStatus.Connected) {
            val p = port.toIntOrNull()
            val bytes = RobotLink.parsePairingCode(secret)
            if (p != null && bytes != null) {
                SecretStore.save(context, host.trim(), p, bytes,
                    com.urc.controller.robot.RobotLink.capability.value?.robotName.orEmpty())
                saved = SavedPairing(host.trim(), p, bytes)
            }
            onConnected()
        }
    }


    Box(
        Modifier
            .fillMaxSize()
            .background(c.bg),
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 主视觉
            Column(
                Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(22.dp))
                    .background(c.surface)
                    .border(1.dp, c.line, RoundedCornerShape(22.dp))
                    .padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("UNI-ROBOCONTROLLER", color = c.accent, fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                        Text("连接机器人", color = c.ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    SmallPill("● 待连接", c.amberBg, c.amber)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 14.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.verticalGradient(listOf(c.surface2, c.bg)))
                        .border(1.dp, c.line, RoundedCornerShape(16.dp)),
                ) {
                    LiveModelView(Modifier.fillMaxSize(), light = !dark)
                    Box(Modifier.align(Alignment.TopStart).padding(12.dp)) {
                        SmallPill("● M20_Piper", c.greenBg, c.greenInk)
                    }
                    Box(Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                        SmallPill("URDF · 24 DOF", c.surface2, c.muted)
                    }
                    Box(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                        SmallPill("LAN · UDP", c.surface2, c.muted)
                    }
                }
                Text("M20_Piper", color = c.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Text("四足 + 机械臂 · URDF+STL · 24 DOF", color = c.muted, fontSize = 11.sp)
            }

            // 连接参数
            Column(
                Modifier
                    .weight(1.05f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("连接参数", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(c.surface2)
                            .border(1.dp, c.line, RoundedCornerShape(9.dp))
                            .clickable { toggle() }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                    ) {
                        Text(if (dark) "☀ 浅色" else "☾ 深色", color = c.ink, fontSize = 11.sp,
                            fontWeight = FontWeight.Bold)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (nearbyExpanded) {
                        Text("附近设备", color = c.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                scanning -> "扫描中…"
                                nearby.isEmpty() -> "未发现，可手动输入"
                                else -> "${nearby.size} 台"
                            },
                            color = c.faint, fontSize = 10.sp,
                        )
                    } else {
                        Text("已选择", color = c.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(6.dp))
                        Text(selectedName.ifBlank { host }, color = c.greenInk, fontSize = 10.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(c.surface2)
                            .border(1.dp, c.line, RoundedCornerShape(8.dp))
                            .clickable(enabled = !scanning) {
                                nearbyExpanded = true
                                scope.launch {
                                    scanning = true
                                    nearby = RobotDiscovery.scan()
                                    scanning = false
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) { Text(if (scanning) "…" else "换设备", color = c.muted, fontSize = 10.sp) }
                }
                if (nearbyExpanded) {
                    nearby.take(3).forEach { robot ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(c.surface)
                                .border(1.dp, c.line, RoundedCornerShape(10.dp))
                                .clickable {
                                    host = robot.host
                                    port = robot.ctrlPort.toString()
                                    selectedName = robot.name
                                    nearbyExpanded = false
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(7.dp).clip(CircleShape)
                                    .background(if (robot.pairState == 1) c.green else c.amber),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(robot.name, color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "${robot.host}:${robot.ctrlPort} · ${robot.form.ifBlank { "URC" }}",
                                    color = c.muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace,
                                )
                            }
                            Text("使用 ›", color = c.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }

                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.surface)
                        .border(1.dp, c.line, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("主机 / 端口", color = c.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            modifier = Modifier.weight(1.6f),
                            singleLine = true,
                            label = { Text("host") },
                            colors = fieldColors(c),
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { port = it.filter(Char::isDigit).take(5) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = fieldColors(c),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("配对码", color = c.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        saved?.let {
                            Text(
                                "已保存 ${it.host}",
                                color = c.greenInk, fontSize = 9.sp,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "忘记",
                                color = c.red, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable {
                                    SecretStore.clear(context)
                                    saved = null
                                    secret = ""
                                },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("URCPAIR:… / 配对码") },
                        placeholder = { Text("粘贴 Agent 输出的 URCPAIR:…", fontSize = 11.sp) },
                        visualTransformation = PasswordVisualTransformation(),
                        colors = fieldColors(c),
                    )
                    Text(
                        "配对码由 Agent 启动时输出（URCPAIR:…）；配对后加密保存在本机。",
                        color = c.faint,
                        fontSize = 10.sp,
                    )
                }

                if (validation != null || error != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(c.redBg)
                            .padding(12.dp),
                    ) {
                        Text(
                            validation ?: error ?: "",
                            color = c.red,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(c.accent)
                            .clickable(enabled = status != LinkStatus.Connecting) {
                                val p = port.toIntOrNull()
                                val typed = RobotLink.parsePairingCode(secret)
                                val bytes = typed ?: saved?.secret
                                validation = when {
                                    host.isBlank() -> "请输入 host"
                                    p == null || p !in 1..65535 -> "端口无效"
                                    secret.isBlank() && saved == null -> "请输入配对码（URCPAIR:…）"
                                    secret.isNotBlank() && typed == null -> "配对码无效，应为 URCPAIR:… 或 32B base64"
                                    bytes == null -> "配对码无效"
                                    else -> null
                                }
                                if (validation == null && p != null && bytes != null) {
                                    RobotLink.connectController(host.trim(), p, bytes)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (status == LinkStatus.Connecting) {
                            CircularProgressIndicator(color = androidx.compose.ui.graphics.Color.White,
                                strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            if (status == LinkStatus.Connecting) "连接中…" else "连接并解锁 →",
                            color = androidx.compose.ui.graphics.Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    Box(
                        Modifier
                            .width(88.dp)
                            .height(46.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(c.surface2)
                            .border(1.dp, c.line, RoundedCornerShape(13.dp))
                            .clickable { secret = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("清空", color = c.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    "连接后不会自动 arm；在驾驶页点「ARM」才允许运动。",
                    color = c.faint,
                    fontSize = 10.sp,
                )
            }
        }
    }
}

@Composable
private fun fieldColors(c: UrcPalette) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = c.accent,
    unfocusedBorderColor = c.line,
    focusedLabelColor = c.accent,
    unfocusedLabelColor = c.muted,
    focusedTextColor = c.ink,
    unfocusedTextColor = c.ink,
    cursorColor = c.accent,
    focusedContainerColor = c.surface,
    unfocusedContainerColor = c.surface,
)

@Composable
fun SmallPill(text: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(text, color = fg, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}
