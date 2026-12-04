package com.urc.controller.robot

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class PairingCodeTest {
    private val secret = ByteArray(32) { (it * 3 + 1).toByte() }
    private val base64 = Base64.getEncoder().encodeToString(secret)

    @Test
    fun acceptsUrcPairPayload() {
        assertContentEquals(secret, RobotLink.parsePairingCode("URCPAIR:$base64"))
        assertContentEquals(secret, RobotLink.parsePairingCode("urcpair: $base64"))
    }

    @Test
    fun acceptsUriAndRawBase64() {
        assertContentEquals(secret, RobotLink.parsePairingCode("urc://pair?secret=$base64"))
        assertContentEquals(secret, RobotLink.parsePairingCode(base64))
    }

    @Test
    fun keepsLegacyHexCompat() {
        val hex = secret.joinToString("") { "%02x".format(it) }
        assertContentEquals(secret, RobotLink.parsePairingCode(hex))
        assertContentEquals(secret, RobotLink.parsePairingCode(hex.chunked(8).joinToString(":")))
    }

    @Test
    fun rejectsInvalidCodes() {
        assertNull(RobotLink.parsePairingCode(""))
        assertNull(RobotLink.parsePairingCode("URCPAIR:not-base64"))
        assertNull(RobotLink.parsePairingCode(Base64.getEncoder().encodeToString(ByteArray(16))))
    }
}
