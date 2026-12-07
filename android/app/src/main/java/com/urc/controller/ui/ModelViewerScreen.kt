package com.urc.controller.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.urc.controller.model.DirModelSource
import com.urc.controller.model.JointSpec
import com.urc.controller.model.ModelCache
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import com.urc.controller.model.ModelBundle
import com.urc.controller.model.ModelStateMapper
import com.urc.controller.model.PoseResult
import com.urc.controller.model.SceneStats
import com.urc.controller.model.UrdfScene
import com.urc.controller.model.UrdfSceneLoader
import com.urc.controller.render.UrdfGlView
import com.urc.controller.robot.CapabilityInfo
import com.urc.controller.robot.LinkStatus
import com.urc.controller.robot.RobotLink
import com.urc.protocol.EventMsg
import com.urc.protocol.Telemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * M20_Piper 真实模型查看页：运行时解析 URDF + 27 个 STL，OpenGL 实时渲染。
 *
 * 连接 mock Agent 后：
 *  - 用 CAPS 的 joint_order 建立 关节名 → URDF joint 的映射；
 *  - 校验 joint_order_hash，再用 MODEL_STATE 的 joint_pos 驱动 24 个关节；
 *  - TELEM 的 fsm / battery / remote_age 显示在左下卡片。
 * 未连接时保持演示姿态 + 呼吸动画。
 */
