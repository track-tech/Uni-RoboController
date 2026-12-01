package com.urc.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** HKDF-SHA256、AUTH 证明、AES-256-GCM 会话上下文（docs/02 §5、docs/03 §4.3）。 */
object UrcCrypto {
    private const val AUTH_INFO = "urc/auth/v1"
    private const val SESSION_PREFIX = "urc/session/v1/"

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray = hmacSha256(salt, ikm)

    fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..32 * 255) { "bad hkdf length" }
        val out = ByteArray(length)
        var filled = 0
        var previous = ByteArray(0)
        var counter = 1
        while (filled < length) {
            val input = previous + info + byteArrayOf(counter.toByte())
            previous = hmacSha256(prk, input)
            val take = minOf(previous.size, length - filled)
            previous.copyInto(out, filled, 0, take)
            filled += take
            counter++
        }
        return out
    }

    fun authProof(secret: ByteArray, appNonce: ByteArray, robotNonce: ByteArray, sessionId: Int): ByteArray {
        val msg = AUTH_INFO.toByteArray(Charsets.UTF_8) + appNonce + robotNonce +
            ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(sessionId).array()
        return hmacSha256(secret, msg)
    }

    fun nonce(seq: Long, toRobot: Boolean): ByteArray {
        val nonce = ByteArray(12)
        nonce[0] = if (toRobot) 1 else 2
        // 1..3 为 0；4..11 为 u64 LE 的 seq（线上 seq 为 u32，高 32 位为 0）
        for (i in 0 until 8) nonce[4 + i] = ((seq ushr (8 * i)) and 0xFF).toByte()
        return nonce
    }

    fun aesGcm(encrypt: Boolean, key: ByteArray, nonce: ByteArray, aad: ByteArray, input: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, nonce),
        )
        cipher.updateAAD(aad)
        return cipher.doFinal(input)
    }
}

class CryptoContext(
    secret: ByteArray,
    val appNonce: ByteArray,
    val robotNonce: ByteArray,
) {
    private val app2RobotKey: ByteArray
    private val robot2AppKey: ByteArray
    val keyConfirm: ByteArray

    init {
        require(secret.size == 32) { "secret 必须 32 B" }
        require(appNonce.size == 16 && robotNonce.size == 16) { "nonce 必须 16 B" }
        val prk = UrcCrypto.hkdfExtract(appNonce + robotNonce, secret)
        app2RobotKey = UrcCrypto.hkdfExpand(prk, "urc/session/v1/app2robot".toByteArray(Charsets.UTF_8), 32)
        robot2AppKey = UrcCrypto.hkdfExpand(prk, "urc/session/v1/robot2app".toByteArray(Charsets.UTF_8), 32)
        keyConfirm = UrcCrypto.hkdfExpand(prk, "urc/session/v1/confirm".toByteArray(Charsets.UTF_8), 8)
    }

    fun encrypt(seq: Int, aad: ByteArray, plaintext: ByteArray, toRobot: Boolean): ByteArray =
        UrcCrypto.aesGcm(
            true,
            if (toRobot) app2RobotKey else robot2AppKey,
            UrcCrypto.nonce(seq.toLong() and 0xFFFFFFFFL, toRobot),
            aad,
            plaintext,
        )

    fun decrypt(seq: Int, aad: ByteArray, ciphertext: ByteArray, fromRobot: Boolean): ByteArray =
        UrcCrypto.aesGcm(
            false,
            if (fromRobot) robot2AppKey else app2RobotKey,
            UrcCrypto.nonce(seq.toLong() and 0xFFFFFFFFL, !fromRobot),
            aad,
            ciphertext,
        )
}

/** 接收方向 u32 重放窗口（默认 2048，RFC 1982 回绕）。 */
class ReplayWindow(private val window: Int = 2048) {
    private var initialized = false
    private var last = 0
    private val bits = HashSet<Int>()

    @Synchronized
    fun accept(seq: Int): Boolean {
        if (!initialized) {
            initialized = true
            last = seq
            bits.clear()
            bits.add(0)
            return true
        }
        val diff = seq - last // Int 溢出即 u32 回绕语义
        if (diff > 0) {
            if (diff >= window) {
                bits.clear()
            } else {
                val shifted = HashSet<Int>(bits.size)
                for (b in bits) shifted.add(b + diff)
                bits.clear()
                bits.addAll(shifted)
            }
            last = seq
            bits.add(0)
            return true
        }
        val back = -diff
        if (back >= window || back in bits) return false
        bits.add(back)
        return true
    }
}
