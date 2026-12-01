package com.urc.controller.model

import com.urc.protocol.Crc32c
import com.urc.protocol.ModelState
import kotlin.math.sqrt

/** 本地 URDF 中的一个受控关节（用于把 CAPS joint_order 映射到 URDF 关节）。 */
data class JointSpec(
    val name: String,
    val type: String,
    val hasLimit: Boolean,
    val lower: Float,
    val upper: Float,
)

data class MappedPose(
    val angles: FloatArray,
    val rootPos: FloatArray,
    val rootQuat: FloatArray,
    /** 超出 URDF 限位的关节（原值保留，不静默 clamp）。 */
    val limitViolations: List<String>,
)

sealed interface PoseResult {
    data class Ok(val pose: MappedPose) : PoseResult
    data class Invalid(val reason: String) : PoseResult
}

/**
 * 把 MODEL_STATE 映射到本地 URDF 关节角，并做 fail-closed 校验。
 *
 * 只要 CAPS/URDF/状态三者有任何不一致，就返回 Invalid，调用方应冻结姿态而不是渲染。
 * 越界值不 clamp：保留原值并记录 violations，由 UI 明确告警。
 */
class ModelStateMapper(
    private val joints: List<JointSpec>,
    jointOrder: List<String>,
    jointOrderHash: Long,
    baseLink: String,
    rootLink: String,
    dof: Int,
) {
    val error: String?
    private val order: List<String>
    private val indices: IntArray
    private val expectedHash: Int

    init {
        val problems = mutableListOf<String>()
        order = jointOrder.toList()

        if (order.isEmpty()) problems += "CAPS 没有 joint_order"
        if (dof != order.size) problems += "CAPS dof=$dof 与 joint_order=${order.size} 不一致"

        val duplicates = order.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
        if (duplicates.isNotEmpty()) problems += "CAPS joint_order 有重复：${duplicates.joinToString()}"

        val indexByName = joints.withIndex().associate { it.value.name to it.index }
        val missing = order.filter { it !in indexByName }
        if (missing.isNotEmpty()) problems += "本地模型缺少关节：${missing.joinToString()}"

        if (baseLink.isNotEmpty() && baseLink != rootLink) {
            problems += "base_link 不一致：CAPS=$baseLink，本地=$rootLink"
        }

        expectedHash = Crc32c.of(order.joinToString("\n").toByteArray(Charsets.UTF_8))
        if (expectedHash != jointOrderHash.toInt()) {
            problems += "CAPS joint_order_hash 不匹配"
        }

        error = problems.firstOrNull()
        indices = if (problems.isEmpty()) IntArray(order.size) { indexByName.getValue(order[it]) } else IntArray(0)
    }

    fun map(state: ModelState): PoseResult {
        error?.let { return PoseResult.Invalid(it) }
        if (state.jointCount != order.size) {
            return PoseResult.Invalid("MODEL_STATE 关节数 ${state.jointCount} != CAPS ${order.size}")
        }
        if (state.jointOrderHash != expectedHash) {
            return PoseResult.Invalid("MODEL_STATE joint_order_hash 不匹配")
        }
        if (state.jointPos.size != order.size) {
            return PoseResult.Invalid("MODEL_STATE joint_pos 长度 ${state.jointPos.size} != ${order.size}")
        }
        for (value in state.jointPos) {
            if (!value.isFinite()) return PoseResult.Invalid("MODEL_STATE 含 NaN/Inf 关节值")
        }
        for (value in state.rootPos) {
            if (!value.isFinite()) return PoseResult.Invalid("root_pos 含 NaN/Inf")
        }
        for (value in state.rootQuat) {
            if (!value.isFinite()) return PoseResult.Invalid("root_quat 含 NaN/Inf")
        }
        val norm = sqrt(
            state.rootQuat[0] * state.rootQuat[0] + state.rootQuat[1] * state.rootQuat[1] +
                state.rootQuat[2] * state.rootQuat[2] + state.rootQuat[3] * state.rootQuat[3],
        )
        if (norm < 1e-6f) return PoseResult.Invalid("root_quat 为零四元数")

        val angles = FloatArray(joints.size)
        val violations = mutableListOf<String>()
        for (i in order.indices) {
            val value = state.jointPos[i]
            val joint = joints[indices[i]]
            angles[indices[i]] = value
            if (joint.hasLimit && joint.type != "continuous" &&
                (value < joint.lower || value > joint.upper)
            ) {
                violations += "${joint.name}=$value（限位 ${joint.lower}..${joint.upper}）"
            }
        }
        val normalizedQuat = floatArrayOf(
            state.rootQuat[0] / norm,
            state.rootQuat[1] / norm,
            state.rootQuat[2] / norm,
            state.rootQuat[3] / norm,
        )
        return PoseResult.Ok(
            MappedPose(
                angles = angles,
                rootPos = state.rootPos.copyOf(),
                rootQuat = normalizedQuat,
                limitViolations = violations,
            ),
        )
    }
}
