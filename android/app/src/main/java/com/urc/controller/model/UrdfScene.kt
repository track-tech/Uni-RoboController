package com.urc.controller.model

import android.opengl.Matrix
import android.os.SystemClock
import kotlin.math.pow
import kotlin.math.sqrt

/** 一个 link 的可视网格：GL 里按 [localMatrix] 摆到 link 坐标系，再乘 link 世界变换。 */
class SceneMesh(
    val link: String,
    val mesh: TriMesh,
    val localMatrix: FloatArray,
    val color: FloatArray,
)

data class SceneStats(
    val urdfAsset: String,
    val linkCount: Int,
    val jointCount: Int,
    val movableJointCount: Int,
    val triangleCount: Int,
    val meshBytes: Long,
    val loadMs: Long,
    val warnings: List<String>,
    val bundleHash: String,
)

class UrdfScene(
    val model: UrdfModel,
    val meshes: List<SceneMesh>,
    val pose: UrdfPose,
    val boundsMin: FloatArray,
    val boundsMax: FloatArray,
    val stats: SceneStats,
) {
    val center: FloatArray = floatArrayOf(
        (boundsMin[0] + boundsMax[0]) * 0.5f,
        (boundsMin[1] + boundsMax[1]) * 0.5f,
        (boundsMin[2] + boundsMax[2]) * 0.5f,
    )

    /** 相机跟随根位姿时使用 URDF 坐标；GL = Rx(-90) * URDF。 */
    val centerUrdf: FloatArray = floatArrayOf(center[0], -center[2], center[1])

    val radius: Float = 0.5f * sqrt(
        (boundsMax[0] - boundsMin[0]).pow(2) +
            (boundsMax[1] - boundsMin[1]).pow(2) +
            (boundsMax[2] - boundsMin[2]).pow(2),
    )
}

/**
 * 关节正运动学：按 URDF 树算每个 link 的世界矩阵（URDF 的 Z-up 坐标系）。
 *
 * [angles] 与 [UrdfModel.joints] 等长（fixed 关节恒为 0），渲染线程每帧改值后调用 [compute]。
 */
class UrdfPose(val model: UrdfModel) {
    val angles = FloatArray(model.joints.size)
    val rootMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    val linkWorld: Map<String, FloatArray> = LinkedHashMap<String, FloatArray>().apply {
        model.links.forEach { put(it.name, FloatArray(16)) }
    }

    private val originMatrices = Array(model.joints.size) { FloatArray(16) }
    private val motionMatrices = Array(model.joints.size) { FloatArray(16) }
    private val tmp = FloatArray(16)
    private val childJoints = HashMap<String, MutableList<Int>>()

    init {
        model.joints.forEachIndexed { index, joint ->
            originMatrices[index] = originMatrix(joint.originXyz, joint.originRpy)
            childJoints.getOrPut(joint.parent) { mutableListOf() }.add(index)
        }
        compute()
    }

    fun setRoot(pos: FloatArray, quat: FloatArray) {
        require(pos.size >= 3 && quat.size >= 4)
        val norm = sqrt(
            quat[0] * quat[0] + quat[1] * quat[1] + quat[2] * quat[2] + quat[3] * quat[3],
        )
        if (norm < 1e-6f) {
            resetRoot()
            return
        }
        val w = quat[0] / norm
        val x = quat[1] / norm
        val y = quat[2] / norm
        val z = quat[3] / norm
        val r = FloatArray(16)
        r[0] = 1f - 2f * (y * y + z * z)
        r[1] = 2f * (x * y + z * w)
        r[2] = 2f * (x * z - y * w)
        r[4] = 2f * (x * y - z * w)
        r[5] = 1f - 2f * (x * x + z * z)
        r[6] = 2f * (y * z + x * w)
        r[8] = 2f * (x * z + y * w)
        r[9] = 2f * (y * z - x * w)
        r[10] = 1f - 2f * (x * x + y * y)
        r[15] = 1f
        val t = FloatArray(16)
        Matrix.setIdentityM(t, 0)
        Matrix.translateM(t, 0, pos[0], pos[1], pos[2])
        Matrix.multiplyMM(rootMatrix, 0, t, 0, r, 0)
    }

    fun resetRoot() {
        Matrix.setIdentityM(rootMatrix, 0)
    }

    fun compute() {
        System.arraycopy(rootMatrix, 0, linkWorld.getValue(model.rootLink), 0, 16)
        val queue = ArrayDeque<String>()
        queue.add(model.rootLink)
        while (queue.isNotEmpty()) {
            val parent = queue.removeFirst()
            val parentWorld = linkWorld.getValue(parent)
            for (index in childJoints[parent].orEmpty()) {
                val joint = model.joints[index]
                motionMatrix(joint, angles[index], motionMatrices[index])
                Matrix.multiplyMM(tmp, 0, parentWorld, 0, originMatrices[index], 0)
                Matrix.multiplyMM(linkWorld.getValue(joint.child), 0, tmp, 0, motionMatrices[index], 0)
                queue.add(joint.child)
            }
        }
    }

    private fun motionMatrix(joint: UrdfJoint, q: Float, out: FloatArray) {
        val axis = normalized(joint.axis)
        when (joint.type) {
            "revolute", "continuous" -> Matrix.setRotateM(
                out, 0, Math.toDegrees(q.toDouble()).toFloat(), axis.x, axis.y, axis.z,
            )
            "prismatic" -> {
                Matrix.setIdentityM(out, 0)
                Matrix.translateM(out, 0, axis.x * q, axis.y * q, axis.z * q)
            }
            else -> Matrix.setIdentityM(out, 0)
        }
    }

