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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urc.controller.robot.LinkStatus
import com.urc.controller.robot.RobotLink
import com.urc.protocol.Telemetry

/** 模型管理页：真实 CAPS + 遥测 + 共用 3D 视口。 */
@Composable
fun ModelScreen(pad: com.urc.controller.input.GamepadState, onBack: () -> Unit, onOpenViewer: () -> Unit) {
    val c = UrcColors.current
    val dark = LocalDarkTheme.current
    val toggle = LocalToggleTheme.current
    val status by RobotLink.status.collectAsState()
    val capability by RobotLink.capability.collectAsState()
    val telemetry by RobotLink.telemetry.collectAsState()
    val model by RobotLink.model.collectAsState()

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        // top bar
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(c.surface2)
                    .border(1.dp, c.line, CircleShape).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Text("‹", color = c.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(capability?.robotName ?: "M20_Piper", color = c.ink, fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold)
                Text("模型 / 关节限位", color = c.muted, fontSize = 10.sp)
            }
            Spacer(Modifier.width(12.dp))
            SmallPill(
                if (status == LinkStatus.Connected) "● LIVE 已连接" else "○ 未连接",
                if (status == LinkStatus.Connected) c.greenBg else c.amberBg,
                if (status == LinkStatus.Connected) c.greenInk else c.amber,
            )
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.clip(RoundedCornerShape(9.dp)).background(c.ink)
                    .clickable(onClick = onOpenViewer).padding(horizontal = 12.dp, vertical = 7.dp),
            ) { Text("打开 3D 模型 ›", color = c.bg, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Row(
                Modifier.clip(RoundedCornerShape(9.dp)).background(c.surface2)
                    .border(1.dp, c.line, RoundedCornerShape(9.dp)).padding(3.dp),
            ) {
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onBack)
                        .padding(horizontal = 16.dp, vertical = 5.dp),
                ) { Text("驾驶控制", color = c.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(c.accent)
                        .padding(horizontal = 16.dp, vertical = 5.dp),
                ) { Text("模型查看", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.weight(1f))
            SmallPill("◷ ${telemetry?.linkRttUs?.div(1000) ?: 0} ms", c.surface2, c.muted)
            Spacer(Modifier.width(6.dp))
            SmallPill("${capability?.telemetryHz ?: 30} Hz", c.surface2, c.muted)
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(c.surface2)
                    .border(1.dp, c.line, RoundedCornerShape(9.dp)).clickable { toggle() },
                contentAlignment = Alignment.Center,
            ) { Text(if (dark) "☀" else "☾", color = c.muted, fontSize = 15.sp) }
        }

        Row(
            Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.weight(1.5f).fillMaxHeight().clip(RoundedCornerShape(16.dp))
                    .background(c.viewport).border(1.dp, c.line, RoundedCornerShape(16.dp)),
            ) {
                LiveModelView(Modifier.fillMaxSize(), background = c.viewport, light = !dark)
                Row(Modifier.align(Alignment.TopStart).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    SmallPill("● LIVE", c.greenBg, c.greenInk)
                    SmallPill("URDF 预览", c.chipBg, c.muted)
                }
                Text(
                    "拖动旋转 · 双指缩放",
                    color = c.faint, fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                )
            }

            Column(
                Modifier.weight(0.95f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatsCard(c, capability, model)
                JointsCard(c, capability, model)
                BundleCard(c, capability)
            }
        }
    }
}

@Composable
private fun StatsCard(
    c: UrcPalette,
    cap: com.urc.controller.robot.CapabilityInfo?,
    model: com.urc.protocol.ModelState?,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp)).padding(14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Stat("${cap?.jointOrder?.size ?: 26}", "JOINTS", c)
        Stat("${cap?.dof ?: 24}", "DOF", c)
        Stat("${model?.jointPos?.size ?: "--"}", "STATE", c)
        Stat(cap?.modelFormat?.substringBefore('/') ?: "urdf", "FORMAT", c)
    }
}

@Composable
private fun Stat(v: String, k: String, c: UrcPalette) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(v, color = c.monoInk, fontFamily = FontFamily.Monospace, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(k, color = c.muted, fontSize = 9.sp)
    }
}

@Composable
private fun JointsCard(
    c: UrcPalette,
    cap: com.urc.controller.robot.CapabilityInfo?,
    model: com.urc.protocol.ModelState?,
) {
    val joints = model?.jointPos ?: FloatArray(0)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp)).padding(12.dp),
    ) {
        Row {
            Text("关节角度", color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("24 DOF · rad", color = c.faint, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(8.dp))
        if (joints.isEmpty()) {
            Text("等待 MODEL_STATE…", color = c.muted, fontSize = 11.sp)
        } else {
            val order = cap?.jointOrder ?: emptyList()
            for (i in 0 until joints.size) {
                val name = order.getOrNull(i) ?: "joint${i + 1}"
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = c.muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(80.dp), maxLines = 1)
                    Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(c.surface2)) {
                        val frac = (0.5f + joints[i].coerceIn(-1.5f, 1.5f) / 3f).coerceIn(0f, 1f)
                        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(c.accent))
                    }
                    Text("%+.2f".format(joints[i]), color = c.monoInk, fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace, modifier = Modifier.width(52.dp),
                        textAlign = TextAlign.End)
                }
            }
        }
    }
}

@Composable
private fun BundleCard(c: UrcPalette, cap: com.urc.controller.robot.CapabilityInfo?) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp)).padding(14.dp),
    ) {
        Row {
            Text("模型包", color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("BUNDLE", color = c.faint, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(6.dp))
        KV("格式", cap?.modelFormat?.ifBlank { "--" } ?: "--", c)
        KV("bundle hash", cap?.bundleHash?.take(16)?.plus("…") ?: "--", c)
        KV("joint hash", cap?.jointOrderHash?.toString() ?: "--", c)
        KV("base link", cap?.baseLink?.ifBlank { "--" } ?: "--", c)
        KV("web port", cap?.webPort?.toString() ?: "--", c)
        KV("token", if (cap?.modelToken.isNullOrBlank()) "无" else "按会话下发", c)
    }
}

@Composable
private fun KV(k: String, v: String, c: UrcPalette) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(k, color = c.muted, fontSize = 10.sp)
        Spacer(Modifier.weight(1f))
        Text(v, color = c.monoInk, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
    }
}
