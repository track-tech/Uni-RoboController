package com.urc.controller.data

import com.urc.controller.input.GamepadState
import kotlin.math.sin

/**
 * 假数据层：连接页、驾驶页、模型页共用。
 *
 * 后续接入协议时，只需把 [fakeRobotProfile] / [fakeNearbyDevices] / [fakeTelemetry]
 * 替换为 capability、TELEM 与 MODEL_STATE 的真实数据源，UI 不需要改动。
 */
data class JointUi(
    val name: String,
    val label: String,
    val value: Float,
    val ratio: Float,
    val minRad: Float,
    val maxRad: Float,
    val warn: Boolean = false,
) {
    /** 关节角在限位区间内的位置，0 = 下限，1 = 上限。 */
    val limitProgress: Float
        get() = ((value - minRad) / (maxRad - minRad)).coerceIn(0f, 1f)

    /** 是否接近/触及限位；接近限位时 UI 用橙色提示。 */
    val nearLimit: Boolean
        get() = warn || value >= maxRad - 0.08f || value <= minRad + 0.08f
}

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

/** 机器人静态信息：视觉稿里的型号、固件、URDF 包与链路参数。 */
data class RobotProfile(
    val name: String = "L4W4-036",
    val form: String = "四足机器人",
    val firmware: String = "1.0.3",
    val paired: Boolean = true,
    val jointCount: Int = 16,
    val modelFile: String = "model.glb",
    val modelBundle: String = "urdf_bundle · glb",
    val modelSizeMb: Float = 4.6f,
    val stateAgeMs: Int = 24,
    val linkRttMs: Int = 18,
    val linkLossPct: Float = 0.2f,
    val battery: Int = 86,
    val voltage: Float = 24.8f,
    val strategy: String = "default",
    val strategyHz: Int = 50,
    val fsm: String = "ARMED · 驾驶",
    val recordText: String = "REC 00:42",
)

enum class DeviceStatus(val label: String) {
    Paired("已配对"),
    Unpaired("未配对"),
    Offline("离线"),
}

data class NearbyDevice(
    val name: String,
    val note: String,
    val status: DeviceStatus,
    val signal: String,
)

data class RecentConnection(
    val name: String,
    val timeText: String,
    val durationText: String,
)

val fakeRobotProfile = RobotProfile()

val fakeNearbyDevices = listOf(
    NearbyDevice("Mock Quad", "四足 · 开发测试机", DeviceStatus.Unpaired, "信号良好"),
    NearbyDevice("B1 机械臂", "六轴 · 实验室", DeviceStatus.Offline, "信号弱"),
)

val fakeRecentConnections = listOf(
    RecentConnection("L4W4-036", "今天 14:02", "18 min"),
    RecentConnection("Mock Quad", "昨天 20:11", "6 min"),
)

private fun legAngle(t: Float, index: Int, pad: GamepadState): Float {
    val phase = t * 2.6f + index * 0.9f
    return (sin(phase) * 0.18f + pad.leftY * 0.35f).coerceIn(-0.6f, 0.6f)
}

/** MVP 假数据：关节正弦 + 物理摇杆影响，后续由 core:protocol 的 MODEL_STATE 替换。 */
fun fakeTelemetry(t: Float, pad: GamepadState): RobotTelemetry {
    val swing = (sin(t * 2.2f) * 0.22f + pad.leftX * 0.45f).coerceIn(-0.7f, 0.7f)
    // 前右小腿保持在限位附近，用于演示“接近限位”的橙色状态。
    val calf = (1.34f + sin(t * 1.9f) * 0.07f).coerceIn(0f, 1.5f)
    val joints = listOf(
        JointUi("FL_hip", "前左髋", legAngle(t, 0, pad), ratio = 0.46f, minRad = -0.6f, maxRad = 0.6f),
        JointUi("FL_thigh", "前左大腿", legAngle(t, 1, pad), ratio = 0.34f, minRad = -0.8f, maxRad = 0.8f),
        JointUi("FR_calf", "前右小腿", calf, ratio = calf / 1.5f, minRad = 0f, maxRad = 1.5f, warn = true),
        JointUi("RL_hip", "后左髋", legAngle(t, 3, pad), ratio = 0.48f, minRad = -0.7f, maxRad = 0.7f),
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
