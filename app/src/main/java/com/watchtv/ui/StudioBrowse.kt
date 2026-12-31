package com.watchtv.ui


import androidx.compose.foundation.selection.selectable

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.Movie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.watchtv.data.PosterSize
import com.watchtv.data.WatchRecord

@Composable
fun StudioSearchContent(state: AppState, onSearch: (String, String) -> Unit, onMovie: (Movie) -> Unit,
    onPlay: (Movie) -> Unit, onBack: () -> Unit, onClearHistory: () -> Unit, onMore: () -> Unit,
    onPreviewSearch: ((String, String) -> Unit)? = null) {
    if (LocalWideMode.current) {
        StudioTvSearchContent(state, onSearch, onMovie, onPlay, onBack, onClearHistory, onMore, onPreviewSearch)
    } else {
        key(state.searchSession) { SearchContentBody(state, onSearch, onMovie, onPlay, onBack, onClearHistory, onMore) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchContentBody(state: AppState, onSearch: (String, String) -> Unit, onMovie: (Movie) -> Unit,
    onPlay: (Movie) -> Unit, onBack: () -> Unit, onClearHistory: () -> Unit, onMore: () -> Unit) {
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; searchFocus.requestFocus() }
    val search = rememberSearchInput(state.keyword, state.source, onSearch)
    var query by search::query
    var category by search::category
    val resultsList = rememberSaveable(key = "search-list", saver = LazyListState.Saver) { LazyListState() }
    PageReselectEffect { animated -> if (animated) resultsList.animateScrollToItem(0) else resultsList.scrollToItem(0) }
    val results = search.hasResults
    val suggestions = remember(state.home, state.history) {
        (state.home.banners + state.home.shelves.flatMap { it.movies } + state.history.map { it.movie }).distinctBy { it.id }
    }
    val candidates = remember(suggestions, query, results) {
        if (results || query.isBlank()) emptyList() else suggestions.asSequence()
            .filter { it.name.contains(query, true) || it.actor.contains(query, true) || it.director.contains(query, true) }.take(6).toList()
    }
    val submit = { search.submit() }
    val searchField: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().height(46.dp)
            .sheetSurface(RoundedCornerShape(23.dp), raised = true)
            .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            NavIcon("search", Muted, Modifier.size(20.dp))
            Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                BasicTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(searchFocus).testTag("mobile-search-query"), singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }),
                    decorationBox = { field -> if (query.isEmpty()) Text("搜索影视、演员、导演", color = StudioColors.Tertiary, fontSize = 14.sp); field() })
            }
            if (query.isNotBlank()) Text("×", Modifier.clickable { query = "" }.padding(4.dp), color = StudioColors.Tertiary, fontSize = 17.sp)
        }
    }
    val resultList: @Composable () -> Unit = {
        val rows = remember(state.page.movies, category, search.isReady(state.keyword)) {
            if (search.isReady(state.keyword)) search.filter(state.page.movies).chunked(3) else emptyList()
        }
        if (search.isReady(state.keyword)) AutoPageOnEnd(state, "${state.server}|search|${state.keyword}|${state.source}|$category", resultsList, onMore)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.page.movies.isNotEmpty()) {
                    SearchCategoryFilters(search, state.page.movies, Modifier.fillMaxWidth(), primarySelection = true)
                }
            }
            if (state.page.total > state.page.movies.size) Text("已加载 ${state.page.movies.size} / 共 ${state.page.total} 项", Modifier.padding(bottom = 8.dp), color = Muted, fontSize = 10.sp)
            LazyColumn(state = resultsList, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 40.dp)) {
                items(rows, key = { it.first().id }, contentType = { "search-row" }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { movie -> MovieCard(movie, Modifier.weight(1f), onLongClick = { onPlay(movie) }) { onMovie(movie) } }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                if (state.busy) item { LocalLoading("正在检索…") }
                else if (state.pageError != null) item { PageRetry(onMore) }
                if (!state.busy && state.page.movies.isEmpty()) item { PageEmptyState("search", "未检索到相关内容", "换个关键词试试", Modifier.fillParentMaxHeight()) }
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Row(Modifier.padding(bottom = if (results) 12.dp else 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularBackButton(onBack, size = 32.dp)
            Box(Modifier.weight(1f)) { searchField() }
        }
        if (results || state.busy) resultList()
        else if (query.isNotBlank()) StudioGroup(Modifier.fillMaxWidth()) {
            if (candidates.isEmpty()) StudioSettingRow("搜索 “$query”", "确认", false, onClick = submit)
            candidates.forEachIndexed { index, movie ->
                Row(Modifier.fillMaxWidth().clickable { search.submit(movie.name) }.padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NavIcon("search", if (index == 0) Mint else StudioColors.Tertiary, Modifier.size(14.dp))
                    Text(movie.name, Modifier.weight(1f), color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (index == 0) Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Mint).clickable { onPlay(movie) }.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text("直达播放", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    } else Text(movie.category, color = StudioColors.Tertiary, fontSize = 12.sp, maxLines = 1)
                }
                if (index < candidates.lastIndex) HorizontalDivider(color = StudioColors.Hairline, thickness = .5.dp)
            }
        } else LazyColumn(contentPadding = PaddingValues(bottom = 40.dp)) {
            if (state.searches.isNotEmpty()) item {
                StudioSection("搜索历史", "清空", onClearHistory)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
                    state.searches.forEach { word -> FocusButton(word, compact = true, onClick = { search.submit(word) }) }
                }
            }
            item { Text("全网影视热搜榜", Modifier.padding(bottom = 12.dp), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold) }
            item { StudioGroup(Modifier.fillMaxWidth()) {
                if (state.hotKeywords.isEmpty()) Text("暂无热搜", Modifier.padding(16.dp), color = Muted, fontSize = 13.sp)
                state.hotKeywords.take(10).forEachIndexed { index, word ->
                    Row(Modifier.fillMaxWidth().clickable { search.submit(word) }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("%02d".format(index + 1), color = listOf(StudioColors.Red, StudioColors.Orange, StudioColors.Gold).getOrElse(index) { StudioColors.Tertiary },
                            fontSize = 14.sp, fontWeight = FontWeight.Black)
                        Text(word, Modifier.weight(1f).padding(start = 10.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (index < state.hotKeywords.take(10).lastIndex) HorizontalDivider(color = StudioColors.Hairline, thickness = .5.dp)
                }
            } }
        }
    }
}

@Composable
internal fun SearchCategoryFilters(search: SearchInputState, movies: List<Movie>, modifier: Modifier = Modifier,
    classify: (Movie) -> String = { it.category }, primarySelection: Boolean = false) {
    val categories = remember(movies, classify) { movies.groupingBy(classify).eachCount().filterKeys(String::isNotBlank) }
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { FocusButton("全部 (${movies.size})", selected = search.category.isEmpty(), compact = true,
            primary = primarySelection && search.category.isEmpty(), onClick = { search.category = "" }) }
        items(categories.keys.toList()) { name ->
            FocusButton("$name (${categories.getValue(name)})", selected = search.category == name, compact = true,
                onClick = { search.category = name })
        }
    }
}

private class LibraryFocusTargets(private val scope: CoroutineScope, private val grid: LazyGridState) {
    var pending: Int? = null
        private set
    private var delivery: kotlinx.coroutines.Job? = null
    var waiting: Pair<Int, Int>? = null
    var focused = -1

    fun cancel() {
        delivery?.cancel()
        waiting = null
        pending = null
    }

    val cards = mutableMapOf<Int, FocusRequester>()
    private fun visible(index: Int) = grid.layoutInfo.visibleItemsInfo.any { it.index == index + 1 }

    fun move(from: Int, to: Int) {
        waiting = null
        if (pending == null && visible(to) && cards[to]?.requestFocus() == true && focused == to) return
        // Repeats may arrive before the next row has been placed. Base them on the
        // intended cell, then resolve the final destination once, on the next frame.
        pending = to
        if (delivery?.isActive == true) return
        delivery = scope.launch {
            try {
                deliver(from)
            } finally {
                pending = null
            }
        }
    }

    private suspend fun deliver(from: Int) {
        withFrameNanos { }
        while (true) {
            val goal = pending ?: return
            // A prefetched/beyond-bounds card can disappear immediately after it accepts
            // focus on a slow TV. Move it inside the real viewport before handing off.
            if (!visible(goal)) reveal(from, goal)
            if (pending != goal) continue
            val accepted = cards[goal]?.requestFocus() == true
            if (accepted && focused != goal) withFrameNanos { }
            if (pending != goal) continue
            if (focused != goal) {
                // A very long burst can exceed the grid's beyond-bounds window.
                val item = goal + 1 // the filter header occupies index 0
                if (item >= grid.layoutInfo.totalItemsCount) break
                grid.scrollToItem(item)
                repeat(3) {
                    withFrameNanos { }
                    if (pending == goal && focused != goal) cards[goal]?.requestFocus()
                    if (focused == goal && pending == goal) return
                }
            }
            if (pending == goal) break
        }
    }

    private suspend fun reveal(from: Int, goal: Int) {
        val layout = grid.layoutInfo
        if (goal + 1 >= layout.totalItemsCount) return
        val source = layout.visibleItemsInfo.firstOrNull { it.index == from + 1 }
        if (source != null && kotlin.math.abs(goal - from) == layout.maxSpan) {
            val step = source.size.height + layout.mainAxisItemSpacing
            val y = source.offset.y + if (goal > from) step else -step
            val distance = LibraryFocusScroll.calculateScrollDistance(
                (y - layout.viewportStartOffset).toFloat(), source.size.height.toFloat(),
                (layout.viewportEndOffset - layout.viewportStartOffset).toFloat())
            grid.scrollBy(distance)
        } else {
            grid.scrollToItem(goal + 1)
        }
        withFrameNanos { }
    }
}

// Keep the focus ring inside the viewport in the grid's own scroll pass.
@OptIn(ExperimentalFoundationApi::class)
private object LibraryFocusScroll : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val margin = minOf(size * (PosterFocusScale - 1f) / 2f + 2f, ((containerSize - size) / 2f).coerceAtLeast(0f))
        return when {
            size >= containerSize && offset <= 0 && offset + size >= containerSize -> 0f
            offset < margin -> offset - margin
            offset + size > containerSize - margin -> offset + size - containerSize + margin
            else -> 0f
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StudioLibraryContent(state: AppState, onCategory: (String) -> Unit, onFilter: (String, String) -> Unit,
    onMovie: (Movie) -> Unit, onMore: () -> Unit, onRetry: () -> Unit) {
    var extraOpen by rememberSaveable(key = "library-extra") { mutableStateOf(false) }
    var savedFilters by remember(state.server, state.category) { mutableStateOf(state.page.filters) }
    if (state.page.filters.isNotEmpty()) SideEffect { savedFilters = state.page.filters }
    val available = state.page.filters.ifEmpty { savedFilters }
    val wide = LocalWideMode.current
    val query = "${state.server}|${state.category}|${state.filters}"
    val unit = if (wide) LocalStudioScale.current else 1f
    val filters: @Composable (TvGridController?, LibraryFocusTargets?) -> Unit = { fast, standard ->
        Column(Modifier.fillMaxWidth().focusGroup()
            .then(if (wide) Modifier.sheetSurface()
            .padding(horizontal = (30 * unit).dp, vertical = (22 * unit).dp) else Modifier)
            .padding(bottom = if (wide) 0.dp else 6.dp), verticalArrangement = Arrangement.spacedBy(if (wide) (18 * unit).dp else 8.dp)) {
            val extras = available.filterKeys { it.lowercase() !in listOf("area", "year", "sort") }
            val last = if (extraOpen && extras.isNotEmpty()) extras.keys.last()
                else listOf("sort","year","area").firstOrNull { key -> available.keys.any { it.equals(key,true) } } ?: "type"
            val expand: @Composable () -> Unit = {
                val sortTrailing = wide && available.keys.any { it.equals("sort", true) }
                val down = if (extraOpen && sortTrailing) Modifier else if (fast == null) {
                    Modifier.onPreviewKeyEvent {
                        if (standard != null && it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown && state.page.movies.isNotEmpty()) {
                            val columns = if (wide) 5 else 3
                            standard.move(-1, minOf(if (sortTrailing) columns - 1 else columns / 2, state.page.movies.lastIndex))
                            true
                        } else false
                    }
                } else {
                    val source = remember { FocusRequester() }
                    val center = remember { FloatArray(1) }
                    DisposableEffect(fast, source) {
                        fast.expandButton = source
                        onDispose {
                            if (fast.expandButton === source) fast.expandButton = null
                            if (fast.returnTo === source) fast.returnTo = null
                        }
                    }
                    Modifier.focusRequester(source).onGloballyPositioned {
                        center[0] = it.positionInRoot().x + it.size.width / 2f
                    }.onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown && fast.movies.isNotEmpty()) {
                            fast.enter(center[0], source)
                            true
                        } else false
                    }
                }
                Text(if (extraOpen) "▲ 收起更多筛选" else "▼ 展开更多筛选",
                    Modifier.testTag("library-extra-filter").then(down).tvRowFocus().clickable { extraOpen = !extraOpen }.padding(horizontal = 8.dp, vertical = 6.dp), color = Mint, fontSize = 11.sp)
            }
            FilterRow("类型", state.categories.map { it.id to it.name }, state.category, wide, onCategory, fast.takeIf { last == "type" })
            listOf("area" to "地区", "year" to "年代", "sort" to "排序").forEach { (key, label) ->
                val actual = available.entries.firstOrNull { it.key.equals(key, true) }
                if (actual != null) {
                    val options = actual.value.filter { it.value.isNotBlank() }.distinctBy { it.value }.map { it.value to it.name }
                    val choices = listOf("" to if (key == "sort") "默认" else "全部") + options
                    val selected = state.filters.entries.firstOrNull { it.key.equals(actual.key, true) }?.value.orEmpty()
                    FilterRow(label, choices, selected, wide, { onFilter(actual.key, it) },
                            fast.takeIf { key == last }, if (wide && key == "sort" && extras.isNotEmpty()) expand else null)
                }
            }
            if (extraOpen) extras.forEach { (key, options) ->
                FilterRow(when (key.lowercase()) { "category", "cid" -> "分类"; "language" -> "语言"; "plot" -> "剧情"; else -> key },
                    listOf("" to "全部") + options.filter { it.value.isNotBlank() }.distinctBy { it.value }.map { it.value to it.name },
                    state.filters[key].orEmpty(), wide, { onFilter(key, it) }, fast.takeIf { key == last })
            }
            if (extras.isNotEmpty() && (!wide || available.keys.none { it.equals("sort",true) }))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { expand() }
        }
    }
    if (wide && LocalCompactHome.current && LocalTvMode.current) {
        TvLibraryViewport(state,query,onMovie,onMore,onRetry) { filters(it, null) }
        return
    }
    val grid = rememberSaveable(key = "library-grid", saver = LazyGridState.Saver) { LazyGridState() }
    val columns = if (wide) 5 else 3
    val directional = LocalTvMode.current || LocalRemoteControls.current
    PageReselectEffect { animated -> if (animated) grid.animateScrollToItem(0) else grid.scrollToItem(0) }
    val pageActive = LocalPageActive.current
    var requested by remember(pageActive) { mutableStateOf<String?>(null) }
    val latestMore by rememberUpdatedState(onMore)
    val entryFocus = LocalTvCardReturnFocus.current
    var lastFocusedMovie by rememberSaveable(query, key = "movie-focus") { mutableStateOf<String?>(null) }
    var previousQuery by rememberSaveable { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (previousQuery != query) {
            requested = null
            grid.scrollToItem(0)
            previousQuery = query
        }
    }
    fun requestNext() {
        val key = "$query|${state.page.current}"
        if (pageActive && state.autoLoad && !state.busy && state.pageError == null && state.error == null &&
            state.page.current < state.page.pageCount && requested != key) {
            requested = key
            latestMore()
        }
    }
    LaunchedEffect(grid, previousQuery, state.server, state.category, state.filters, state.autoLoad, state.page.current, state.page.pageCount, state.busy, state.error, state.pageError, state.page.movies.size, pageActive) {
        if (!pageActive || !state.autoLoad || state.busy || state.pageError != null || state.error != null ||
            state.page.movies.isEmpty() || state.page.current >= state.page.pageCount) return@LaunchedEffect
        // Fetch before the last two TV rows, including an incomplete final row.
        val threshold = state.page.movies.size - if (directional) columns * 2 else 3
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
            if (previousQuery == query && last >= threshold) requestNext()
        }
    }
    val focusGutter = posterFocusGutter()
    val menu = LocalMenuFocus.current
    val scope = rememberCoroutineScope()
    val targets = if (LocalTvMode.current || LocalRemoteControls.current)
        remember(grid, query, columns) { LibraryFocusTargets(scope, grid) } else null
    DisposableEffect(targets, pageActive) { onDispose { targets?.cancel() } }
    LaunchedEffect(targets, pageActive, state.page.movies.size, state.page.current, state.pageError, state.busy) {
        val (from, to) = targets?.waiting ?: return@LaunchedEffect
        if (!pageActive || state.pageError != null || state.error != null ||
            (targets.focused != from && targets.pending != from)) {
            targets.waiting = null
        } else if (to < state.page.movies.size) {
            targets.move(from, to)
        } else if (state.page.current >= state.page.pageCount) targets.waiting = null
        else requestNext()
    }
    val boundary = if (targets == null) Modifier else Modifier.focusProperties {
        onExit = {
            when (requestedFocusDirection) {
                FocusDirection.Up, FocusDirection.Down, FocusDirection.Right -> cancelFocusChange()
                else -> targets.cancel()
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides
        if (targets != null) LibraryFocusScroll else LocalBringIntoViewSpec.current) {
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().pageScroll().testTag("library-grid").then(boundary), state = grid,
            contentPadding = PaddingValues(start = if (wide) focusGutter else 16.dp, end = if (wide) focusGutter else 16.dp,
                top = if (wide) (80 * unit).dp else 10.dp, bottom = if (wide) (36 * unit).dp else 90.dp),
            horizontalArrangement = Arrangement.spacedBy(if (wide) (36 * unit).dp else 10.dp), verticalArrangement = Arrangement.spacedBy(maxOf(10.dp, focusGutter))) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                filters(null, targets)
            }
            itemsIndexed(state.page.movies, key = { _, movie -> movie.id }, contentType = { _, _ -> "poster" }) { index, movie ->
                val restore = if (entryFocus == null) Modifier else {
                    val restoresFocus by remember(movie.id, query) { derivedStateOf { movie.id == lastFocusedMovie } }
                    if (restoresFocus || (lastFocusedMovie == null && index == 0)) Modifier.focusRequester(entryFocus) else Modifier
                }
                val arrows = if (targets == null) Modifier else {
                    val target = remember { FocusRequester() }
                    DisposableEffect(targets, index) {
                        targets.cards[index] = target
                        onDispose { if (targets.cards[index] === target) targets.cards.remove(index) }
                    }
                    Modifier.focusRequester(target).onFocusChanged {
                            if (it.isFocused) targets.focused = index
                            else if (targets.focused == index) targets.focused = -1
                        }.onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown || !pageActive) return@onPreviewKeyEvent false
                            val count = state.page.movies.size
                            val current = targets.pending ?: index
                            if (event.key != Key.DirectionDown) targets.waiting = null
                            val column = current % columns
                            val next = when (event.key) {
                                Key.DirectionLeft -> if (column > 0) current - 1 else {
                                    if (targets.pending != null) return@onPreviewKeyEvent true
                                    if (event.nativeKeyEvent.repeatCount == 0) menu?.invoke()
                                    return@onPreviewKeyEvent true
                                }
                                Key.DirectionRight -> if (column < columns - 1 && current + 1 < count) current + 1
                                    else return@onPreviewKeyEvent true
                                Key.DirectionUp -> if (current >= columns) current - columns else return@onPreviewKeyEvent targets.pending != null
                                Key.DirectionDown -> if (current + columns < count) current + columns
                                else if (state.page.current < state.page.pageCount && state.pageError == null && state.autoLoad) {
                                    targets.waiting = current to current + columns
                                    requestNext()
                                    return@onPreviewKeyEvent true
                                }
                                    else return@onPreviewKeyEvent current - column + columns < count || state.pageError == null
                                else -> return@onPreviewKeyEvent false
                            }
                            targets.move(index, next)
                            true
                        }
                }
                MovieCard(movie, Modifier.fillMaxWidth().then(restore).then(arrows), gridFocus = targets != null,
                    onFocused = if (entryFocus == null) null else ({ if (pageActive) lastFocusedMovie = movie.id }),
                    onClick = { onMovie(movie) })
            }
            if (state.busy) item(span = { GridItemSpan(maxLineSpan) }) { LocalLoading("正在准备影片…") }
            else if (state.pageError != null) item(span = { GridItemSpan(maxLineSpan) }) { PageRetry(onMore) }
            if (!state.busy && state.page.movies.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { PageEmptyState("library", "暂无影片", state.categoryError ?: "试试其他分类或筛选条件") { FocusButton("重试", onClick = onRetry) } }
        }
    }
}

