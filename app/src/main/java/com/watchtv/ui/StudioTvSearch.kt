package com.watchtv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.compose.BackHandler
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import com.watchtv.AppState
import com.watchtv.data.Movie
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val SearchSky = Color(0xFF38BDF8)
private val FullSearchKeys = ('A'..'Z').map(Char::toString) + (1..9).map(Int::toString) + "0"
private val t9Letters = listOf("", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ")
private val T9SearchKeys = (1..9).map(Int::toString)

private val EpisodeRemark = Regex("\\d+集")

private fun searchCategory(movie: Movie): String = when {
    movie.category.contains("纪录") -> "纪录片"
    movie.category.contains("动漫") || movie.category.contains("动画") -> "动漫"
    movie.category.contains("剧") || movie.category.contains("连续") || EpisodeRemark.containsMatchIn(movie.remarks) -> "电视剧"
    movie.category.contains("综艺") -> "综艺"
    movie.category.contains("电影") || listOf("动作", "喜剧", "爱情", "科幻", "恐怖", "战争", "惊悚", "悬疑").any(movie.category::contains) -> "电影"
    else -> movie.category.ifBlank { "其他" }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioTvSearchContent(state: AppState, onSearch: (String, String) -> Unit, onMovie: (Movie) -> Unit,
    onPlay: (Movie) -> Unit, onBack: () -> Unit, onClearHistory: () -> Unit, onMore: () -> Unit,
    onPreviewSearch: ((String, String) -> Unit)? = null) {
    val search = rememberSearchInput(state.keyword, state.source, onSearch, state.searchSession)
    val tv = LocalTvMode.current
    val query = search.query
    val submitted = search.submitted
    var t9 by rememberSaveable(state.searchSession) { mutableStateOf(false) }
    var category by search::category
    var sourceDialog by remember(state.searchSession) { mutableStateOf(false) }
    val entryFocus = LocalPreferredContentFocus.current
    val fieldFocus = entryFocus ?: remember { FocusRequester() }
    val pageActive = LocalPageActive.current
    val menuFocus = LocalMenuFocus.current
    val fullKeyboardFocus = remember { FocusRequester() }
    val t9ModeFocus = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    val clearFocus = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    val rightFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val grid = rememberSaveable(key = "search-grid", saver = androidx.compose.foundation.lazy.grid.LazyGridState.Saver) { androidx.compose.foundation.lazy.grid.LazyGridState() }
    val fieldScroll = androidx.compose.foundation.rememberScrollState()
    var fieldLayout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    var openedGroup by remember(state.searchSession) { mutableStateOf<String?>(null) }
    val keys = if (t9) T9SearchKeys else FullSearchKeys
    val keyFocus = remember(t9) { keys.associateWith { FocusRequester() } }
    var lastKey by rememberSaveable(state.searchSession) { mutableStateOf("A") }
    val results = search.hasResults
    val ready = search.isReady(state.keyword)
    val recommended = remember(state.home) {
        (state.home.banners.asSequence() + state.home.shelves.asSequence().flatMap { it.movies.asSequence() })
            .distinctBy { it.id }.take(8).toList()
    }
    val loaded = if (ready) state.page.movies else emptyList()
    val visible = remember(results, loaded, category, recommended) { if (results) search.filter(loaded, ::searchCategory) else recommended }
    val submit = {
        if (search.query.isNotBlank()) { search.submit(); keyboard?.hide() }
    }
    val edit: (androidx.compose.ui.text.input.TextFieldValue) -> Unit = {
        search.edit(limitSearchEditor(it))
    }
    fun focusResults() {
        if (!runCatching { firstResult.requestFocus() }.getOrDefault(false)) runCatching { rightFocus.requestFocus() }
    }
    fun focusInput() { runCatching { (keyFocus[lastKey] ?: keyFocus.getValue(keys.first())).requestFocus() } }
    LaunchedEffect(pageActive, entryFocus, tv) {
        if (pageActive && (!tv || entryFocus == null)) {
            withFrameNanos { }
            if (fieldFocus.requestFocus() && !tv) {
                withFrameNanos { }
                keyboard?.show()
            }
        }
    }
    val signature = "${state.searchSession}|$submitted|${state.source}|$category|$results"
    var previous by rememberSaveable { mutableStateOf(signature) }
    LaunchedEffect(signature) { if (previous != signature) { grid.scrollToItem(0); previous = signature } }
    PageReselectEffect { animated -> if (animated) grid.animateScrollToItem(0) else grid.scrollToItem(0) }
    val compact = tv && LocalCompactHome.current && visible.isNotEmpty()
    if (ready && !compact) AutoPageOnEnd(state, "${state.server}|search|$signature", grid, onMore)
    val shell = LocalT9Visible.current
    if (pageActive && openedGroup != null) DisposableEffect(shell) {
        shell?.value = true
        onDispose { shell?.value = false }
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("tv-search-stage")) {
        val top = if (LocalRailSpace.current > 0.dp) (80 * LocalStudioScale.current).dp else 0.dp
        val verticalScale = (maxHeight - top * 2).value.coerceAtLeast(1f) / 900f
        val unit = minOf(LocalStudioScale.current, if (tv) verticalScale else verticalScale.coerceAtLeast(.36f))
        val gutter = if (LocalRailSpace.current > 0.dp) widePageGutter(LocalStudioScale.current) else 0.dp
        Row(Modifier.fillMaxSize().padding(start = LocalRailSpace.current + gutter, end = gutter),
            horizontalArrangement = Arrangement.spacedBy((40 * unit).dp)) {
            Column(Modifier.padding(vertical = top).width((544 * unit).dp).fillMaxHeight().testTag("tv-search-input")
                .background(Brush.horizontalGradient(listOf(Color(0x292c405a), Color.Transparent)))
                .padding(horizontal = (12 * unit).dp).focusGroup(),
                verticalArrangement = Arrangement.spacedBy((14 * unit).dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy((10 * unit).dp)) {
                    SearchPrototypeButton("全键盘", unit, Modifier.weight(1f).height((50 * unit).dp).semantics { selected = !t9 },
                        selected = !t9, requester = fullKeyboardFocus) { t9 = false }
                    SearchPrototypeButton("T9 键盘", unit, Modifier.weight(1f).height((50 * unit).dp).semantics { selected = t9 },
                        selected = t9, requester = t9ModeFocus) { t9 = true }
                }
                Row(Modifier.fillMaxWidth().height((76 * unit).dp.coerceAtLeast(40.dp)).clip(RoundedCornerShape(50))
                    .background(Panel).border(if (tv && fieldFocused) 2.dp else .5.dp,
                        if (tv && fieldFocused) Color.White else StudioColors.Hairline, RoundedCornerShape(50)).padding(horizontal = (20 * unit).dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavIcon("search", Mint, Modifier.size(18.dp))
                    BasicTextField(search.textField, Modifier.weight(1f).fillMaxHeight().focusRequester(fieldFocus).testTag("tv-search-query")
                        .onFocusChanged { fieldFocused = it.isFocused }
                        .drawWithContent {
                            drawContent()
                            if (!fieldFocused) fieldLayout?.let { layout ->
                                val caret = layout.getCursorRect(search.textField.selection.end.coerceIn(0, layout.layoutInput.text.length))
                                val y = (size.height - layout.size.height) / 2f
                                val x = (caret.left - fieldScroll.value).coerceIn(0f, size.width)
                                drawLine(Mint, Offset(x, caret.top + y), Offset(x, caret.bottom + y), 2.dp.toPx())
                            }
                        }
                        .onPreviewKeyEvent { event ->
                            tv && event.type == KeyEventType.KeyDown &&
                                event.key in listOf(Key.DirectionLeft, Key.DirectionRight) &&
                                search.moveCursor(event.key == Key.DirectionRight)
                        }
                        .remoteInputNavigation(onUp = { (if (t9) t9ModeFocus else fullKeyboardFocus).requestFocus() },
                            onDown = { if (tv && search.hasResults) clearFocus.requestFocus() else focusInput() }, onLeft = menuFocus, onRight = ::focusResults)
                        .onPreviewKeyEvent { event ->
                            if (event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.DirectionCenter) {
                                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) submit()
                                true
                            } else false
                        },
                        onTextLayout = { fieldLayout = it() },
                        scrollState = fieldScroll, lineLimits = TextFieldLineLimits.SingleLine, inputTransformation = InputTransformation.maxLength(64),
                        textStyle = TextStyle(color = Color.White, fontSize = (30 * unit).coerceAtLeast(if (tv) 0f else 14f).sp), cursorBrush = SolidColor(Mint),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, showKeyboardOnFocus = !tv),
                        onKeyboardAction = { submit() },
                        decorator = { field -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text("输入片名，查找想看的影片", color = Muted, fontSize = (22 * unit).coerceAtLeast(if (tv) 0f else 11f).sp, maxLines = 1)
                            field()
                        } })
                }
                Row(horizontalArrangement = Arrangement.spacedBy((10 * unit).dp)) {
                    SearchPrototypeButton("清空", unit, Modifier.weight(1f).height((54 * unit).dp), requester = clearFocus) { edit(searchEditor("")) }
                    SearchPrototypeButton("删除", unit, Modifier.weight(1f).height((54 * unit).dp)) { edit(deleteSearchText(search.editor)) }
                }
                val columns = if (t9) 3 else 6
                LazyVerticalGrid(GridCells.Fixed(columns), Modifier.weight(1f).align(Alignment.CenterHorizontally)
                    .fillMaxWidth().testTag("tv-search-keyboard"),
                    contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(keys, key = { _, key -> key }) { index, key ->
                        val letters = if (t9) t9Letters[index].ifEmpty { "0 · 空格" } else ""
                        SearchPrototypeButton(key, unit, Modifier.testTag(if (t9) "t9-group-${key}" else "search-key-${key}").then(if (t9) Modifier.aspectRatio(1f) else Modifier.height((65 * unit).dp.coerceAtLeast(32.dp)))
                            .onPreviewKeyEvent { if ((index % columns == columns - 1 || index == keys.lastIndex) && it.type == KeyEventType.KeyDown && it.key == Key.DirectionRight) { focusResults(); true } else false },
                            keyboard = true, subtitle = letters, requester = keyFocus[key], onFocused = { lastKey = key }) {
                                if (t9) openedGroup = key else edit(insertSearchText(search.editor, key))
                            }
                    }
                }
                Text("输入框左右移动光标 · 按确认搜索\n光标到边缘后可切换栏目 · 返回键回到菜单",
                    Modifier.fillMaxWidth().testTag("tv-search-remote-hint").padding(vertical = 6.dp),
                    color = StudioColors.Tertiary, fontSize = (20 * unit).sp, lineHeight = (30 * unit).sp, textAlign = TextAlign.Center)
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(top = top).testTag("tv-search-body").focusRequester(rightFocus).focusGroup()) {
                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (results) "“$submitted” 搜索结果" else "热播推荐", Modifier.weight(1f), color = Color.White,
                        fontSize = (34 * unit).sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (ready && state.page.sources.isNotEmpty()) SearchPrototypeButton("来源", unit, Modifier.height(32.dp)) { sourceDialog = true }
                }
                if (results && loaded.isNotEmpty()) SearchCategoryFilters(search, loaded, Modifier.padding(bottom = 12.dp), ::searchCategory)
                if (visible.isEmpty() && !(results && (!ready || state.busy))) {
                    PageEmptyState("search", if (results) "没有找到相关影片" else "搜索影视",
                        if (results) "换个关键词试试" else "输入关键词后按确认或回车搜索", Modifier.weight(1f).testTag("tv-search-results"))
                } else if (compact) {
                    val tiles = rememberTiles(TileKind.POSTER,4,signature)
                    val data = remember(visible) { visible.map { TvTile(it.id,it.name,it) } }
                    var index by remember(tiles) { mutableIntStateOf(tiles.index) }
                    PageReselectEffect { tiles.jump(0); index = 0 }
                    if (ready) AutoPageOnEnd(state,signature,onMore) { (index+8) to visible.size }
                    TvTiles(tiles,data,Modifier.weight(1f).fillMaxWidth().testTag("tv-search-results")
                        .focusRequester(firstResult), left = ::focusInput,
                        onChange = { index = it }, onHold = { onPlay(visible[it]) }) { onMovie(visible[it]) }
                    if (results && ready && state.pageError != null) PageRetry(onMore)
                    if (results && (!ready || state.busy)) Text("正在搜索…", color = Muted)
                } else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val columns = (maxWidth / (300 * unit).dp.coerceAtLeast(140.dp)).toInt().coerceIn(1, 5)
                    val gap = 12.dp
                    val focusGutter = maxOf(6.dp, posterFocusGutter())
                    val posterHeight = if (focusGutter > 6.dp) ((maxWidth - focusGutter * 2 - gap * (columns - 1)) / columns) * 1.5f
                        else ((maxWidth - gap * (columns + 1)) / columns) * 1.5f
                    LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().testTag("tv-search-results"), state = grid,
                        contentPadding = PaddingValues(focusGutter), horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(maxOf(gap, focusGutter))) {
                        itemsIndexed(visible, key = { _, movie -> movie.id }) { index, movie ->
                            MovieCard(movie, Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(firstResult) else Modifier)
                                .onPreviewKeyEvent { if (index % columns == 0 && it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft) { focusInput(); true } else false },
                                posterHeight = posterHeight, onLongClick = { onPlay(movie) }) { onMovie(movie) }
                        }
                        if (results && ready && state.pageError != null) item(span = { GridItemSpan(maxLineSpan) }) { PageRetry(onMore) }
                        if (results && (!ready || state.busy)) item(span = { GridItemSpan(maxLineSpan) }) { Text("正在搜索…", color = Muted) }
                    }
                }
            }
        }
        if (pageActive) openedGroup?.let { group ->
            T9CharacterPicker(group, onDismiss = {
                // Transfer focus before removing the picker. Leaving it unowned for even
                // one frame lets the search panel redirect it to the text field.
                keyFocus.getValue(group).requestFocus()
                openedGroup = null
            }) { character ->
                edit(insertSearchText(search.editor, character))
            }
        }
    }
    if (sourceDialog && pageActive) StudioPopup("选择资源来源", { sourceDialog = false }) { dismiss ->
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { SettingsChoiceRow("综合来源", "搜索所有可用来源", state.source.isBlank()) {
                dismiss { search.submit(source = "") }
            } }
            items(state.page.sources, key = { it.id }) { source ->
                SettingsChoiceRow(source.name, "仅查看此来源的结果", state.source == source.id) {
                    dismiss { search.submit(source = source.id) }
                }
            }
        }
    }
}

