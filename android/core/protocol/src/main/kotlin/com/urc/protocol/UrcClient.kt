package com.urc.protocol

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class UrcException(val code: Int, message: String) : IOException(message)

/**
 * 只读联调客户端：HELLO → AUTH → claim → CAPS，之后持续接收 TELEM / MODEL_STATE。
 *
 * 不发送 CTRL、不 arm；安全语义见 docs/03 §4。接收线程逐帧解密并做重放窗口校验。
 */
class UrcClient(
    private val host: String,
    private val port: Int,
    private val secret: ByteArray,
    private val appId: ByteArray = DEFAULT_APP_ID,
    private val appName: String = "URC Android",
    private val appVersion: String = "urc-android/0.2",
) {
    interface Listener {
        fun onCaps(caps: Capability) {}
        fun onTelemetry(telemetry: Telemetry) {}
        fun onModelState(state: ModelState) {}
        fun onEvent(event: EventMsg) {}
        fun onError(error: ErrorMsg) {}
        fun onDisconnected(reason: String) {}
    }

    @Volatile
    var helloAck: HelloAck? = null
        private set

    @Volatile
    var sessionId: Int = 0
        private set

    @Volatile
    var capability: Capability? = null
        private set

    private var socket: DatagramSocket? = null
    private var crypto: CryptoContext? = null
    private var appNonce = ByteArray(0)
    private var txSeq = 0
    private val replay = ReplayWindow()
    private val assembler = FragmentAssembler()
    private val random = SecureRandom()

    @Volatile
    private var closed = false

    @Volatile
    private var lastRecvNanos = 0L

    private var lastPingNanos = 0L

    private var rxThread: Thread? = null
    private var listener: Listener? = null
    private var viewerMode = false
    private val sendLock = Any()
    private val capsLatch = CountDownLatch(1)

    @Volatile
    private var lastError: ErrorMsg? = null

    @Throws(IOException::class)
    fun connect(listener: Listener, timeoutMs: Int = 6000, viewer: Boolean = false): Capability {
        this.listener = listener
        viewerMode = viewer
        val target = InetSocketAddress(host, port)
        val udp = DatagramSocket()
        udp.soTimeout = 250
        udp.connect(target)
        socket = udp
        lastError = null
        appNonce = ByteArray(16).also(random::nextBytes)

        val perAttemptMs = maxOf(500L, minOf(2000L, timeoutMs / 3L))
        val ack = awaitWithRetry(Urc.T_HELLO_ACK, perAttemptMs) { sendHello() }
        helloAck = Messages.parseHelloAck(ack.payload)
        sessionId = this.helloAck!!.sessionId
        crypto = CryptoContext(secret, appNonce, this.helloAck!!.robotNonce)

        val ok = awaitWithRetry(Urc.T_AUTH_OK, perAttemptMs) { sendAuth() }
        val authOk = Messages.parseAuthOk(ok.payload)
        if (!authOk.keyConfirm.contentEquals(crypto!!.keyConfirm)) {
            throw UrcException(0x0101, "key_confirm 校验失败")
        }

        startReceiver()
        val action = if (viewer) Urc.ACT_VIEWER else Urc.ACT_CLAIM
        var capsReceived = false
        // CAPS 是 UDP；丢失时服务端对同一会话的重复 claim/request 幂等重发
        for (attempt in 0 until 2) {
            sendSessionCtrl(action)
            if (capsLatch.await(2, TimeUnit.SECONDS)) {
                capsReceived = true
                break
            }
            if (lastError?.code == 0x0103) break
        }
        if (!capsReceived) {
            // claim 被拒绝时服务端会发 ERROR；优先还原真实错误码（如 0x0103 控制席被占用），
            // 不要把“被拒绝”误报成“CAPS 超时”。
            lastError?.let { throw UrcException(it.code, "0x%04x %s".format(it.code, it.message)) }
            throw UrcException(0x0102, "CAPS 超时（claim 未生效或未授权）")
        }
        return capability ?: throw UrcException(0x0102, "CAPS 为空")
    }

    /** 发送 CTRL（controller 角色）。axes 为 int16 归一化值，buttons 为位图字。 */
    fun sendControl(mode: Int, axes: IntArray, buttons: IntArray = intArrayOf(0), flags: Int = 0) {
        send(Urc.T_CTRL, Messages.packControl(mode, axes, buttons, flags), encrypt = true)
    }

    /** 急停：服务端锁存，需 releaseEstop + arm 两步恢复。 */
    fun sendEstop(reason: Int = 1) {
        send(Urc.T_ESTOP, Messages.packEstop(reason, System.nanoTime() / 1000), encrypt = true)
    }

    /** ARM / RELEASE_ESTOP / RELEASE 等会话动作。 */
    fun sendSession(action: Int) {
        sendSessionCtrl(action)
    }

    fun close() {
        if (closed) return
        val wasConnected = crypto != null && sessionId != 0
        if (wasConnected && !viewerMode) {
            try {
                sendSessionCtrl(Urc.ACT_RELEASE)
            } catch (_: IOException) {
            }
        }
        closed = true
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        rxThread?.join(500)
    }

    // ---------- 握手 ----------

    private fun sendHello() {
        val payload = Messages.packHello(
            role = if (viewerMode) 1 else 0,
            appId = appId,
            appNonce = appNonce,
            appVersion = appVersion,
        )
        send(Urc.T_HELLO, payload, encrypt = false, session = 0)
    }

    private fun sendAuth() {
        val proof = UrcCrypto.authProof(secret, appNonce, helloAck!!.robotNonce, sessionId)
        val payload = Messages.packAuth(proof, appId, appName)
        send(Urc.T_AUTH, payload, encrypt = false, session = sessionId)
    }

    private fun sendSessionCtrl(action: Int) {
        send(Urc.T_SESSION_CTRL, Messages.packSessionCtrl(action), encrypt = true)
    }

    private fun awaitWithRetry(type: Int, perAttemptMs: Long, send: () -> Unit): Frame {
        var last: UrcException? = null
        repeat(3) {
            send()
            try {
                return await(type, System.nanoTime() + perAttemptMs * 1_000_000L)
            } catch (exc: UrcException) {
                if (exc.code != -1) throw exc
                last = exc
            }
        }
        throw last ?: UrcException(-1, "等待消息类型 0x%02x 超时".format(type))
    }

    private fun await(type: Int, deadline: Long): Frame {
        while (System.nanoTime() < deadline) {
            val frame = try {
                receiveOne()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (exc: IOException) {
                throw exc
            }
            when (frame.type) {
                type -> return frame
                Urc.T_ERROR -> {
                    val error = Messages.parseError(frame.payload)
                    throw UrcException(error.code, "0x%04x %s".format(error.code, error.message))
                }
                else -> Unit
            }
        }
        throw UrcException(-1, "等待消息类型 0x%02x 超时".format(type))
    }

    private fun receiveOne(): Frame {
        val buffer = ByteArray(2048)
        val packet = DatagramPacket(buffer, buffer.size)
        socket!!.receive(packet)
        lastRecvNanos = System.nanoTime()
        return FrameCodec.unpack(packet.data.copyOfRange(0, packet.length), crypto, fromRobot = true)
    }

    // ---------- 接收 ----------

    private fun startReceiver() {
        rxThread = Thread({ receiveLoop() }, "urc-rx").also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun receiveLoop() {
        val buffer = ByteArray(2048)
        while (!closed) {
            maybePing()
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                socket?.receive(packet) ?: break
                val frame = try {
                    FrameCodec.unpack(packet.data.copyOfRange(0, packet.length), crypto, fromRobot = true)
                } catch (exc: Exception) {
                    listener?.onError(ErrorMsg(0, "丢弃非法帧：${exc.message}"))
                    continue
                }
                // 认证后 fail-closed：明文、错误 session、重放包都不算有效帧
                if (frame.flags and Urc.F_ENCRYPTED == 0) continue
                if (frame.sessionId != sessionId) continue
                if (!replay.accept(frame.seq)) continue
                lastRecvNanos = System.nanoTime()
                handle(frame)
            } catch (_: SocketTimeoutException) {
                val last = lastRecvNanos
                if (last != 0L && System.nanoTime() - last > 6_000_000_000L) {
                    listener?.onDisconnected("6 s 未收到有效帧，会话已失效")
                    break
                }
            } catch (_: SocketException) {
                break
            } catch (exc: Exception) {
                if (!closed) listener?.onError(ErrorMsg(0, exc.message ?: exc.toString()))
            }
        }
    }

    private fun handle(frame: Frame) {
        when (frame.type) {
            Urc.T_CAPS -> {
                val assembled = try {
                    assembler.add(Messages.parseFragment(frame.payload))
                } catch (exc: Exception) {
                    listener?.onError(ErrorMsg(0, "CAPS 分片错误：${exc.message}"))
                    null
                } ?: return
                val raw = try {
                    Messages.parseCaps(assembled)
                } catch (exc: Exception) {
                    listener?.onError(ErrorMsg(0, "CAPS 解析失败：${exc.message}"))
                    return
                }
                val capability = Capability(String(raw, Charsets.UTF_8))
                this.capability = capability
                capsLatch.countDown()
                listener?.onCaps(capability)
            }
            Urc.T_TELEM -> listener?.onTelemetry(Messages.parseTelemetry(frame.payload))
            Urc.T_MODEL_STATE -> listener?.onModelState(Messages.parseModelState(frame.payload))
            Urc.T_EVENT -> listener?.onEvent(Messages.parseEvent(frame.payload))
            Urc.T_ERROR -> {
                val error = Messages.parseError(frame.payload)
                lastError = error
                listener?.onError(error)
            }
            Urc.T_PING -> {
                val pong = frame.payload
                send(Urc.T_PONG, pong, encrypt = true, session = sessionId)
            }
            Urc.T_PONG -> Unit
            else -> Unit
        }
    }

    /** 会话 5 s 超时：只读联调用 1 s PING 保活。 */
    private fun maybePing() {
        val now = System.nanoTime()
        if (lastPingNanos != 0L && now - lastPingNanos < 1_000_000_000L) return
        lastPingNanos = now
        val ts = now / 1000
        val payload = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(ts).array()
        try {
            send(Urc.T_PING, payload, encrypt = true, session = sessionId)
        } catch (exc: UrcException) {
            listener?.onError(ErrorMsg(exc.code, exc.message ?: "seq rekey required"))
        } catch (_: IOException) {
        }
    }

    // ---------- 发送 ----------

    private fun send(type: Int, payload: ByteArray, encrypt: Boolean, session: Int = sessionId, flags: Int = 0) {
        val udp = socket ?: throw IOException("socket 未打开")
        synchronized(sendLock) {
            SeqPolicy.ensureSendable(txSeq.toUInt())
            val seq = txSeq
            txSeq += 1
            val frame = Frame(
                type = type,
                payload = payload,
                flags = flags,
                stream = if (type == Urc.T_TELEM || type == Urc.T_MODEL_STATE) Urc.S_TELEMETRY else Urc.S_CTRL,
                sessionId = session,
                seq = seq,
                tsUs = System.nanoTime() / 1000,
            )
            val raw = FrameCodec.pack(
                frame,
                crypto = if (encrypt) crypto else null,
                toRobot = true,
                encrypt = encrypt,
            )
            udp.send(DatagramPacket(raw, raw.size))
        }
    }

    companion object {
        val DEFAULT_APP_ID: ByteArray = "urc-android-0001".toByteArray(Charsets.UTF_8)
    }
}
