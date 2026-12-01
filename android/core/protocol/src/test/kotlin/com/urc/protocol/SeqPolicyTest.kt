package com.urc.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SeqPolicyTest {
    @Test
    fun allowsBelowThreshold() {
        SeqPolicy.ensureSendable(0u)
        SeqPolicy.ensureSendable(0xEFFFFFFFu)
    }

    @Test
    fun rejectsAtThreshold() {
        val exc = assertFailsWith<UrcException> { SeqPolicy.ensureSendable(SeqPolicy.REKEY_THRESHOLD) }
        assertEquals(0x0102, exc.code)
    }

    @Test
    fun rejectsAboveThreshold() {
        assertFailsWith<UrcException> { SeqPolicy.ensureSendable(0xFFFFFFFFu) }
    }
}
