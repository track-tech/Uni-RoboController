package com.urc.controller.robot

import com.urc.protocol.Capability
import com.urc.protocol.ErrorMsg
import com.urc.protocol.EventMsg
import com.urc.protocol.ModelState
import com.urc.protocol.Telemetry
import com.urc.protocol.Urc
import com.urc.protocol.UrcClient
import com.urc.protocol.UrcException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Base64

enum class LinkStatus { Idle, Connecting, Connected, Error }

data class CapabilityInfo(
    val robotId: String,
    val robotName: String,
    val form: String,
    val jointOrder: List<String>,
    val jointOrderHash: Long,
    val dof: Int,
    val telemetryHz: Int,
    val baseLink: String,
    val bundleHash: String,
    val modelFormat: String,
    val modelUrl: String,
    val modelToken: String,
    val webPort: Int,
)

/**
 * App 内唯一的机器人连接状态（只读联调）。
 *
 * 通过 UrcClient 完成 HELLO/AUTH/claim，接收 TELEM 与 MODEL_STATE；
 * 对外用独立 StateFlow 暴露，避免 30 Hz 模型数据触发整页重组。
 */
object RobotLink {
    private val _status = MutableStateFlow(LinkStatus.Idle)
    val status: StateFlow<LinkStatus> = _status.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _host = MutableStateFlow<String?>(null)
    val host: StateFlow<String?> = _host.asStateFlow()

    private val _capability = MutableStateFlow<CapabilityInfo?>(null)
    val capability: StateFlow<CapabilityInfo?> = _capability.asStateFlow()

    private val _telemetry = MutableStateFlow<Telemetry?>(null)
    val telemetry: StateFlow<Telemetry?> = _telemetry.asStateFlow()

    private val _model = MutableStateFlow<ModelState?>(null)
    val model: StateFlow<ModelState?> = _model.asStateFlow()

    private val _modelAtNanos = MutableStateFlow(0L)
    val modelAtNanos: StateFlow<Long> = _modelAtNanos.asStateFlow()

    private val _telemetryAtNanos = MutableStateFlow(0L)
    val telemetryAtNanos: StateFlow<Long> = _telemetryAtNanos.asStateFlow()

    private val _event = MutableStateFlow<EventMsg?>(null)
    val event: StateFlow<EventMsg?> = _event.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var client: UrcClient? = null
    private var job: Job? = null

    @Volatile
    private var generation = 0

    fun connect(host: String, port: Int, secret: ByteArray) = connectInternal(host, port, secret, viewer = true)

    /** 驾驶控制：claim 控制席（不自动 arm）。 */
    fun connectController(host: String, port: Int, secret: ByteArray) =
        connectInternal(host, port, secret, viewer = false)

    private fun connectInternal(host: String, port: Int, secret: ByteArray, viewer: Boolean) {
        disconnect()
        val current = ++generation
        _status.value = LinkStatus.Connecting
        _host.value = host.trim()
        _error.value = null
        _capability.value = null
        _model.value = null
        _telemetry.value = null
        _event.value = null

        val client = UrcClient(host = host.trim(), port = port, secret = secret)
        this.client = client
        job = scope.launch {
            try {
                client.connect(object : UrcClient.Listener {
                    override fun onCaps(caps: Capability) {
                        if (current != generation) return
                        _capability.value = parseCapability(caps, client.helloAck?.webPort ?: 0)
                    }

                    override fun onTelemetry(telemetry: Telemetry) {
                        if (current != generation) return
                        _telemetry.value = telemetry
                        _telemetryAtNanos.value = System.nanoTime()
                    }

                    override fun onModelState(state: ModelState) {
                        if (current != generation) return
                        _model.value = state
                        _modelAtNanos.value = System.nanoTime()
                    }

                    override fun onEvent(event: EventMsg) {
                        if (current != generation) return
                        _event.value = event
                    }

                    override fun onError(error: ErrorMsg) {
                        if (current != generation) return
                        if (error.code != 0) {
                            _error.value = describe(error.code, error.message)
                        }
                    }

                    override fun onDisconnected(reason: String) {
                        if (current != generation) return
                        _status.value = LinkStatus.Error
                        _error.value = reason
                    }
                }, viewer = viewer)
                if (current == generation && _status.value != LinkStatus.Error) {
                    _status.value = LinkStatus.Connected
                }
            } catch (exc: UrcException) {
                if (current == generation) {
                    _status.value = LinkStatus.Error
                    _error.value = describe(exc.code, exc.message ?: "")
                }
                client.close()
            } catch (t: Throwable) {
                if (current == generation) {
                    _status.value = LinkStatus.Error
                    _error.value = t.message ?: t.toString()
                }
                client.close()
            }
        }
    }

