package com.urc.controller.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urc.controller.input.GamepadState
import com.urc.controller.robot.CapabilityInfo
import com.urc.controller.robot.LinkStatus
import com.urc.controller.robot.RobotLink
import com.urc.protocol.Telemetry
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * 驾驶页：真实 controller 链路。
 *
 * 输入优先级：触控摇杆 > 物理手柄；20 ms 发送 CTRL。
 * 安全：连接后不自动 arm；ARM / 释放急停 / 急停均为显式操作。
 */
@Composable
fun DriveScreen(pad: GamepadState, onBack: () -> Unit, onOpenModel: () -> Unit) {
    val c = UrcColors.current
    val dark = LocalDarkTheme.current
    val toggle = LocalToggleTheme.current
    val status by RobotLink.status.collectAsState()
    val capability by RobotLink.capability.collectAsState()
    val telemetry by RobotLink.telemetry.collectAsState()
    val model by RobotLink.model.collectAsState()
    val error by RobotLink.error.collectAsState()
    val event by RobotLink.event.collectAsState()

    var leftX by remember { mutableFloatStateOf(0f) }
    var leftY by remember { mutableFloatStateOf(0f) }
    var rightX by remember { mutableFloatStateOf(0f) }
    var leftActive by remember { mutableStateOf(false) }
    var rightActive by remember { mutableStateOf(false) }
    var controlActive by remember { mutableStateOf(false) }

    val armed = telemetry?.fsmState == 1
    val estopLatched = (telemetry?.faultFlags ?: 0) and 0x02 != 0
    val watchdog = (telemetry?.faultFlags ?: 0) and 0x01 != 0

    LaunchedEffect(estopLatched) {
        if (estopLatched) controlActive = false
    }

    // 控制循环：触控优先，其次物理手柄；始终 20 ms 发一帧（含零速度刷新看门狗）
    LaunchedEffect(status, controlActive) {
        while (status == LinkStatus.Connected && controlActive) {
            val lx = if (leftActive) leftX else pad.leftX
            val ly = if (leftActive) leftY else pad.leftY
            val rx = if (rightActive) rightX else pad.rightX
            RobotLink.sendControl(
                floatArrayOf(
                    -ly.coerceIn(-1f, 1f),   // body.linear_x
                    lx.coerceIn(-1f, 1f),    // body.linear_y
                    rx.coerceIn(-1f, 1f),    // body.angular_z
                    0f,                       // body.height
                ),
                buttons = pad.buttonWords(),
            )
            delay(20)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        TopBar(
            capability = capability,
            status = status,
            telemetry = telemetry,
            dark = dark,
            onToggleTheme = toggle,
            onBack = onBack,
            onOpenModel = onOpenModel,
            onEstop = { RobotLink.estop(); controlActive = false },
        )

        Row(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 3D 视口
            Box(
                Modifier
                    .weight(1.45f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.viewport)
                    .border(1.dp, c.line, RoundedCornerShape(16.dp)),
            ) {
                LiveModelView(Modifier.fillMaxSize(), background = c.viewport, light = !dark)
                Row(
                    Modifier.align(Alignment.TopStart).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    val live = status == LinkStatus.Connected
                    SmallPill(
                        if (live) "● LIVE 遥测" else "○ 未连接",
                        if (live) c.greenBg else c.amberBg,
                        if (live) c.greenInk else c.amber,
                    )
                    SmallPill("URDF · 实时", c.chipBg, c.muted)
                }
                Row(
                    Modifier.align(Alignment.TopEnd).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    SmallPill("${capability?.jointOrder?.size ?: 24} DOF", c.chipBg, c.muted)
                    SmallPill("30 Hz", c.chipBg, c.muted)
                }
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                    Text(
                        "MODEL #${model?.seq ?: 0} · 24 关节",
                        color = c.muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                    )
                    Text(
                        "root ${capability?.baseLink ?: "base_link"} · ${telemetry?.let { "%.2f".format(it.yaw) } ?: "--"} rad",
                        color = c.faint,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                    )
                }
            }

            // 右栏
            Column(
                Modifier
                    .weight(0.92f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TelemetryCard(c, telemetry, status)
                SafetyCard(
                    c = c,
                    armed = armed,
                    estopLatched = estopLatched,
                    watchdog = watchdog,
                    onArm = { RobotLink.arm(); controlActive = true },
                    onRelease = { RobotLink.releaseEstop() },
                    onEstop = { RobotLink.estop(); controlActive = false },
                )
                JointCard(c, capability, model, Modifier.height(210.dp))
                if (error != null || event != null) {
                    Text(
                        error ?: event?.message ?: "",
                        color = if (error != null) c.red else c.amber,
                        fontSize = 10.sp,
                        maxLines = 2,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        GamepadBar(
            c = c,
            pad = pad,
            leftActive = leftActive,
            rightActive = rightActive,
            leftX = leftX,
            leftY = leftY,
            rightX = rightX,
            onLeft = { x, y, active -> leftX = x; leftY = y; leftActive = active },
            onRight = { x, active -> rightX = x; rightActive = active },
            onEstop = { RobotLink.estop(); controlActive = false },
        )
    }
}

@Composable
private fun TopBar(
    capability: CapabilityInfo?,
    status: LinkStatus,
    telemetry: Telemetry?,
    dark: Boolean,
    onToggleTheme: () -> Unit,
    onBack: () -> Unit,
    onOpenModel: () -> Unit,
    onEstop: () -> Unit,
) {
    val c = UrcColors.current
    val connected = status == LinkStatus.Connected
    Row(
        Modifier.fillMaxWidth().height(52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(c.surface2)
                .border(1.dp, c.line, CircleShape).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) { Text("‹", color = c.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(capability?.robotName ?: "未连接", color = c.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                capability?.form ?: "controller",
                color = c.muted, fontSize = 10.sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier.size(7.dp).clip(CircleShape)
                .background(if (connected) c.green else c.amber),
        )
        Spacer(Modifier.width(5.dp))
        Text(if (connected) "LIVE" else status.name, color = if (connected) c.greenInk else c.amber,
            fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        SmallPill("◉ URDF", c.greenBg, c.greenInk)
        Spacer(Modifier.width(12.dp))
        Row(
            Modifier.clip(RoundedCornerShape(9.dp)).background(c.surface2)
                .border(1.dp, c.line, RoundedCornerShape(9.dp)).padding(3.dp),
        ) {
            Box(
                Modifier.clip(RoundedCornerShape(6.dp)).background(c.accent)
                    .padding(horizontal = 16.dp, vertical = 5.dp),
            ) { Text("驾驶控制", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            Box(
                Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpenModel)
                    .padding(horizontal = 16.dp, vertical = 5.dp),
            ) { Text("模型查看", color = c.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.weight(1f))
        SmallPill("◷ ${telemetry?.linkRttUs?.div(1000) ?: 0} ms", c.surface2, c.muted)
        Spacer(Modifier.width(6.dp))
        SmallPill("${capability?.telemetryHz ?: 30} Hz", c.surface2, c.muted)
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(c.surface2)
                .border(1.dp, c.line, RoundedCornerShape(9.dp)).clickable { onToggleTheme() },
            contentAlignment = Alignment.Center,
        ) { Text(if (dark) "☀" else "☾", color = c.muted, fontSize = 15.sp) }
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier.height(40.dp).clip(RoundedCornerShape(10.dp)).background(c.red)
                .clickable(onClick = onEstop).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(Color.White))
            Spacer(Modifier.width(8.dp))
            Text("急停", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun TelemetryCard(c: UrcPalette, t: Telemetry?, status: LinkStatus) {
    val connected = status == LinkStatus.Connected
    Column(
        Modifier.clip(RoundedCornerShape(13.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp)).padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("遥测", color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(if (connected) "TELEM" else "等待链路", color = c.faint, fontSize = 9.sp,
                fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(7.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Metric("${t?.batteryPct ?: 0}%", "电量", c, if ((t?.batteryPct ?: 0) in 1..25) c.amber else c.greenInk)
            Metric(if (t?.fsmState == 1) "ARMED" else "DISARM", "状态机", c, c.monoInk)
            Metric("${(t?.linkRttUs ?: 0) / 1000}ms", "延迟", c, c.greenInk)
            Metric("${t?.x ?: 0f}".take(5), "x", c, c.monoInk)
        }
    }
}

@Composable
private fun RowScope.Metric(v: String, k: String, c: UrcPalette, color: Color) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(v, color = color, fontFamily = FontFamily.Monospace, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(k, color = c.muted, fontSize = 9.sp)
    }
}

@Composable
private fun JointCard(c: UrcPalette, cap: CapabilityInfo?, model: com.urc.protocol.ModelState?, modifier: Modifier) {
    val joints = model?.jointPos ?: FloatArray(0)
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp)).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("关节角度", color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("${cap?.dof ?: 24} DOF · rad", color = c.faint, fontSize = 9.sp,
                fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(8.dp))
        if (joints.isEmpty()) {
            Text("等待 MODEL_STATE…", color = c.muted, fontSize = 11.sp)
        } else {
            val order = cap?.jointOrder ?: emptyList()
            for (i in 0 until minOf(12, joints.size)) {
                val name = order.getOrNull(i) ?: "joint${i + 1}"
                val v = joints[i]
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, color = c.muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(74.dp), maxLines = 1)
                    Box(
                        Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp))
                            .background(c.surface2),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(0.5f + (v.coerceIn(-1.5f, 1.5f) / 3f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(c.accent),
                        )
                    }
                    Text(
                        "%+.2f".format(v),
                        color = c.monoInk,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(52.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun SafetyCard(
    c: UrcPalette,
    armed: Boolean,
    estopLatched: Boolean,
    watchdog: Boolean,
    onArm: () -> Unit,
    onRelease: () -> Unit,
    onEstop: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp)).padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("安全状态", color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("SAFETY", color = c.faint, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SafetyChip(if (armed) "✓ 已 ARM" else "未 ARM", if (armed) c.greenBg else c.surface2,
                if (armed) c.greenInk else c.muted)
            SafetyChip(if (estopLatched) "急停锁存" else "急停未触发",
                if (estopLatched) c.redBg else c.surface2, if (estopLatched) c.red else c.muted)
            SafetyChip(if (watchdog) "看门狗触发" else "看门狗正常",
                if (watchdog) c.amberBg else c.surface2, if (watchdog) c.amber else c.greenInk)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            ActionButton(if (estopLatched) "释放急停" else "ARM", c.accent, Color.White,
                Modifier.weight(1f)) { if (estopLatched) onRelease() else onArm() }
            ActionButton("急停", c.red, Color.White, Modifier.weight(0.7f), onEstop)
        }
    }
}

@Composable
private fun RowScope.SafetyChip(text: String, bg: Color, fg: Color) {
    Box(
        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(bg).padding(vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

@Composable
private fun ActionButton(
    text: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier.height(30.dp).clip(RoundedCornerShape(9.dp)).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
}

@Composable
private fun GamepadBar(
    c: UrcPalette,
    pad: GamepadState,
    leftActive: Boolean,
    rightActive: Boolean,
    leftX: Float,
    leftY: Float,
    rightX: Float,
    onLeft: (Float, Float, Boolean) -> Unit,
    onRight: (Float, Boolean) -> Unit,
    onEstop: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(86.dp).clip(RoundedCornerShape(14.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column {
            Text("左摇杆 · 平移", color = c.faint, fontSize = 9.sp)
            Spacer(Modifier.height(3.dp))
            TouchStick(
                c, sizeDp = 56,
                knobX = if (leftActive) leftX else pad.leftX,
                knobY = if (leftActive) leftY else pad.leftY,
                onChange = { x, y, active -> onLeft(x, y, active) },
            )
        }
        Column {
            Text("右摇杆 · 转向", color = c.faint, fontSize = 9.sp)
            Spacer(Modifier.height(3.dp))
            TouchStick(
                c, sizeDp = 56,
                knobX = if (rightActive) rightX else pad.rightX,
                knobY = 0f,
                onChange = { x, _, active -> onRight(x, active) },
            )
        }
        Column {
            Text("轴值", color = c.faint, fontSize = 9.sp)
            Text(
                "x %+.2f\ny %+.2f\nω %+.2f".format(
                    if (leftActive) leftX else pad.leftX,
                    if (leftActive) leftY else pad.leftY,
                    if (rightActive) rightX else pad.rightX,
                ),
                color = c.monoInk, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                lineHeight = 15.sp,
            )
        }
        Column(Modifier.width(120.dp)) {
            Text("按键位", color = c.faint, fontSize = 9.sp)
            Text(
                pad.buttonLabels().joinToString(" ").ifBlank { "无" },
                color = if (pad.buttonLabels().isEmpty()) c.faint else c.greenInk,
                fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 2,
            )
        }
        Spacer(Modifier.weight(1f))
        SmallPill(if (pad.connected) "● 手柄已连接" else "○ 触控驾驶", c.surface2, c.muted)
        Spacer(Modifier.width(8.dp))
        SmallPill("velocity · mode 0", c.greenBg, c.greenInk)
        Spacer(Modifier.width(8.dp))
        SmallPill("20 ms CTRL", c.surface2, c.muted)
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.width(74.dp).height(44.dp).clip(RoundedCornerShape(11.dp)).background(c.red)
                .clickable(onClick = onEstop),
            contentAlignment = Alignment.Center,
        ) { Text("急停", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) }
    }
}

@Composable
private fun TouchStick(
    c: UrcPalette,
    sizeDp: Int,
    knobX: Float,
    knobY: Float,
    onChange: (Float, Float, Boolean) -> Unit,
) {
    val size = sizeDp.dp
    var drag by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(c.surface2)
            .border(1.dp, c.line, CircleShape)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val center = Offset(this.size.width / 2f, this.size.height / 2f)
                        drag = offset - center
                        val r = this.size.width / 2f
                        onChange((drag.x / r).coerceIn(-1f, 1f), (drag.y / r).coerceIn(-1f, 1f), true)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val r = this.size.width / 2f
                        drag += change.position - change.previousPosition
                        val d = if (drag.getDistance() > r) drag * (r / drag.getDistance()) else drag
                        drag = d
                        onChange((d.x / r).coerceIn(-1f, 1f), (d.y / r).coerceIn(-1f, 1f), true)
                    },
                    onDragEnd = { drag = Offset.Zero; onChange(0f, 0f, false) },
                    onDragCancel = { drag = Offset.Zero; onChange(0f, 0f, false) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.toPx() / 2f
            val knob = Offset(r + knobX * (r - 12.dp.toPx()), r + knobY * (r - 12.dp.toPx()))
            drawCircle(c.accent.copy(alpha = 0.16f), radius = r - 4.dp.toPx())
            drawCircle(c.accent, radius = 13.dp.toPx(), center = knob)
        }
    }
}
