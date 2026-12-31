package com.watchtv.ui

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.watchtv.AppState
import com.watchtv.data.Movie
import kotlin.math.*

// Owned by the tab host, never shared between sites. Keep at most one row
// alive when the home carousel competes for Coil's small TV memory cache.
internal val LocalFirstRow = staticCompositionLocalOf<Map<String, android.graphics.drawable.Drawable>> { emptyMap() }

internal class TvGridController(val view: TvDeck, private val position: IntArray) {
    companion object {
        const val WIDTH = 1361f
        const val ROW = 389f
    }

    val scroll = DeckMotion()
    val zoom = DeckMotion()
    var movies = emptyList<Movie>()
    var index: Int
        get() = position[0]
        private set(value) { position[0] = value }
    var hasFocus = false
    var header = 0
    var updateHeader: (Int) -> Unit = {}
    var fetch: () -> Unit = {}
    var more = false
    var waiting = -1
    var effects = true
    var describe: (String) -> Unit = {}
    private var lastRepeat = 0L
    private var initialized = false
    private var destination = Float.fromBits(position.getOrElse(1) { 0 })
        set(value) {
            field = value
            if (position.size > 1) position[1] = value.toBits()
        }
    val entry = FocusRequester()
    val filters = linkedMapOf<FocusRequester, Float>()
    var returnTo: FocusRequester? = null
    var expandButton: FocusRequester? = null
    private var entryColumn = -1
    var left = 0f

    init { view.library = this }

    fun bind(items: List<Movie>, top: Int, hasMore: Boolean) {
        header = top
        movies = items
        more = hasMore
        if (items.isEmpty()) return
        if (!initialized && header > 0 && view.width > 0) {
            index = index.coerceIn(items.indices)
            initialized = true
            place(false)
        }
        if (waiting in items.indices && hasFocus) {
            index = waiting
            waiting = -1
            place(true)
        } else if (!more) waiting = -1
        view.invalidate()
    }

    fun focus(active: Boolean) {
        if (hasFocus == active) return
        hasFocus = active
        waiting = -1
        if (active) place(true) else view.invalidate()
    }

    fun enter(x: Float, source: FocusRequester) {
        if (movies.isEmpty()) return
        returnTo = source
        index = (((x - left) / view.width) * 5).toInt().coerceIn(0,min(4,movies.lastIndex))
        entryColumn = index
        entry.requestFocus()
    }

    private fun place(animate: Boolean, held: Boolean = false) {
        if (index !in movies.indices || view.width == 0) return
        val now = SystemClock.uptimeMillis()
        val scale = view.width / WIDTH
        val y = header + index / 5 * ROW * scale
        val end = y + (ROW + 6) * scale - view.height
        destination = if (index < 5) max(0f,end) else destination.coerceIn(max(0f,end), y)
        if (!animate || !effects) scroll.snap(destination)
        else scroll.move(destination, now, if (held) 95L else 158L)
        zoom.snap(if (effects && !held) 0f else 1f)
        zoom.move(1f,now,170)
        describe(movies[index].name)
        if (hasFocus && more && index >= movies.size - 16) fetch()
        view.postInvalidateOnAnimation()
    }

    fun top() {
        waiting = -1
        index = 0
        destination = 0f
        scroll.snap(0f)
        updateHeader(0)
        view.invalidate()
    }

    fun key(code: Int, repeat: Int, menu: (() -> Unit)?, open: (Movie) -> Unit): Boolean {
        if (index !in movies.indices) return false
        if (code != KeyEvent.KEYCODE_DPAD_DOWN) waiting = -1
        val next = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (index % 5 != 0) index - 1 else {
                if (repeat == 0) menu?.invoke()
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (index % 5 < 4) index + 1 else return true
            KeyEvent.KEYCODE_DPAD_UP -> if (index >= 5) index - 5 else {
                val x = left + (index + .5f) * view.width / 5
                val source = returnTo?.takeIf { entryColumn == index && (it in filters || it === expandButton) }
                val target = source ?: filters.minByOrNull { abs(it.value - x) }?.key
                top()
                return target?.requestFocus() == true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> index + 5
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (repeat == 0) open(movies[index])
                return true
            }
            else -> return false
        }
        if (next >= movies.size) {
            if (more && code == KeyEvent.KEYCODE_DPAD_DOWN) {
                waiting = next
                fetch()
            }
            return true
        }
        val now = SystemClock.uptimeMillis()
        if (repeat > 1 && now - lastRepeat < 85) return true
        lastRepeat = now
        index = next
        place(true, repeat > 0)
        return true
    }
}

