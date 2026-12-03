package com.urc.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProtocolTest {
    private fun hex(text: String): ByteArray =
        ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    @Test
    fun crc32cSelfCheck() {
        assertEquals(0xE3069283.toInt(), Crc32c.of("123456789".toByteArray()))
    }


    @Test
    fun controlAndEstopEncoding() {
        val ctrl = Messages.packControl(0, intArrayOf(16384, -1, 0, 150), intArrayOf(0), 0)
        assertEquals("00040100" + "0040ffff00009600" + "00000000", ctrl.toHex())
        val estop = Messages.packEstop(1, 0x0102030405060708L)
        assertEquals("010807060504030201", estop.toHex())
    }

    @Test
    fun frameEncodeCtrlMatchesVector() {
        val payload = hex("000401006400ceff0000190005000000")
        val frame = Frame(
            type = Urc.T_CTRL,
            payload = payload,
            flags = 0,
            stream = Urc.S_CTRL,
            sessionId = 0x12345678,
            seq = 1,
            tsUs = 1_700_000_000_000_000L,
        )
        val expected = "5552433101060000785634120100000000401e18240a0600100000009443de7f" +
            "000401006400ceff0000190005000000"
        assertEquals(expected, FrameCodec.pack(frame).toHex())
    }

    @Test
    fun deriveKeysMatchesReference() {
        val secret = ByteArray(32) { it.toByte() }
        val appNonce = ByteArray(16) { it.toByte() }
        val robotNonce = ByteArray(16) { (15 - it).toByte() }
        val prk = UrcCrypto.hkdfExtract(appNonce + robotNonce, secret)
        val app2robot = UrcCrypto.hkdfExpand(prk, "urc/session/v1/app2robot".toByteArray(), 32)
        val robot2app = UrcCrypto.hkdfExpand(prk, "urc/session/v1/robot2app".toByteArray(), 32)
        val confirm = UrcCrypto.hkdfExpand(prk, "urc/session/v1/confirm".toByteArray(), 8)
        assertEquals("d8d6596c34f3dbe79301c8c057704e40687ea1f0d38ae83a7f92a0ef402d1797", app2robot.toHex())
        assertEquals("d2f56d85c7395abc44ab738fbf917b415c82252338db6a566754b1e4df34cb56", robot2app.toHex())
        assertEquals("59fd429e42dfa34a", confirm.toHex())
    }

    @Test
    fun authProofMatchesReference() {
        val secret = ByteArray(32) { it.toByte() }
        val appNonce = ByteArray(16) { it.toByte() }
        val robotNonce = ByteArray(16) { (15 - it).toByte() }
        val proof = UrcCrypto.authProof(secret, appNonce, robotNonce, 0x12345678)
        assertEquals("af3fbc266febdeb94357b4dc2b505fff581b98976e0278fba56a47307ac28675", proof.toHex())
    }

    @Test
    fun aeadMatchesReference() {
        val secret = ByteArray(32) { it.toByte() }
        val context = CryptoContext(secret, ByteArray(16) { it.toByte() }, ByteArray(16) { (15 - it).toByte() })
        val cipher = context.encrypt(1, "header".toByteArray(), "x".toByteArray(), true)
        assertEquals("2827df53f000b0348e3057c290972eccc3", cipher.toHex())
    }

    @Test
    fun encryptedFrameRoundTrip() {
        val secret = ByteArray(32) { (it * 7).toByte() }
        val context = CryptoContext(secret, ByteArray(16) { 1 }, ByteArray(16) { 2 })
        val frame = Frame(Urc.T_TELEM, byteArrayOf(1, 2, 3, 4), 0, Urc.S_TELEMETRY, 0x0BADF00D, 42, 123456789L)
        val raw = FrameCodec.pack(frame, context, toRobot = true)
        val decoded = FrameCodec.unpack(raw, context, fromRobot = false)
        assertEquals(frame.type, decoded.type)
        assertEquals(frame.sessionId, decoded.sessionId)
        assertEquals(frame.seq, decoded.seq)
        assertContentEquals(frame.payload, decoded.payload)
        // 篡改一字节必须被 CRC 拒绝
        raw[40] = (raw[40] + 1).toByte()
        var rejected = false
        try {
            FrameCodec.unpack(raw, context, fromRobot = false)
        } catch (_: Exception) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun replayWindowRejectsDuplicateAndOld() {
        val window = ReplayWindow(8)
        assertTrue(window.accept(100))
        assertTrue(window.accept(101))
        assertFalse(window.accept(101))
        assertTrue(window.accept(103))
        assertFalse(window.accept(101))
        assertFalse(window.accept(0xFFFFFFFF.toInt())) // 跨半区间，视为旧序号
        val wrap = ReplayWindow(8)
        assertTrue(wrap.accept(0xFFFFFFF0.toInt()))
        assertTrue(wrap.accept(0xFFFFFFF5.toInt()))
        assertFalse(wrap.accept(0xFFFFFFF5.toInt()))
        assertTrue(wrap.accept(5)) // 回绕后前进 16，超出窗口则清空并接受
    }
}
