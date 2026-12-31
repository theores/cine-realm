package com.watchtv.ui

import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.focusable
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.viewinterop.AndroidView
import com.watchtv.data.Movie
import kotlin.math.*

internal enum class TileKind(val width: Float, val height: Float, val gap: Float) {
    POSTER(239f,352f,32f), RAIL(239f,352f,32f), RECORD(320f,256f,26f),
    CHANNEL(420f,184f,20f), PROGRAMME(480f,108f,12f)
}

internal data class TvTile(
    val id: String, val title: String, val movie: Movie? = null,
    val line: String = "", val next: String = "", val group: String = "",
    val logos: List<String> = emptyList(), val badge: String = "",
    val progress: Float = -1f, val playing: Boolean = false,
    val details: Lazy<TvTile>? = null
)

internal fun ChannelPresentation.tile(guide: LiveGuideUiState, now: Long, selected: Boolean): TvTile {
    // Don't scan a whole day's EPG for hundreds of off-screen channels.
    return TvTile(id,name,group = group,details = lazy(LazyThreadSafetyMode.NONE) {
        programmeTile(guide,now,selected)
    })
}

private fun ChannelPresentation.programmeTile(guide: LiveGuideUiState, now: Long, selected: Boolean): TvTile {
    val ch = withGuide(guide)
    val summary = ch.programmeSummary(now)
    return TvTile(id, name, line = summary.current, next = summary.next, group = group, logos = ch.logos, badge = listOf(if (selected) "正在播放" else group,quality).filter { it.isNotBlank() }.joinToString(" · "),
        progress = summary.fraction ?: -1f,
        playing = selected)
}

// One focus target and a single retargetable scroll animation for the whole viewport.
// Build row boundaries only when the data changes, never during a frame.
internal class TileViewport(val kind: TileKind, val columns: Int, private val cursor: IntArray) {
    val rail = kind == TileKind.RAIL
    val stride = if (rail) kind.width + kind.gap else kind.height + kind.gap
    val width = columns * (kind.width + kind.gap)
    val scroll = DeckMotion()
    val zoom = DeckMotion()
    var items = emptyList<TvTile>()
        private set
    val starts = ArrayList<Int>()
    var rowOf = IntArray(0)
    var index: Int
        get() = cursor[0]
        private set(value) { cursor[0] = value }
    var focused = false
    var editing = false
    var guideButton = false
    var hasGuide = false
    var effects = true
    var onChange: (Int) -> Unit = {}
    var describe: (String) -> Unit = {}
    var open: (Int) -> Unit = {}
    var guide: ((Int) -> Unit)? = null
    var hold: ((Int) -> Unit)? = null
    var left: (() -> Unit)? = null
    var edge: () -> Unit = {}
    var view: TvDeck? = null
    private var target = Float.fromBits(cursor.getOrElse(1) { 0 })
        set(value) {
            field = value
            if (cursor.size > 1) cursor[1] = value.toBits()
        }
    private var previousKey = 0L
    private var pressed: String? = null
    private var pendingColumn = -1
    private val held = Runnable {
        if (focused && pressed != null && pressed == items.getOrNull(index)?.id) {
            pressed = null
            hold?.invoke(index)
        }
    }

    fun cancel() {
        pendingColumn = -1
        view?.removeCallbacks(held)
        pressed = null
    }

    fun bind(data: List<TvTile>) {
        if (items === data) return
        val id = items.getOrNull(index)?.id
        val oldSize = items.size
        items = data
        starts.clear()
        rowOf = IntArray(items.size)
        items.forEachIndexed { i, item ->
            if (i == 0 || (!rail && (i - starts.last() == columns || item.group != items[i-1].group))) starts.add(i)
            rowOf[i] = starts.lastIndex
        }
        if (items.isEmpty()) { cancel(); index = 0; return }
        if (id != null && items.getOrNull(index)?.id != id) {
            cancel()
            index = items.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: index
        }
        index = index.coerceIn(items.indices)
        if (pendingColumn >= 0 && focused && items.size > oldSize && rowOf[index] < starts.lastIndex) {
            index = at(rowOf[index]+1, pendingColumn)
            pendingColumn = -1
        }
        place(false)
    }

    private fun at(row: Int, col: Int) = min(starts[row]+col, (starts.getOrNull(row+1) ?: items.size)-1)
    fun scale(w: Int, h: Int) = if (rail) h / (kind.height + kind.gap) else w / width
    fun jump(i: Int) {
        pendingColumn = -1
        if (items.isEmpty()) { index = max(0,i); return }
        index = i.coerceIn(items.indices)
        target = (if (rail) index else rowOf[index]) * stride
        guideButton = false
        place(false)
    }