@Composable
private fun FilterRow(label: String, options: List<Pair<String, String>>, selected: String, wide: Boolean, onSelect: (String) -> Unit, grid: TvGridController? = null, trailing: (@Composable () -> Unit)? = null) {
    val unit = if (wide) LocalStudioScale.current else 1f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(if (wide) (90 * unit).dp else 34.dp), color = StudioColors.Tertiary, fontSize = if (wide) (24 * unit).sp else 11.sp, fontWeight = FontWeight.Bold)
        val choices = remember(options) { options.distinctBy { it.first } }
        // The outer chips need space for focus scaling inside the lazy viewport.
        LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = if (wide) 4.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(if (wide) (20 * unit).dp else 6.dp)) {
            items(choices, key = { it.first }) { (value, name) ->
                var focused by remember { mutableStateOf(false) }
                val chosen = selected == value
                val shape = RoundedCornerShape(50)
                val fill = when {
                    chosen -> Color(0xff254873)
                    else -> StudioColors.Surface
                }
                val posterEntry = if (grid == null) Modifier else {
                    val source = remember { FocusRequester() }
                    DisposableEffect(grid, source) {
                        onDispose {
                            grid.filters.remove(source)
                            if (grid.returnTo === source) grid.returnTo = null
                        }
                    }
                    val center = remember { FloatArray(1) }
                    Modifier.focusRequester(source).onGloballyPositioned {
                        val x = it.positionInRoot().x + it.size.width / 2f
                        center[0] = x
                        if (x in grid.left..(grid.left + grid.view.width)) grid.filters[source] = x
                        else grid.filters.remove(source)
                    }
                        .onPreviewKeyEvent {
                            if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown && grid.movies.isNotEmpty()) {
                                grid.enter(center[0], source)
                                true
                            } else false
                        }
                }
                Box(posterEntry.onFocusChanged { focused = it.isFocused }.focusLift(focused, 1.035f).clip(shape).background(fill).remoteHighlight(focused, shape)
                    .selectable(selected = chosen, role = Role.Button) { onSelect(value) }
                    .padding(horizontal = if (wide) (24 * unit).dp else 13.dp, vertical = if (wide) (12 * unit).dp else 8.dp)) {
                    Text(name, color = if (chosen) Color.White else Muted,
                        fontSize = if (wide) (24 * unit).sp else 13.sp, lineHeight = if (wide) (28.8f * unit).sp else 16.sp,
                        fontWeight = if (selected == value) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        trailing?.invoke()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioProfileContent(state: AppState, onMovie: (Movie) -> Unit, onSettings: () -> Unit, onScan: () -> Unit = {},
    onRemoveFavorite: ((Movie) -> Unit)? = null, onAccount: (com.watchtv.Screen) -> Unit = {}, retry: () -> Unit = {}, channelOrigin: String? = null, signOut: (() -> Unit)? = null, login: () -> Unit = {}) {
    val edits = rememberCardEdits(state)
    val favorites = remember(state.favorites, edits.pending.toMap(), state.removingFavorites) {
        if (edits.pending.isEmpty() && state.removingFavorites.isEmpty()) state.favorites
        else state.favorites.filterNot { it.id in edits.pending || it.id in state.removingFavorites }
    }
    val updater = LocalUpdates.current
    var feedback by remember { mutableStateOf(false) }
    var confirming by remember(state.viewer?.id) { mutableStateOf(false) }
    val canSignOut = state.viewer != null && signOut != null
    val wide = LocalWideMode.current
    val horizontal = if (wide) posterFocusGutter() else 16.dp
    val profileList = rememberSaveable(key = "profile-list", saver = LazyListState.Saver) { LazyListState() }
    PageReselectEffect { animated -> if (animated) profileList.animateScrollToItem(0) else profileList.scrollToItem(0) }
    val topFade = if (wide) Modifier else Modifier.background(Brush.verticalGradient(
        listOf(Color(0xff1c2941), Color.Transparent), endY = with(androidx.compose.ui.platform.LocalDensity.current) { 240.dp.toPx() }))
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().testTag("profile-list").pageScroll().then(topFade),
        state = profileList, contentPadding = if (wide) PaddingValues(top = (80 * LocalStudioScale.current).dp, bottom = 24.dp) else PaddingValues(top = 16.dp, bottom = 96.dp)) {
        if (state.restoringViewer) item {
            Row(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.syncMessage == null) ActivitySpinner(Modifier.size(22.dp))
                Text(state.syncMessage ?: "正在同步账号", Modifier.weight(1f), color = StudioColors.Secondary)
                if (state.syncMessage != null) AccountAction("重试", plain = true, click = retry)
            }
        }
        if (state.viewer == null && state.configured && !state.restoringViewer) item {
            GuestIdentity(Modifier.padding(horizontal = horizontal).padding(bottom = 18.dp), login)
        }
        if (state.viewer != null) item {
            Column(Modifier.padding(horizontal = horizontal).padding(bottom = 18.dp)) {
                IdentityCard(state, { onAccount(com.watchtv.Screen.PROFILE) }, onScan)
                state.syncMessage?.let { warning ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(warning, Modifier.weight(1f), color = StudioColors.Orange, fontSize = 14.sp)
                        AccountAction("重试", plain = true, click = retry)
                    }
                }
            }
        }
        item { Box(Modifier.padding(horizontal = horizontal)) {
            StudioSection(if (state.viewer == null && favorites.isNotEmpty()) "我的收藏 (${favorites.size}部)" else "我的收藏",
                if (onRemoveFavorite != null && state.favorites.isNotEmpty()) (if (edits.editing) "完成" else "编辑") else null,
                { edits.toggle() })
        } }
        if (favorites.isEmpty()) item {
            EmptyCollection(Modifier.padding(horizontal = horizontal)) { onAccount(com.watchtv.Screen.LIBRARY) }
        }
        else item {
            val wide = LocalWideMode.current
            val focusGutter = posterFocusGutter()
            if (wide && LocalCompactHome.current) {
                val tiles = rememberTiles(TileKind.RAIL,1)
                val data = remember(favorites) { favorites.map { TvTile(it.id,it.name,it) } }
                TvTiles(tiles, data, Modifier.fillMaxWidth().height((397 * LocalStudioScale.current).dp)
                    .testTag("favorites-rail").focusRequester(edits.tiles), editing = edits.editing, left = LocalMenuFocus.current,
                    onHold = if (onRemoveFavorite == null) null else ({ _ -> edits.toggle() })) { i ->
                    val movie = favorites[i]
                    if (edits.editing && onRemoveFavorite != null) edits.pending[movie.id] = { onRemoveFavorite(movie) }
                    else onMovie(movie)
                }
            } else LazyRow(Modifier.fillMaxWidth().testTag("favorites-rail"), contentPadding = PaddingValues(horizontal = horizontal, vertical = maxOf(6.dp, focusGutter)),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(favorites, key = { it.id }) { movie ->
                    val motion = if (LocalInteractionEffects.current) Modifier.animateItem() else Modifier
                    RemovableCard(movie, motion.width(if (wide) (260 * LocalStudioScale.current).dp else 132.dp),
                        favorite = true, edits = edits, remove = onRemoveFavorite?.let { { it(movie) } }, play = { onMovie(movie) }) { open, play ->
                        MovieCard(if (edits.editing) movie.copy(score = "") else movie,
                            Modifier.fillMaxWidth(), onLongClick = open, onClick = play)
                    }
                }
            }
        }
        item {
            val signedIn = state.viewer != null
            val update = updater?.state?.collectAsState()?.value
            val updateLabel = when (update?.step) {
                com.watchtv.data.Step.Checking -> "检查中…"
                com.watchtv.data.Step.Paused -> "已暂停 ${update.progress}%"
                com.watchtv.data.Step.Downloading -> "${update.progress}%"
                com.watchtv.data.Step.Ready, com.watchtv.data.Step.Permission -> "新版本已就绪"
                com.watchtv.data.Step.Available -> "新版 ${update.release?.version}"
                com.watchtv.data.Step.Failed -> "重试"
                else -> ""
            }
            val firstColumn: @Composable () -> Unit = {
                if (signedIn) {
                    ProfileRow("修改密码", "lock", Color(0xff3478f6)) { onAccount(Screen.PASSWORD) }
                    ProfileRow("登录设备", "devices", Color(0xff5856d6)) { onAccount(Screen.DEVICES) }
                }
                ProfileRow("应用设置", "settings", Color(0xff707682), divider = !wide || !signedIn, click = onSettings)
                if (!signedIn) ProfileRow("检查更新", "refresh", StudioColors.Blue, !wide, updateLabel) { updater?.checkForUpdates(true) }
            }
            val secondColumn: @Composable () -> Unit = {
                if (signedIn) ProfileRow("检查更新", "refresh", StudioColors.Blue, value = updateLabel) { updater?.checkForUpdates(true) }
                ProfileRow("关于应用", "info", Color(0xff248b80), canSignOut, "v${com.watchtv.BuildConfig.VERSION_NAME}") { feedback = true }
                if (canSignOut) ProfileRow("退出登录", "power", Color(0xffd6484f), false,
                    titleColor = Color(0xffff6961)) { confirming = true }
            }
            val inset = Modifier.fillMaxWidth().padding(horizontal = horizontal).padding(top = 24.dp)
            if (wide) Row(inset, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                StudioGroup(Modifier.weight(1f)) { firstColumn() }
                StudioGroup(Modifier.weight(1f)) { secondColumn() }
            } else StudioGroup(inset) {
                firstColumn()
                secondColumn()
            }
        }
    }
    if (confirming && canSignOut) ConfirmExit("退出当前账号？", { confirming = false }, requireNotNull(signOut))
    RemovalNotice(edits, favorite = true)
    }
    if (feedback) StudioPopup("关于应用", { feedback = false }) {
        var licenses by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            BrandSignature(64.dp, stacked = true)
            Text("版本 ${com.watchtv.BuildConfig.VERSION_NAME}", Modifier.padding(vertical = 8.dp), color = StudioColors.Secondary)
            if (channelOrigin != null) {
                val domain by produceState("", channelOrigin) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { channelDomain(channelOrigin) }
                }
                if (domain.isNotBlank()) Text("服务器  $domain", Modifier.padding(bottom = 10.dp), color = StudioColors.Secondary, fontSize = 13.sp)
            }
            Text("在手机、平板和电视上，随时接着看。", color = StudioColors.Primary, fontSize = 14.sp)
            Text("请仅播放您有权访问的内容。", Modifier.padding(vertical = 12.dp), color = StudioColors.Secondary, fontSize = 12.sp)
            AccountAction(if (licenses) "收起开源许可" else "开源许可", plain = true) { licenses = !licenses }
            if (licenses) {
                Text("感谢以下开源项目为${com.watchtv.BuildConfig.NAME}提供播放支持。", color = StudioColors.Secondary, fontSize = 13.sp)
                LicenseEntry("FFmpeg · LGPL 2.1 或更高版本", "FFmpeg-LGPL-2.1.txt")
                LicenseEntry("Media3 音频扩展 · Apache 2.0", "Media3-FFmpeg-APACHE-2.0.txt")
            }
        }
    }
}

