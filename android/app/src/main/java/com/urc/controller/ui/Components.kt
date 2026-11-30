package com.urc.controller.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** 三页共用的轻量时钟：驱动假数据动画，离开页面后自动取消。 */
@Composable
fun rememberTicker(intervalMs: Long = 33L): Float {
    var tick by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(intervalMs) {
        val start = System.nanoTime()
        while (true) {
            tick = (System.nanoTime() - start) / 1_000_000_000f
            delay(intervalMs)
        }
    }
    return tick
}

@Composable
fun Pill(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 5.dp),
    ) {
        Text(text, color = fg, fontSize = 7.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun DarkChip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.38f))
            .padding(horizontal = 5.dp, vertical = 3.dp),
    ) {
        Text(text, color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun CircleButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(UrcSoft)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = UrcInk, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

/** 驾驶 / 模型 / 地图 分段导航；地图为 v1.1，先置灰占位。 */
enum class MainTab(val label: String, val enabled: Boolean = true) {
    Drive("驾驶"),
    Model("模型"),
    Map("地图", enabled = false),
}

@Composable
fun UrcTabs(selected: MainTab, onSelect: (MainTab) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(UrcSoft)
            .padding(3.dp),
    ) {
        MainTab.entries.forEach { tab ->
            val active = tab == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) Color.White else Color.Transparent)
                    .clickable(enabled = tab.enabled) { onSelect(tab) }
                    .padding(horizontal = 13.dp, vertical = 5.dp),
            ) {
                Text(
                    tab.label,
                    color = when {
                        active -> UrcInk
                        !tab.enabled -> UrcMuted.copy(alpha = 0.45f)
                        else -> UrcMuted
                    },
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
