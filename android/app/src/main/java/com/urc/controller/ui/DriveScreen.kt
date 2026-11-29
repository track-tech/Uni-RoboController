package com.urc.controller.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urc.controller.R
import com.urc.controller.data.RobotTelemetry
import com.urc.controller.data.fakeTelemetry
import com.urc.controller.input.GamepadState
import kotlinx.coroutines.delay

@Composable
fun DriveScreen(pad: GamepadState) {
    var tick by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = System.nanoTime()
        while (true) {
            tick = (System.nanoTime() - start) / 1_000_000_000f
            delay(33)
        }
    }
    val telemetry = fakeTelemetry(tick, pad)

    Column(
        Modifier
            .fillMaxSize()
            .background(UrcBg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        TopBar(telemetry, pad)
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
                modifier = Modifier
                    .weight(1.35f)
                    .fillMaxHeight(),
            )
            Column(
                Modifier
                    .weight(0.9f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CameraPanel(Modifier.weight(0.95f))
                JointPanel(telemetry, Modifier.weight(0.95f))
                PadCard(pad)
            }
        }
        Spacer(Modifier.height(7.dp))
        MappingBar(pad)
    }
}

@Composable
private fun TopBar(telemetry: RobotTelemetry, pad: GamepadState) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleButton("‹")
        Spacer(Modifier.width(8.dp))
        Text("L4W4-036", color = UrcInk, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.size(5.dp).clip(CircleShape).background(if (pad.connected) UrcGreen else UrcMuted))
        Spacer(Modifier.width(4.dp))
        Text(if (pad.connected) "已连接" else "演示数据", color = UrcGreenInk, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Pill("◉ URDF 同步", bg = UrcGreenSoft, fg = UrcGreenInk)
        Spacer(Modifier.width(12.dp))
        Tabs()
        Spacer(Modifier.weight(1f))
        Pill("◷ ${telemetry.linkMs} ms", bg = UrcSoft, fg = Color(0xFF4A4944))
        Spacer(Modifier.width(5.dp))
        Pill("${telemetry.battery}%", bg = UrcSoft, fg = Color(0xFF4A4944))
        Spacer(Modifier.width(5.dp))
        Pill("ARMED", bg = UrcGreenSoft, fg = UrcGreenInk)
        Spacer(Modifier.width(5.dp))
        Pill("● REC 00:${telemetry.recordSeconds}", bg = Color(0xFFFDECE8), fg = Color(0xFFC53A27))
    }
}

@Composable
private fun Tabs() {
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(UrcSoft)
            .padding(3.dp),
    ) {
        listOf("驾驶", "模型", "地图").forEachIndexed { index, label ->
            Box(
                Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (index == 0) Color.White else Color.Transparent)
                    .clickable { }
                    .padding(horizontal = 13.dp, vertical = 5.dp),
            ) {
                Text(
                    label,
                    color = if (index == 0) UrcInk else UrcMuted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun CameraPanel(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFFBBD6E6))
            .border(1.dp, UrcLine, RoundedCornerShape(18.dp)),
    ) {
        Image(
            painter = painterResource(id = R.drawable.video_field),
            contentDescription = "实时相机画面占位",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.16f), Color.Transparent, Color.Black.copy(alpha = 0.18f)),
                    ),
                ),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DarkChip("CAM 1080P")
            Spacer(Modifier.width(4.dp))
            DarkChip("TRACK 1.4 m")
            Spacer(Modifier.weight(1f))
            Pill("38 ms", bg = Color(0xFFE7F5EC), fg = UrcGreenInk)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(9.dp).clip(CircleShape).background(UrcRed))
        }
        Box(
            Modifier
                .align(Alignment.Center)
                .size(width = 96.dp, height = 68.dp)
                .border(1.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(4.dp)),
        )
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DarkChip("AUTO")
            Spacer(Modifier.width(4.dp))
            DarkChip("H.264")
            Spacer(Modifier.width(4.dp))
            DarkChip("4h12m")
        }
    }
}

