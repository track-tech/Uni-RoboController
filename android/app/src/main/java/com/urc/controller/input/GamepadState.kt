package com.urc.controller.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 物理手柄输入最小状态：MVP 只读取左右摇杆与按键，映射关系与 docs/design/ui-spec 一致。 */
class GamepadState {
    var connected by mutableStateOf(false)
        private set
    var leftX by mutableFloatStateOf(0f)
        private set
    var leftY by mutableFloatStateOf(0f)
        private set
    var rightX by mutableFloatStateOf(0f)
        private set
    var leftTrigger by mutableFloatStateOf(0f)
        private set
    var rightTrigger by mutableFloatStateOf(0f)
        private set
    var pressedKeys by mutableStateOf(emptySet<Int>())
        private set

    /** 失焦/暂停/断连时清空，避免按键或摇杆卡住。 */
    fun clearInputs() {
        leftX = 0f
        leftY = 0f
        rightX = 0f
        leftTrigger = 0f
        rightTrigger = 0f
        pressedKeys = emptySet()
    }

    fun refreshConnection() {
        val ids = InputDevice.getDeviceIds()
        connected = ids.any { id ->
            val device = InputDevice.getDevice(id) ?: return@any false
            val sources = device.sources
            !device.isVirtual &&
                (sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
                    sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)
        }
    }

    fun updateMotion(event: MotionEvent): Boolean {
        val sources = event.source
        if (sources and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK &&
            sources and InputDevice.SOURCE_GAMEPAD != InputDevice.SOURCE_GAMEPAD
        ) {
            return false
        }
        connected = true
        leftX = event.getAxisValue(MotionEvent.AXIS_X).coerceIn(-1f, 1f)
        leftY = event.getAxisValue(MotionEvent.AXIS_Y).coerceIn(-1f, 1f)
        rightX = event.getAxisValue(MotionEvent.AXIS_Z).coerceIn(-1f, 1f)
        leftTrigger = maxOf(
            event.getAxisValue(MotionEvent.AXIS_LTRIGGER),
            event.getAxisValue(MotionEvent.AXIS_BRAKE),
        ).coerceIn(0f, 1f)
        rightTrigger = maxOf(
            event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
            event.getAxisValue(MotionEvent.AXIS_GAS),
        ).coerceIn(0f, 1f)
        return true
    }

    /** 当前所有标准手柄按键的 URC 位图（2 个 u32）。 */
    fun buttonWords(): IntArray = GamepadButtons.words(pressedKeys, leftTrigger, rightTrigger)

    fun buttonLabels(): List<String> = GamepadButtons.labels(pressedKeys, leftTrigger, rightTrigger)

    fun updateKey(keyCode: Int, pressed: Boolean): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            return false
        }
        connected = true
        pressedKeys = if (pressed) pressedKeys + keyCode else pressedKeys - keyCode
        return true
    }
}