@Composable
internal fun TvLibraryViewport(state: AppState, query: String, onMovie: (Movie) -> Unit, onMore: () -> Unit, onRetry: () -> Unit,
    filters: @Composable (TvGridController) -> Unit) {
    val context = LocalContext.current
    val site = LocalPosterSite.current
    val position = rememberSaveable(query, key = "library-cursor") { IntArray(2) }
    val recent = LocalRecentPosters.current
    val grid = remember(query, recent) { TvGridController(TvDeck(context,site,IntArray(3),recent),position) }
    val firstRow = LocalFirstRow.current
    val restore = LocalTvCardReturnFocus.current
    val active = LocalPageActive.current
    val menu = LocalMenuFocus.current
    val effects = LocalInteractionEffects.current
    val unit = LocalStudioScale.current
    val measuredHeader = remember { IntArray(1) }
    var scroll by remember(grid) { mutableIntStateOf(0) }
    var title by remember(grid) { mutableStateOf(state.page.movies.getOrNull(grid.index)?.name.orEmpty()) }
    val page = state.page
    val canPage = page.current < page.pageCount && state.autoLoad
    var requested by remember(grid, active, state.pageError) { mutableIntStateOf(-1) }
    val latestFetch by rememberUpdatedState {
        if (active && canPage && !state.busy && requested != page.current) {
            requested = page.current
            onMore()
        }
    }
    DisposableEffect(grid) { onDispose { grid.view.release() } }
    PageReselectEffect { grid.top() }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("library-grid")) {
        val heightLimit = maxHeight * .86f
        key(grid) { AndroidView(factory = { grid.view }, modifier = Modifier.fillMaxSize()
            .onGloballyPositioned {
                grid.left = it.positionInRoot().x
                grid.bind(grid.movies, measuredHeader[0], grid.more)
            }
            .then(if (restore == null) Modifier else Modifier.focusRequester(restore))
            .then(rememberPageFocus("library-posters"))
            .focusRequester(grid.entry).onFocusChanged { grid.focus(it.hasFocus) }
            .onPreviewKeyEvent {
                val event = it.nativeKeyEvent
                active && event.action == KeyEvent.ACTION_DOWN && grid.key(event.keyCode,event.repeatCount,menu,onMovie)
            }.semantics {
                contentDescription = title
                onClick { grid.key(KeyEvent.KEYCODE_DPAD_CENTER,0,menu,onMovie) }
            }.focusable(enabled = page.movies.isNotEmpty()), update = {
                it.firstRow = firstRow
                it.running = active
                grid.updateHeader = { y -> scroll = min(grid.header,y) }
                grid.describe = { name -> title = name }
                grid.effects = effects
                grid.fetch = { latestFetch() }
                grid.bind(page.movies, measuredHeader[0], canPage)
            }) }
        Box(Modifier.fillMaxWidth().heightIn(max = heightLimit)
            .graphicsLayer { translationY = -scroll.toFloat() }
            // Measure before the very first draw. Deferring to recomposition
            // would briefly draw row one behind the filters at y=0.
            .onSizeChanged {
                measuredHeader[0] = it.height
                grid.bind(grid.movies, it.height, grid.more)
            }
            .verticalScroll(rememberScrollState())
            .padding(start = posterFocusGutter(), end = posterFocusGutter(), top = (80 * unit).dp)) {
            filters(grid)
        }
        if (!state.busy && page.movies.isEmpty()) Box(Modifier.align(Alignment.BottomCenter)) {
            PageEmptyState("library", "暂无影片", state.categoryError ?: "试试其他分类或筛选条件") { FocusButton("重试", onClick = onRetry) }
        }
        if (state.busy || state.pageError != null) Box(Modifier.align(Alignment.BottomCenter)) {
            if (state.pageError != null) PageRetry(onMore) else LocalLoading("正在准备影片…")
        }
    }
}
