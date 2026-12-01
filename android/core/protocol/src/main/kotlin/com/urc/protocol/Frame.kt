package com.urc.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 协议常量（docs/03 §2–§3）。 */
object Urc {
    const val MAGIC = 0x31435255
    const val VERSION = 1
    const val HEADER_SIZE = 32
    const val MAX_PAYLOAD = 1200

    const val T_HELLO = 0x01
    const val T_HELLO_ACK = 0x02
    const val T_AUTH = 0x03
    const val T_AUTH_OK = 0x04
    const val T_CAPS = 0x05
    const val T_CTRL = 0x06
    const val T_TELEM = 0x07
    const val T_FEEDBACK = 0x08
    const val T_PING = 0x09
    const val T_PONG = 0x0A
    const val T_ESTOP = 0x0B
    const val T_EVENT = 0x0E
    const val T_ERROR = 0x0F
    const val T_SESSION_CTRL = 0x17
    const val T_MODEL_STATE = 0x19
    const val T_DISCOVER = 0x20
    const val T_ANNOUNCE = 0x21

    const val F_ENCRYPTED = 0x01
    const val F_LAST_FRAG = 0x08
    const val F_ACK_REQ = 0x10

    const val S_CTRL = 0
    const val S_TELEMETRY = 1
    const val S_CONFIG = 5

    const val ACT_CLAIM = 0
    const val ACT_RELEASE = 1
    const val ACT_VIEWER = 2
    const val ACT_ARM = 3
    const val ACT_RELEASE_ESTOP = 4

    const val CAPS_MTU = 1190
    const val CAPS_MSG_ID = 0x1000
}

data class Frame(
    val type: Int,
    val payload: ByteArray = ByteArray(0),
    val flags: Int = 0,
    val stream: Int = Urc.S_CTRL,
    val sessionId: Int = 0,
    val seq: Int = 0,
    val tsUs: Long = 0,
)

/**
 * 32 B 帧头编解码。加密帧：payload_len 为明文长度，线上载荷 = 密文 + 16 B tag；
 * CRC 覆盖帧头（crc 置 0）+ 线上载荷；GCM AAD 为帧头且 crc 置 0。
 */
object FrameCodec {
    fun pack(
        frame: Frame,
        crypto: CryptoContext? = null,
        toRobot: Boolean = true,
        encrypt: Boolean = crypto != null,
    ): ByteArray {
        require(frame.payload.size <= Urc.MAX_PAYLOAD) { "payload 过大：${frame.payload.size}" }
        if (encrypt) {
            val context = crypto ?: throw IllegalArgumentException("请求加密但缺少会话密钥（禁止明文降级）")
            val flags = frame.flags or Urc.F_ENCRYPTED
            val header0 = header(frame.type, flags, frame.stream, frame.sessionId, frame.seq, frame.tsUs, frame.payload.size, 0)
            val cipher = context.encrypt(frame.seq, header0, frame.payload, toRobot)
            val crc = Crc32c.of(header0, cipher)
            return header(frame.type, flags, frame.stream, frame.sessionId, frame.seq, frame.tsUs, frame.payload.size, crc) + cipher
        }
        val header0 = header(frame.type, frame.flags, frame.stream, frame.sessionId, frame.seq, frame.tsUs, frame.payload.size, 0)
        val crc = Crc32c.of(header0, frame.payload)
        return header(frame.type, frame.flags, frame.stream, frame.sessionId, frame.seq, frame.tsUs, frame.payload.size, crc) + frame.payload
    }

    fun unpack(data: ByteArray, crypto: CryptoContext? = null, fromRobot: Boolean = false): Frame {
        require(data.size >= Urc.HEADER_SIZE) { "帧过短：${data.size}" }
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buffer.int
        require(magic == Urc.MAGIC) { "bad magic 0x${magic.toUInt().toString(16)}" }
        val version = buffer.get().toInt() and 0xFF
        require(version == Urc.VERSION) { "bad version $version" }
        val type = buffer.get().toInt() and 0xFF
        val flags = buffer.get().toInt() and 0xFF
        val stream = buffer.get().toInt() and 0xFF
        val sessionId = buffer.int
        val seq = buffer.int
        val tsUs = buffer.long
        val payloadLen = buffer.short.toInt() and 0xFFFF
        buffer.short // reserved
        val crc = buffer.int

        val body = data.copyOfRange(Urc.HEADER_SIZE, data.size)
        val encrypted = flags and Urc.F_ENCRYPTED != 0
        if (encrypted) {
            require(body.size == payloadLen + 16) { "密文长度不符：${body.size} != $payloadLen+16" }
        } else {
            require(body.size == payloadLen) { "载荷长度不符：${body.size} != $payloadLen" }
        }
        val header0 = header(type, flags, stream, sessionId, seq, tsUs, payloadLen, 0)
        require(Crc32c.of(header0, body) == crc) { "CRC 校验失败" }

        val payload = if (encrypted) {
            val context = crypto ?: error("加密帧需要会话密钥")
            context.decrypt(seq, header0, body, fromRobot)
        } else {
            body
        }
        return Frame(type, payload, flags, stream, sessionId, seq, tsUs)
    }

    private fun header(
        type: Int,
        flags: Int,
        stream: Int,
        sessionId: Int,
        seq: Int,
        tsUs: Long,
        payloadLen: Int,
        crc: Int,
    ): ByteArray = ByteBuffer.allocate(Urc.HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(Urc.MAGIC)
        put(Urc.VERSION.toByte())
        put(type.toByte())
        put(flags.toByte())
        put(stream.toByte())
        putInt(sessionId)
        putInt(seq)
        putLong(tsUs)
        putShort(payloadLen.toShort())
        putShort(0)
        putInt(crc)
    }.array()
}
