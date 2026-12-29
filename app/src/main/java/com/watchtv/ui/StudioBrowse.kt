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
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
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
    val resultsList = rememberLazyListState()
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

@Composable
fun StudioLibraryContent(state: AppState, onCategory: (String) -> Unit, onFilter: (String, String) -> Unit,
    onMovie: (Movie) -> Unit, onMore: () -> Unit, onRetry: () -> Unit) {
    var folded by rememberSaveable { mutableStateOf(false) }
    val directoryScope = rememberCoroutineScope()
    var extraOpen by rememberSaveable { mutableStateOf(false) }
    var savedFilters by remember(state.server, state.category) { mutableStateOf(state.page.filters) }
    if (state.page.filters.isNotEmpty()) SideEffect { savedFilters = state.page.filters }
    val available = state.page.filters.ifEmpty { savedFilters }
    val grid = rememberLazyGridState()
    PageReselectEffect { animated -> if (animated) grid.animateScrollToItem(0) else grid.scrollToItem(0) }
    val pageActive = LocalPageActive.current
    var requested by remember(pageActive) { mutableStateOf<String?>(null) }
    val latestMore by rememberUpdatedState(onMore)
    val query = "${state.server}|${state.category}|${state.filters}"
    val entryFocus = LocalTvCardReturnFocus.current
    var lastFocusedMovie by remember(query) { mutableStateOf<String?>(null) }
    var previousQuery by rememberSaveable { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (previousQuery != query) {
            requested = null
            grid.scrollToItem(0)
            previousQuery = query
        }
    }
    LaunchedEffect(grid, previousQuery, state.server, state.category, state.filters, state.autoLoad, state.page.current, state.page.pageCount, state.busy, state.error, state.pageError, state.page.movies.size, pageActive) {
        if (!pageActive || !state.autoLoad || state.busy || state.pageError != null || state.error != null ||
            state.page.movies.isEmpty() || state.page.current >= state.page.pageCount) return@LaunchedEffect
        val key = "$query|${state.page.current}"
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
            if (previousQuery == query && last >= state.page.movies.size - 3 && requested != key) {
                requested = key
                latestMore()
            }
        }
    }
    val wide = LocalWideMode.current
    val unit = if (wide) LocalStudioScale.current else 1f
    val focusGutter = posterFocusGutter()
    val columns = if (wide) 5 else 3
    val tvLayout = wide && LocalTvMode.current
    val animateFilters = LocalInteractionEffects.current && !LocalReduceEffects.current
    val topGuard = with(LocalDensity.current) { focusGutter.roundToPx() }
    var focusedRow by remember(query, pageActive, tvLayout) { mutableIntStateOf(-1) }
    var filterHeight by remember(query, tvLayout) { mutableIntStateOf(0) }
    val filterEntry = remember { FocusRequester() }
    var filterMotion by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    DisposableEffect(query, pageActive, tvLayout) {
        onDispose { filterMotion?.cancel() }
    }
    fun moveFilters(show: Boolean, explicit: Boolean = false) {
        filterMotion?.cancel()
        filterMotion = directoryScope.launch {
            // Wait for the card's bring-into-view request. Two simultaneous scrolls
            // cancel each other, especially when the second row is partly visible.
            withFrameNanos { }
            snapshotFlow { grid.isScrollInProgress }.first { !it }
            val layout = grid.layoutInfo
            if (!explicit) {
                // Never pull a focused poster back under the bottom of a short screen.
                val first = layout.visibleItemsInfo.firstOrNull { it.index == 1 } ?: return@launch
                if (!show && first.size.height * 2 + layout.mainAxisItemSpacing + topGuard * 2 >
                    layout.viewportSize.height) return@launch
                if (!show && first.offset.y - layout.viewportStartOffset <= topGuard) return@launch
                if (show && filterHeight + layout.mainAxisItemSpacing + first.size.height + topGuard >
                    layout.viewportEndOffset) return@launch
            }
            val offset = if (show) 0 else (layout.beforeContentPadding - topGuard).coerceAtLeast(0)
            val item = if (show) 0 else 1
            if (animateFilters) grid.animateScrollToItem(item, offset) else grid.scrollToItem(item, offset)
            if (explicit && show) {
                withFrameNanos { }
                if (layout.totalItemsCount > 0 && grid.layoutInfo.visibleItemsInfo.any { it.index == 0 }) filterEntry.requestFocus()
            }
        }
    }
    val activeFilters = remember(available, state.filters, state.category, state.categories) {
        buildList {
            state.categories.firstOrNull { it.id == state.category }?.name?.let { add(it) }
            for ((key, value) in state.filters) if (value.isNotBlank()) {
                available.entries.firstOrNull { it.key.equals(key,true) }?.value?.firstOrNull { it.value == value }?.let { add(it.name) }
            }
        }.joinToString(" · ").ifBlank { "全部影片" }
    }
    val targets = if (LocalTvMode.current || LocalRemoteControls.current)
        remember(grid, query) { mutableMapOf<Int, FocusRequester>() } else null
    LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().pageScroll().testTag("library-grid"), state = grid,
        contentPadding = PaddingValues(start = if (wide) focusGutter else 16.dp, end = if (wide) focusGutter else 16.dp,
            top = if (wide) (80 * unit).dp else 10.dp, bottom = if (wide) (36 * unit).dp else 90.dp),
        horizontalArrangement = Arrangement.spacedBy(if (wide) (36 * unit).dp else 10.dp), verticalArrangement = Arrangement.spacedBy(maxOf(10.dp, focusGutter))) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth().then(if (tvLayout) Modifier.onSizeChanged { filterHeight = it.height }
                .focusRequester(filterEntry).focusGroup() else Modifier)
                .then(if (wide) Modifier.sheetSurface()
                .padding(horizontal = (30 * unit).dp, vertical = (22 * unit).dp) else Modifier)
                .padding(bottom = if (wide) 0.dp else 6.dp), verticalArrangement = Arrangement.spacedBy(if (wide) (18 * unit).dp else 8.dp)) {
                if (!wide && available.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().testTag("filter-summary").tvRowFocus().clickable(role = Role.Button) { folded = !folded }
                        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(activeFilters, Modifier.weight(1f), color = StudioColors.Primary, fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (folded) "展开筛选" else "收起筛选", color = Mint, fontSize = 13.sp)
                    }
                }
                if (wide || !folded || available.isEmpty()) {
                    FilterRow("类型", state.categories.map { it.id to it.name }, state.category, wide, onCategory)
                    listOf("area" to "地区", "year" to "年代", "sort" to "排序").forEach { (key, label) ->
                        val actual = available.entries.firstOrNull { it.key.equals(key, true) }
                        if (actual != null) {
                            val defaultName = if (key == "sort") actual.value.firstOrNull { it.value.isBlank() }?.name?.ifBlank { "默认" } ?: "默认" else "全部"
                            FilterRow(label, listOf("" to defaultName) + actual.value.filter { it.value.isNotBlank() }.distinctBy { it.value }.map { it.value to it.name },
                                state.filters.entries.firstOrNull { it.key.equals(actual.key, true) }?.value.orEmpty(), wide, { onFilter(actual.key, it) })
                        }
                    }
                    val extras = available.filterKeys { it.lowercase() !in listOf("area", "year", "sort") }
                    if (extraOpen) extras.forEach { (key, options) ->
                        FilterRow(when (key.lowercase()) { "category", "cid" -> "分类"; "language" -> "语言"; "plot" -> "剧情"; else -> key },
                            listOf("" to "全部") + options.filter { it.value.isNotBlank() }.distinctBy { it.value }.map { it.value to it.name },
                            state.filters[key].orEmpty(), wide) { onFilter(key, it) }
                    }
                    if (extras.isNotEmpty()) Box(Modifier.fillMaxWidth(), contentAlignment = if (wide) Alignment.CenterEnd else Alignment.Center) {
                        Text(if (extraOpen) "▲ 收起更多筛选" else "▼ 展开更多筛选",
                            Modifier.testTag("library-extra-filter").clickable { extraOpen = !extraOpen }.padding(horizontal = 8.dp, vertical = 6.dp), color = Mint, fontSize = 11.sp)
                    }
                }
            }
        }
        itemsIndexed(state.page.movies, key = { _, movie -> movie.id }, contentType = { _, _ -> "poster" }) { index, movie ->
            val restore = if (entryFocus == null) Modifier else {
                val restoresFocus by remember(movie.id, query) { derivedStateOf { movie.id == lastFocusedMovie } }
                if (restoresFocus) Modifier.focusRequester(entryFocus) else Modifier
            }
            // Only shortcut mounted neighbours. Compose still owns off-screen search and edge exits.
            val arrows = if (targets == null) Modifier else {
                val target = remember { FocusRequester() }
                DisposableEffect(targets, index) {
                    targets[index] = target
                    onDispose { if (targets[index] === target) targets.remove(index) }
                }
                Modifier.focusRequester(target).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val next = when (event.key) {
                        Key.DirectionLeft -> if (index % columns > 0) index - 1 else return@onPreviewKeyEvent false
                        Key.DirectionRight -> if (index % columns < columns - 1) index + 1 else return@onPreviewKeyEvent false
                        Key.DirectionUp -> {
                            if (tvLayout && index < columns && grid.firstVisibleItemIndex > 0) {
                                moveFilters(true, explicit = true)
                                return@onPreviewKeyEvent true
                            }
                            index - columns
                        }
                        Key.DirectionDown -> index + columns
                        else -> return@onPreviewKeyEvent false
                    }
                    targets[next]?.requestFocus() == true
                }
            }
            MovieCard(movie, Modifier.fillMaxWidth().then(restore).then(arrows),
                onFocused = if (!tvLayout && entryFocus == null) null else ({
                    if (pageActive) {
                        lastFocusedMovie = movie.id
                        val row = index / columns
                        if (tvLayout && row != focusedRow) {
                            when {
                                row == 1 && focusedRow == 0 -> moveFilters(false)
                                row == 0 && focusedRow == 1 -> moveFilters(true)
                                else -> filterMotion?.cancel()
                            }
                            focusedRow = row
                        }
                    }
                }),
                onClick = { onMovie(movie) })
        }
        if (state.busy) item(span = { GridItemSpan(maxLineSpan) }) { LocalLoading("正在准备影片…") }
        else if (state.pageError != null) item(span = { GridItemSpan(maxLineSpan) }) { PageRetry(onMore) }
        if (!state.busy && state.page.movies.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { PageEmptyState("library", "暂无影片", state.categoryError ?: "试试其他分类或筛选条件") { FocusButton("重试", onClick = onRetry) } }
    }
}

