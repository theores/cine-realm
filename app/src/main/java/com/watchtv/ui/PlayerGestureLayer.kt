package com.watchtv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.data.PlaybackPolicy
import kotlin.math.abs

private tailrec fun Context.playerActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.playerActivity()
    else -> null
}

private class GestureGate { var multi = false; var beforeFast: Float? = null }

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun pinchResizeMode(original: Int, scale: Float): Int = when {
    scale >= 1.15f -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    scale <= .87f -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    else -> original
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun PlayerGestureLayer(session: PlaybackSession, embedded: Boolean, onSurfaceTap: (() -> Unit)? = null, cast: CastControls? = null, content: @Composable () -> Unit) {
    val gate = remember(session) { GestureGate() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val remoteCast by rememberUpdatedState(cast)
    val surfaceTap by rememberUpdatedState(onSurfaceTap)
    val activity = remember(context) { context.playerActivity() }
    val audio = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    DisposableEffect(activity) {
        val brightness = activity?.window?.attributes?.screenBrightness
        onDispose { if (brightness != null) activity?.window?.let { window -> window.attributes = window.attributes.apply { screenBrightness = brightness } } }
    }
    Box(Modifier.fillMaxSize()) {
        content()
        Box(Modifier.fillMaxSize()
            .pointerInput(session, embedded) {
                detectTapGestures(
                    onPress = {
                        try { tryAwaitRelease() } finally {
                            gate.beforeFast?.let { session.speed = it }; gate.beforeFast = null
                            if (session.gestureHint.startsWith("3.0")) session.gestureHint = ""
                        }
                    },
                    onTap = { if (!gate.multi) { surfaceTap?.invoke() ?: run { session.controls = !session.controls } } },
                    onDoubleTap = { if (!gate.multi) (remoteCast?.toggle ?: session::toggle).invoke() },
                    onLongPress = { if (!gate.multi && remoteCast == null && !session.info.isLive && session.playing) { gate.beforeFast = session.speed; session.speed = 3f; session.gestureHint = "3.0× 快速播放中" } })
            }
            .pointerInput(session, embedded) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    gate.multi = false
                    val start = down.position
                    val casting = remoteCast
                    val duration = casting?.state?.durationMs ?: session.duration
                    val origin = casting?.state?.positionMs ?: session.player.currentPosition
                    var target = origin
                    var remoteVolume: Int? = null
                    var mode = 0
                    var zoom = 1f
                    val originalRatio = session.ratio
                    val originalBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
                    val initialBrightness = originalBrightness.takeIf { it >= 0 } ?: .5f
                    val originalVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val originalSessionVolume = session.volume
                    val originalMuted = session.muted
                    val initialVolume = if (casting != null) (casting.state.volume ?: 50) / 100f
                        else originalVolume.toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    var finished = false
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                if (!gate.multi) {
                                    gate.multi = true
                                    if (mode == 2) activity?.window?.let { window -> window.attributes = window.attributes.apply { screenBrightness = originalBrightness } }
                                    if (mode == 3 && casting == null) {
                                        if (!audio.isVolumeFixed) runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, originalVolume, 0) }
                                        session.volume = originalSessionVolume; session.muted = originalMuted
                                    }
                                    mode = 0; session.scrubPosition = null
                                    gate.beforeFast?.let { session.speed = it }; gate.beforeFast = null
                                    session.gestureHint = ""
                                }
                                if (!embedded) {
                                    zoom *= event.calculateZoom()
                                    val ratio = pinchResizeMode(originalRatio, zoom)
                                    if (ratio != session.ratio) {
                                        session.ratio = ratio
                                        session.gestureHint = if (ratio == AspectRatioFrameLayout.RESIZE_MODE_ZOOM) "填充画面" else "适应画面"
                                        session.controls = true
                                    }
                                }
                            }
                            if (gate.multi) event.changes.forEach { it.consume() }
                            else {
                                val change = pressed.firstOrNull { it.id == down.id }
                                if (change != null) {
                                    val dx = change.position.x - start.x
                                    val dy = change.position.y - start.y
                                    if (mode == 0 && (abs(dx) > viewConfiguration.touchSlop || abs(dy) > viewConfiguration.touchSlop)) {
                                        mode = when {
                                            !session.info.isLive && abs(dx) > abs(dy) * 1.1f && duration > 0 -> 1
                                            abs(dy) > abs(dx) * 1.1f -> if (start.x < size.width / 2) 2 else 3
                                            else -> 0
                                        }
                                    }
                                    if (mode != 0) { change.consume(); session.controls = true }
                                    when (mode) {
                                        1 -> {
                                            target = PlaybackPolicy.gestureSeek(origin, duration, dx / size.width.coerceAtLeast(1))
                                            session.scrubPosition = target
                                            val delta = (target - origin) / 1000
                                            session.gestureHint = "${timeLabel(target)} / ${timeLabel(duration)}  ${if (delta >= 0) "+" else ""}${delta}s"
                                        }
                                        2 -> {
                                            val value = (initialBrightness - dy / size.height.coerceAtLeast(1)).coerceIn(.02f, 1f)
                                            activity?.window?.let { it.attributes = it.attributes.apply { screenBrightness = value } }
                                            session.gestureHint = "亮度 ${(value * 100).toInt()}%"
                                        }
                                        3 -> {
                                            val value = (initialVolume - dy / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                            if (casting != null) {
                                                remoteVolume = (value * 100).toInt()
                                                session.gestureHint = "电视音量 " + remoteVolume + "%"
                                            } else if (audio.isVolumeFixed) session.gestureHint = "设备音量由系统控制"
                                            else runCatching {
                                                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max).toInt(), 0)
                                                session.muted = false; session.volume = 1f
                                                session.gestureHint = "音量 ${(value * 100).toInt()}%"
                                            }.onFailure { session.gestureHint = "暂时无法调整系统音量" }
                                        }
                                    }
                                }
                            }
                            finished = pressed.isEmpty()
                        } while (!finished)
                        if (!gate.multi && mode == 1) (casting?.seek ?: session::seekTo).invoke(target)
                        if (!gate.multi && mode == 3) remoteVolume?.let { casting?.volume?.invoke(it) }
                    } finally {
                        session.scrubPosition = null
                        if (gate.multi && session.gestureHint in listOf("填充画面", "适应画面")) {
                            val hint = session.gestureHint
                            scope.launch { delay(1000); if (session.gestureHint == hint) session.gestureHint = "" }
                        } else session.gestureHint = ""
                    }
                }
            })
    }
}
