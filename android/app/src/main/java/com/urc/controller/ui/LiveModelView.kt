package com.urc.controller.ui

import android.os.Handler
import android.os.Looper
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
import com.urc.controller.model.ModelInstaller
import com.urc.controller.model.ModelBundle
import com.urc.controller.model.ModelStateMapper
import com.urc.controller.model.PoseResult
import com.urc.controller.model.UrdfScene
import com.urc.controller.model.UrdfSceneLoader
import com.urc.controller.render.UrdfGlView
import com.urc.controller.robot.RobotLink
import java.io.File
import kotlinx.coroutines.Dispatchers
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

    LaunchedEffect(Unit) {
        try {
            scene = withContext(Dispatchers.IO) {
                UrdfSceneLoader.load(
                    source = com.urc.controller.model.AssetModelSource(
                        context.applicationContext,
                        "m20_piper",
                    ),
                    label = "assets/m20_piper/M20_Piper.urdf",
                )
            }
            glView?.let { view ->
                scene?.let(view::setScene)
                view.setDemoEnabled(demo)
            }
        } catch (_: Throwable) {
            // release 无资产：尝试已下载缓存
        }
    }

    // release 无内置资产时，查看器下载完成后再用缓存加载
    LaunchedEffect(capability) {
        if (scene != null) return@LaunchedEffect
        val cap = capability ?: return@LaunchedEffect
        val expected = ModelBundle.normalizeHash(cap.bundleHash)
        if (expected.length != 64) return@LaunchedEffect
        try {
            val cached = ModelInstaller.loadValid(
                File(context.cacheDir, "models/$expected"), expected,
            ) ?: return@LaunchedEffect
            val loaded = withContext(Dispatchers.IO) {
                UrdfSceneLoader.load(
                    source = DirModelSource(cached.dir),
                    urdfName = cached.urdf,
                    label = "cache/${expected.take(12)}/${cached.urdf}",
                )
            }
            scene = loaded
            glView?.let { it.setScene(loaded); it.renderer.zoom(1.55f); it.setLightTheme(light) }
        } catch (_: Throwable) {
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
        demo = status != com.urc.controller.robot.LinkStatus.Connected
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
    }
}