@Composable
fun ModelViewerScreen(
    onBack: () -> Unit,
    autoHost: String? = null,
    autoPort: Int = 0,
    autoPairingCode: String? = null,
) {
    val context = LocalContext.current
    val c = UrcColors.current
    val darkTheme = LocalDarkTheme.current
    val toggleTheme = LocalToggleTheme.current
    var scene by remember { mutableStateOf<UrdfScene?>(null) }
    var cachePreferred by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var downloadPercent by remember { mutableStateOf<Int?>(null) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    DisposableEffect(Unit) {
        onDispose { mainHandler.removeCallbacksAndMessages(null) }
    }
    var glView by remember { mutableStateOf<UrdfGlView?>(null) }

    val status by RobotLink.status.collectAsState()
    val capability by RobotLink.capability.collectAsState()
    val linkHost by RobotLink.host.collectAsState()
    val linkError by RobotLink.error.collectAsState()
    var telemetryUi by remember { mutableStateOf<Telemetry?>(null) }
    var eventUi by remember { mutableStateOf<EventMsg?>(null) }

    var modelHz by remember { mutableFloatStateOf(0f) }
    var modelSeq by remember { mutableIntStateOf(0) }
    var modelAgeMs by remember { mutableLongStateOf(-1L) }
    var hashError by remember { mutableStateOf<String?>(null) }
    var limitViolations by remember { mutableStateOf(emptyList<String>()) }
    var showConnect by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            val loaded = withContext(Dispatchers.IO) {
                UrdfSceneLoader.load(
                    source = com.urc.controller.model.AssetModelSource(context.applicationContext, "m20_piper"),
                    label = "assets/m20_piper/M20_Piper.urdf",
                )
            }
            if (!cachePreferred) {
                scene = loaded
                glView?.setScene(loaded)
            }
        } catch (t: Throwable) {
            // 缓存已接管时，初始 assets 的失败不应再覆盖错误状态。
            if (!cachePreferred) error = t.message ?: t.toString()
        }
    }

    // 自动连接（adb --es host ... --ei port ... --es secret ...）
    LaunchedEffect(autoHost, autoPort, autoPairingCode) {
        val secret = autoPairingCode?.let(RobotLink::parsePairingCode)
        if (!autoHost.isNullOrBlank() && autoPort > 0 && secret != null) {
            RobotLink.connect(autoHost, autoPort, secret)
        }
    }

    // 模型包 HTTP 下载：CAPS 提供 url + web_port，校验 bundle_hash 后从缓存加载
    LaunchedEffect(capability, autoHost) {
        val cap = capability ?: return@LaunchedEffect
        val host = autoHost ?: linkHost ?: return@LaunchedEffect
        if (cap.modelUrl.isBlank() || cap.webPort <= 0) return@LaunchedEffect
        val expected = ModelBundle.normalizeHash(cap.bundleHash)
        if (expected.length != 64) return@LaunchedEffect
        // release：本地资产已匹配时无需重复下载；debug 仍跑一次 HTTP 链路便于联调
        val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable &&
            scene?.stats?.bundleHash?.equals(expected, ignoreCase = true) == true
        ) {
            return@LaunchedEffect
        }
        val baseUrl = if (debuggable) {
            "http://$host:${cap.webPort}"
        } else {
            "https://$host:${cap.webPort}"
        }
        mainHandler.post { downloadPercent = 0 }
        val cached = try {
            withContext(Dispatchers.IO) {
                ModelCache.ensure(
                    context.applicationContext,
                    baseUrl,
                    cap.modelUrl,
                    expected,
                    cap.modelToken,
                    onProgress = { read, total ->
                        val pct = if (total > 0) {
                            ((read * 100) / total).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                        mainHandler.post { downloadPercent = pct }
                    },
                    shouldCancel = { !isActive },
                )
            }
        } finally {
            mainHandler.post { downloadPercent = null }
        } ?: return@LaunchedEffect
        try {
            val loaded = withContext(Dispatchers.IO) {
                UrdfSceneLoader.load(
                    source = DirModelSource(cached.dir),
                    urdfName = cached.urdf,
                    label = "cache/${expected.take(12)}/${cached.urdf}",
                )
            }
            cachePreferred = true
            error = null
            scene = loaded
            glView?.setScene(loaded)
        } catch (t: Throwable) {
            hashError = "缓存模型加载失败：${t.message}"
        }
    }

    // 把 MODEL_STATE 映射到 UrdfPose；不触发整页重组
    LaunchedEffect(glView, scene, capability) {
        val view = glView ?: return@LaunchedEffect
        val loaded = scene ?: return@LaunchedEffect
        val cap = capability ?: return@LaunchedEffect
        if (cap.modelFormat.isNotEmpty() && cap.modelFormat != ModelBundle.FORMAT) {
            hashError = "模型包格式不支持：${cap.modelFormat}（需要 ${ModelBundle.FORMAT}）"
            return@LaunchedEffect
        }
        if (cap.bundleHash.isBlank()) {
            hashError = "CAPS 缺少 model.bundle_hash"
            return@LaunchedEffect
        }
        if (!ModelBundle.normalizeHash(cap.bundleHash).equals(loaded.stats.bundleHash, ignoreCase = true)) {
            hashError = "模型包 hash 不匹配（CAPS=${cap.bundleHash.take(20)}…，本地=${loaded.stats.bundleHash.take(12)}…）"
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
        mapper.error?.let {
            hashError = it
            return@LaunchedEffect
        }
        hashError = null
        RobotLink.model.collect { state ->
            if (state == null) return@collect
            when (val result = mapper.map(state)) {
                is PoseResult.Invalid -> hashError = result.reason
                is PoseResult.Ok -> {
                    hashError = null
                    if (result.pose.limitViolations != limitViolations) {
                        limitViolations = result.pose.limitViolations
                    }
                    view.setLivePose(result.pose.angles, result.pose.rootPos, result.pose.rootQuat)
                }
            }
        }
    }

    // UI 用低频采样，避免 30 Hz 模型数据反复重组
    LaunchedEffect(Unit) {
        var frames = 0
        var window = System.nanoTime()
        var lastUi = 0L
        RobotLink.model.collect { state ->
            if (state == null) return@collect
            frames++
            val now = System.nanoTime()
            if (now - window >= 1_000_000_000L) {
                modelHz = frames * 1_000_000_000f / (now - window)
                frames = 0
                window = now
            }
            if (now - lastUi >= 250_000_000L) {
                modelSeq = state.seq
                modelAgeMs = (now - RobotLink.modelAtNanos.value) / 1_000_000L
                lastUi = now
            }
        }
    }

    LaunchedEffect(Unit) {
        var lastUi = 0L
        RobotLink.telemetry.collect { t ->
            val now = System.nanoTime()
            if (now - lastUi >= 300_000_000L) {
                telemetryUi = t
                lastUi = now
            }
        }
    }

    LaunchedEffect(Unit) {
        RobotLink.event.collect { eventUi = it }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            val at = RobotLink.modelAtNanos.value
            modelAgeMs = if (at == 0L) -1L else (System.nanoTime() - at) / 1_000_000L
        }
    }

    LaunchedEffect(status, glView) {
        // 连接中/已连接/错误都冻结演示；只有 Idle（从未连接或用户主动断开）才播放演示
        if (status == LinkStatus.Idle) {
            glView?.clearLivePose()
            glView?.setDemoEnabled(true)
        } else {
            glView?.setDemoEnabled(false)
        }
    }

    LaunchedEffect(darkTheme) { glView?.setLightTheme(!darkTheme) }

    val invalid = hashError != null || linkError != null
    val stale = status == LinkStatus.Connected && modelAgeMs > 500

    LaunchedEffect(invalid, stale, glView) {
        glView?.setDim(
            when {
                invalid -> 0.35f
                stale -> 0.55f
                else -> 1f
            },
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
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

    Box(
        Modifier
            .fillMaxSize()
            .background(c.viewport),
    ) {
        AndroidView(
            factory = { ctx ->
                UrdfGlView(ctx).also { view ->
                    glView = view
                    view.setLightTheme(!darkTheme)
                    scene?.let(view::setScene)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            Modifier
                .fillMaxWidth()
                .height(104.dp)
                .align(Alignment.TopStart)
                .background(
                    Brush.verticalGradient(
                        0f to c.surface.copy(alpha = 0.86f),
                        0.65f to c.surface.copy(alpha = 0.42f),
                        1f to Color.Transparent,
                    ),
                ),
        )

        ViewerTopBar(
            capability = capability,
            c = c,
            dark = darkTheme,
            onToggleTheme = toggleTheme,
            stats = scene?.stats,
            status = status,
            stale = stale,
            invalid = invalid,
            onBack = onBack,
            onConnect = { showConnect = true },
            onDisconnect = { RobotLink.disconnect() },
            modifier = Modifier.align(Alignment.TopStart),
        )

        scene?.let {
            SceneInfoCard(
                stats = it.stats,
                status = status,
                capability = capability,
                telemetry = telemetryUi,
                linkError = linkError,
                hashError = hashError,
                modelSeq = modelSeq,
                modelHz = modelHz,
                modelAgeMs = modelAgeMs,
                limitViolations = limitViolations,
                stale = stale,
                invalid = invalid,
                event = eventUi,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = 14.dp),
            )
        }

        Text(
            "拖动旋转 · 双指缩放",
            color = c.muted,
            fontSize = 9.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 18.dp),
        )

        downloadPercent?.let { percent ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = Color(0xFFFF5A1F), strokeWidth = 2.dp)
                Spacer(Modifier.height(14.dp))
                Text("正在下载模型包… $percent%", color = c.ink, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text("来自 Agent · 约 21 MB", color = c.muted, fontSize = 9.sp)
            }
        }

        if (scene == null && error == null && downloadPercent == null) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = Color(0xFFFF5A1F), strokeWidth = 2.dp)
                Spacer(Modifier.height(14.dp))
                Text("正在解析 URDF 与 STL 网格…", color = c.ink, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text("27 个网格 · 约 21 MB", color = c.muted, fontSize = 9.sp)
            }
        }

        error?.let { message ->
            if (downloadPercent == null) {
            Surface(
                color = Color(0xFF2A1114),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0x66FF6B6B)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(30.dp),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text("模型加载失败", color = Color(0xFFFF8A80), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(message, color = Color.White.copy(alpha = 0.75f), fontSize = 10.sp)
                }
            }
            }
        }
    }

    if (showConnect) {
        ConnectDialog(
            onDismiss = { showConnect = false },
            onConnect = { host, port, pairingCode ->
                RobotLink.parsePairingCode(pairingCode)?.let { secret ->
                    RobotLink.connect(host, port, secret)
                    showConnect = false
                }
            },
        )
    }
}