internal fun channelDomain(origin: String): String {
    val url = origin.toHttpUrlOrNull() ?: return ""
    return url.topPrivateDomain() ?: url.host
}

@Composable
private fun LicenseEntry(title: String, asset: String) {
    var open by remember { mutableStateOf(false) }
    AccountAction(title, plain = true) { open = !open }
    if (open) {
        val assets = androidx.compose.ui.platform.LocalContext.current.assets
        val paragraphs by produceState(emptyList<String>(), asset) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                assets.open("licenses/$asset").bufferedReader().use { it.readText() }
                    .replace("\r", "").split("\n\n")
            }
        }
        if (paragraphs.isEmpty()) ActivitySpinner()
        else androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
            items(paragraphs.size) { index ->
                Text(paragraphs[index], Modifier.padding(bottom = 8.dp), color = StudioColors.Secondary, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
}

@Composable
fun StudioHistoryContent(state: AppState, onMovie: (Movie) -> Unit, onClearHistory: () -> Unit,
    onRemoveHistory: (String) -> Unit = {}, onBack: (() -> Unit)? = null, backFocus: FocusRequester? = null,
    onRetryDeletion: () -> Unit = {}) {
    val edits = rememberCardEdits(state)
    val history = remember(state.history, edits.pending.toMap(), state.removingHistory) {
        if (edits.pending.isEmpty() && state.removingHistory.isEmpty()) state.history
        else state.history.filterNot { it.movie.id in edits.pending || it.movie.id in state.removingHistory }
    }
    val editLabel = if (edits.editing) "完成" else "编辑"
    val toggle = { edits.toggle() }
    var clearHistory by remember { mutableStateOf(false) }
    val grid = rememberSaveable(key = "history-grid", saver = LazyGridState.Saver) { LazyGridState() }
    val latestRecordFocus = LocalPreferredContentFocus.current
    val returnFocus = LocalTvCardReturnFocus.current
    val pageActive = LocalPageActive.current
    var lastFocusedRecord by rememberSaveable(state.server, key = "record-focus") { mutableStateOf<String?>(null) }
    PageReselectEffect { animated -> if (animated) grid.animateScrollToItem(0) else grid.scrollToItem(0) }
    val wide = LocalWideMode.current
    val focusGutter = if (wide) posterFocusGutter() else 16.dp
    val headerInGrid = wide || onBack == null
    val title = (if (state.viewer == null) "最近观看" else "观看历史") + " (${history.size})"
    val clear = { clearHistory = true }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        if (!headerInGrid) {
            SecondaryPageHeader(title, onBack, backFocus) {
                if (state.history.isNotEmpty()) FocusButton(editLabel, compact = true, onClick = toggle)
                if (history.isNotEmpty()) {
                    Spacer(Modifier.width(10.dp))
                    FocusButton("清空", compact = true, onClick = clear)
                }
            }
        }
        if (state.failedHistoryCount > 0) {
            val failure = if (state.failedHistoryClear) "清空失败，观看历史已保留" else "${state.failedHistoryCount} 条观看记录删除失败"
            Row(Modifier.fillMaxWidth().padding(horizontal = focusGutter, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(failure, Modifier.weight(1f), color = StudioColors.Orange, fontSize = 14.sp)
                FocusButton("重试", compact = true, enabled = !state.historyPending,
                    onClick = if (state.failedHistoryClear) clear else onRetryDeletion)
            }
        }
        if (history.isEmpty()) {
            if (headerInGrid) Box(Modifier.padding(horizontal = focusGutter).padding(top = if (wide) (80 * LocalStudioScale.current).dp else 0.dp)) { StudioSection(title) }
            PageEmptyState("history", "暂无观看历史", "播放影片后，观看记录会出现在这里", Modifier.weight(1f).testTag("history-grid"))
        } else if (wide && LocalCompactHome.current) {
            val tiles = rememberTiles(TileKind.RECORD,5)
            PageReselectEffect { tiles.jump(0) }
            val data = remember(history,state.viewer == null) {
                (if (state.viewer == null) history.take(30) else history).map { record ->
                    TvTile(record.movie.id,record.movie.name,record.movie,details = lazy(LazyThreadSafetyMode.NONE) {
                        TvTile(record.movie.id, record.movie.name, record.movie, record.playbackLabel(), progress = record.fraction())
                    })
                }
            }
            Row(Modifier.padding(top = (80 * LocalStudioScale.current).dp).padding(horizontal = focusGutter),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                FocusButton(editLabel, compact = true, onClick = toggle)
                Spacer(Modifier.width(10.dp))
                FocusButton("清空", compact = true, onClick = clear)
            }
            TvTiles(tiles,data,Modifier.weight(1f).fillMaxWidth().testTag("history-grid").focusRequester(edits.tiles)
                .then(if (latestRecordFocus == null) Modifier else Modifier.focusRequester(latestRecordFocus))
                .then(if (returnFocus == null) Modifier else Modifier.focusRequester(returnFocus)),
                editing = edits.editing, left = LocalMenuFocus.current,
                onHold = { edits.toggle() }) { i ->
                val movie = history[i].movie
                if (edits.editing) edits.pending[movie.id] = { onRemoveHistory(movie.id) }
                else onMovie(movie)
            }
        } else LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.weight(1f).fillMaxWidth().testTag("history-grid"), state = grid,
            contentPadding = if (wide) PaddingValues(start = focusGutter, end = focusGutter, top = (80 * LocalStudioScale.current).dp, bottom = 24.dp) else PaddingValues(focusGutter), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (headerInGrid) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    FocusButton(editLabel, compact = true, onClick = toggle)
                    Spacer(Modifier.width(10.dp))
                    FocusButton("清空", compact = true, onClick = clear)
                }
            }
            itemsIndexed(if (state.viewer == null) history.take(30) else history, key = { _, record -> record.movie.id }) { index, record ->
                val requester = if (index == 0) latestRecordFocus else null
                val restoresFocus by remember(record.movie.id, state.server) { derivedStateOf { lastFocusedRecord == record.movie.id } }
                val motion = if (LocalInteractionEffects.current) Modifier.animateItem() else Modifier
                HistoryCard(edits, record, motion.fillMaxWidth(), { onMovie(record.movie) }, { onRemoveHistory(record.movie.id) },
                    requester, returnFocus.takeIf { restoresFocus }) {
                    if (pageActive && returnFocus != null) lastFocusedRecord = record.movie.id
                }
            }

        }
    }
    RemovalNotice(edits, favorite = false)
    }
    if (clearHistory && LocalPageActive.current) StudioPopup("清空观看历史？", { clearHistory = false }) { dismiss ->
        Text(if (state.viewer == null) "仅清除本地记录" else "将删除此账号在所有设备上的观看历史，无法撤销", color = Muted)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            FocusButton("取消", onClick = { dismiss {} })
            FocusButton("确认清空", onClick = { dismiss { edits.undo(); edits.editing = false; onClearHistory() } })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryCard(edits: CardEdits, record: WatchRecord, modifier: Modifier, onClick: () -> Unit, onDelete: () -> Unit,
    requester: FocusRequester?, returnFocus: FocusRequester?, onFocused: () -> Unit) {
    RemovableCard(record.movie, modifier, favorite = false, edits = edits, remove = onDelete, play = onClick) { open, play ->
        val shape = posterCardShape
        Column(Modifier.pressMotion().then(rememberPageFocus("history:" + record.movie.id)).fillMaxWidth().testTag("history:${record.movie.id}")
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .then(if (returnFocus != null) Modifier.focusRequester(returnFocus) else Modifier)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .clip(shape).background(Panel).border(.5.dp, StudioColors.Hairline, shape).tvRowFocus(shape)
            .combinedClickable(onClick = play, onLongClick = open, onLongClickLabel = "删除观看记录")) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                StudioPoster(record.movie, Modifier.fillMaxSize(), backdrop = true, size = PosterSize.WIDE_CARD)
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .2f))) {
                    val progress = record.fraction()
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(Mint))
                }
            }
            Text(record.movie.name, Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp), fontSize = 13.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(record.playbackLabel(),
                Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 10.dp), color = Muted, fontSize = 11.sp, maxLines = 1)
        }
    }
}