    fun place(animate: Boolean) {
        val deck = view ?: return
        val item = items.getOrNull(index) ?: return
        describe(if (guideButton) item.title + " 节目单" else item.title)
        if (deck.height == 0 || deck.width == 0) return
        val extent = (if (rail) deck.width else deck.height) / scale(deck.width,deck.height)
        val start = (if (rail) index else rowOf[index]) * stride
        val end = (if (rail) items.size else starts.size) * stride
        target = target.coerceIn((start + stride - extent).coerceIn(0f,start),start)
            .coerceAtMost(max(0f,end - extent))
        val now = SystemClock.uptimeMillis()
        if (effects && animate) {
            scroll.move(target, now, 145L)
            zoom.snap(0f)
            zoom.move(1f,now,165L)
        } else {
            scroll.snap(target)
            zoom.snap(1f)
        }
        deck.invalidate()
    }

    fun activate() {
        if (index !in items.indices) return
        if (guideButton) guide?.invoke(index) else open(index)
    }

    fun key(code: Int, down: Boolean, repeat: Int): Boolean {
        if (index !in items.indices) return false
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (down && repeat == 0) {
                cancel()
                if (hold == null || guideButton) activate() else {
                    pressed = items[index].id
                    view?.postDelayed(held, ViewConfiguration.getLongPressTimeout().toLong())
                }
            } else if (!down && pressed != null) {
                val valid = pressed == items[index].id
                cancel()
                if (valid) activate()
            }
            return true
        }
        if (!down || code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
        cancel()
        val now = SystemClock.uptimeMillis()
        if (repeat > 1 && now - previousKey < 78) return true
        previousKey = now
        val row = rowOf[index]
        val col = index - starts[row]
        pendingColumn = -1
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> when {
                guideButton -> guideButton = false
                col > 0 -> index--
                else -> { if (repeat == 0) left?.invoke(); return left != null }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                hasGuide -> guideButton = true
                rowOf.getOrNull(index+1) == row -> index++
                else -> return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> if (row == 0) return false else index = at(row-1,col)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row == starts.lastIndex) {
                if (rail) return false
                pendingColumn = col
                edge()
                return false
            } else index = at(row+1,col)
        }
        onChange(index)
        place(true)
        return true
    }
}

@Composable
internal fun rememberTiles(kind: TileKind, columns: Int, identity: String = ""): TileViewport {
    val site = LocalPosterSite.current
    val cursor = rememberSaveable(site,identity,kind,columns, key = "tile-cursor-$kind-$columns") { IntArray(2) }
    return remember(cursor) { TileViewport(kind,columns,cursor) }
}

@Composable
internal fun TvTiles(state: TileViewport, data: List<TvTile>, modifier: Modifier,
    editing: Boolean = false, left: (() -> Unit)? = null, onChange: (Int) -> Unit = {},
    onHold: ((Int) -> Unit)? = null, onGuide: ((Int) -> Unit)? = null, onEdge: () -> Unit = {},
    open: (Int) -> Unit = {}) {
    val site = LocalPosterSite.current
    val context = LocalContext.current
    val active = LocalPageActive.current
    val effects = LocalInteractionEffects.current
    val recent = LocalRecentPosters.current
    val deck = remember(state,site,context,recent) { TvDeck(context,site,IntArray(3),recent).apply { tiles = state } }
    var description by remember(state) { mutableStateOf("") }
    DisposableEffect(deck) {
        onDispose { state.cancel(); state.view = null; deck.release() }
    }
    key(deck) {
        AndroidView(factory = { deck }, modifier = modifier.then(rememberPageFocus("tiles:${state.kind}")).onFocusChanged {
            if (it.isFocused != state.focused) {
                state.focused = it.isFocused
                if (!it.isFocused) state.cancel()
                state.place(it.isFocused)
            }
        }.onPreviewKeyEvent {
            val e = it.nativeKeyEvent
            active && state.key(e.keyCode,e.action == KeyEvent.ACTION_DOWN,e.repeatCount)
        }.semantics {
            contentDescription = description
            onClick { state.activate(); true }
        }.focusable(enabled = data.isNotEmpty()), update = {
            state.view = it
            state.describe = { name -> description = name }
            state.effects = effects
            state.open = open
            state.hold = onHold
            state.guide = onGuide
            state.hasGuide = onGuide != null
            state.onChange = onChange
            state.left = left
            state.edge = onEdge
            val appearanceChanged = state.editing != editing || it.running != active
            state.editing = editing
            if (!active) state.cancel()
            if (it.running != active) it.running = active
            state.bind(data)
            if (appearanceChanged) it.invalidate()
        })
    }
}