@Composable
private fun ViewerTopBar(
    capability: CapabilityInfo?,
    c: UrcPalette,
    dark: Boolean,
    onToggleTheme: () -> Unit,
    stats: SceneStats?,
    status: LinkStatus,
    stale: Boolean,
    invalid: Boolean,
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(c.surface2)
                .border(1.dp, c.line, CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Text("‹", color = c.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                capability?.robotName?.ifBlank { "URDF 模型" } ?: "URDF 模型",
                color = c.ink,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.2.sp,
            )
            Text(
                capability?.form?.ifBlank { "URDF 模型" } ?: "URDF 模型",
                color = c.muted,
                fontSize = 8.sp,
            )
        }
        Spacer(Modifier.weight(1f))
        when (status) {
            LinkStatus.Connected -> {
                when {
                    invalid -> ViewerPill("● INVALID", c.redBg, c.red)
                    stale -> ViewerPill("● STALE", c.amberBg, c.amber)
                    else -> ViewerPill("● LIVE 只读", c.greenBg, c.greenInk)
                }
                Spacer(Modifier.width(6.dp))
                ClickablePill("断开", c) { onDisconnect() }
            }
            LinkStatus.Connecting -> ViewerPill("连接中…", c.amberBg, c.amber)
            LinkStatus.Error -> {
                ViewerPill("链路错误", c.redBg, c.red)
                Spacer(Modifier.width(6.dp))
                ClickablePill("重连", c) { onConnect() }
            }
            LinkStatus.Idle -> ClickablePill("连接 mock", c) { onConnect() }
        }
        Spacer(Modifier.width(10.dp))
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(c.surface2)
                .border(1.dp, c.line, RoundedCornerShape(9.dp)).clickable { onToggleTheme() },
            contentAlignment = Alignment.Center,
        ) { Text(if (dark) "☀" else "☾", color = c.muted, fontSize = 15.sp) }
        if (stats != null) {
            ViewerPill("${stats.linkCount} links", c.surface2, c.muted)
            Spacer(Modifier.width(6.dp))
            ViewerPill("${stats.movableJointCount} DOF", c.surface2, c.muted)
            Spacer(Modifier.width(6.dp))
            ViewerPill("${fmtCount(stats.triangleCount)} 面", c.surface2, c.muted)
        }
    }
}

