package com.urc.controller.ui

import java.util.Locale

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urc.controller.data.JointUi
import com.urc.controller.data.RobotProfile
import com.urc.controller.data.RobotTelemetry
import com.urc.controller.data.fakeRobotProfile
import com.urc.controller.data.fakeTelemetry
import com.urc.controller.input.GamepadState

/**
 * 模型页：大 URDF 视窗 + 关节状态/限位 + 遥测卡片。
 *
 * 与驾驶页共用 [UrdfPanel] 和 [fakeTelemetry]；返回按钮或“驾驶”Tab 回到驾驶页。
 */
@Composable
fun ModelScreen(pad: GamepadState, onBack: () -> Unit, onOpenViewer: () -> Unit) {
    val tick = rememberTicker()
    val telemetry = fakeTelemetry(tick, pad)
    val profile = fakeRobotProfile

    Column(
        Modifier
            .fillMaxSize()
            .background(UrcBg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        ModelTopBar(profile, onBack, onOpenViewer)
        Row(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            UrdfPanel(
                telemetry = telemetry,
                pad = pad,
                modifier = Modifier.weight(1.5f).fillMaxHeight(),
            )
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatRow(profile)
                JointLimitCard(telemetry, profile)
                TelemetryCard(profile)
                BundleCard(profile)
            }
        }
    }
}

@Composable
private fun ModelTopBar(profile: RobotProfile, onBack: () -> Unit, onOpenViewer: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleButton("‹", onClick = onBack)
        Spacer(Modifier.width(8.dp))
        Text(profile.name, color = UrcInk, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.size(5.dp).clip(CircleShape).background(UrcGreen))
        Spacer(Modifier.width(4.dp))
        Text("已连接", color = UrcGreenInk, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Pill("◉ URDF 同步", bg = UrcGreenSoft, fg = UrcGreenInk)
        Spacer(Modifier.width(6.dp))
        Pill(
            "打开 3D 模型 ›",
            bg = UrcInk,
            fg = Color.White,
            modifier = Modifier.clickable(onClick = onOpenViewer),
        )
        Spacer(Modifier.width(12.dp))
        UrcTabs(MainTab.Model) { tab ->
            if (tab == MainTab.Drive) onBack()
        }
        Spacer(Modifier.weight(1f))
        Pill("◷ ${profile.linkRttMs} ms", bg = UrcSoft, fg = Color(0xFF4A4944))
        Spacer(Modifier.width(5.dp))
        Pill("${profile.battery}%", bg = UrcSoft, fg = Color(0xFF4A4944))
        Spacer(Modifier.width(5.dp))
        Pill("ARMED", bg = UrcGreenSoft, fg = UrcGreenInk)
    }
}

@Composable
private fun StatRow(profile: RobotProfile) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatCard(value = "${profile.jointCount}", label = "JOINTS", modifier = Modifier.weight(1f))
        StatCard(value = "${profile.stateAgeMs} ms", label = "STATE AGE", modifier = Modifier.weight(1f))
        StatCard(value = "✓", label = "ORDER", valueColor = UrcGreenInk, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun StatCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    valueColor: Color = UrcInk,
) {
    Surface(
        modifier.height(44.dp),
        color = Color.White,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, UrcLine),
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 9.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(value, color = valueColor, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            Text(label, color = UrcMuted, fontSize = 6.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
        }
    }
}

@Composable
private fun JointLimitCard(telemetry: RobotTelemetry, profile: RobotProfile) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Color.White,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, UrcLine),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("关节状态", color = UrcInk, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.width(4.dp))
                Text("${telemetry.joints.size} / ${profile.jointCount}", color = UrcMuted, fontSize = 7.sp)
                Spacer(Modifier.weight(1f))
                Pill("HASH 一致", bg = UrcGreenSoft, fg = UrcGreenInk)
            }
            Spacer(Modifier.height(3.dp))
            telemetry.joints.forEach { joint ->
                JointLimitRow(joint)
            }
            val warnJoint = telemetry.joints.firstOrNull { it.nearLimit }
            if (warnJoint != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(UrcWarnSoft)
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                ) {
                    Text(
                        "⚠ ${warnJoint.name} 接近限位 ${fmt(warnJoint.value)} / ${fmt(warnJoint.maxRad)}",
                        color = Color(0xFFB4481F),
                        fontSize = 6.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun JointLimitRow(joint: JointUi) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(27.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(82.dp)) {
            Text(
                joint.name,
                color = if (joint.nearLimit) Color(0xFFB4481F) else Color(0xFF2E2D2A),
                fontSize = 7.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(joint.label, color = UrcMuted, fontSize = 6.sp)
        }
        Box(
            Modifier
                .weight(1f)
                .height(5.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(UrcSoft),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(joint.limitProgress)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (joint.nearLimit) UrcOrange else Color(0xFFFF8A4C)),
            )
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.width(46.dp), horizontalAlignment = Alignment.End) {
            Text(
                fmt(joint.value),
                color = if (joint.nearLimit) Color(0xFFB4481F) else Color(0xFF2E2D2A),
                fontSize = 7.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
            )
            Text(
                "/ ${fmt(joint.maxRad)}",
                color = UrcMuted,
                fontSize = 5.5.sp,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun TelemetryCard(profile: RobotProfile) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Color.White,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, UrcLine),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("遥测", color = UrcInk, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.width(4.dp))
                Text("20 Hz", color = UrcMuted, fontSize = 7.sp)
                Spacer(Modifier.weight(1f))
                Pill("● 实时", bg = UrcGreenSoft, fg = UrcGreenInk)
            }
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TelemetryCell("FSM / 模式", profile.fsm, Modifier.weight(1f))
                TelemetryCell("链路", "${profile.linkRttMs} ms · ${profile.linkLossPct}%", Modifier.weight(1f))
            }
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TelemetryCell("电量", "${profile.battery}% · ${profile.voltage} V", Modifier.weight(1f))
                TelemetryCell("策略", "${profile.strategy} · ${profile.strategyHz} Hz", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TelemetryCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = UrcMuted, fontSize = 6.sp, fontWeight = FontWeight.Bold)
        Text(value, color = Color(0xFF2E2D2A), fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

@Composable
private fun BundleCard(profile: RobotProfile) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Color.White,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, UrcLine),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(UrcGreenSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text("✓", color = UrcGreenInk, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(profile.modelBundle, color = UrcInk, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "SHA-256 校验通过 · ${profile.modelSizeMb} MB",
                    color = UrcMuted,
                    fontSize = 6.sp,
                )
            }
            Pill("已缓存 ✓", bg = UrcGreenSoft, fg = UrcGreenInk)
        }
    }
}

private fun fmt(value: Float): String = String.format(Locale.US, "%+.2f", value)