@Composable
private fun JointPanel(telemetry: RobotTelemetry, modifier: Modifier = Modifier) {
    Surface(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp)),
        color = Color.White,
        border = androidx.compose.foundation.BorderStroke(1.dp, UrcLine),
        shape = RoundedCornerShape(17.dp),
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("实时关节", color = UrcInk, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.width(5.dp))
                Text("16 DOF", color = UrcMuted, fontSize = 8.sp)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(5.dp).clip(CircleShape).background(UrcGreen))
                Spacer(Modifier.width(3.dp))
                Text("与 URDF 同步", color = UrcGreenInk, fontSize = 7.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(5.dp))
            telemetry.joints.forEach { joint ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(joint.name, color = if (joint.warn) Color(0xFFB4481F) else Color(0xFF2E2D2A), fontSize = 7.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp))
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
                                .fillMaxWidth(joint.ratio.coerceIn(0.03f, 1f))
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (joint.warn) UrcOrange else Color(0xFFFF8A4C)),
                        )
                    }
                    Text(
                        String.format("%+.2f", joint.value),
                        color = if (joint.warn) Color(0xFFB4481F) else Color(0xFF2E2D2A),
                        fontSize = 7.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(42.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun PadCard(pad: GamepadState) {
    Surface(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp)),
        color = Color.White,
        border = androidx.compose.foundation.BorderStroke(1.dp, UrcLine),
        shape = RoundedCornerShape(15.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(UrcSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text("⊞", color = Color(0xFF2E2D2A), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(8.dp))
            Column {
                Text(if (pad.connected) "XBOX 手柄已连接" else "等待物理手柄", color = Color(0xFF2E2D2A), fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                Text("L 平移 · R 偏航 · RT/LT 云台", color = UrcMuted, fontSize = 7.sp)
            }
            Spacer(Modifier.weight(1f))
            Pill(if (pad.connected) "● 低延迟" else "未连接", bg = UrcGreenSoft, fg = UrcGreenInk)
        }
    }
}

@Composable
private fun MappingBar(pad: GamepadState) {
    Surface(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(12.dp)),
        color = Color.White,
        border = androidx.compose.foundation.BorderStroke(1.dp, UrcLine),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(if (pad.connected) UrcGreen else UrcMuted))
            Spacer(Modifier.width(5.dp))
            Text("物理手柄", color = if (pad.connected) UrcGreenInk else UrcMuted, fontSize = 7.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            KeyCap("L"); MapLabel("平移")
            KeyCap("R"); MapLabel("偏航")
            KeyCap("LT"); KeyCap("RT"); MapLabel("云台")
            KeyCap("A"); MapLabel("站立")
            KeyCap("B"); MapLabel("趴下")
            KeyCap("X"); MapLabel("策略")
            Spacer(Modifier.width(14.dp))
            KeyCap("Y", orange = true); MapLabel("急停 · 长按 1s 复位", warn = true)
        }
    }
}

@Composable
private fun MapLabel(text: String, warn: Boolean = false) {
    Text(text, color = if (warn) Color(0xFFB4481F) else UrcMuted, fontSize = 7.sp)
    Spacer(Modifier.width(7.dp))
}

@Composable
private fun KeyCap(text: String, orange: Boolean = false) {
    Box(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (orange) UrcOrange else UrcInk)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        Text(text, color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.ExtraBold)
    }
    Spacer(Modifier.width(3.dp))
}

@Composable
private fun Pill(text: String, bg: Color, fg: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 5.dp),
    ) {
        Text(text, color = fg, fontSize = 7.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DarkChip(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.38f))
            .padding(horizontal = 5.dp, vertical = 3.dp),
    ) {
        Text(text, color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CircleButton(text: String) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(UrcSoft)
            .clickable { },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = UrcInk, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}