@Composable
private fun ViewerPill(text: String, bg: Color, fg: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(text, color = fg, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ClickablePill(text: String, c: UrcPalette, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.surface2)
            .border(1.dp, c.line, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(text, color = c.ink, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SceneInfoCard(
    stats: SceneStats,
    status: LinkStatus,
    capability: CapabilityInfo?,
    telemetry: Telemetry?,
    linkError: String?,
    hashError: String?,
    modelSeq: Int,
    modelHz: Float,
    modelAgeMs: Long,
    limitViolations: List<String>,
    stale: Boolean,
    invalid: Boolean,
    event: EventMsg?,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = Color(0xE60D121A),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
        modifier = modifier.width(310.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(Color(0xFF25B36B)))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (stats.urdfAsset.startsWith("cache/")) "已从缓存加载" else "已从 assets 解析",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(10.dp))
                Text("${stats.loadMs} ms", color = Color(0xFF7BE0A6), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(5.dp))
            Text(
                stats.urdfAsset,
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                "bundle ${stats.bundleHash.take(12)}…",
                color = Color.White.copy(alpha = 0.35f),
                fontSize = 7.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                InfoStat("LINKS", "${stats.linkCount}")
                InfoStat("JOINTS", "${stats.jointCount}")
                InfoStat("DOF", "${stats.movableJointCount}")
                InfoStat("三角面", fmtCount(stats.triangleCount))
                InfoStat("资产", fmtSize(stats.meshBytes))
            }

            if (status != LinkStatus.Idle || linkError != null || hashError != null) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))
                Spacer(Modifier.height(7.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dot = when {
                        hashError != null -> Color(0xFFFF6B6B)
                        stale -> Color(0xFFFFA53D)
                        status == LinkStatus.Connected -> Color(0xFF25B36B)
                        status == LinkStatus.Connecting -> Color(0xFFFFA53D)
                        else -> Color(0xFFFF6B6B)
                    }
                    Box(Modifier.size(5.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when (status) {
                            LinkStatus.Connected -> when {
                                invalid -> "INVALID · ${capability?.robotId ?: "robot"}"
                                stale -> "STALE · ${capability?.robotId ?: "robot"}"
                                else -> "LIVE · ${capability?.robotId ?: "robot"}"
                            }
                            LinkStatus.Connecting -> "正在握手/auth…"
                            LinkStatus.Error -> "链路错误"
                            LinkStatus.Idle -> "未连接"
                        },
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.weight(1f))
                    if (status == LinkStatus.Connected) {
                        Text("%.0f Hz".format(modelHz), color = Color(0xFF7BE0A6), fontSize = 9.sp)
                    }
                }
                if (status == LinkStatus.Connected && capability != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "MODEL #$modelSeq · ${capability.dof} 关节 · ${modelAgeMs.coerceAtLeast(0L)} ms",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    telemetry?.let { t ->
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "TELEM ${fsmLabel(t.fsmState)} · ${t.batteryPct}% · remote ${if (t.remoteAgeMs >= 9999) "—" else "${t.remoteAgeMs} ms"}",
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                if (stale) {
                    Spacer(Modifier.height(4.dp))
                    Text("⚠ MODEL_STATE 已过期（>500 ms），姿态已冻结", color = Color(0xFFFFB86B), fontSize = 8.sp)
                }
                if (limitViolations.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "⚠ ${limitViolations.size} 个关节越界：${limitViolations.take(2).joinToString()}",
                        color = Color(0xFFFFB86B),
                        fontSize = 8.sp,
                    )
                }
                hashError?.let {
                    Spacer(Modifier.height(4.dp))
                    Text("⚠ $it", color = Color(0xFFFFB86B), fontSize = 8.sp)
                }
                linkError?.let {
                    Spacer(Modifier.height(4.dp))
                    Text("⚠ $it", color = Color(0xFFFF9A92), fontSize = 8.sp)
                }
            }

            stats.warnings.forEach { warning ->
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0x26FF9F43))
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                ) {
                    Text("⚠ $warning", color = Color(0xFFFFB86B), fontSize = 8.sp)
                }
            }
        }
    }
}

