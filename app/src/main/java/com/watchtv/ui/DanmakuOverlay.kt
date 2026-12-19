package com.watchtv.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.watchtv.data.DanmakuComment

internal data class RunningDanmaku(val comment: DanmakuComment, var x: Float, val y: Float, val width: Float,
    val font: Float, val height: Float, var remainingMs: Float)

internal class DanmakuTimeline(private val comments: List<DanmakuComment>) {
    val active = mutableListOf<RunningDanmaku>()
    private var nextIndex = 0
    private var previousTime: Long? = null
    private var densityCredit = 1f
    private var viewport = IntSize.Zero
    fun resetPosition() { previousTime = null }

    fun update(timeMs: Long, size: IntSize, font: Float, rowHeight: Float, area: Float, speed: Float, density: Float,
        measure: (String) -> Float) {
        if (size.width <= 0 || size.height <= 0) return
        val previous = previousTime
        val reset = previous == null || timeMs < previous || timeMs - previous > 1_500 || viewport != size
        if (!reset && active.isEmpty() && (nextIndex == comments.size || comments[nextIndex].timeMs > timeMs)) {
            previousTime = timeMs
            return
        }
        val velocity = (size.width + 160f) / 7f * (speed * .75f).coerceIn(.375f, 1.5f)
        if (reset) {
            active.clear()
            densityCredit = 1f
            var low = 0
            var high = comments.size
            val lookback = ((size.width + 400f) / velocity * 1000).toLong().coerceAtMost(30_000)
            while (low < high) {
                val middle = (low + high) ushr 1
                if (comments[middle].timeMs < timeMs - lookback) low = middle + 1 else high = middle
            }
            nextIndex = low
        } else {
            val delta = (timeMs - previous!!).toFloat()
            active.forEach { item ->
                if (item.comment.mode == 0) item.x -= velocity * delta / 1000f
                else item.remainingMs -= delta * (speed * .75f).coerceIn(.375f, 1.5f)
            }
            active.removeAll { if (it.comment.mode == 0) it.x + it.width < 0 else it.remainingMs <= 0 }
        }
        previousTime = timeMs
        viewport = size
        val frequency = density.coerceIn(.15f, 1f)
        val maxActive = (120 * frequency).toInt().coerceAtLeast(6)
        val rows = (size.height * area.coerceIn(.2f, 1f) / rowHeight).toInt().coerceIn(1, 40)
        while (nextIndex < comments.size && comments[nextIndex].timeMs <= timeMs) {
            val comment = comments[nextIndex++]
            val elapsed = (timeMs - comment.timeMs).toFloat()
            densityCredit += frequency
            if (densityCredit < 1f) continue
            densityCredit -= 1f
            if (active.size >= maxActive || (!reset && elapsed > 2_000)) continue
            if (comment.mode != 0 && elapsed * speed >= 4_000) continue
            val textWidth = measure(comment.text).coerceAtLeast(1f)
            val x = if (comment.mode == 0) size.width - velocity * elapsed / 1000f else (size.width - textWidth) / 2
            if (x + textWidth < 0) continue
            val candidates = if (comment.mode == 2) rows - 1 downTo 0 else 0 until rows
            val row = candidates.firstOrNull { candidate ->
                val top = candidate * rowHeight
                active.none { item ->
                    val intersects = top < item.y + item.height && item.y < top + rowHeight
                    intersects && (comment.mode != 0 || item.comment.mode != 0 ||
                        !(item.x + item.width + 20 <= x || x + textWidth + 20 <= item.x))
                }
            } ?: continue
            active += RunningDanmaku(comment, x, row * rowHeight, textWidth, font, rowHeight, 4_000 - elapsed * speed)
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun DanmakuOverlay(session: PlaybackSession, comments: List<DanmakuComment>) {
    if (!session.danmakuEnabled || comments.isEmpty()) return
    val density = LocalDensity.current.density
    val font = 16f * density * session.danmakuFontScale.coerceIn(.7f, 1.5f)
    val rowHeight = font * 1.6f + 4 * density
    var size by remember { mutableStateOf(IntSize.Zero) }
    val timeline = remember(comments, session) {
        val needsSort = (1 until comments.size).any { comments[it - 1].timeMs > comments[it].timeMs }
        DanmakuTimeline(if (needsSort) comments.sortedBy { it.timeMs } else comments)
    }
    var frame by remember(timeline) { mutableIntStateOf(0) }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD } }
    var visible by remember(timeline) { mutableIntStateOf(0) }
    var renderedSeek by remember(timeline) { mutableIntStateOf(session.seekRevision) }
    val frozen = session.scrubPosition != null || session.waitingForSeekPlayback
    LaunchedEffect(timeline, size, font, session.danmakuArea, session.danmakuSpeed, session.danmakuDensity,
        session.playing, session.buffering, session.danmakuOffsetMs, frozen) {
        if (frozen) return@LaunchedEffect
        if (renderedSeek != session.seekRevision) {
            renderedSeek = session.seekRevision
            timeline.resetPosition()
        }
        val measure = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = font; typeface = Typeface.DEFAULT_BOLD }
        fun advance(position: Long) {
            timeline.update(position + session.danmakuOffsetMs, size, font, rowHeight, session.danmakuArea,
                session.danmakuSpeed, session.danmakuDensity, measure::measureText)
            val count = timeline.active.size
            if (count != 0 || visible != 0) {
                visible = count
                frame++
            }
        }
        if (session.playing && !session.buffering) {
            while (true) withFrameNanos { if (session.scrubPosition == null && !session.waitingForSeekPlayback) advance(session.player.currentPosition) }
        } else {
            snapshotFlow { session.position }.collect { if (session.scrubPosition == null && !session.waitingForSeekPlayback) advance(session.player.currentPosition) }
        }
    }
    Canvas(Modifier.fillMaxSize().padding(top = 8.dp, bottom = 8.dp).clipToBounds().onSizeChanged { size = it }
        .testTag("danmaku-overlay").semantics { stateDescription = "已排布 $visible 条弹幕" }) {
        val canvas = drawContext.canvas.nativeCanvas
        @Suppress("UNUSED_VARIABLE") val currentFrame = frame
        val alpha = (session.danmakuOpacity.coerceIn(.2f, 1f) * 255).toInt()
        timeline.active.forEach { item ->
            paint.textSize = item.font
            paint.color = item.comment.color.toInt()
            paint.alpha = alpha
            canvas.drawText(item.comment.text, item.x, item.y + item.font, paint)
        }
    }
}