private fun WatchRecord.playbackLabel() = "第${episode + 1}集 · ${timeLabel(positionMs)} / ${timeLabel(durationMs)}"
private fun WatchRecord.fraction() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f,1f) else 0f

private class CardEdits {
    fun toggle() { editing = !editing }
    val tiles = FocusRequester()
    var editing by mutableStateOf(false)
    val pending = mutableStateMapOf<String, () -> Unit>()
    fun undo() { pending.clear() }
    fun commit() {
        val actions = pending.values.toList()
        pending.clear()
        actions.forEach { it() }
    }
}

@Composable
private fun rememberCardEdits(state: AppState): CardEdits {
    val edits = remember(state.server, state.viewer?.id) { CardEdits() }
    val active = LocalPageActive.current
    androidx.activity.compose.BackHandler(active && edits.editing) { edits.editing = false }
    DisposableEffect(edits, active) {
        onDispose {
            if (active) {
                edits.editing = false
                edits.commit()
            }
        }
    }
    return edits
}

@Composable
private fun RemovalNotice(edits: CardEdits, favorite: Boolean) {
    val count = edits.pending.size
    val active = LocalPageActive.current
    val compact = LocalCompactHome.current
    var restore by remember(edits) { mutableStateOf(false) }
    LaunchedEffect(count, active, restore) {
        if (!active) restore = false
        else if (count == 0 && restore) {
            withFrameNanos { }
            runCatching { edits.tiles.requestFocus() }
            restore = false
        }
    }
    if (count == 0 || !active) return
    key(count) {
        val title = if (favorite) "已取消收藏" else "已删除观看记录"
        FeedbackPill(if (count == 1) title else "$title · $count 项",
            if (favorite) "favorite" else "trash", edits::undo, 4500L,
            onUndoExit = { restore = compact }, finished = edits::commit)
    }
}

