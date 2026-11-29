package com.urc.controller.data

import com.urc.controller.input.GamepadState

data class JointUi(
    val name: String,
    val label: String,
    val value: Float,
    val ratio: Float,
    val warn: Boolean = false,
)

data class RobotTelemetry(
    val t: Float,
    val legSwing: Float,
    val bodyPitch: Float,
    val yaw: Float,
    val joints: List<JointUi>,
    val linkMs: Int = 18,
    val battery: Int = 86,
    val fps: Int = 30,
    val armed: Boolean = true,
    val recordSeconds: Int = 42,
)

private fun legAngle(t: Float, index: Int, pad: GamepadState): Float {
    val phase = t * 2.6f + index * 0.9f
    return (kotlin.math.sin(phase) * 0.18f + pad.leftY * 0.35f).coerceIn(-0.6f, 0.6f)
}

/** MVP 假数据：关节正弦 + 物理摇杆影响，后续由 core:protocol 的 MODEL_STATE 替换。 */
fun fakeTelemetry(t: Float, pad: GamepadState): RobotTelemetry {
    val swing = (kotlin.math.sin(t * 2.2f) * 0.22f + pad.leftX * 0.45f).coerceIn(-0.7f, 0.7f)
    val joints = listOf(
        JointUi("FL_hip", "前左髋", legAngle(t, 0, pad), 0.46f),
        JointUi("FL_thigh", "前左大腿", legAngle(t, 1, pad), 0.34f),
        JointUi("FR_calf", "前右小腿", legAngle(t, 2, pad).coerceAtLeast(0.55f), 0.82f, warn = true),
        JointUi("RL_hip", "后左髋", legAngle(t, 3, pad), 0.48f),
    )
    return RobotTelemetry(
        t = t,
        legSwing = swing,
        bodyPitch = pad.leftY * 4f,
        yaw = pad.rightX * 24f,
        joints = joints,
        recordSeconds = 42 + (t * 0.6f).toInt(),
        armed = true,
    )
}
