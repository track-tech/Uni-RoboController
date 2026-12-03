package com.urc.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class Hello(
    val protoMajor: Int = 1,
    val protoMinor: Int = 0,
    val role: Int = 0,
    val flags: Int = 0,
    val appId: ByteArray,
    val appNonce: ByteArray,
    val appVersion: String,
)

data class HelloAck(
    val protoMajor: Int,
    val protoMinor: Int,
    val sessionId: Int,
    val robotId: String,
    val robotName: String,
    val form: String,
    val robotNonce: ByteArray,
    val capsHash: Int,
    val ctrlPort: Int,
    val videoPort: Int,
    val depthPort: Int,
    val mapPort: Int,
    val webPort: Int,
    val authRequired: Int,
)

data class AuthOk(val role: Int, val keyConfirm: ByteArray, val serverTsUs: Long)

data class Telemetry(
    val seq: Int = 0,
    val tsUs: Long = 0,
    val fsmState: Int = 0,
    val faultFlags: Int = 0,
    val batteryPct: Int = 0,
    val x: Float = 0f,
    val y: Float = 0f,
    val yaw: Float = 0f,
    val jointQ: FloatArray = FloatArray(0),
    val jointDq: FloatArray = FloatArray(0),
    val jointTau: FloatArray = FloatArray(0),
    val imuQuat: FloatArray = FloatArray(0),
    val imuGyro: FloatArray = FloatArray(0),
    val policyName: String = "",
    val inferenceUs: Int = 0,
    val episodeLen: Int = 0,
    val queueDepth: Int = 0,
    val linkRttUs: Int = 0,
    val linkLossPct: Int = 0,
    val remoteAgeMs: Int = 0,
    val mapRevision: Int = 0,
)

data class ModelState(
    val seq: Int,
    val tsUs: Long,
    val jointOrderHash: Int,
    val jointCount: Int,
    val flags: Int,
    val frameId: Int,
    val rootPos: FloatArray,
    val rootQuat: FloatArray,
    val jointPos: FloatArray,
    val jointVel: FloatArray?,
    val jointEff: FloatArray?,
)

data class EventMsg(val code: Int, val level: Int, val message: String)
data class ErrorMsg(val code: Int, val message: String)

data class Capability(val rawJson: String)

data class Fragment(val msgId: Int, val index: Int, val count: Int, val data: ByteArray)

data class Discover(
    val appNonce: ByteArray,
    val appId: ByteArray,
    val flags: Int = 0,
)

data class Announce(
    val robotId: String,
    val robotName: String,
    val form: String,
    val ctrlPort: Int,
    val videoPort: Int,
    val depthPort: Int,
    val mapPort: Int,
    val webPort: Int,
    val capsHash: Int,
    val pairState: Int,
    val protoMajor: Int = 1,
    val protoMinor: Int = 0,
    val flags: Int = 0,
)

data class Feedback(
    val videoOk: Int,
    val videoLost: Int,
    val packetsLost: Int,
    val recvKbps: Int,
    val decodeFps: Int,
    val decodeMs: Int,
    val rttUs: Int,
    val jitterUs: Int,
    val targetKbps: Int,
    val flags: Int,
)

data class VideoPacket(
    val frameId: Int,
    val frameTsUs: Long,
    val frameBytes: Int,
    val pktIdx: Int,
    val pktCnt: Int,
    val groupId: Int,
    val mediaFlags: Int,
    val data: ByteArray,
)

object Messages {
    private const val MAX_JOINTS = 512
    private const val DISCOVERY_MAGIC = 0x31435255

    // ---------- HELLO / HELLO_ACK ----------

    fun packHello(
        protoMajor: Int = 1,
        protoMinor: Int = 0,
        role: Int = 0,
        flags: Int = 0,
        appId: ByteArray,
        appNonce: ByteArray,
        appVersion: String,
    ): ByteArray = packHello(Hello(protoMajor, protoMinor, role, flags, appId, appNonce, appVersion))

