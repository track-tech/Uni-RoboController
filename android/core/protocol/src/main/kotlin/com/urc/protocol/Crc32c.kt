package com.urc.protocol

import java.util.zip.CRC32C

/** CRC-32/ISCSI（Castagnoli）：自检 "123456789" → 0xE3069283。 */
object Crc32c {
    fun of(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Int {
        val crc = CRC32C()
        crc.update(bytes, offset, length)
        return crc.value.toInt()
    }

    fun of(vararg parts: ByteArray): Int {
        val crc = CRC32C()
        for (part in parts) crc.update(part)
        return crc.value.toInt()
    }
}