@Composable
private fun RemovableCard(movie: Movie, modifier: Modifier, favorite: Boolean, edits: CardEdits,
    remove: (() -> Unit)?, play: () -> Unit, content: @Composable ((() -> Unit)?, () -> Unit) -> Unit) {
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val editing = edits.editing && remove != null
    val removeLabel = if (favorite) "取消收藏 " + movie.name else "删除" + movie.name + "的观看记录"
    val delete: () -> Unit = { if (remove != null) edits.pending[movie.id] = remove }
    Box(modifier) {
        content(if (remove == null) null else ({ edits.toggle() })) {
            when {
                !editing -> play()
                remote -> delete()
                else -> edits.editing = false
            }
        }
        if (editing) {
            val tag = if (favorite) "favorite-remove:" else "history-delete-overlay:"
            Box(Modifier.align(Alignment.TopEnd).size(44.dp).testTag(tag + movie.id)
                .tvRowFocus(RoundedCornerShape(50))
                .semantics { contentDescription = removeLabel }
                .clickable(role = Role.Button, onClick = delete), contentAlignment = Alignment.Center) {
                Box(Modifier.size(25.dp).background(Color(0xffff453a), androidx.compose.foundation.shape.CircleShape)
                    .border(1.dp, Color.White.copy(.75f), androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.size(13.dp, 2.5.dp).background(Color.White, androidx.compose.foundation.shape.CircleShape))
                }
            }
        }
    }
}