    fun packHello(hello: Hello): ByteArray {
        require(hello.appId.size == 16 && hello.appNonce.size == 16) { "app_id / nonce 必须 16 B" }
        val version = hello.appVersion.toByteArray(Charsets.UTF_8)
        require(version.size <= 255)
        return ByteBuffer.allocate(40 + version.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(hello.protoMajor.toShort())
            putShort(hello.protoMinor.toShort())
            put(hello.role.toByte())
            putShort(hello.flags.toShort())
            put(hello.appId)
            put(hello.appNonce)
            put(version.size.toByte())
            put(version)
        }.array()
    }

    fun parseHello(payload: ByteArray): Hello {
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val major = buffer.short.toInt() and 0xFFFF
        val minor = buffer.short.toInt() and 0xFFFF
        val role = buffer.get().toInt() and 0xFF
        val flags = buffer.short.toInt() and 0xFFFF
        val appId = ByteArray(16).also { buffer.get(it) }
        val appNonce = ByteArray(16).also { buffer.get(it) }
        val version = buffer.readString()
        return Hello(major, minor, role, flags, appId, appNonce, version)
    }

    fun packHelloAck(ack: HelloAck): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(leShort(ack.protoMajor))
        out.write(leShort(ack.protoMinor))
        out.write(leInt(ack.sessionId))
        out.write(lenString(ack.robotId))
        out.write(lenString(ack.robotName))
        out.write(lenString(ack.form))
        out.write(ack.robotNonce)
        out.write(leInt(ack.capsHash))
        out.write(leShort(ack.ctrlPort))
        out.write(leShort(ack.videoPort))
        out.write(leShort(ack.depthPort))
        out.write(leShort(ack.mapPort))
        out.write(leShort(ack.webPort))
        out.write(byteArrayOf(ack.authRequired.toByte()))
        return out.toByteArray()
    }

    fun parseHelloAck(payload: ByteArray): HelloAck {
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val major = buffer.short.toInt() and 0xFFFF
        val minor = buffer.short.toInt() and 0xFFFF
        val sessionId = buffer.int
        val robotId = buffer.readString()
        val robotName = buffer.readString()
        val form = buffer.readString()
        val robotNonce = ByteArray(16).also { buffer.get(it) }
        val capsHash = buffer.int
        val ctrlPort = buffer.short.toInt() and 0xFFFF
        val videoPort = buffer.short.toInt() and 0xFFFF
        val depthPort = buffer.short.toInt() and 0xFFFF
        val mapPort = buffer.short.toInt() and 0xFFFF
        val webPort = buffer.short.toInt() and 0xFFFF
        val authRequired = buffer.get().toInt() and 0xFF
        return HelloAck(
            major, minor, sessionId, robotId, robotName, form, robotNonce,
            capsHash, ctrlPort, videoPort, depthPort, mapPort, webPort, authRequired,
        )
    }

    // ---------- AUTH / AUTH_OK ----------

    fun packAuth(proof: ByteArray, clientId: ByteArray, clientName: String): ByteArray {
        require(proof.size == 32 && clientId.size == 16) { "proof/client_id 长度错误" }
        val name = clientName.toByteArray(Charsets.UTF_8)
        require(name.size <= 255)
        return proof + clientId + byteArrayOf(name.size.toByte()) + name
    }

    fun parseAuth(payload: ByteArray): Triple<ByteArray, ByteArray, String> {
        require(payload.size >= 49) { "AUTH 过短" }
        val proof = payload.copyOfRange(0, 32)
        val clientId = payload.copyOfRange(32, 48)
        val nameLen = payload[48].toInt() and 0xFF
        require(49 + nameLen <= payload.size) { "AUTH 名称越界" }
        return Triple(proof, clientId, String(payload, 49, nameLen, Charsets.UTF_8))
    }

    fun packAuthOk(role: Int, keyConfirm: ByteArray, serverTsUs: Long): ByteArray {
        require(keyConfirm.size == 8) { "key_confirm 必须 8 B" }
        return ByteBuffer.allocate(17).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(role.toByte())
            put(keyConfirm)
            putLong(serverTsUs)
        }.array()
    }

    fun parseAuthOk(payload: ByteArray): AuthOk {
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val role = buffer.get().toInt() and 0xFF
        val confirm = ByteArray(8).also { buffer.get(it) }
        return AuthOk(role, confirm, buffer.long)
    }

    // ---------- SESSION_CTRL / EVENT / ERROR / PING ----------

    // ---------- CTRL / ESTOP ----------

    /** CTRL: mode u8, axis_count u8, button_words u8, flags u8, int16 axes, u32 buttons. */
    fun packControl(mode: Int, axes: IntArray, buttons: IntArray = intArrayOf(0), flags: Int = 0): ByteArray {
        require(axes.size <= 16) { "too many axes" }
        require(buttons.size == 1 || buttons.size == 2) { "buttons must be 1 or 2 words" }
        val buffer = ByteBuffer.allocate(4 + axes.size * 2 + buttons.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(mode.toByte())
        buffer.put(axes.size.toByte())
        buffer.put(buttons.size.toByte())
        buffer.put(flags.toByte())
        axes.forEach { buffer.putShort(it.toShort()) }
        buttons.forEach { buffer.putInt(it) }
        return buffer.array()
    }

    fun packEstop(reason: Int, tsUs: Long): ByteArray =
        ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
            .put(reason.toByte())
            .putLong(tsUs)
            .array()

    fun packSessionCtrl(action: Int): ByteArray = byteArrayOf(action.toByte(), 0, 0, 0)

    fun parseSessionCtrl(payload: ByteArray): Int = payload[0].toInt() and 0xFF

    fun packEvent(code: Int, level: Int, message: String): ByteArray {
        val bytes = message.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 255)
        return leShort(code) + byteArrayOf(level.toByte(), bytes.size.toByte()) + bytes
    }

    fun parseEvent(payload: ByteArray): EventMsg {
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val code = buffer.short.toInt() and 0xFFFF
        val level = buffer.get().toInt() and 0xFF
        val message = buffer.readString()
        return EventMsg(code, level, message)
    }

    fun packError(code: Int, message: String): ByteArray {
        val bytes = message.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 255)
        return leShort(code) + byteArrayOf(bytes.size.toByte()) + bytes
    }

    fun parseError(payload: ByteArray): ErrorMsg {
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val code = buffer.short.toInt() and 0xFFFF
        return ErrorMsg(code, buffer.readString())
    }

    fun packPing(tsUs: Long): ByteArray = leLong(tsUs)

    fun parsePing(payload: ByteArray): Long =
        ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).long

    fun packPong(tsUs: Long): ByteArray = leLong(tsUs)

    fun parsePong(payload: ByteArray): Long =
        ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).long

    // ---------- CAPS ----------

    fun packCaps(rawJson: ByteArray, encoding: Int = 0): ByteArray =
        ByteBuffer.allocate(9 + rawJson.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(rawJson.size)
            putInt(Crc32c.of(rawJson))
            put(encoding.toByte())
            put(rawJson)
        }.array()

    fun parseCaps(fragmentPayload: ByteArray): ByteArray {
        val buffer = ByteBuffer.wrap(fragmentPayload).order(ByteOrder.LITTLE_ENDIAN)
        val rawLen = buffer.int
        val crc = buffer.int
        val encoding = buffer.get().toInt() and 0xFF
        require(encoding == 0) { "CAPS 编码 $encoding 未支持（只支持 raw JSON）" }
        require(rawLen in 1..256 * 1024) { "CAPS 长度异常 $rawLen" }
        val raw = ByteArray(rawLen)
        buffer.get(raw)
        require(Crc32c.of(raw) == crc) { "CAPS CRC 校验失败" }
        return raw
    }

    // ---------- FEEDBACK / VIDEO ----------

    fun packFeedback(f: Feedback): ByteArray =
        ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(f.videoOk)
            putInt(f.videoLost)
            putInt(f.packetsLost)
            putInt(f.recvKbps)
            putShort(f.decodeFps.toShort())
            putShort(f.decodeMs.toShort())
            putInt(f.rttUs)
            putInt(f.jitterUs)
            putInt(f.targetKbps)
            putShort(f.flags.toShort())
            putShort(0)
        }.array()

    fun parseFeedback(payload: ByteArray): Feedback {
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        return Feedback(
            buffer.int, buffer.int, buffer.int, buffer.int,
            buffer.short.toInt() and 0xFFFF, buffer.short.toInt() and 0xFFFF,
            buffer.int, buffer.int, buffer.int, buffer.short.toInt() and 0xFFFF,
        )
    }

    fun packVideo(
        frameId: Int,
        frameTsUs: Long,
        frameBytes: Int,
        pktIdx: Int,
        pktCnt: Int,
        groupId: Int,
        mediaFlags: Int,
        data: ByteArray,
    ): ByteArray = ByteBuffer.allocate(23 + data.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(frameId)
        putLong(frameTsUs)
        putInt(frameBytes)
        putShort(pktIdx.toShort())
        putShort(pktCnt.toShort())
        putShort(groupId.toShort())
        put(mediaFlags.toByte())
        put(data)
    }.array()

    fun parseVideo(payload: ByteArray): VideoPacket {
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val frameId = buffer.int
        val frameTsUs = buffer.long
        val frameBytes = buffer.int
        val pktIdx = buffer.short.toInt() and 0xFFFF
        val pktCnt = buffer.short.toInt() and 0xFFFF
        val groupId = buffer.short.toInt() and 0xFFFF
        val mediaFlags = buffer.get().toInt() and 0xFF
        val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
        return VideoPacket(frameId, frameTsUs, frameBytes, pktIdx, pktCnt, groupId, mediaFlags, data)
    }

    // ---------- 发现 ----------

    fun packDiscover(appNonce: ByteArray, appId: ByteArray, flags: Int = 0): ByteArray {
        require(appNonce.size == 16 && appId.size == 16)
        val body = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(DISCOVERY_MAGIC)
            put(1)
            put(Urc.T_DISCOVER.toByte())
            put(flags.toByte())
            put(0)
            put(appNonce)
            put(appId)
        }.array()
        return body + leInt(Crc32c.of(body))
    }

    fun parseDiscover(payload: ByteArray): Discover {
        require(payload.size >= 44) { "DISCOVER 过短" }
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        require(buffer.int == DISCOVERY_MAGIC) { "bad discover magic" }
        require(buffer.get().toInt() == 1) { "bad discover version" }
        require(buffer.get().toInt() and 0xFF == Urc.T_DISCOVER) { "bad discover type" }
        val flags = buffer.get().toInt() and 0xFF
        buffer.get()
        val nonce = ByteArray(16).also { buffer.get(it) }
        val appId = ByteArray(16).also { buffer.get(it) }
        val crc = buffer.int
        require(Crc32c.of(payload, 0, payload.size - 4) == crc) { "DISCOVER CRC 校验失败" }
        return Discover(nonce, appId, flags)
    }

    fun packAnnounce(a: Announce): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(leInt(DISCOVERY_MAGIC))
        out.write(byteArrayOf(1, Urc.T_ANNOUNCE.toByte(), a.flags.toByte(), 0, 0))
        out.write(lenString(a.robotId))
        out.write(lenString(a.robotName))
        out.write(lenString(a.form))
        out.write(leShort(a.ctrlPort))
        out.write(leShort(a.videoPort))
        out.write(leShort(a.depthPort))
        out.write(leShort(a.mapPort))
        out.write(leShort(a.webPort))
        out.write(leInt(a.capsHash))
        out.write(byteArrayOf(a.pairState.toByte()))
        out.write(leShort(a.protoMajor))
        out.write(leShort(a.protoMinor))
        val body = out.toByteArray()
        return body + leInt(Crc32c.of(body))
    }

    fun parseAnnounce(payload: ByteArray): Announce {
        require(payload.size >= 9 + 3 + 10 + 4 + 1 + 4 + 4) { "ANNOUNCE 过短" }
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        require(buffer.int == DISCOVERY_MAGIC) { "bad announce magic" }
        require(buffer.get().toInt() == 1) { "bad announce version" }
        require(buffer.get().toInt() and 0xFF == Urc.T_ANNOUNCE) { "bad announce type" }
        val flags = buffer.get().toInt() and 0xFF
        buffer.short // reserved[2]
        val robotId = buffer.readString()
        val robotName = buffer.readString()
        val form = buffer.readString()
        val ctrlPort = buffer.short.toInt() and 0xFFFF
        val videoPort = buffer.short.toInt() and 0xFFFF
        val depthPort = buffer.short.toInt() and 0xFFFF
        val mapPort = buffer.short.toInt() and 0xFFFF
        val webPort = buffer.short.toInt() and 0xFFFF
        val capsHash = buffer.int
        val pairState = buffer.get().toInt() and 0xFF
        val protoMajor = buffer.short.toInt() and 0xFFFF
        val protoMinor = buffer.short.toInt() and 0xFFFF
        val crc = buffer.int
        require(buffer.position() == payload.size) { "ANNOUNCE 尾部多余数据" }
        require(Crc32c.of(payload, 0, payload.size - 4) == crc) { "ANNOUNCE CRC 校验失败" }
        return Announce(
            robotId, robotName, form, ctrlPort, videoPort, depthPort, mapPort,
            webPort, capsHash, pairState, protoMajor, protoMinor, flags,
        )
    }

    // ---------- 分片 ----------

    fun parseFragment(payload: ByteArray): Fragment {
        require(payload.size >= 8) { "分片过短" }
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val msgId = buffer.int
        val index = buffer.short.toInt() and 0xFFFF
        val count = buffer.short.toInt() and 0xFFFF
        require(count in 1..1024 && index < count) { "分片索引非法" }
        return Fragment(msgId, index, count, payload.copyOfRange(8, payload.size))
    }

    fun fragment(payload: ByteArray, mtu: Int, msgId: Int): List<ByteArray> {
        require(mtu > 8) { "mtu 太小" }
        val chunk = mtu - 8
        val count = maxOf(1, (payload.size + chunk - 1) / chunk)
        return (0 until count).map { index ->
            val start = index * chunk
            val end = minOf(payload.size, start + chunk)
            ByteBuffer.allocate(8 + (end - start)).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(msgId)
                putShort(index.toShort())
                putShort(count.toShort())
                put(payload, start, end - start)
            }.array()
        }
    }

    // ---------- MODEL_STATE ----------

    fun packModelState(state: ModelState): ByteArray {
        val hasVel = state.flags and 0x01 != 0
        val hasEff = state.flags and 0x02 != 0
        val size = 48 + state.jointCount * 4 +
            (if (hasVel) state.jointCount * 4 else 0) +
            (if (hasEff) state.jointCount * 4 else 0)
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(state.seq)
            putLong(state.tsUs)
            putInt(state.jointOrderHash)
            putShort(state.jointCount.toShort())
            put(state.flags.toByte())
            put(state.frameId.toByte())
            for (v in state.rootPos) putFloat(v)
            for (v in state.rootQuat) putFloat(v)
            for (v in state.jointPos) putFloat(v)
            if (hasVel) for (v in state.jointVel ?: FloatArray(0)) putFloat(v)
            if (hasEff) for (v in state.jointEff ?: FloatArray(0)) putFloat(v)
        }.array()
    }

    fun parseModelState(payload: ByteArray): ModelState {
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val seq = buffer.int
        val tsUs = buffer.long
        val hash = buffer.int
        val count = buffer.short.toInt() and 0xFFFF
        val flags = buffer.get().toInt() and 0xFF
        val frameId = buffer.get().toInt() and 0xFF
        require(count in 1..MAX_JOINTS) { "MODEL_STATE 关节数异常 $count" }
        val rootPos = FloatArray(3) { buffer.float }
        val rootQuat = FloatArray(4) { buffer.float }
        val pos = FloatArray(count) { buffer.float }
        val vel = if (flags and 0x01 != 0) FloatArray(count) { buffer.float } else null
        val eff = if (flags and 0x02 != 0) FloatArray(count) { buffer.float } else null
        return ModelState(seq, tsUs, hash, count, flags, frameId, rootPos, rootQuat, pos, vel, eff)
    }

    // ---------- TELEM ----------

    fun packTelemetry(t: Telemetry): ByteArray {
        val out = ByteArrayOutputStream()
        for ((field, value) in listOf(
            1 to t.seq.toLong(), 2 to t.tsUs, 3 to t.fsmState.toLong(), 4 to t.faultFlags.toLong(),
            5 to t.batteryPct.toLong(),
        )) {
            out.write(tag(field, 0))
            out.write(varint(value))
        }
        for ((field, value) in listOf(6 to t.x, 7 to t.y, 8 to t.yaw)) {
            out.write(tag(field, 5))
            out.write(leFloat(value))
        }
        for ((field, values) in listOf(
            9 to t.jointQ, 10 to t.jointDq, 11 to t.jointTau, 12 to t.imuQuat, 13 to t.imuGyro,
        )) {
            if (values.isEmpty()) continue
            val data = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
                for (v in values) putFloat(v)
            }.array()
            out.write(tag(field, 2))
            out.write(varint(data.size.toLong()))
            out.write(data)
        }
        if (t.policyName.isNotEmpty()) {
            val bytes = t.policyName.toByteArray(Charsets.UTF_8)
            out.write(tag(14, 2))
            out.write(varint(bytes.size.toLong()))
            out.write(bytes)
        }
        for ((field, value) in listOf(
            15 to t.inferenceUs.toLong(), 16 to t.episodeLen.toLong(), 17 to t.queueDepth.toLong(),
            18 to t.linkRttUs.toLong(), 19 to t.linkLossPct.toLong(), 20 to t.remoteAgeMs.toLong(),
            21 to t.mapRevision.toLong(),
        )) {
            out.write(tag(field, 0))
            out.write(varint(value))
        }
        return out.toByteArray()
    }

    fun parseTelemetry(payload: ByteArray): Telemetry {
        var seq = 0
        var tsUs = 0L
        var fsm = 0
        var faults = 0
        var battery = 0
        var x = 0f
        var y = 0f
        var yaw = 0f
        var jointQ = FloatArray(0)
        var jointDq = FloatArray(0)
        var jointTau = FloatArray(0)
        var imuQuat = FloatArray(0)
        var imuGyro = FloatArray(0)
        var policy = ""
        var inferenceUs = 0
        var episodeLen = 0
        var queueDepth = 0
        var rtt = 0
        var loss = 0
        var remoteAge = 0
        var mapRevision = 0
        var off = 0
        while (off < payload.size) {
            val (key, nextKey) = readVarint(payload, off)
            off = nextKey
            val field = (key ushr 3).toInt()
            when (key and 0x07L) {
                0L -> {
                    val (value, next) = readVarint(payload, off)
                    off = next
                    when (field) {
                        1 -> seq = value.toInt()
                        2 -> tsUs = value
                        3 -> fsm = value.toInt()
                        4 -> faults = value.toInt()
                        5 -> battery = value.toInt()
                        15 -> inferenceUs = value.toInt()
                        16 -> episodeLen = value.toInt()
                        17 -> queueDepth = value.toInt()
                        18 -> rtt = value.toInt()
                        19 -> loss = value.toInt()
                        20 -> remoteAge = value.toInt()
                        21 -> mapRevision = value.toInt()
                        else -> Unit
                    }
                }
                5L -> {
                    require(off + 4 <= payload.size) { "TELEM float 越界" }
                    val value = ByteBuffer.wrap(payload, off, 4).order(ByteOrder.LITTLE_ENDIAN).float
                    off += 4
                    when (field) {
                        6 -> x = value
                        7 -> y = value
                        8 -> yaw = value
                        else -> Unit
                    }
                }
                2L -> {
                    val (length, next) = readVarint(payload, off)
                    off = next
                    val end = off + length.toInt()
                    require(end <= payload.size) { "TELEM 长度越界" }
                    when (field) {
                        9 -> jointQ = readPackedFloats(payload, off, end)
                        10 -> jointDq = readPackedFloats(payload, off, end)
                        11 -> jointTau = readPackedFloats(payload, off, end)
                        12 -> imuQuat = readPackedFloats(payload, off, end)
                        13 -> imuGyro = readPackedFloats(payload, off, end)
                        14 -> policy = String(payload, off, end - off, Charsets.UTF_8)
                        else -> Unit
                    }
                    off = end
                }
                1L -> off += 8
                else -> error("不支持的 protobuf wire type ${key and 7}")
            }
        }
        return Telemetry(
            seq, tsUs, fsm, faults, battery, x, y, yaw,
            jointQ, jointDq, jointTau, imuQuat, imuGyro, policy,
            inferenceUs, episodeLen, queueDepth, rtt, loss, remoteAge, mapRevision,
        )
    }

    // ---------- 工具 ----------

    private fun readPackedFloats(data: ByteArray, start: Int, end: Int): FloatArray {
        require((end - start) % 4 == 0) { "packed float 长度错误" }
        val out = FloatArray((end - start) / 4)
        var off = start
        for (i in out.indices) {
            out[i] = ByteBuffer.wrap(data, off, 4).order(ByteOrder.LITTLE_ENDIAN).float
            off += 4
        }
        return out
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int> {
        var value = 0L
        var shift = 0
        var off = start
        while (true) {
            require(off < data.size) { "varint 越界" }
            val b = data[off].toInt() and 0xFF
            off++
            value = value or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return value to off
            shift += 7
            require(shift < 64) { "varint 过长" }
        }
    }

    private fun tag(field: Int, wire: Int): ByteArray = varint(((field shl 3) or wire).toLong())

    private fun varint(value: Long): ByteArray {
        var v = value
        val out = ByteArrayOutputStream()
        while (true) {
            val b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.write(b)
                return out.toByteArray()
            }
            out.write(b or 0x80)
        }
    }

    private fun leShort(value: Int): ByteArray =
        ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array()

    private fun leInt(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun leLong(value: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()

    private fun leFloat(value: Float): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value).array()

    private fun lenString(value: String): ByteArray {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 255)
        return byteArrayOf(bytes.size.toByte()) + bytes
    }
}