@Composable
private fun FilterRow(label: String, options: List<Pair<String, String>>, selected: String, wide: Boolean, onSelect: (String) -> Unit) {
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
                Box(Modifier.onFocusChanged { focused = it.isFocused }.focusLift(focused, 1.035f).clip(shape).background(fill).remoteHighlight(focused, shape)
                    .selectable(selected = chosen, role = Role.Button) { onSelect(value) }
                    .padding(horizontal = if (wide) (24 * unit).dp else 13.dp, vertical = if (wide) (12 * unit).dp else 8.dp)) {
                    Text(name, color = if (chosen) Color.White else Muted,
                        fontSize = if (wide) (24 * unit).sp else 13.sp, lineHeight = if (wide) (28.8f * unit).sp else 16.sp,
                        fontWeight = if (selected == value) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioProfileContent(state: AppState, onMovie: (Movie) -> Unit, onSettings: () -> Unit, onScan: () -> Unit = {},
    onRemoveFavorite: ((Movie) -> Unit)? = null, onAccount: (com.watchtv.Screen) -> Unit = {}, retry: () -> Unit = {}, login: () -> Unit = {}) {
    val edits = rememberCardEdits(state)
    val favorites = remember(state.favorites, edits.pending.toMap(), state.removingFavorites) {
        if (edits.pending.isEmpty() && state.removingFavorites.isEmpty()) state.favorites
        else state.favorites.filterNot { it.id in edits.pending || it.id in state.removingFavorites }
    }
    val updater = LocalUpdates.current
    var feedback by remember { mutableStateOf(false) }
    val wide = LocalWideMode.current
    val horizontal = if (wide) posterFocusGutter() else 16.dp
    val profileList = rememberLazyListState()
    PageReselectEffect { animated -> if (animated) profileList.animateScrollToItem(0) else profileList.scrollToItem(0) }
    val topFade = if (wide) Modifier else Modifier.background(Brush.verticalGradient(
        listOf(Color(0xff1c2941), Color.Transparent), endY = with(androidx.compose.ui.platform.LocalDensity.current) { 240.dp.toPx() }))
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().pageScroll().then(topFade),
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
                { edits.editing = !edits.editing })
        } }
        if (favorites.isEmpty()) item {
            EmptyCollection(Modifier.padding(horizontal = horizontal)) { onAccount(com.watchtv.Screen.LIBRARY) }
        }
        else item {
            val wide = LocalWideMode.current
            val focusGutter = posterFocusGutter()
            LazyRow(Modifier.fillMaxWidth().testTag("favorites-rail"), contentPadding = PaddingValues(horizontal = horizontal, vertical = maxOf(6.dp, focusGutter)),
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
            val security: @Composable () -> Unit = {
                StudioSection("账号与安全")
                StudioGroup(Modifier.fillMaxWidth()) {
                    ProfileRow("修改密码", "lock", Color(0xff3478f6)) { onAccount(com.watchtv.Screen.PASSWORD) }
                    ProfileRow("登录设备", "devices", Color(0xff5856d6), false) { onAccount(com.watchtv.Screen.DEVICES) }
                }
            }
            val app: @Composable () -> Unit = {
                StudioSection("应用")
                StudioGroup(Modifier.fillMaxWidth()) {
                    ProfileRow("应用设置", "settings", Color(0xff707682), click = onSettings)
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
                    ProfileRow("检查更新", "refresh", StudioColors.Blue, value = updateLabel) { updater?.checkForUpdates(true) }
                    ProfileRow("关于应用", "info", Color(0xff248b80), false, "v${com.watchtv.BuildConfig.VERSION_NAME}") { feedback = true }
                }
            }
            val inset = Modifier.fillMaxWidth().padding(horizontal = horizontal).padding(top = 24.dp)
            if (wide && state.viewer != null) {
                Row(inset, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    Column(Modifier.weight(1f)) { security() }
                    Column(Modifier.weight(1f)) { app() }
                }
            } else Column(inset) {
                if (state.viewer != null) {
                    security()
                    Spacer(Modifier.height(24.dp))
                }
                app()
            }
        }
    }
    RemovalNotice(edits, favorite = true)
    }
    if (feedback) StudioPopup("关于应用", { feedback = false }) {
        var licenses by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            BrandSignature(64.dp, stacked = true)
            Text("版本 ${com.watchtv.BuildConfig.VERSION_NAME}", Modifier.padding(vertical = 8.dp), color = StudioColors.Secondary)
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
    val toggle = { edits.editing = !edits.editing }
    var clearHistory by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    val latestRecordFocus = LocalPreferredContentFocus.current
    val returnFocus = LocalTvCardReturnFocus.current
    val pageActive = LocalPageActive.current
    var lastFocusedRecord by remember(state.server) { mutableStateOf<String?>(null) }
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
                    val progress = if (record.durationMs > 0) record.positionMs.toFloat() / record.durationMs else 0f
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(Mint))
                }
            }
            Text(record.movie.name, Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp), fontSize = 13.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("第${record.episode + 1}集 · ${timeLabel(record.positionMs)} / ${timeLabel(record.durationMs)}",
                Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 10.dp), color = Muted, fontSize = 11.sp, maxLines = 1)
        }
    }
}

private class CardEdits {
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
    if (count == 0 || !LocalPageActive.current) return
    key(count) {
        val title = if (favorite) "已取消收藏" else "已删除观看记录"
        FeedbackPill(if (count == 1) title else "$title · $count 项",
            if (favorite) "favorite" else "trash", edits::undo, 4500L, edits::commit)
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
        content(if (remove == null) null else ({ edits.editing = !edits.editing })) {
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
private fun AutoPageOnEnd(state: AppState, signature: String, onMore: () -> Unit,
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
private fun LocalLoading(label: String) {
    Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        ActivitySpinner(Modifier.size(18.dp), color = Mint)
        Text(label, Modifier.padding(start = 12.dp), color = Muted, fontSize = 12.sp)
    }
}