@Composable
private fun T9CharacterPicker(group: String, onDismiss: () -> Unit, onCharacter: (String) -> Unit) {
    val letters = t9Letters[group.toInt() - 1]
    val middle = letters.getOrNull(1)?.toString() ?: " "
    val left = letters.firstOrNull()?.toString() ?: "0"
    val right = letters.getOrNull(2)?.toString()
    val bottom = letters.getOrNull(3)?.toString()
    val center = remember { FocusRequester() }
    val cell = 62.dp
    var closing by remember(group) { mutableStateOf(false) }
    val dismiss = {
        closing = true
        onDismiss()
    }
    BackHandler(onBack = dismiss)
    Box(Modifier.fillMaxSize().zIndex(100f), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().testTag("t9-scrim").background(Color.Black.copy(alpha = .57f)).dismissOnBackdrop(dismiss))
        var centerFocused by remember { mutableStateOf(false) }
        Column(Modifier.focusProperties { onExit = { if (!closing) cancelFocusChange() } }.focusGroup().pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent() }
        }.clip(RoundedCornerShape(24.dp)).background(StudioColors.Surface)
            .border(1.dp, StudioColors.Hairline, RoundedCornerShape(24.dp)).padding(16.dp).testTag("t9-characters"),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun key(character: String?, requester: FocusRequester? = null) {
                if (character == null) Spacer(Modifier.size(cell))
                else FocusButton(character.ifBlank { "空格" }, Modifier.size(cell).testTag("t9-choice-${character.trim()}")
                    .focusProperties { canFocus = requester == center || centerFocused }
                    .onFocusChanged { if (requester == center && it.isFocused) centerFocused = true },
                    requester = requester, fontSize = if (character.isBlank()) 16.sp else 22.sp,
                    padding = PaddingValues(0.dp)) { onCharacter(character); dismiss() }
            }
            key(group)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                key(left)
                key(middle, center)
                key(right)
            }
            if (bottom != null) key(bottom)
            LaunchedEffect(center) { center.requestFocus() }
        }
    }
}

