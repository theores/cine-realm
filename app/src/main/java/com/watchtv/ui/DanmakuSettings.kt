package com.watchtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.data.DanmakuPreset
import kotlin.math.roundToInt

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun DanmakuSettings(preset: DanmakuPreset, change: (DanmakuPreset) -> Unit, firstFocus: FocusRequester? = null, showOffset: Boolean = true) {
    val remote = LocalTvMode.current || LocalRemoteControls.current
    var switchFocused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("显示弹幕", Modifier.weight(1f), fontSize = 15.sp)
            Box(Modifier.size(width = 52.dp, height = 32.dp)
                .then(if (firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier)
                .then(if (remote) Modifier.focusProperties { canFocus = true } else Modifier)
                .onFocusChanged { switchFocused = it.isFocused }
                .semantics { contentDescription = "显示弹幕" }
                .toggleable(preset.enabled, role = Role.Switch) { change(preset.copy(enabled = it)) },
                contentAlignment = Alignment.Center) {
                Switch(preset.enabled, onCheckedChange = null, colors = SwitchDefaults.colors(
                    checkedTrackColor = Mint,
                    checkedBorderColor = if (remote && switchFocused) Color.White else Color.Transparent,
                    uncheckedBorderColor = if (remote && switchFocused) Color.White else StudioColors.Tertiary))
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = .055f)).padding(horizontal = 16.dp)) {
            DanmakuSlider("显示区域", "${(preset.area * 100).roundToInt()}%", preset.area, .25f..1f, 2) { change(preset.copy(area = it)) }
            HorizontalDivider(color = StudioColors.Hairline, thickness = .5.dp)
            DanmakuSlider("不透明度", "${(preset.opacity * 100).roundToInt()}%", preset.opacity, .2f..1f) { change(preset.copy(opacity = it)) }
            HorizontalDivider(color = StudioColors.Hairline, thickness = .5.dp)
            DanmakuSlider("字体大小", "${(preset.fontScale * 100).roundToInt()}%", preset.fontScale, .7f..1.5f) { change(preset.copy(fontScale = it)) }
            HorizontalDivider(color = StudioColors.Hairline, thickness = .5.dp)
            val speed = when { preset.speed < .7f -> "很慢"; preset.speed < .95f -> "稍慢"; preset.speed <= 1.05f -> "适中"; preset.speed < 1.4f -> "稍快"; else -> "很快" }
            DanmakuSlider("弹幕速度", speed, preset.speed, .5f..1.5f, 3) { change(preset.copy(speed = it)) }
            HorizontalDivider(color = StudioColors.Hairline, thickness = .5.dp)
            DanmakuSlider("密集度", "${(preset.density * 100).roundToInt()}%", preset.density, .15f..1f) { change(preset.copy(density = it)) }
        }
        if (showOffset) {
            val seconds = (preset.offsetMs / 1000f).coerceIn(-10f, 10f)
            val description = when {
                seconds < 0 -> "提前 " + (-seconds).roundToInt() + " 秒"
                seconds > 0 -> "延后 " + seconds.roundToInt() + " 秒"
                else -> "同步"
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = .055f)).padding(horizontal = 16.dp)) {
                DanmakuSlider("弹幕时间", description, seconds, -10f..10f, steps = 19) {
                    change(preset.copy(offsetMs = it.roundToInt() * 1000L))
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("左右调整，每次 1 秒", Modifier.weight(1f), color = Muted, fontSize = 12.sp)
                    FocusButton("恢复同步", compact = true, onClick = { change(preset.copy(offsetMs = 0)) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DanmakuSlider(title: String, label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0,
    change: (Float) -> Unit) {
    val accent = Color(0xFFFF6098)
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var keyboardValue by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = if (focused && remote) Color.White else StudioColors.Primary,
                fontSize = 14.sp, fontWeight = if (focused && remote) FontWeight.SemiBold else FontWeight.Medium)
            Text(label, color = Muted, fontSize = 12.sp)
        }
        Slider(value.coerceIn(range), change, valueRange = range, steps = steps,
            modifier = Modifier.fillMaxWidth().height(36.dp).onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (!remote) false
                    else if (event.type == KeyEventType.KeyDown) when (event.key) {
                        Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                        Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                        Key.DirectionLeft, Key.DirectionRight -> {
                            val step = (range.endInclusive - range.start) / if (steps > 0) steps + 1 else 50
                            keyboardValue = (keyboardValue + if (event.key == Key.DirectionRight) step else -step).coerceIn(range)
                            change(keyboardValue)
                            true
                        }
                        else -> false
                    } else event.type == KeyEventType.KeyUp && event.key in listOf(Key.DirectionLeft, Key.DirectionRight)
                }.semantics { contentDescription = title },
            thumb = {
                Box(Modifier.size(18.dp).clip(CircleShape)
                    .background(if (focused && remote) accent else Color.White)
                    .then(if (focused && remote) Modifier.border(1.5.dp, Color.White, CircleShape) else Modifier))
            },
            track = { slider ->
                val fraction = ((slider.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = .18f))) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(accent))
                    if (steps > 0) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        repeat(steps + 2) { Box(Modifier.size(4.dp).clip(CircleShape).background(Color.White.copy(alpha = .9f))) }
                    }
                }
            })
    }
}
