package com.urc.controller.ui

import java.util.Locale

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urc.controller.data.RobotProfile
import com.urc.controller.data.RobotTelemetry
import com.urc.controller.data.fakeRobotProfile
import com.urc.controller.input.GamepadState
import kotlin.math.sin

@Composable
fun UrdfPanel(
    telemetry: RobotTelemetry,
    pad: GamepadState,
    modifier: Modifier = Modifier,
    profile: RobotProfile = fakeRobotProfile,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.verticalGradient(listOf(Color(0xFFF8F7F3), Color(0xFFEFEEE8))),
            )
            .border(1.dp, UrcLine, RoundedCornerShape(20.dp)),
    ) {
        RobotCanvas(telemetry, pad, Modifier.fillMaxSize())
        Box(
            Modifier
                .fillMaxSize()
                .padding(9.dp),
        ) {
            Box(Modifier.align(Alignment.TopStart)) {
                DarkInfoChip("● URDF · ${profile.modelFile} · ${profile.jointCount} joints")
            }
            Box(Modifier.align(Alignment.TopEnd)) {
                DarkInfoChip("MODEL_STATE 30 Hz · ${profile.stateAgeMs} ms", green = true)
            }
        }
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .padding(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LightChip("● 实际关节")
            Spacer(Modifier.width(5.dp))
            LightChip("○ 目标姿态")
        }
        val warnJoint = telemetry.joints.firstOrNull { it.nearLimit }
        if (warnJoint != null) {
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(UrcWarnSoft)
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                ) {
                    Text(
                        "${warnJoint.name} 接近限位 ${fmt(warnJoint.value)} / ${fmt(warnJoint.maxRad)}",
                        color = Color(0xFFB4481F),
                        fontSize = 6.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/**
 * 机器人 Canvas，可独立用于连接页主视觉或模型页大视窗。
 * [anchorX] 控制机身水平锚点，[showLabels] 在连接页等小尺寸场景可关闭关节标注。
 */
@Composable
fun RobotCanvas(
    telemetry: RobotTelemetry,
    pad: GamepadState,
    modifier: Modifier = Modifier,
    grid: Boolean = true,
    anchorX: Float = 0.34f,
    showLabels: Boolean = true,
) {
    Canvas(modifier) {
        if (grid) drawGrid()
        drawRobot(telemetry, pad, anchorX = anchorX, showLabels = showLabels)
    }
}

private fun DrawScope.drawGrid() {
    val step = 34.dp.toPx()
    var x = 0f
    while (x < size.width) {
        drawLine(Color(0x0F78736A), Offset(x, size.height * 0.52f), Offset(x, size.height), 1f)
        x += step
    }
    var y = size.height * 0.52f
    while (y < size.height) {
        drawLine(Color(0x0C78736A), Offset(0f, y), Offset(size.width, y), 1f)
        y += step
    }
}

private fun DrawScope.drawRobot(
    telemetry: RobotTelemetry,
    pad: GamepadState,
    anchorX: Float = 0.34f,
    showLabels: Boolean = true,
) {
    val w = size.width
    val h = size.height
    val ground = h * 0.78f
    val scale = minOf(w / 900f, h / 520f).coerceAtLeast(0.72f)
    val bodyW = 240f * scale
    val bodyH = 82f * scale
    val bodyX = w * anchorX - bodyW / 2f
    val bodyY = h * 0.47f
    val headW = 94f * scale
    val headH = 82f * scale
    val headX = bodyX + bodyW - 12f * scale
    val headY = bodyY - 22f * scale

    val swing = telemetry.legSwing
    val pitch = (pad.leftY * 10f)
    drawOvalShadow(bodyX + bodyW / 2f, ground + 8f, bodyW * 0.95f)

    // 后端（后腿）
    drawLegs(bodyX, bodyY, bodyH, ground, scale, swing, back = true)
    // 身体
    drawRoundRect(
        color = Color(0xFFFDFCF9),
        topLeft = Offset(bodyX, bodyY + pitch),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(36f * scale),
    )
    drawRoundRect(
        color = Color(0xFFD8D4CA),
        topLeft = Offset(bodyX, bodyY + pitch),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(36f * scale),
        style = Stroke(1.2f * scale),
    )
    // 头部
    drawRoundRect(
        color = Color(0xFFFDFCF9),
        topLeft = Offset(headX, headY + pitch),
        size = Size(headW, headH),
        cornerRadius = CornerRadius(34f * scale),
    )
    drawRoundRect(
        color = Color(0xFFD8D4CA),
        topLeft = Offset(headX, headY + pitch),
        size = Size(headW, headH),
        cornerRadius = CornerRadius(34f * scale),
        style = Stroke(1.2f * scale),
    )
    // 橙色“耳朵”
    val cap = Path().apply {
        moveTo(headX + headW * 0.26f, headY + pitch)
        lineTo(headX + headW * 0.42f, headY - 30f * scale + pitch)
        lineTo(headX + headW * 0.58f, headY - 16f * scale + pitch)
        lineTo(headX + headW * 0.78f, headY - 26f * scale + pitch)
        lineTo(headX + headW * 0.70f, headY + pitch)
        close()
    }
    drawPath(cap, Color(0xFFFF5A1F))
    // 眼睛
    val eyeY = headY + headH * 0.48f + pitch
    drawCircle(Color(0xFF151515), 16f * scale, Offset(headX + headW * 0.34f, eyeY))
    drawCircle(Color(0xFF151515), 16f * scale, Offset(headX + headW * 0.66f, eyeY))
    drawCircle(Color(0xFF3B3B38), 6f * scale, Offset(headX + headW * 0.34f, eyeY))
    drawCircle(Color(0xFF3B3B38), 6f * scale, Offset(headX + headW * 0.66f, eyeY))
    drawCircle(Color.White, 2.4f * scale, Offset(headX + headW * 0.31f, eyeY - 5f * scale))
    drawCircle(Color.White, 2.4f * scale, Offset(headX + headW * 0.63f, eyeY - 5f * scale))

    // 前端（前腿）覆盖身体
    drawLegs(bodyX, bodyY, bodyH, ground, scale, swing, back = false)

    // 关节热点
    jointDots(bodyX, bodyY, bodyW, bodyH, scale, swing, telemetry, pitch)

    // 标签
    if (showLabels) {
        val paint = Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.rgb(80, 79, 74)
            textSize = 10.dp.toPx()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val warnPaint = Paint(paint).apply { color = android.graphics.Color.rgb(180, 72, 31) }
        val calf = telemetry.joints.getOrNull(2)
        drawContext.canvas.nativeCanvas.apply {
            drawText("FL_hip ${fmt(telemetry.joints[0].value)}", w * 0.15f, h * 0.38f, paint)
            if (calf != null) {
                drawText("${calf.name} ${fmt(calf.value)}", w * 0.80f, h * 0.31f, warnPaint)
            }
            drawText("RL_hip ${fmt(telemetry.joints[3].value)}", w * 0.80f, h * 0.68f, paint)
        }
    }
}

private fun DrawScope.drawLegs(
    bodyX: Float,
    bodyY: Float,
    bodyH: Float,
    ground: Float,
    scale: Float,
    swing: Float,
    back: Boolean,
) {
    val hipY = bodyY + bodyH * 0.82f
    val hips = if (back) {
        listOf(bodyX + 46f * scale, bodyX + 190f * scale)
    } else {
        listOf(bodyX + 30f * scale, bodyX + 205f * scale)
    }
    hips.forEachIndexed { index, hipX ->
        val phase = swing * (if (index == 0) 1f else -0.8f)
        val kneeX = hipX + phase * 34f * scale
        val kneeY = ground - 74f * scale
        val footX = hipX + phase * 58f * scale
        val footY = ground - 10f * scale
        val color = if (back) Color(0xFFE9E6DF) else Color(0xFFF3F1EB)
        drawLine(color, Offset(hipX, hipY), Offset(kneeX, kneeY), 18f * scale, StrokeCap.Round)
        drawLine(color, Offset(kneeX, kneeY), Offset(footX, footY), 16f * scale, StrokeCap.Round)
        drawCircle(Color(0xFF1B1B19), 8f * scale, Offset(footX, footY))
        drawCircle(Color(0xFF55534E), 3f * scale, Offset(footX, footY - 2f * scale))
    }
}

private fun DrawScope.jointDots(
    bodyX: Float,
    bodyY: Float,
    bodyW: Float,
    bodyH: Float,
    scale: Float,
    swing: Float,
    telemetry: RobotTelemetry,
    pitch: Float,
) {
    val hipY = bodyY + bodyH * 0.82f + pitch
    val dots = listOf(
        Offset(bodyX + 30f * scale, hipY),
        Offset(bodyX + 205f * scale, hipY),
    )
    dots.forEach { dot ->
        drawCircle(Color(0x33FF5A1F), 22f * scale, dot)
        drawCircle(Color(0xFFFF5A1F), 7f * scale, dot)
        drawCircle(Color.White, 2.4f * scale, dot)
    }
    drawCircle(Color(0xFFFF5A1F), 5f * scale, Offset(bodyX + bodyW * 0.48f, bodyY + bodyH * 0.5f + pitch))
    drawCircle(Color(0xFFD9D6CF), 5f * scale, Offset(bodyX + bodyW * 0.58f, bodyY + bodyH * 0.5f + pitch))
}

private fun DrawScope.drawOvalShadow(cx: Float, cy: Float, width: Float) {
    drawOval(
        color = Color(0x3D9C968B),
        topLeft = Offset(cx - width / 2f, cy - 10f),
        size = Size(width, 22f),
    )
}

private fun fmt(value: Float): String = String.format(Locale.US, "%+.2f", value)

@Composable
private fun DarkInfoChip(text: String, green: Boolean = false) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = 0.84f))
            .border(1.dp, UrcLine, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Text(text, color = if (green) UrcGreenInk else Color(0xFF6E6D68), fontSize = 6.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LightChip(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = 0.8f))
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Text(text, color = Color(0xFF6E6D68), fontSize = 6.sp, fontWeight = FontWeight.Bold)
    }
}