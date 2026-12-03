package com.urc.controller.render

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.urc.controller.model.UrdfPose
import com.urc.controller.model.UrdfScene
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * M20_Piper 的实时渲染器：每帧做 24 个关节的正运动学，27 个网格各一次 draw call。
 *
 * 光照是最小 PBR 风格（半球 + 主光 + 补光 + 高光 + 边缘光），颜色在 Kotlin 侧转线性空间。
 */
class UrdfRenderer : GLSurfaceView.Renderer {
    @Volatile
    var scene: UrdfScene? = null
        private set

    @Volatile
    private var orbitYaw = -40f

    @Volatile
    private var orbitPitch = 14f

    @Volatile
    private var zoom = 1f

    /** LIVE 模式：MODEL_STATE 映射后的目标关节角（按 URDF joints 顺序）。 */
    @Volatile
    private var liveTargets: FloatArray? = null

    @Volatile
    private var liveRootPos: FloatArray? = null

    @Volatile
    private var liveRootQuat: FloatArray? = null

    @Volatile
    private var liveEnabled = false

    @Volatile
    private var demoEnabled = true

    @Volatile
    private var dim = 1f

    private val modelVertices = ArrayList<GpuMesh>()
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvp = FloatArray(16)
    private val temp = FloatArray(16)
    private val centerPoint = FloatArray(4)
    private val centerWorld = FloatArray(4)
    private val centerGl = FloatArray(4)
    private val eye = FloatArray(3)
    private val cameraPos = FloatArray(3)
    private val backgroundVerts = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val shadowVerts = floatArrayOf(
        -1f, -1f, 1f, -1f, -1f, 1f,
        1f, -1f, 1f, 1f, -1f, 1f,
    )

    private var basePose = FloatArray(0)
    private var startNanos = 0L
    private var width = 1
    private var height = 1

    private var modelProgram = 0
    private var bgProgram = 0
    private var uMvp = 0
    private var uModel = 0
    private var uColor = 0
    private var uDim = 0
    private var uCam = 0
    private var uLight = 0
    private var lightTheme = false
    private var aPos = 0
    private var aNormal = 0
    private var bgPos = 0

    private var quadBuffer: FloatBuffer? = null
    private var shadowBuffer: FloatBuffer? = null
    private var shadowProgram = 0
    private var shadowMvp = 0
    private var shadowCenter = 0
    private var shadowRadius = 0
    private var shadowPos = 0
    private var uploaded = false

    fun setScene(value: UrdfScene) {
        scene = value
        uploaded = false
        basePose = FloatArray(value.model.joints.size) { index ->
            val name = value.model.joints[index].name
            presetPose[name] ?: 0f
        }
        startNanos = System.nanoTime()
        value.pose.angles.fill(0f)
        value.pose.compute()
    }

    fun orbit(dx: Float, dy: Float) {
        orbitYaw += dx * 0.28f
        orbitPitch = (orbitPitch + dy * 0.22f).coerceIn(-12f, 72f)
    }

    fun zoom(factor: Float) {
        if (factor <= 0f) return
        zoom = (zoom / factor).coerceIn(0.35f, 3.2f)
    }

    fun setLivePose(targets: FloatArray, rootPos: FloatArray? = null, rootQuat: FloatArray? = null) {
        liveTargets = targets.copyOf()
        liveRootPos = rootPos?.copyOf()
        liveRootQuat = rootQuat?.copyOf()
        liveEnabled = true
    }

    fun clearLivePose() {
        liveEnabled = false
        liveTargets = null
        liveRootPos = null
        liveRootQuat = null
    }

    /** 连接失败/断流后冻结演示动画，避免“错误状态看起来仍在运动”。 */
    fun setDemoEnabled(enabled: Boolean) {
        demoEnabled = enabled
    }

    /** STALE/INVALID 时压暗模型，避免“冻结姿态看起来仍可信”。 */
    fun setDim(value: Float) {
        dim = value.coerceIn(0.2f, 1f)
    }

