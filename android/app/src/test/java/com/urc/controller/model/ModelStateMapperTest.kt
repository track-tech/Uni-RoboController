package com.urc.controller.model

import com.urc.protocol.Crc32c
import com.urc.protocol.ModelState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ModelStateMapperTest {
    private val joints = listOf(
        JointSpec("j0", "revolute", true, -1f, 1f),
        JointSpec("j1", "prismatic", true, 0f, 0.03f),
        JointSpec("j2", "continuous", false, 0f, 0f),
    )
    private val order = listOf("j2", "j0", "j1")

    private fun hash(names: List<String>): Int =
        Crc32c.of(names.joinToString("\n").toByteArray(Charsets.UTF_8))

    private fun mapper(
        order: List<String> = this.order,
        hash: Long = hash(this.order).toLong() and 0xFFFFFFFFL,
        baseLink: String = "base_link",
        rootLink: String = "base_link",
        dof: Int = order.size,
    ) = ModelStateMapper(joints, order, hash, baseLink, rootLink, dof)

    private fun state(
        pos: FloatArray,
        quat: FloatArray = floatArrayOf(1f, 0f, 0f, 0f),
        hash: Int = hash(order),
        count: Int = order.size,
    ) = ModelState(
        seq = 1,
        tsUs = 0,
        jointOrderHash = hash,
        jointCount = count,
        flags = 4,
        frameId = 0,
        rootPos = floatArrayOf(0f, 0f, 0f),
        rootQuat = quat,
        jointPos = pos,
        jointVel = null,
        jointEff = null,
    )

    @Test
    fun mapsCapabilityOrderToUrdfJoints() {
        val result = mapper().map(state(floatArrayOf(0.2f, 0.5f, 0.01f)))
        assertTrue(result is PoseResult.Ok, "应映射成功：$result")
        val pose = (result as PoseResult.Ok).pose
        assertEquals(0.5f, pose.angles[0], 1e-6f)   // j0
        assertEquals(0.01f, pose.angles[1], 1e-6f)  // j1
        assertEquals(0.2f, pose.angles[2], 1e-6f)   // j2
        assertTrue(pose.limitViolations.isEmpty())
    }

    @Test
    fun reportsLimitViolationWithoutClamping() {
        val result = mapper().map(state(floatArrayOf(0f, 2.0f, 0f)))
        assertTrue(result is PoseResult.Ok)
        val pose = (result as PoseResult.Ok).pose
        assertEquals(2.0f, pose.angles[0], 1e-6f, "越界值必须保留原值，不能静默 clamp")
        assertEquals(1, pose.limitViolations.size)
    }

    @Test
    fun rejectsNonFiniteJointValue() {
        val result = mapper().map(state(floatArrayOf(0f, Float.NaN, 0f)))
        assertTrue(result is PoseResult.Invalid)
    }

    @Test
    fun rejectsHashMismatch() {
        val result = mapper().map(state(floatArrayOf(0f, 0f, 0f), hash = hash(order) + 1))
        assertTrue(result is PoseResult.Invalid)
    }

    @Test
    fun rejectsCountMismatch() {
        val result = mapper().map(state(floatArrayOf(0f, 0f, 0f), count = 2))
        assertTrue(result is PoseResult.Invalid)
    }

    @Test
    fun rejectsMissingJoint() {
        val badOrder = order + "j9"
        val mapper = mapper(order = badOrder, hash = hash(badOrder).toLong() and 0xFFFFFFFFL)
        assertNotNull(mapper.error)
        assertTrue(mapper.error!!.contains("j9"))
    }

    @Test
    fun rejectsDuplicateJoint() {
        val badOrder = listOf("j0", "j0")
        val mapper = mapper(order = badOrder, hash = hash(badOrder).toLong() and 0xFFFFFFFFL, dof = 2)
        assertNotNull(mapper.error)
        assertTrue(mapper.error!!.contains("重复"))
    }

    @Test
    fun rejectsBaseLinkMismatch() {
        val mapper = mapper(baseLink = "other_base", rootLink = "base_link")
        assertNotNull(mapper.error)
        assertTrue(mapper.error!!.contains("base_link"))
    }

    @Test
    fun normalizesQuaternion() {
        val result = mapper().map(state(floatArrayOf(0f, 0f, 0f), quat = floatArrayOf(2f, 0f, 0f, 0f)))
        assertTrue(result is PoseResult.Ok)
        val pose = (result as PoseResult.Ok).pose
        assertEquals(1f, pose.rootQuat[0], 1e-6f)
    }

    @Test
    fun rejectsZeroQuaternion() {
        val result = mapper().map(state(floatArrayOf(0f, 0f, 0f), quat = floatArrayOf(0f, 0f, 0f, 0f)))
        assertTrue(result is PoseResult.Invalid)
    }
}