@Composable
internal fun AutoPageOnEnd(state: AppState, signature: String, list: LazyListState,
    onMore: () -> Unit, rearmAfterLeavingEdge: Boolean = false) {
    AutoPageOnEnd(state, signature, onMore, rearmAfterLeavingEdge) {
        (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to list.layoutInfo.totalItemsCount
    }
}

@Composable
internal fun AutoPageOnEnd(state: AppState, signature: String, grid: LazyGridState, onMore: () -> Unit) {
    AutoPageOnEnd(state, signature, onMore) {
        (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to grid.layoutInfo.totalItemsCount
    }
}

@Composable
internal fun AutoPageOnEnd(state: AppState, signature: String, onMore: () -> Unit,
    rearmAfterLeavingEdge: Boolean = false, visibleItems: () -> Pair<Int, Int>) {
    val active = LocalPageActive.current
    var requested by remember(signature, active) { mutableIntStateOf(-1) }
    var armed by remember(signature, active) { mutableStateOf(true) }
    val more by rememberUpdatedState(onMore)
    val viewport by rememberUpdatedState(visibleItems)
    LaunchedEffect(signature, active, state.pageError, state.autoLoad, state.busy, state.error, state.page.current, state.page.pageCount, state.page.movies.size) {
        if (!active) return@LaunchedEffect
        snapshotFlow { viewport() }.collect { (last, total) ->
            val near = total > 0 && last >= total - 2
            if (!near) armed = true
            if (near && armed && state.pageError == null && state.autoLoad && !state.busy && state.error == null && state.page.movies.isNotEmpty() &&
                state.page.current < state.page.pageCount && requested != state.page.current) {
                requested = state.page.current
                if (rearmAfterLeavingEdge) armed = false
                more()
            }
        }
    }
}

@Composable
internal fun PageRetry(retry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
        FocusButton("下一页加载失败，点击重试", compact = true, onClick = retry)
    }
}

@Composable
internal fun LocalLoading(label: String) {
    Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        ActivitySpinner(Modifier.size(18.dp), color = Mint)
        Text(label, Modifier.padding(start = 12.dp), color = Muted, fontSize = 12.sp)
    }
}
