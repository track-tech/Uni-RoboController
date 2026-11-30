package com.urc.controller.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urc.controller.data.DeviceStatus
import com.urc.controller.data.NearbyDevice
import com.urc.controller.data.RecentConnection
import com.urc.controller.data.RobotProfile
import com.urc.controller.data.RobotTelemetry
import com.urc.controller.data.fakeNearbyDevices
import com.urc.controller.data.fakeRecentConnections
import com.urc.controller.data.fakeRobotProfile
import com.urc.controller.data.fakeTelemetry
import com.urc.controller.input.GamepadState

/**
 * 连接页：机器人主视觉 + 连接按钮 + 附近设备 + 最近连接。
 *
 * 本轮全部使用 [com.urc.controller.data.FakeRobot] 假数据，点击连接直接进入驾驶页，
 * 不发起任何网络请求；后续接入发现/配对协议时替换数据源即可。
 */
@Composable
fun ConnectScreen(onConnect: () -> Unit) {
    val tick = rememberTicker()
    val idlePad = remember { GamepadState() }
    val telemetry = fakeTelemetry(tick, idlePad)

    Row(
        Modifier
            .fillMaxSize()
            .background(UrcBg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HeroPane(
            profile = fakeRobotProfile,
            telemetry = telemetry,
            pad = idlePad,
            onConnect = onConnect,
            modifier = Modifier.weight(0.92f).fillMaxHeight(),
        )
        LibraryPane(
            profile = fakeRobotProfile,
            onConnect = onConnect,
            modifier = Modifier.weight(1.08f).fillMaxHeight(),
        )
    }
}

@Composable
private fun HeroPane(
    profile: RobotProfile,
    telemetry: RobotTelemetry,
    pad: GamepadState,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier,
        color = Color.White,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, UrcLine),
    ) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(
                        "UNI-ROBOCONTROLLER",
                        color = UrcOrange,
                        fontSize = 6.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.2.sp,
                    )
                    Text("连接", color = UrcInk, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                }
                Spacer(Modifier.weight(1f))
                Pill("● 演示数据", bg = UrcSoft, fg = UrcMuted)
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFFF8F7F3), Color(0xFFEFEEE8))))
                    .border(1.dp, UrcLine, RoundedCornerShape(18.dp)),
            ) {
                RobotCanvas(
                    telemetry = telemetry,
                    pad = pad,
                    modifier = Modifier.fillMaxSize(),
                    anchorX = 0.40f,
                    showLabels = false,
                )
                Box(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                    Pill("● 已配对", bg = UrcGreenSoft, fg = UrcGreenInk)
                }
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    Pill("LAN", bg = Color.White.copy(alpha = 0.86f), fg = Color(0xFF6E6D68))
                }
                Box(Modifier.align(Alignment.BottomStart).padding(8.dp)) {
                    Pill("固件 ${profile.firmware}", bg = Color.White.copy(alpha = 0.86f), fg = Color(0xFF6E6D68))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(profile.name, color = UrcInk, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "${profile.form} · 固件 ${profile.firmware} · 已配对",
                        color = UrcMuted,
                        fontSize = 7.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(UrcGreen))
                        Spacer(Modifier.width(4.dp))
                        Text("已就绪", color = UrcGreenInk, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("等待连接", color = UrcMuted, fontSize = 7.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            ConnectButton(onConnect)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryAction("⌗", "扫码配对", Modifier.weight(1f))
                SecondaryAction("⌁", "手动 IP", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ConnectButton(onConnect: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(UrcInk)
            .clickable(onClick = onConnect),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("连接并解锁", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.width(7.dp))
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(UrcOrange),
                contentAlignment = Alignment.Center,
            ) {
                Text("→", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun SecondaryAction(glyph: String, label: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(UrcSoft)
            .clickable { }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(glyph, color = UrcMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(4.dp))
        Text(label, color = Color(0xFF4A4944), fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LibraryPane(profile: RobotProfile, onConnect: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        SectionHeader(title = "附近设备", countText = "${fakeNearbyDevices.size} 台", pillText = "● 局域网")
        Spacer(Modifier.height(6.dp))
        fakeNearbyDevices.forEach { device ->
            DeviceCard(device = device, onConnect = onConnect, modifier = Modifier.fillMaxWidth().weight(1f))
            Spacer(Modifier.height(7.dp))
        }
        SectionHeader(title = "最近连接", countText = "仅本机")
        Spacer(Modifier.height(6.dp))
        fakeRecentConnections.forEach { recent ->
            RecentRow(recent = recent, onConnect = onConnect, modifier = Modifier.fillMaxWidth().weight(0.7f))
            Spacer(Modifier.height(6.dp))
        }
        Text(
            "假数据演示：连接不发起网络请求，直接进入驾驶页。",
            color = UrcMuted,
            fontSize = 7.sp,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "${profile.name} · ${profile.jointCount} DOF · ${profile.modelBundle}",
            color = UrcMuted.copy(alpha = 0.8f),
            fontSize = 6.sp,
        )
    }
}

@Composable
private fun SectionHeader(
    title: String,
    countText: String? = null,
    pillText: String? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = UrcInk, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
        if (countText != null) {
            Spacer(Modifier.width(5.dp))
            Text(countText, color = UrcMuted, fontSize = 7.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.weight(1f))
        if (pillText != null) {
            Pill(pillText, bg = UrcGreenSoft, fg = UrcGreenInk)
        }
    }
}

@Composable
private fun DeviceCard(device: NearbyDevice, onConnect: () -> Unit, modifier: Modifier = Modifier) {
    val online = device.status != DeviceStatus.Offline
    Surface(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = online, onClick = onConnect),
        color = Color.White,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, UrcLine),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (online) UrcWarnSoft else UrcSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text("◈", color = if (online) UrcOrange else UrcMuted, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(device.name, color = if (online) UrcInk else UrcMuted, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.width(6.dp))
                    DeviceStatusPill(device.status)
                }
                Spacer(Modifier.height(2.dp))
                Text(device.note, color = UrcMuted, fontSize = 7.sp)
                Text(device.signal, color = UrcMuted.copy(alpha = 0.75f), fontSize = 6.sp)
            }
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (online) UrcInk else UrcSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text("›", color = if (online) Color.White else UrcMuted, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DeviceStatusPill(status: DeviceStatus) {
    val (bg, fg) = when (status) {
        DeviceStatus.Paired -> UrcGreenSoft to UrcGreenInk
        DeviceStatus.Unpaired -> UrcWarnSoft to Color(0xFFB4481F)
        DeviceStatus.Offline -> UrcSoft to UrcMuted
    }
    Pill(status.label, bg = bg, fg = fg)
}

@Composable
private fun RecentRow(recent: RecentConnection, onConnect: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onConnect),
        color = Color.White,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, UrcLine),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(UrcGreen))
            Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f)) {
                Text(recent.name, color = Color(0xFF2E2D2A), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text("${recent.timeText} · ${recent.durationText}", color = UrcMuted, fontSize = 7.sp)
            }
            Text("›", color = UrcMuted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}
