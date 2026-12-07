package com.urc.controller

import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.urc.controller.input.GamepadState
import com.urc.controller.ui.AppScreen
import com.urc.controller.ui.UrcApp
import com.urc.controller.ui.LocalDarkTheme
import com.urc.controller.ui.LocalToggleTheme
import com.urc.controller.ui.UrcTheme

class MainActivity : ComponentActivity() {
    private val gamepad = GamepadState()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        gamepad.refreshConnection()
        // 调试入口：adb shell am start -n com.urc.controller/.MainActivity --es screen viewer
        val initialScreen = if (intent?.getStringExtra("screen") == "viewer") {
            AppScreen.Viewer.name
        } else {
            null
        }
        // 联调参数（仅本地调试）：--es host 10.0.2.2 --ei port 47800 --es secret <64 hex>
        val linkHost = intent?.getStringExtra("host")
        val linkPort = intent?.getIntExtra("port", 0) ?: 0
        val linkSecret = intent?.getStringExtra("secret")
        val prefs = getSharedPreferences("urc_ui", MODE_PRIVATE)
        setContent {
            var dark by rememberSaveable { mutableStateOf(prefs.getBoolean("dark", false)) }
            UrcTheme(darkTheme = dark) {
                CompositionLocalProvider(
                    LocalDarkTheme provides dark,
                    LocalToggleTheme provides {
                        dark = !dark
                        prefs.edit().putBoolean("dark", dark).apply()
                    },
                ) {
                    UrcApp(gamepad, initialScreen, linkHost, linkPort, linkSecret)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        gamepad.refreshConnection()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (gamepad.updateMotion(event)) return true
        return super.onGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (gamepad.updateKey(keyCode, true)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (gamepad.updateKey(keyCode, false)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) gamepad.clearInputs()
        if (hasFocus) {
            WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
