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
    var pressedKeys by mutableStateOf(emptySet<Int>())
        private set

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
        return true
    }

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
