package com.urc.controller.input

import android.view.KeyEvent

/**
 * Android 手柄按键 → URC CTRL `buttons` 位图。
 *
 * 位布局（word0 低 32 位，word1 高 32 位）：
 *  0 A, 1 B, 2 X, 3 Y, 4 L1, 5 R1, 6 L2, 7 R2,
 *  8 L3(THUMBL), 9 R3(THUMBR), 10 START, 11 SELECT, 12 MODE,
 *  13 DPAD_UP, 14 DPAD_DOWN, 15 DPAD_LEFT, 16 DPAD_RIGHT, 17 DPAD_CENTER,
 *  18..33 BUTTON_1..BUTTON_16.
 *
 * L2/R2 既接受 KeyEvent，也接受模拟扳机轴（>0.5 视为按下）。
 * 未知/非手柄按键不塞进位图，避免与标准位冲突。
 */
object GamepadButtons {
    const val BUTTON_COUNT = 34

    private data class Binding(val bit: Int, val label: String)

    private val bindings: Map<Int, Binding> = buildMap {
        fun put(key: Int, bit: Int, label: String) {
            put(key, Binding(bit, label))
        }
        put(KeyEvent.KEYCODE_BUTTON_A, 0, "A")
        put(KeyEvent.KEYCODE_BUTTON_B, 1, "B")
        put(KeyEvent.KEYCODE_BUTTON_X, 2, "X")
        put(KeyEvent.KEYCODE_BUTTON_Y, 3, "Y")
        put(KeyEvent.KEYCODE_BUTTON_L1, 4, "L1")
        put(KeyEvent.KEYCODE_BUTTON_R1, 5, "R1")
        put(KeyEvent.KEYCODE_BUTTON_L2, 6, "L2")
        put(KeyEvent.KEYCODE_BUTTON_R2, 7, "R2")
        put(KeyEvent.KEYCODE_BUTTON_THUMBL, 8, "L3")
        put(KeyEvent.KEYCODE_BUTTON_THUMBR, 9, "R3")
        put(KeyEvent.KEYCODE_BUTTON_START, 10, "START")
        put(KeyEvent.KEYCODE_BUTTON_SELECT, 11, "SELECT")
        put(KeyEvent.KEYCODE_BUTTON_MODE, 12, "MODE")
        put(KeyEvent.KEYCODE_DPAD_UP, 13, "D↑")
        put(KeyEvent.KEYCODE_DPAD_DOWN, 14, "D↓")
        put(KeyEvent.KEYCODE_DPAD_LEFT, 15, "D←")
        put(KeyEvent.KEYCODE_DPAD_RIGHT, 16, "D→")
        put(KeyEvent.KEYCODE_DPAD_CENTER, 17, "D●")
        val extras = listOf(
            KeyEvent.KEYCODE_BUTTON_1, KeyEvent.KEYCODE_BUTTON_2,
            KeyEvent.KEYCODE_BUTTON_3, KeyEvent.KEYCODE_BUTTON_4,
            KeyEvent.KEYCODE_BUTTON_5, KeyEvent.KEYCODE_BUTTON_6,
            KeyEvent.KEYCODE_BUTTON_7, KeyEvent.KEYCODE_BUTTON_8,
            KeyEvent.KEYCODE_BUTTON_9, KeyEvent.KEYCODE_BUTTON_10,
            KeyEvent.KEYCODE_BUTTON_11, KeyEvent.KEYCODE_BUTTON_12,
            KeyEvent.KEYCODE_BUTTON_13, KeyEvent.KEYCODE_BUTTON_14,
            KeyEvent.KEYCODE_BUTTON_15, KeyEvent.KEYCODE_BUTTON_16,
        )
        extras.forEachIndexed { index, key -> put(key, 18 + index, "B${index + 1}") }
    }

    /** 返回两个 u32 字；无按键时为 [0,0]。 */
    fun words(
        keys: Set<Int>,
        leftTrigger: Float = 0f,
        rightTrigger: Float = 0f,
    ): IntArray {
        val words = IntArray(2)
        for (key in keys) {
            val binding = bindings[key] ?: continue
            setBit(words, binding.bit)
        }
        if (leftTrigger > 0.5f) setBit(words, 6)
        if (rightTrigger > 0.5f) setBit(words, 7)
        return words
    }

    fun labels(
        keys: Set<Int>,
        leftTrigger: Float = 0f,
        rightTrigger: Float = 0f,
    ): List<String> {
        val out = mutableListOf<String>()
        for (key in keys) bindings[key]?.let { out.add(it.label) }
        if (leftTrigger > 0.5f && "L2" !in out) out.add("L2")
        if (rightTrigger > 0.5f && "R2" !in out) out.add("R2")
        return out
    }

    fun pressedCount(keys: Set<Int>, leftTrigger: Float = 0f, rightTrigger: Float = 0f): Int =
        labels(keys, leftTrigger, rightTrigger).size

    private fun setBit(words: IntArray, bit: Int) {
        if (bit !in 0 until BUTTON_COUNT) return
        words[bit / 32] = words[bit / 32] or (1 shl (bit % 32))
    }
}