    /** 发送归一化控制量；仅在 Connected 时有效。 */
    fun sendControl(axes: FloatArray, buttons: IntArray = intArrayOf(0)) {
        val client = client ?: return
        if (_status.value != LinkStatus.Connected) return
        val raw = IntArray(axes.size) { i -> (axes[i].coerceIn(-1f, 1f) * 32767f).toInt() }
        try {
            client.sendControl(mode = 0, axes = raw, buttons = buttons)
        } catch (t: Throwable) {
            _error.value = t.message ?: t.toString()
        }
    }

    fun arm() = session(Urc.ACT_ARM)
    fun releaseEstop() = session(Urc.ACT_RELEASE_ESTOP)

    fun estop() {
        val client = client ?: return
        try {
            client.sendEstop(1)
        } catch (t: Throwable) {
            _error.value = t.message ?: t.toString()
        }
    }

    private fun session(action: Int) {
        val client = client ?: return
        try {
            client.sendSession(action)
        } catch (t: Throwable) {
            _error.value = t.message ?: t.toString()
        }
    }

    fun disconnect() {
        generation++
        val current = client
        client = null
        current?.close()
        job?.cancel()
        job = null
        _status.value = LinkStatus.Idle
        _host.value = null
        _capability.value = null
        _model.value = null
        _telemetry.value = null
        _event.value = null
        _error.value = null
    }

    private fun describe(code: Int, message: String): String = when (code) {
        0x0101 -> "认证失败（0x0101）：$message"
        0x0102 -> "会话/CAPS 超时（0x0102）：$message；请重试或检查控制席"
        0x0103 -> "控制席已被占用（0x0103）：$message；请释放后重连"
        else -> "链路错误（0x%04x）：%s".format(code, message)
    }

    private fun parseCapability(caps: Capability, webPort: Int): CapabilityInfo {
        val json = JSONObject(caps.rawJson)
        val model = json.optJSONObject("model")
        val order = mutableListOf<String>()
        val array = model?.optJSONArray("joint_order")
        if (array != null) {
            for (i in 0 until array.length()) order.add(array.getString(i))
        }
        val rates = json.optJSONObject("rates")
        return CapabilityInfo(
            robotId = json.optString("robot_id"),
            robotName = json.optString("name"),
            form = json.optString("form"),
            jointOrder = order,
            jointOrderHash = model?.optLong("joint_order_hash", 0L) ?: 0L,
            dof = model?.optInt("dof", order.size) ?: order.size,
            telemetryHz = rates?.optInt("telemetry_hz", 20) ?: 20,
            baseLink = model?.optString("base_link", "") ?: "",
            bundleHash = model?.optString("bundle_hash", "") ?: "",
            modelFormat = model?.optString("format", "") ?: "",
            modelUrl = model?.optString("url", "") ?: "",
            modelToken = model?.optString("token", "") ?: "",
            webPort = webPort,
        )
    }

    /** base64/hex 之外的唯一输入形式：32 B secret 的 hex（允许空格与冒号）。 */
    fun parseSecretHex(text: String): ByteArray? {
        val clean = text.filterNot { it.isWhitespace() || it == ':' || it == '-' }
        if (clean.length != 64) return null
        if (clean.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        return ByteArray(32) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /**
     * 配对码解析：优先 `URCPAIR:<base64>`（Agent 启动时输出），也接受
     * `urc://pair?secret=<base64>`、裸 32 字节 base64，以及旧 64 位 hex。
     */
    fun parsePairingCode(text: String): ByteArray? {
        var value = text.trim()
        if (value.startsWith("URCPAIR:", ignoreCase = true)) {
            value = value.substringAfter(':').trim()
        } else if (value.startsWith("urc://", ignoreCase = true)) {
            val query = value.substringAfter('?', "")
            value = query.split('&')
                .firstOrNull { it.startsWith("secret=") }
                ?.substringAfter('=')
                ?.let { URLDecoder.decode(it, "UTF-8") }
                ?: return null
        }
        val clean = value.filterNot { it.isWhitespace() || it == ':' || it == '-' }
        parseSecretHex(clean)?.let { return it }
        val padded = when (clean.length % 4) {
            2 -> "$clean=="
            3 -> "$clean="
            else -> clean
        }
        for (decoder in listOf(Base64.getDecoder(), Base64.getUrlDecoder())) {
            try {
                val bytes = decoder.decode(padded)
                if (bytes.size == 32) return bytes
            } catch (_: Throwable) {
            }
        }
        return null
    }
}