    companion object {
        const val RAD_TO_DEG = 57.2957795f

        /** URDF/ROS 是 Z-up，OpenGL 习惯 Y-up；统一在这里旋转一次。 */
        val URDF_TO_GL: FloatArray = FloatArray(16).also { Matrix.setRotateM(it, 0, -90f, 1f, 0f, 0f) }

        fun originMatrix(xyz: Vec3, rpy: Vec3): FloatArray = FloatArray(16).also { m ->
            Matrix.setIdentityM(m, 0)
            Matrix.translateM(m, 0, xyz.x, xyz.y, xyz.z)
            Matrix.rotateM(m, 0, rpy.z * RAD_TO_DEG, 0f, 0f, 1f)
            Matrix.rotateM(m, 0, rpy.y * RAD_TO_DEG, 0f, 1f, 0f)
            Matrix.rotateM(m, 0, rpy.x * RAD_TO_DEG, 1f, 0f, 0f)
        }

        fun normalized(v: Vec3): Vec3 {
            val len = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
            return if (len < 1e-6f) Vec3.AXIS_X else Vec3(v.x / len, v.y / len, v.z / len)
        }
    }
}

/** 从 assets 读取 URDF + 全部 STL，构建可直接上传 GL 的场景。 */
object UrdfSceneLoader {
    fun load(
        source: ModelFileSource,
        urdfName: String = "M20_Piper.urdf",
        label: String = "assets/m20_piper/$urdfName",
    ): UrdfScene {
        val start = SystemClock.elapsedRealtime()
        val urdfAsset = urdfName
        val model = UrdfParser.parse(source, urdfAsset)

        val cache = HashMap<String, TriMesh>()
        val meshes = ArrayList<SceneMesh>()
        val bundleFiles = sortedSetOf(urdfName)
        var triangles = 0
        var bytes = 0L
        for (link in model.links) {
            for (visual in link.visuals) {
                val path = resolveMeshPath(urdfAsset, visual.meshFile)
                bundleFiles += path
                val mesh = cache.getOrPut(path) {
                    StlLoader.load(source, path).also {
                        triangles += it.triangleCount
                        bytes += it.assetBytes
                    }
                }
                meshes += SceneMesh(link.name, mesh, visualMatrix(visual), palette(link.name))
            }
        }

        val pose = UrdfPose(model)
        val boundsMin = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        val boundsMax = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        val world = FloatArray(16)
        val corner = FloatArray(4)
        val out = FloatArray(4)
        for (sceneMesh in meshes) {
            Matrix.multiplyMM(world, 0, pose.linkWorld.getValue(sceneMesh.link), 0, sceneMesh.localMatrix, 0)
            Matrix.multiplyMM(world, 0, UrdfPose.URDF_TO_GL, 0, world, 0)
            val min = sceneMesh.mesh.boundsMin
            val max = sceneMesh.mesh.boundsMax
            for (i in 0 until 8) {
                corner[0] = if (i and 1 == 0) min[0] else max[0]
                corner[1] = if (i and 2 == 0) min[1] else max[1]
                corner[2] = if (i and 4 == 0) min[2] else max[2]
                corner[3] = 1f
                Matrix.multiplyMV(out, 0, world, 0, corner, 0)
                for (k in 0 until 3) {
                    if (out[k] < boundsMin[k]) boundsMin[k] = out[k]
                    if (out[k] > boundsMax[k]) boundsMax[k] = out[k]
                }
            }
        }

        val bundleHash = ModelBundle.hash(bundleFiles) { rel -> source.open(rel) }
        val stats = SceneStats(
            urdfAsset = label,
            linkCount = model.links.size,
            jointCount = model.joints.size,
            movableJointCount = model.movableJoints.size,
            triangleCount = triangles,
            meshBytes = bytes,
            loadMs = SystemClock.elapsedRealtime() - start,
            warnings = model.warnings,
            bundleHash = bundleHash,
        )
        return UrdfScene(model, meshes, pose, boundsMin, boundsMax, stats)
    }

    private fun resolveMeshPath(urdfAsset: String, meshFile: String): String {
        val dir = urdfAsset.substringBeforeLast('/', "")
        val clean = meshFile.replace('\\', '/').removePrefix("./")
        require(!clean.startsWith("/") && clean.split('/').none { it == ".." }) {
            "非法 mesh 路径：$meshFile"
        }
        return if (dir.isEmpty()) clean else "$dir/$clean"
    }

    private fun visualMatrix(visual: UrdfVisual): FloatArray =
        UrdfPose.originMatrix(visual.xyz, visual.rpy)

    /** 演示配色：按部位分组，比 URDF 里的全局灰色更容易看出结构。 */
    private fun palette(link: String): FloatArray {
        val hex = when {
            link.contains("wheel") -> 0x2B3038
            link == "gripper_base" || link == "link7" || link == "link8" -> 0xF2955C
            link == "base_link" -> 0x6B7583
            link == "arm_base_link" || link.startsWith("link") -> 0x6E9BE2
            link.contains("hipx") -> 0x5C6674
            link.contains("hipy") -> 0x68727F
            link.contains("knee") -> 0x747F8D
            else -> 0x69737F
        }
        fun channel(shift: Int) = (((hex shr shift) and 0xFF) / 255f).pow(2.2f)
        return floatArrayOf(channel(16), channel(8), channel(0))
    }
}