@Composable
private fun InfoStat(label: String, value: String) {
    Column {
        Text(label, color = Color.White.copy(alpha = 0.38f), fontSize = 7.sp, fontWeight = FontWeight.Bold)
        Text(value, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun ConnectDialog(
    onDismiss: () -> Unit,
    onConnect: (String, Int, String) -> Unit,
) {
    var host by remember { mutableStateOf("10.0.2.2") }
    var port by remember { mutableStateOf("47800") }
    var secret by remember { mutableStateOf("") }
    var validation by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("连接 mock Agent（只读）") },
        text = {
            Column {
                Text(
                    "HELLO → AUTH → claim → CAPS；不发送 CTRL、不 arm。",
                    fontSize = 10.sp,
                    color = Color(0xFF8C8B86),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("IP / 主机") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it },
                    label = { Text("端口") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text("配对码（URCPAIR:…）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                validation?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = Color(0xFFE8442E), fontSize = 10.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val p = port.toIntOrNull()
                if (p == null || p !in 1..65535) {
                    validation = "端口无效"
                    return@TextButton
                }
                if (RobotLink.parsePairingCode(secret) == null) {
                    validation = "配对码无效，应为 URCPAIR:… 或 32B base64"
                    return@TextButton
                }
                onConnect(host.trim(), p, secret)
            }) { Text("连接") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun fsmLabel(state: Int): String = when (state) {
    0 -> "DISARMED"
    1 -> "ARMED"
    2 -> "ESTOP"
    3 -> "FAULT"
    else -> "FSM$state"
}

private fun fmtCount(value: Int): String = "%,d".format(value)

private fun fmtSize(bytes: Long): String = "%.1f MB".format(bytes / 1_000_000f)