@Composable
private fun SearchPrototypeButton(text: String, unit: Float, modifier: Modifier = Modifier, selected: Boolean = false,
    keyboard: Boolean = false, list: Boolean = false, locked: Boolean = false, subtitle: String = "", requester: FocusRequester? = null,
    onFocused: () -> Unit = {}, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val light = LocalReduceEffects.current || LocalLimitedRendering.current
    val scale by animateFloatAsState(if (focused && !light && LocalInteractionEffects.current) if (keyboard) 1.065f else 1.03f else 1f,
        tween(135), label = "searchFocus")
    val shape = RoundedCornerShape(((if (list) 24 else if (keyboard) 20 else 28) * unit).dp)
    val fill = when { focused -> Color(0xff30567f); selected -> StudioColors.Selected; else -> StudioColors.Surface3 }
    val ink = StudioColors.Primary
    Box(modifier.then(if (requester != null) Modifier.focusRequester(requester) else Modifier).zIndex(if (focused) 40f else 0f)
        .graphicsLayer {
            scaleX = scale; scaleY = scale; shadowElevation = if (focused && !light) (9 * unit).dp.toPx() else 0f; this.shape = shape
            ambientShadowColor = Color(0x8C93C5FD); spotShadowColor = Color(0x8C93C5FD)
        }
        .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }.clip(shape)
        .then(if (locked) Modifier.background(Brush.horizontalGradient(listOf(Color(0x573B82F6), Color(0x477C3AED)))) else Modifier.background(fill))
        .remoteHighlight(focused, shape).border(unit.dp, if (locked) Color(0xA6818CF8) else Color.White.copy(alpha = .1f), shape)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = ((if (list) 18 else 12) * unit).dp), contentAlignment = if (list) Alignment.CenterStart else Alignment.Center) {
        Column(horizontalAlignment = if (list) Alignment.Start else Alignment.CenterHorizontally) {
            Text(text, color = ink, fontSize = ((if (keyboard && subtitle.isNotEmpty()) 36 else if (keyboard) 28 else if (list) 25 else 22) * unit).sp,
                fontWeight = if (locked || keyboard) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, Modifier.padding(top = (6 * unit).dp), color = Color(0xFF7DD3FC), fontSize = (20 * unit).sp, maxLines = 1)
        }
        if (locked) Box(Modifier.align(Alignment.CenterStart).offset(x = (-18 * unit).dp).width((4 * unit).dp).fillMaxHeight().background(SearchSky))
    }
}
