package com.urc.protocol

/**
 * u32 seq + AES-GCM 的 nonce 复用边界。
 *
 * 2^32 帧后 nonce 会重复；在到达硬上限前强制结束会话、重新 HELLO 派生新密钥。
 * 0xF0000000 留出约 2^28 帧余量，便于在低带宽下安全收尾。
 */
object SeqPolicy {
    val REKEY_THRESHOLD: UInt = 0xF0000000u

    fun ensureSendable(seq: UInt) {
        if (seq >= REKEY_THRESHOLD) {
            throw UrcException(0x0102, "seq rekey required（0x%08x）".format(seq.toLong()))
        }
    }
}
