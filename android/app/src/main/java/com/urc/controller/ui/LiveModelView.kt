package com.urc.controller.ui

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.urc.controller.model.DirModelSource
import com.urc.controller.model.JointSpec
import com.urc.controller.model.ModelCache
import com.urc.controller.model.ModelInstaller
import com.urc.controller.model.ModelBundle
import com.urc.controller.model.ModelStateMapper
import com.urc.controller.model.PoseResult
import com.urc.controller.model.UrdfScene
import com.urc.controller.model.UrdfSceneLoader
import com.urc.controller.render.UrdfGlView
import com.urc.controller.robot.LinkStatus
import com.urc.controller.robot.RobotLink
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * 驾驶/模型页共用的真实 URDF 3D 视口。
 *
 * 资产未打包时（release 默认去资产）保持空视图；查看器页负责下载/缓存。
 * MODEL_STATE 到达后按 CAPS 的 joint_order 驱动关节。
 */
@Composable
fun LiveModelView(
    modifier: Modifier = Modifier,
    background: Color = Color.Transparent,
    light: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val capability by RobotLink.capability.collectAsState()
    val status by RobotLink.status.collectAsState()
    var glView by remember { mutableStateOf<UrdfGlView?>(null) }
    var scene by remember { mutableStateOf<UrdfScene?>(null) }
    var demo by remember { mutableStateOf(true) }

    val host by RobotLink.host.collectAsState()
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadedFor by remember { mutableStateOf<String?>(null) }
    val bundledHash = "06b8aa63ed566c25afe695e7ab9cdbaaaa97fff1bbb6f0849d04d6413adb8898"

    LaunchedEffect(capability, host) {
        val cap = capability
        val expected = cap?.let { ModelBundle.normalizeHash(it.bundleHash) }.orEmpty()
        val useAssets = cap == null || expected == bundledHash
        if (cap != null && expected.isEmpty()) {
            scene = null
            loadedFor = "none"
            loadError = "该机器人未提供 URDF 模型"
            return@LaunchedEffect
        }
        val key = if (useAssets) "assets" else expected
        if (loadedFor == key && scene != null) return@LaunchedEffect
        loadError = null
        loadedFor = key
        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        try {
            val loaded = withContext(Dispatchers.IO) {
                if (useAssets) {
                    try {
                        return@withContext UrdfSceneLoader.load(
                            source = com.urc.controller.model.AssetModelSource(
                                context.applicationContext,
                                "m20_piper",
                            ),
                            label = "assets/m20_piper/M20_Piper.urdf",
                        )
                    } catch (t: Throwable) {
                        if (cap == null) throw t
                        // release 无内置资产：继续走缓存/下载
                    }
                }
                val robot = cap ?: throw IllegalStateException("无 CAPS 模型信息")
                var cached = ModelInstaller.loadValid(
                    File(context.cacheDir, "models/$expected"), expected,
                )
                if (cached == null && !host.isNullOrBlank() &&
                    robot.modelUrl.isNotBlank() && robot.webPort > 0
                ) {
                    val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
                    val baseUrl = if (debuggable) {
                        "http://$host:${robot.webPort}"
                    } else {
                        "https://$host:${robot.webPort}"
                    }
                    cached = ModelCache.ensure(
                        context.applicationContext,
                        baseUrl,
                        robot.modelUrl,
                        expected,
                        robot.modelToken,
                        shouldCancel = { job?.isActive != true },
                    )
                }
                val bundle = cached ?: throw IllegalStateException("模型未缓存且无法下载")
                UrdfSceneLoader.load(
                    source = DirModelSource(bundle.dir),
                    urdfName = bundle.urdf,
                    label = "cache/${expected.take(12)}/${bundle.urdf}",
                )
            }
            scene = loaded
            glView?.let {
                it.setScene(loaded)
                it.renderer.zoom(1.55f)
                it.setLightTheme(light)
            }
        } catch (t: Throwable) {
            loadError = t.message ?: "模型加载失败"
            scene = null
        }
    }

    LaunchedEffect(glView, scene, capability) {
        val view = glView ?: return@LaunchedEffect
        val loaded = scene ?: return@LaunchedEffect
        val cap = capability ?: return@LaunchedEffect
        if (cap.modelFormat.isNotEmpty() && cap.modelFormat != ModelBundle.FORMAT) return@LaunchedEffect
        if (cap.bundleHash.isBlank()) return@LaunchedEffect
        if (!ModelBundle.normalizeHash(cap.bundleHash).equals(loaded.stats.bundleHash, ignoreCase = true)) {
            return@LaunchedEffect
        }
        val specs = loaded.model.joints.map { joint ->
            JointSpec(joint.name, joint.type, joint.limit.present, joint.limit.lower, joint.limit.upper)
        }
        val mapper = ModelStateMapper(
            joints = specs,
            jointOrder = cap.jointOrder,
            jointOrderHash = cap.jointOrderHash,
            baseLink = cap.baseLink,
            rootLink = loaded.model.rootLink,
            dof = cap.dof,
        )
        if (mapper.error != null) return@LaunchedEffect
        demo = false
        view.setDemoEnabled(false)
        RobotLink.model.collect { state ->
            if (state == null) return@collect
            when (val result = mapper.map(state)) {
                is PoseResult.Ok -> view.setLivePose(
                    result.pose.angles,
                    result.pose.rootPos,
                    result.pose.rootQuat,
                )
                is PoseResult.Invalid -> Unit
            }
        }
    }

    LaunchedEffect(light) { glView?.setLightTheme(light) }

    LaunchedEffect(status) {
        demo = status != LinkStatus.Connected
        glView?.setDemoEnabled(demo)
    }

    DisposableEffect(glView) {
        val view = glView
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view?.onResume()
                Lifecycle.Event.ON_PAUSE -> view?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        view?.onResume()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view?.onPause()
        }
    }

    Box(modifier.background(background)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                UrdfGlView(ctx).also { view ->
                    glView = view
                    scene?.let { view.setScene(it); view.renderer.zoom(1.55f) }
                    view.setLightTheme(light)
                    view.setDemoEnabled(demo)
                }
            },
        )
        if (scene == null) {
            androidx.compose.material3.Text(
                loadError ?: "加载模型…",
                color = if (loadError != null) Color(0xFFFF8A80) else Color(0xFF8A94A6),
                fontSize = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp),
                modifier = Modifier.align(androidx.compose.ui.Alignment.Center),
            )
        }
    }
}