/** 读取带 u8 长度前缀的 UTF-8 字符串。 */
private fun ByteBuffer.readString(): String {
    val size = get().toInt() and 0xFF
    val bytes = ByteArray(size)
    get(bytes)
    return String(bytes, Charsets.UTF_8)
}

/** CAPS 分片重组。 */
class FragmentAssembler(private val maxTotal: Int = 8 * 1024 * 1024) {
    private val slots = HashMap<Int, Slot>()

    private class Slot(val count: Int) {
        val parts = arrayOfNulls<ByteArray>(count)
        var filled = 0
        var size = 0
    }

    @Synchronized
    fun add(fragment: Fragment): ByteArray? {
        val slot = slots.getOrPut(fragment.msgId) { Slot(fragment.count) }
        if (slot.count != fragment.count) {
            slots.remove(fragment.msgId)
            return null
        }
        if (slot.parts[fragment.index] != null) return null
        slot.parts[fragment.index] = fragment.data
        slot.filled++
        slot.size += fragment.data.size
        if (slot.size > maxTotal) {
            slots.remove(fragment.msgId)
            return null
        }
        if (slot.filled != slot.count) return null
        slots.remove(fragment.msgId)
        return slot.parts.fold(ByteArray(0)) { acc, part -> acc + (part ?: ByteArray(0)) }
    }
}