    fun setLightTheme(value: Boolean) {
        lightTheme = value
    }

    override fun onSurfaceCreated(gl: javax.microedition.khronos.opengles.GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.02f, 0.03f, 0.045f, 1f)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)

        modelProgram = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        bgProgram = buildProgram(BG_VERTEX, BG_FRAGMENT)
        uMvp = GLES20.glGetUniformLocation(modelProgram, "uMvp")
        uModel = GLES20.glGetUniformLocation(modelProgram, "uModel")
        uColor = GLES20.glGetUniformLocation(modelProgram, "uColor")
        uDim = GLES20.glGetUniformLocation(modelProgram, "uDim")
        uCam = GLES20.glGetUniformLocation(modelProgram, "uCam")
        uLight = GLES20.glGetUniformLocation(bgProgram, "uLight")
        aPos = GLES20.glGetAttribLocation(modelProgram, "aPos")
        aNormal = GLES20.glGetAttribLocation(modelProgram, "aNormal")

        bgPos = GLES20.glGetAttribLocation(bgProgram, "aPos")
        quadBuffer = directBuffer(backgroundVerts)

        shadowProgram = buildProgram(SHADOW_VERTEX, SHADOW_FRAGMENT)
        shadowMvp = GLES20.glGetUniformLocation(shadowProgram, "uMvp")
        shadowCenter = GLES20.glGetUniformLocation(shadowProgram, "uCenter")
        shadowRadius = GLES20.glGetUniformLocation(shadowProgram, "uRadius")
        shadowPos = GLES20.glGetAttribLocation(shadowProgram, "aXZ")
        shadowBuffer = directBuffer(shadowVerts)
        uploaded = false
        startNanos = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: javax.microedition.khronos.opengles.GL10?, w: Int, h: Int) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: javax.microedition.khronos.opengles.GL10?) {
        drawBackground()

        val current = scene ?: return
        if (!uploaded) {
            upload(current)
            uploaded = true
        }

        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)

        updatePose(current)
        updateCamera(current)
        drawShadow(current)

        GLES20.glUseProgram(modelProgram)
        GLES20.glUniform3fv(uCam, 1, cameraPos, 0)
        GLES20.glUniform1f(uDim, dim)
        for (mesh in modelVertices) {
            if (mesh.count <= 0) continue
            Matrix.multiplyMM(temp, 0, current.pose.linkWorld.getValue(mesh.link), 0, mesh.local, 0)
            Matrix.multiplyMM(modelMatrix, 0, UrdfPose.URDF_TO_GL, 0, temp, 0)
            Matrix.multiplyMM(mvp, 0, viewProjection, 0, modelMatrix, 0)

            GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
            GLES20.glUniformMatrix4fv(uModel, 1, false, modelMatrix, 0)
            GLES20.glUniform3fv(uColor, 1, mesh.color, 0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.positions)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.normals)
            GLES20.glEnableVertexAttribArray(aNormal)
            GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 0, 0)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.count)
        }
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    // ---------- 场景上传（GL 线程） ----------

    private fun upload(current: UrdfScene) {
        for (mesh in modelVertices) {
            GLES20.glDeleteBuffers(2, intArrayOf(mesh.positions, mesh.normals), 0)
        }
        modelVertices.clear()
        for (mesh in current.meshes) {
            modelVertices += GpuMesh(
                link = mesh.link,
                local = mesh.localMatrix,
                color = mesh.color,
                positions = uploadBuffer(mesh.mesh.positions),
                normals = uploadBuffer(mesh.mesh.normals),
                count = mesh.mesh.triangleCount * 3,
            )
        }
        startNanos = System.nanoTime()
    }

    private fun uploadBuffer(data: FloatArray): Int {
        val buffer = directBuffer(data)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, data.size * 4, buffer, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        return ids[0]
    }

    private fun directBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply { put(data); position(0) }

    // ---------- 相机与姿态 ----------

    private fun updateCamera(current: UrdfScene) {
        val aspect = width.toFloat() / height.toFloat()
        Matrix.perspectiveM(projection, 0, 38f, aspect, 0.02f, 30f)

        val radius = current.radius.coerceAtLeast(0.25f)
        val distance = (radius / tan(Math.toRadians(19.0)).toFloat()) * 1.42f * zoom
        val yaw = Math.toRadians(orbitYaw.toDouble())
        val pitch = Math.toRadians(orbitPitch.toDouble())

        // 根位姿可能来自实机（odom/base）；相机目标跟随模型的当前世界中心
        val c = current.centerUrdf
        centerPoint[0] = c[0]
        centerPoint[1] = c[1]
        centerPoint[2] = c[2]
        centerPoint[3] = 1f
        Matrix.multiplyMV(centerWorld, 0, current.pose.rootMatrix, 0, centerPoint, 0)
        Matrix.multiplyMV(centerGl, 0, UrdfPose.URDF_TO_GL, 0, centerWorld, 0)
        val cx = centerGl[0]
        val cy = centerGl[1]
        val cz = centerGl[2]
        eye[0] = cx + (distance * cos(pitch) * sin(yaw)).toFloat()
        eye[1] = cy + (distance * sin(pitch)).toFloat()
        eye[2] = cz + (distance * cos(pitch) * cos(yaw)).toFloat()

        cameraPos[0] = eye[0]; cameraPos[1] = eye[1]; cameraPos[2] = eye[2]
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], cx, cy, cz, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
    }

    private fun updatePose(current: UrdfScene) {
        val joints = current.model.joints
        val angles = current.pose.angles
        val targets = liveTargets
        if (liveEnabled && targets != null) {
            val rootPos = liveRootPos
            val rootQuat = liveRootQuat
            if (rootPos != null && rootQuat != null) {
                current.pose.setRoot(rootPos, rootQuat)
            } else {
                current.pose.resetRoot()
            }
            // 30 Hz 数据用阻尼插值到 60 FPS，避免机械臂抖动
            for (index in joints.indices) {
                val target = if (index < targets.size) targets[index] else 0f
                angles[index] += (target - angles[index]) * 0.35f
            }
            current.pose.compute()
            return
        }
        current.pose.resetRoot()
        val t = (System.nanoTime() - startNanos) / 1_000_000_000f
        for (index in joints.indices) {
            val joint = joints[index]
            var angle = basePose.getOrElse(index) { 0f }
            val phase = when {
                joint.name.startsWith("fl_") -> 0f
                joint.name.startsWith("fr_") -> 1.6f
                joint.name.startsWith("hl_") -> 3.1f
                joint.name.startsWith("hr_") -> 4.7f
                else -> 0f
            }
            angle += when {
                joint.name.endsWith("_hipy_joint") -> 0.018f * sin(t * 1.1f + phase)
                joint.name.endsWith("_knee_joint") -> 0.025f * sin(t * 1.35f + phase)
                joint.name == "joint3" -> 0.035f * sin(t * 0.85f)
                joint.name == "joint5" -> 0.03f * sin(t * 1.15f + 1.2f)
                joint.name == "joint7" -> 0.004f * sin(t * 0.9f)
                joint.name == "joint8" -> -0.004f * sin(t * 0.9f)
                else -> 0f
            }
            angles[index] = angle
        }
        current.pose.compute()
    }

    // ---------- 地面接触阴影 ----------

    private fun drawShadow(current: UrdfScene) {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(shadowProgram)
        GLES20.glUniformMatrix4fv(shadowMvp, 1, false, viewProjection, 0)
        // 阴影跟随根位姿：x/z 用变换后的中心，y 保持模型中心到地面的相对高度
        val shadowY = centerGl[1] - (current.center[1] - current.boundsMin[1]) + 0.004f
        GLES20.glUniform3f(shadowCenter, centerGl[0], shadowY, centerGl[2])
        val radius = maxOf(
            current.boundsMax[0] - current.boundsMin[0],
            current.boundsMax[2] - current.boundsMin[2],
        ) * 0.62f
        GLES20.glUniform1f(shadowRadius, radius)
        shadowBuffer?.let { buffer ->
            GLES20.glEnableVertexAttribArray(shadowPos)
            GLES20.glVertexAttribPointer(shadowPos, 2, GLES20.GL_FLOAT, false, 0, buffer)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
            GLES20.glDisableVertexAttribArray(shadowPos)
        }
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    // ---------- 背景 ----------

    private fun drawBackground() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(bgProgram)
        GLES20.glUniform1f(uLight, if (lightTheme) 1f else 0f)
        quadBuffer?.let { buffer ->
            GLES20.glEnableVertexAttribArray(bgPos)
            GLES20.glVertexAttribPointer(bgPos, 2, GLES20.GL_FLOAT, false, 0, buffer)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(bgPos)
        }
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    // ---------- GL 工具 ----------

    private fun buildProgram(vertex: String, fragment: String): Int {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "GL program 链接失败：${GLES20.glGetProgramInfoLog(program)}" }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "GL shader 编译失败：${GLES20.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private class GpuMesh(
        val link: String,
        val local: FloatArray,
        val color: FloatArray,
        val positions: Int,
        val normals: Int,
        val count: Int,
    )

    private companion object {
        val presetPose = mapOf(
            "fl_hipy_joint" to 0.20f,
            "fr_hipy_joint" to 0.20f,
            "hl_hipy_joint" to 0.20f,
            "hr_hipy_joint" to 0.20f,
            "fl_knee_joint" to -0.40f,
            "fr_knee_joint" to -0.40f,
            "hl_knee_joint" to -0.40f,
            "hr_knee_joint" to -0.40f,
            "joint1" to 0.35f,
            "joint2" to 0.55f,
            "joint3" to -0.75f,
            "joint4" to 0.25f,
            "joint5" to 0.15f,
            "joint6" to 0.10f,
            "joint7" to 0.012f,
            "joint8" to -0.012f,
        )

        const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            uniform mat4 uModel;
            attribute vec3 aPos;
            attribute vec3 aNormal;
            varying vec3 vNormal;
            varying vec3 vWorld;
            void main() {
                vec4 world = uModel * vec4(aPos, 1.0);
                vWorld = world.xyz;
                vNormal = mat3(uModel) * aNormal;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec3 uColor;
            uniform vec3 uCam;
            uniform float uDim;
            varying vec3 vNormal;
            varying vec3 vWorld;
            void main() {
                vec3 N = normalize(vNormal);
                if (!gl_FrontFacing) N = -N;
                vec3 V = normalize(uCam - vWorld);
                vec3 L1 = normalize(vec3(-0.45, 1.0, 0.65));
                vec3 L2 = normalize(vec3(0.85, 0.25, -0.35));
                float d1 = max(dot(N, L1), 0.0);
                float d2 = max(dot(N, L2), 0.0);
                float hemi = 0.5 + 0.5 * N.y;
                vec3 H = normalize(L1 + V);
                float spec = pow(max(dot(N, H), 0.0), 64.0);
                float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0);
                float headlight = max(dot(N, V), 0.0);
                vec3 col = uColor * (0.34 + 0.85 * d1 + 0.22 * d2 + 0.18 * hemi + 0.22 * headlight);
                col += vec3(1.0) * spec * 0.45;
                col += uColor * rim * 0.30;
                col *= uDim;
                col = col / (col + vec3(0.9));
                col = pow(col, vec3(1.0 / 2.2));
                gl_FragColor = vec4(col, 1.0);
            }
        """

        const val SHADOW_VERTEX = """
            uniform mat4 uMvp;
            uniform vec3 uCenter;
            uniform float uRadius;
            attribute vec2 aXZ;
            varying vec2 vLocal;
            void main() {
                vLocal = aXZ;
                vec3 world = uCenter + vec3(aXZ.x * uRadius, 0.0, aXZ.y * uRadius);
                gl_Position = uMvp * vec4(world, 1.0);
            }
        """

        const val SHADOW_FRAGMENT = """
            precision mediump float;
            varying vec2 vLocal;
            void main() {
                float d = length(vLocal);
                float alpha = smoothstep(1.0, 0.12, d) * 0.42;
                gl_FragColor = vec4(0.0, 0.0, 0.0, alpha);
            }
        """

        const val BG_VERTEX = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        const val BG_FRAGMENT = """
            precision mediump float;
            varying vec2 vUv;
            uniform float uLight;
            void main() {
                vec3 bottom = mix(vec3(0.012, 0.016, 0.024), vec3(0.905, 0.902, 0.882), uLight);
                vec3 top = mix(vec3(0.060, 0.080, 0.110), vec3(0.975, 0.972, 0.955), uLight);
                vec3 col = mix(bottom, top, smoothstep(0.0, 1.0, vUv.y));
                float r = distance(vUv, vec2(0.5, 0.60));
                col += mix(vec3(0.045, 0.065, 0.10), vec3(0.045, 0.03, 0.02), uLight)
                       * smoothstep(0.60, 0.0, r);
                float vig = smoothstep(1.05, 0.25, distance(vUv, vec2(0.5)));
                col *= mix(0.72 + 0.28 * vig, 0.94 + 0.06 * vig, uLight);
                gl_FragColor = vec4(col, 1.0);
            }
        """
    }
}

/** GLSurfaceView：MSAA 4x，失败回退 0x；支持单指旋转、双指缩放。 */
class UrdfGlView(context: android.content.Context) : GLSurfaceView(context) {
    val renderer = UrdfRenderer()

    private var lastX = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var lastDistance = 0f

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(MsaaChooser())
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        isFocusable = true
    }

    fun setScene(scene: UrdfScene) {
        renderer.setScene(scene)
    }

    fun setLivePose(targets: FloatArray, rootPos: FloatArray? = null, rootQuat: FloatArray? = null) =
        renderer.setLivePose(targets, rootPos, rootQuat)

    fun clearLivePose() = renderer.clearLivePose()

    fun setDemoEnabled(enabled: Boolean) = renderer.setDemoEnabled(enabled)

    fun setDim(value: Float) = renderer.setDim(value)

    fun setLightTheme(value: Boolean) = renderer.setLightTheme(value)

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                downX = event.x
                downY = event.y
                lastDistance = 0f
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> lastDistance = pointerDistance(event)
            android.view.MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val distance = pointerDistance(event)
                    if (lastDistance > 1f && distance > 1f) renderer.zoom(distance / lastDistance)
                    lastDistance = distance
                } else {
                    renderer.orbit(event.x - lastX, event.y - lastY)
                    lastX = event.x
                    lastY = event.y
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (hypot(event.x - downX, event.y - downY) < 12f) performClick()
                lastDistance = 0f
            }
            android.view.MotionEvent.ACTION_CANCEL -> lastDistance = 0f
        }
        return true
    }

    private fun pointerDistance(event: android.view.MotionEvent): Float =
        hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))

    private class MsaaChooser : EGLConfigChooser {
        // 直接写 EGL 1.2 常量值，避免不同 API level 的 EGL10 常量差异。
        private val EGL_SAMPLE_BUFFERS = 0x3032
        private val EGL_SAMPLES = 0x3031
        private val EGL_RENDERABLE_TYPE = 0x3040
        private val EGL_OPENGL_ES2_BIT = 4

        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            for (samples in intArrayOf(4, 0)) {
                val attrs = intArrayOf(
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 16,
                    EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0,
                    EGL_SAMPLES, samples,
                    EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                    EGL10.EGL_NONE,
                )
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                if (egl.eglChooseConfig(display, attrs, configs, 1, count) && count[0] > 0) {
                    configs[0]?.let { return it }
                }
            }
            error("找不到可用的 EGLConfig（MSAA 回退也失败）")
        }
    }
}
