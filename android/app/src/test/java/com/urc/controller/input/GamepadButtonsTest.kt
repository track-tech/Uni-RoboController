package com.urc.controller.input

import android.view.KeyEvent
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GamepadButtonsTest {
    @Test
    fun standardButtonsUseUniqueBits() {
        val keys = listOf(
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER,
        )
        val bits = mutableSetOf<Int>()
        for (key in keys) {
            val words = GamepadButtons.words(setOf(key))
            val bit = (0 until 64).first { words[it / 32] and (1 shl (it % 32)) != 0 }
            assertTrue(bits.add(bit), "重复 bit=$bit key=$key")
        }
        assertEquals(18, bits.size)
    }

    @Test
    fun encodesAAndBInWordZero() {
        assertContentEquals(
            intArrayOf(0b11, 0),
            GamepadButtons.words(setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B)),
        )
    }

    @Test
    fun encodesButton16InSecondWord() {
        val words = GamepadButtons.words(setOf(KeyEvent.KEYCODE_BUTTON_16))
        assertEquals(0, words[0])
        assertEquals(1 shl 1, words[1]) // bit 33
    }

    @Test
    fun triggerAxesActAsL2R2() {
        val words = GamepadButtons.words(emptySet(), leftTrigger = 0.9f, rightTrigger = 0.1f)
        assertTrue(words[0] and (1 shl 6) != 0)
        assertTrue(words[0] and (1 shl 7) == 0)
        assertEquals(listOf("L2"), GamepadButtons.labels(emptySet(), 0.9f, 0.1f))
    }

    @Test
    fun unknownKeysAreNotInjected() {
        assertContentEquals(intArrayOf(0, 0), GamepadButtons.words(setOf(KeyEvent.KEYCODE_CAMERA)))
        assertContentEquals(intArrayOf(0, 0), GamepadButtons.words(setOf(KeyEvent.KEYCODE_BACK)))
    }
}
