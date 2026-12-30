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
    val font: Float, val height: Float, var remainingMs: Float, var fadeMs: Float = 240f)

internal class DanmakuTimeline(private val comments: List<DanmakuComment>, private var announce: Boolean = false) {
    val active = mutableListOf<RunningDanmaku>()
    private var nextIndex = 0
    private var previousTime: Long? = null
    private var previousDensity = 1f
    private var lastEntry: Long? = null
    private var leadDue = Long.MAX_VALUE
    private var leadEntering = false
    private val random = kotlin.random.Random(comments.size)
    private var spacing = 1f
    private var introduction: RunningDanmaku? = null
    private var densityCredit = 1f
    private var viewport = IntSize.Zero
    fun resetPosition() { previousTime = null; announce = false; leadDue = Long.MAX_VALUE }

    private fun firstAt(timeMs: Long): Int {
        var low = 0
        var high = comments.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (comments[middle].timeMs < timeMs) low = middle + 1 else high = middle
        }
        return low
    }

    fun update(timeMs: Long, size: IntSize, font: Float, rowHeight: Float, area: Float, speed: Float, density: Float,
        measure: (String) -> Float) {
        if (size.width <= 0 || size.height <= 0) return
        val previous = previousTime
        val reset = previous == null || timeMs < previous || timeMs - previous > 1_500 || viewport != size
        previousTime = timeMs
        viewport = size
        if (!reset && timeMs < leadDue && active.isEmpty() && (nextIndex == comments.size || comments[nextIndex].timeMs > timeMs)) return
        // Normal now equals the old 0.75x setting. Fixed and rolling comments scale together.
        val rate = speed.coerceIn(.5f, 1.5f) * .5625f
        val velocity = (size.width + 160f) / 7f * rate
        val frequency = density.coerceIn(.15f, 1f)
        val rows = (size.height * area.coerceIn(.2f, 1f) / rowHeight).toInt().coerceIn(1, 40)
        val capacity = kotlin.math.ceil(rows * 6f * frequency).toInt().coerceIn(1, 120)
        if (reset) {
            active.clear()
            densityCredit = 1f
            lastEntry = null
            leadEntering = false
            leadDue = Long.MAX_VALUE
            introduction = null
            // A late response must not reconstruct a screen full of past comments.
            nextIndex = firstAt(timeMs - if (announce) 300L else 2_000L)
            val first = comments.firstOrNull()?.timeMs
            if (announce && first != null && timeMs <= first) {
                leadDue = first - 2_500L
            }
            announce = false
        } else {
            val delta = (timeMs - previous!!).toFloat()
            active.forEachIndexed { index, item ->
                if (item.comment.mode == 0) item.x -= velocity * delta / 1000f
                else item.remainingMs -= delta * rate
                if ((frequency < previousDensity && index >= capacity) || item.y >= rows * rowHeight || item.fadeMs < 240f) {
                    item.fadeMs -= delta.coerceAtLeast(1f)
                }
            }
            active.removeAll { it.fadeMs <= 0 || if (it.comment.mode == 0) it.x + it.width < 0 else it.remainingMs <= 0 }
        }
        previousDensity = frequency
        if (leadDue != Long.MAX_VALUE && timeMs >= leadDue) {
            leadDue = Long.MAX_VALUE
            val lead = DanmakuComment(timeMs, "( •̀ᴗ•́ )و  ${comments.size}条弹幕来袭", 0xFFFFDB75)
            val width = measure(lead.text)
            val greeting = RunningDanmaku(lead, size.width.toFloat(), 0f, width, font, rowHeight, 0f)
            introduction = greeting
            active += greeting
            leadEntering = true
        }
        // Let the entire greeting clear the entry edge, including after a speed change.
        if (leadEntering && introduction?.let { it.x + it.width + font > size.width } == true) return
        if (nextIndex >= comments.size || comments[nextIndex].timeMs > timeMs) return
        val count = if (introduction != null && active.firstOrNull() === introduction) active.size - 1 else active.size
        if (count >= capacity) return

        // Limit both entrants per second and the physical gap in each lane. Sampling alone
        // saturates every lane on busy feeds. Never replay a backlog after lowering density.
        val travelMs = (size.width + font * 6f) / velocity * 1000f
        val interval = (travelMs * (1f - frequency) / (rows * 3f * frequency)).coerceIn(60f, 330f / frequency)
        val delay = (interval * spacing).coerceIn(60f, 330f / frequency)
        if (lastEntry?.let { timeMs - it < delay } == true) return
        val gap = maxOf(font * 1.25f, size.width * .24f * (1f - frequency))
        if (!leadEntering && comments[nextIndex].timeMs < timeMs - 2_000L) nextIndex = firstAt(timeMs - 2_000L)
        while (nextIndex < comments.size && comments[nextIndex].timeMs <= timeMs) {
            val comment = comments[nextIndex++]
            if (densityCredit < 1f) {
                densityCredit += frequency
                if (densityCredit < 1f) continue
            }
            densityCredit -= 1f
            val elapsed = if (reset) (timeMs - comment.timeMs).toFloat() else 0f
            val x = size.width - velocity * elapsed / 1000f
            // Vary the first lane to try, without relaxing collision or density limits.
            val startRow = when {
                comment.mode == 2 -> rows - 1
                comment.mode != 0 || rows == 1 || active.isEmpty() -> 0
                active.none { it.y == 0f && it.x + it.width + gap > x } -> 0
                else -> random.nextInt(1, minOf(rows, 5))
            }
            fun candidateAt(i: Int) = if (comment.mode == 2) startRow - i else (startRow + i) % rows
            val slot = (0 until rows).firstOrNull {
                val candidate = candidateAt(it)
                val top = candidate * rowHeight
                active.none { item ->
                    top < item.y + item.height && item.y < top + rowHeight &&
                        (comment.mode != 0 || item.comment.mode != 0 || item.x + item.width + gap > x)
                }
            } ?: run {
                // No rolling lane is available. Discard the rest of this frame's burst
                // in logarithmic time rather than testing every comment against every lane.
                if (comment.mode == 0) nextIndex = firstAt(timeMs + 1)
                return
            }
            val row = candidateAt(slot)
            val textWidth = measure(comment.text).coerceAtLeast(1f)
            val start = if (comment.mode == 0) x else (size.width - textWidth) / 2
            active += RunningDanmaku(comment, start, row * rowHeight, textWidth, font, rowHeight, 4_000 - elapsed * rate)
            leadEntering = false
            spacing = .72f + random.nextFloat() * .56f
            lastEntry = timeMs
            return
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
        DanmakuTimeline(if (needsSort) comments.sortedBy { it.timeMs } else comments, announce = !session.danmakuIntroShown && session.startedAtBeginning)
    }
    var frame by remember(timeline) { mutableIntStateOf(0) }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD } }
    var visible by remember(timeline) { mutableIntStateOf(0) }
    var renderedSeek by remember(timeline) { mutableIntStateOf(session.seekRevision) }
    val frozen = session.scrubPosition != null || session.waitingForSeekPlayback
    LaunchedEffect(timeline, size, font, session.danmakuArea, session.danmakuSpeed, session.danmakuDensity,
        session.playing, session.buffering, session.danmakuOffsetMs, frozen) {
        if (frozen) return@LaunchedEffect
        if (renderedSeek != session.seekRevision || (session.seekRevision > 0 && !session.danmakuIntroShown)) {
            renderedSeek = session.seekRevision
            timeline.resetPosition()
        }
        val measure = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = font; typeface = Typeface.DEFAULT_BOLD }
        fun advance(position: Long) {
            timeline.update(position - session.danmakuOffsetMs, size, font, rowHeight, session.danmakuArea,
                session.danmakuSpeed, session.danmakuDensity, measure::measureText)
            if (size.width > 0 && size.height > 0) session.danmakuIntroShown = true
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
            val entrance = if (item.comment.mode == 0) 1f else ((4_000f - item.remainingMs) / 130f).coerceIn(0f, 1f)
            paint.alpha = (alpha * entrance * item.fadeMs / 240f).toInt()
            canvas.drawText(item.comment.text, item.x, item.y + item.font, paint)
        }
    }
}
