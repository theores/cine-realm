package com.watchtv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import kotlin.math.roundToInt
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.pager.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.Movie
import com.watchtv.data.PosterSize
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

@Composable
fun HomeScreen(state: AppState, model: AppViewModel, tv: Boolean) {
    StudioHomeContent(state, tv, model::openMovie, { model.category(it) }, model::refreshHome,
        model::playMovie, model::toggleFavoriteMovie, { model.navigate(Screen.SEARCH) }, { model.navigate(Screen.HISTORY) })
}

@Composable
fun HomeFeed(state: AppState, tv: Boolean, onMovie: (Movie) -> Unit, onCategory: (String) -> Unit, onRefresh: () -> Unit) {
    StudioHomeContent(state, tv, onMovie, onCategory, onRefresh, onMovie, {}, {})
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioHomeContent(state: AppState, wide: Boolean, onMovie: (Movie) -> Unit, onCategory: (String) -> Unit,
    onRefresh: () -> Unit, onPlay: (Movie) -> Unit, onFavorite: (Movie) -> Unit, onSearch: () -> Unit, onHistory: () -> Unit = {}) {
    val featured = remember(state.home) { state.home.banners.ifEmpty { state.home.shelves.firstOrNull()?.movies.orEmpty().take(8) } }
    val savedIds = remember(state.favorites) { state.favorites.mapTo(hashSetOf()) { it.id } }
    if (compactHome(state,wide)) {
        TvHomeViewport(state.pageEntries["HOME"] ?: 0, featured, state.home.shelves, savedIds, onMovie, onCategory, onPlay, onFavorite)
        return
    }
    val list = androidx.compose.runtime.saveable.rememberSaveable(key = "home-list", saver = androidx.compose.foundation.lazy.LazyListState.Saver) { androidx.compose.foundation.lazy.LazyListState() }
    val effects = LocalInteractionEffects.current
    val cardReturnFocus = LocalTvCardReturnFocus.current
    val pageActive = LocalPageActive.current
    var lastFocusedCard by androidx.compose.runtime.saveable.rememberSaveable(state.server, key = "home-focus") { mutableStateOf<Pair<String, String>?>(null) }
    val railSpace = LocalRailSpace.current
    val edgeEffect = if (wide) rememberOverscrollEffect() else null
    PageReselectEffect { animated -> if (animated) list.animateScrollToItem(0) else list.scrollToItem(0) }
    val scope = rememberCoroutineScope()
    val navigation = state.home.shelves
    var shelfSession by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    if (wide && featured.isNotEmpty()) LaunchedEffect(list) {
        var moved = false
        snapshotFlow { list.canScrollBackward }.collect { away ->
            if (moved && !away) shelfSession++
            moved = away
        }
    }
    val sectionOffset = (if (!wide && featured.isEmpty()) 1 else 0) + (if (featured.isNotEmpty()) 1 else 0) + (if (!wide && navigation.isNotEmpty()) 1 else 0)
    val selectedAnchor by remember(list, navigation, sectionOffset) { derivedStateOf {
        (list.firstVisibleItemIndex - sectionOffset).coerceIn(0, navigation.lastIndex.coerceAtLeast(0))
    } }
    val active by remember { derivedStateOf { !list.isScrollInProgress && list.layoutInfo.visibleItemsInfo.any { it.key == "hero" } } }
    val body: @Composable () -> Unit = { BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewportHeight = maxHeight
        val unit = LocalStudioScale.current
        // 手机下拉由刷新容器处理，不能再叠加列表边界拉伸及其松手回弹。
        LazyColumn(Modifier.fillMaxSize().pageScroll().testTag("home-feed"), state = list, overscrollEffect = edgeEffect,
            contentPadding = PaddingValues(bottom = if (wide) 0.dp else 90.dp)) {
            if (!wide && featured.isEmpty()) item("brand", contentType = "brand") { StudioHomeHeader(onSearch, onHistory) }
            if (featured.isNotEmpty()) item("hero", contentType = "hero") {
                if (wide) StudioTvHero(savedIds, featured, active, viewportHeight, onMovie, onPlay, onFavorite,
                    onTop = { scope.launch { list.scrollToItem(0) } },
                    onFocused = { lastFocusedCard = null })
                else Box(Modifier.fillMaxWidth()) {
                    MobileFeaturedPager(featured, active, savedIds, onMovie, onPlay, onFavorite)
                    StudioHomeHeader(onSearch, onHistory)
                }
            }
            if (!wide && navigation.isNotEmpty()) item("anchors", contentType = "anchors") {
                LazyRow(Modifier.padding(bottom = 18.dp).testTag("home-category-navigation"), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(navigation, key = { _, shelf -> shelf.key }) { index, shelf ->
                        FocusButton(shelf.title, selected = index == selectedAnchor, compact = true,
                            modifier = Modifier.testTag("home-anchor:${shelf.key}"), onClick = {
                                scope.launch { if (effects) list.animateScrollToItem(sectionOffset + index) else list.scrollToItem(sectionOffset + index) }
                            })
                    }
                }
            }
            items(state.home.shelves, key = { "shelf:${it.key}" }, contentType = { "shelf" }) { shelf ->
                val category = shelf.categoryId.takeIf { shelf.isCategory }.orEmpty()
                if (wide) {
                    val remote = LocalTvMode.current || LocalRemoteControls.current
                    val moreFocus = remember { FocusRequester() }
                    var moreRequested by remember { mutableStateOf(false) }
                    var moreFocused by remember { mutableStateOf(false) }
                    LaunchedEffect(moreRequested, category) {
                        if (moreRequested && category.isNotBlank()) {
                            withFrameNanos { }
                            moreFocus.requestFocus()
                            moreRequested = false
                        }
                    }
                    Column(Modifier.padding(start = railSpace + widePageGutter(unit), end = widePageGutter(unit), top = (40 * unit).dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(shelf.title, Modifier.weight(1f), color = Color.White, fontSize = (36 * unit).sp, fontWeight = FontWeight.Bold)
                            if (category.isNotBlank()) FocusButton("查看全部",
                                Modifier.focusProperties { canFocus = !remote || moreRequested || moreFocused }
                                    .onFocusChanged {
                                        moreFocused = it.isFocused
                                        if (it.isFocused) lastFocusedCard = null
                                    },
                                requester = moreFocus, compact = true, onClick = { onCategory(category) })
                        }
                        val shelfScroll = key(shelfSession) { rememberLazyListState() }
                        val focusGutter = posterFocusGutter()
                        LazyRow(state = shelfScroll, contentPadding = PaddingValues(horizontal = focusGutter, vertical = maxOf((20 * unit).dp, focusGutter)), horizontalArrangement = Arrangement.spacedBy((44 * unit).dp)) {
                            itemsIndexed(shelf.movies, key = { _, movie -> movie.id }, contentType = { _, _ -> "poster" }) { index, movie ->
                                val card = remember(shelf.key, movie.id) { shelf.key to movie.id }
                                val restoresFocus by remember(card, state.server) { derivedStateOf { lastFocusedCard == card } }
                                MovieCard(movie, Modifier.width((260 * unit).dp).then(
                                    if (cardReturnFocus != null && restoresFocus) Modifier.focusRequester(cardReturnFocus) else Modifier
                                ).onPreviewKeyEvent { event ->
                                    if (!remote || category.isBlank() || event.type != KeyEventType.KeyDown || event.key != Key.DirectionUp) false
                                    else {
                                        val layout = shelfScroll.layoutInfo
                                        val rightmost = layout.visibleItemsInfo.lastOrNull {
                                            it.offset >= layout.viewportStartOffset && it.offset + it.size <= layout.viewportEndOffset
                                        }?.index ?: layout.visibleItemsInfo.lastOrNull()?.index
                                        if (index == rightmost) {
                                            moreRequested = true
                                            true
                                        } else false
                                    }
                                }, onFocused = { if (pageActive && cardReturnFocus != null) lastFocusedCard = card },
                                    onClick = { onMovie(movie) })
                            }
                        }
                    }
                } else Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 22.dp)) {
                    StudioSection(shelf.title,
                        if (category.isNotBlank()) "查看全部 >" else null, { onCategory(category) })
                    if (!shelf.isCategory) LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                        items(shelf.movies, key = { it.id }) { movie -> MovieCard(movie, Modifier.width(112.dp), onClick = { onMovie(movie) }) }
                    } else shelf.movies.take(6).chunked(3).forEach { row ->
                        Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { movie -> MovieCard(movie, Modifier.weight(1f), onClick = { onMovie(movie) }) }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (state.loadingHome && featured.isEmpty() && navigation.none { it.movies.isNotEmpty() }) item("pending-home") {
                var delayed by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { kotlinx.coroutines.delay(1800); delayed = true }
                Column(Modifier.fillParentMaxWidth().padding(vertical = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (delayed) "连接较慢，仍在获取推荐" else "正在获取推荐…", color = Muted, fontSize = 14.sp)
                    if (delayed) FocusButton("重新加载", compact = true, onClick = onRefresh)
                }
            }
            if (state.homeError != null) item {
                Box(Modifier.fillParentMaxWidth().fillParentMaxHeight(.68f), contentAlignment = Alignment.Center) {
                    StatusPanel("首页暂时无法加载", state.homeError.orEmpty(), "重试", onRefresh)
                }
            }
            else if (!state.loadingHome && featured.isEmpty() && state.home.shelves.none { it.movies.isNotEmpty() } && !state.busy) item { PageEmptyState("home", "这里还没有影片", "暂无推荐内容", Modifier.fillParentMaxHeight(if (wide) 1f else .8f)) { FocusButton("刷新", onClick = onRefresh) } }
        }
    } }
    if (wide) body() else PullToRefreshBox(isRefreshing = state.loadingHome && (featured.isNotEmpty() || navigation.isNotEmpty()), onRefresh = onRefresh) { body() }
}

@Composable
fun StudioHomeHeader(onSearch: () -> Unit) = StudioHomeHeader(onSearch, {})

@Composable
fun StudioHomeHeader(onSearch: () -> Unit, onHistory: () -> Unit) {
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
        .height(64.dp).testTag("home-header").padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BrandMark(32.dp, label = com.watchtv.BuildConfig.NAME)
        Column(Modifier.padding(start = 9.dp).weight(1f)) {
            Text(com.watchtv.BuildConfig.NAME, color = Color.White, fontWeight = FontWeight.Black,
                fontSize = 21.sp, lineHeight = 25.sp, letterSpacing = 1.sp, maxLines = 1)
        }
        @Composable fun action(label: String, icon: String, click: () -> Unit) {
            val shape = RoundedCornerShape(50)
            Box(Modifier.size(48.dp).tvRowFocus(shape).semantics { contentDescription = label }
                .clip(shape).clickable(role = Role.Button, onClick = click).padding(4.dp)
                .background(Color.Black.copy(.38f), shape).border(.5.dp, Color.White.copy(.14f), shape),
                contentAlignment = Alignment.Center) { NavIcon(icon, Color.White, Modifier.size(21.dp)) }
        }
        action("观看历史", "history", onHistory)
        action("搜索", "search", onSearch)
    }
}

@Composable
private fun HeroActions(movie: Movie, saved: Boolean, onPlay: (Movie) -> Unit, onFavorite: (Movie) -> Unit,
    scale: Float? = null, onFocus: () -> Unit = {}, canAct: () -> Boolean = { true }) {
    val button = if (scale == null) Modifier.fillMaxHeight() else
        Modifier.size((198 * scale).dp, (68 * scale).dp).onFocusChanged { if (it.isFocused) onFocus() }
    val size = scale?.let { (29 * it).sp } ?: 15.sp
    val padding = PaddingValues(horizontal = if (scale == null) 12.dp else 0.dp)
    val radius = scale?.let { (34 * it).dp } ?: 22.dp
    FocusButton("▶ 立即播放", button, primary = true, compact = true, fontSize = size,
        radius = radius, padding = padding, onClick = { if (canAct()) onPlay(movie) })
    FavoriteButton(saved, button, fontSize = size, radius = radius, padding = padding,
        backgroundColor = if (scale == null) Color.White.copy(alpha = .16f) else null,
        onClick = { if (canAct()) onFavorite(movie) })
}

@Composable
private fun MobileFeaturedPager(movies: List<Movie>, active: Boolean, favorites: Set<String>, onMovie: (Movie) -> Unit,
    onPlay: (Movie) -> Unit, onFavorite: (Movie) -> Unit) {
    if (movies.isEmpty()) return
    key(remember(movies) { movies.map { it.id to it.backdrop.ifBlank { it.picture } } }) {
        val initial = if (movies.size > 1) (Int.MAX_VALUE / 2).let { it - it.mod(movies.size) } else 0
        val pager = rememberPagerState(initialPage = initial) { if (movies.size > 1) Int.MAX_VALUE else 1 }
        val selected = pager.settledPage
        val motion = LocalInteractionEffects.current
        val dragged by pager.interactionSource.collectIsDraggedAsState()
        val interactions = remember { MutableInteractionSource() }
        val pressed by interactions.collectIsPressedAsState()
        val scope = rememberCoroutineScope()
        val loaded = rememberHeroAutoAdvance(movies, active, { pager.settledPage },
            { pressed || dragged || pager.isScrollInProgress }, 4_000) { page ->
            scope.launch { pager.animateScrollToPage(page + 1, animationSpec = tween(660, easing = androidx.compose.animation.core.CubicBezierEasing(.25f, .08f, .18f, 1f))) }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            val cardWidth = maxWidth
            val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
            val heroHeight = (maxWidth * .98f).coerceIn(320.dp, 490.dp) + top
            HorizontalPager(pager, Modifier.fillMaxWidth().height(heroHeight).testTag("home-carousel"),
                beyondViewportPageCount = 1, key = { it }) { page ->
                val movie = movies[page.mod(movies.size)]
                val center = page == selected
                fun shift() = ((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
                Box(Modifier.width(cardWidth).fillMaxHeight().clipToBounds().background(posterGradient(movie))
                    .testTag("hero-card:${page - initial}").clickable(interactionSource = interactions, indication = null, role = Role.Button) {
                        if (center) { if (!pager.isScrollInProgress) onMovie(movie) }
                        else scope.launch { pager.animateScrollToPage(page, animationSpec = tween(420)) }
                    }) {
            if (movie.backdrop.ifBlank { movie.picture }.isNotBlank()) {
                StudioPoster(movie, Modifier.fillMaxSize().graphicsLayer {
                    val delta = if (motion) shift() else 0f
                    translationX = delta * size.width * .36f
                    scaleX = 1f + .12f * delta * delta
                    scaleY = scaleX
                }, backdrop = true, size = PosterSize.BACKDROP, onResult = { loaded[movie.id] = true })
            } else {
                LaunchedEffect(movie.id) { loaded[movie.id] = true }
                Box(Modifier.align(Alignment.TopEnd).offset(x = 20.dp, y = (-20).dp).size(200.dp)
                    .background(Brush.radialGradient(listOf(Mint.copy(alpha = .45f), Color.Transparent))))
                Box(Modifier.align(Alignment.BottomStart).offset(x = 10.dp, y = (-10).dp).size(160.dp)
                    .background(Brush.radialGradient(listOf(Color(0x59AF52DE), Color.Transparent))))
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0f to Color.Black.copy(.66f), .32f to Color.Transparent, .48f to Color.Black.copy(.07f),
                .79f to Color.Black.copy(.74f), 1f to StudioColors.Mobile)))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().graphicsLayer {
                val delta = if (motion) shift() else 0f
                translationX = -delta * size.width * .065f
                translationY = kotlin.math.abs(delta) * 12.dp.toPx()
                alpha = 1f - delta * delta
            }.padding(horizontal = 20.dp, vertical = 20.dp)) {
                val tag = movie.cardBadge.ifBlank { movie.subTitle.takeIf { it.contains("独播") || it.contains("首播") }.orEmpty() }
                if (tag.isNotBlank()) StudioBadge(tag, Modifier.padding(bottom = 8.dp), orange = true)
                Text(movie.name, fontSize = if (movie.name.length > 12) 26.sp else 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOf(movie.category, movie.score.takeIf { it.isNotBlank() }?.let { "评分 $it" }.orEmpty(), movie.year).filter(String::isNotBlank).joinToString(" · "),
                    Modifier.padding(top = 5.dp, bottom = 15.dp), color = Color.White.copy(.8f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.height(44.dp)
                    .then(if (!center) Modifier.clearAndSetSemantics { } else Modifier), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HeroActions(movie, movie.id in favorites, onPlay, onFavorite, canAct = { center && !pager.isScrollInProgress })
                    Spacer(Modifier.weight(1f))
                    if (movies.size > 1) Row(Modifier.align(Alignment.CenterVertically),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(minOf(movies.size, 6)) { i ->
                            val current = i == page.mod(movies.size).mod(6)
                            Box(Modifier.size(if (current) 15.dp else 4.dp, 4.dp)
                                .background(Color.White.copy(if (current) .96f else .44f), RoundedCornerShape(4.dp)))
                        }
                    }
                }
            }
        }
    }
    } }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun StudioTvHero(savedIds: Set<String>, featured: List<Movie>, active: Boolean, viewportHeight: androidx.compose.ui.unit.Dp,
    onMovie: (Movie) -> Unit, onPlay: (Movie) -> Unit, onFavorite: (Movie) -> Unit, onTop: () -> Unit, onFocused: () -> Unit) {
    val unit = LocalStudioScale.current
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val rail = featured
    val railState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val requesters = remember(rail) { rail.map { FocusRequester() } }
    val startup = LocalStartupHeroFocus.current
    val television = LocalTvMode.current
    val pageActive = LocalPageActive.current
    val view = androidx.compose.ui.platform.LocalView.current
    var firstMeasured by remember(requesters) { mutableStateOf(false) }
    LaunchedEffect(startup != null, television, pageActive, firstMeasured) {
        if (startup != null && television && pageActive && firstMeasured) {
            if (view.isInTouchMode) view.requestFocusFromTouch()
            withFrameNanos { }
            if (runCatching { requesters.first().requestFocus() }.getOrDefault(false)) startup()
        }
    }
    val preferred = LocalPreferredContentFocus.current
    var focusedIndex by remember(rail) { mutableIntStateOf(0) }
    var selectedIndex by remember(rail) { mutableIntStateOf(0) }
    val movie = rail[selectedIndex.coerceIn(0, rail.lastIndex)]
    val dragged by railState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(railState, rail) {
        var touched = false
        snapshotFlow { dragged }.collect { dragging ->
            if (dragging) touched = true else if (touched) {
                snapshotFlow { !railState.isScrollInProgress }.first { it }
                selectedIndex = railState.firstVisibleItemIndex.coerceIn(rail.indices)
                touched = false
            }
        }
    }
    var focused by remember { mutableStateOf(false) }
    val completed = rememberHeroAutoAdvance(rail, active, { selectedIndex }, { focused || railState.isScrollInProgress }, 6_000) { before ->
        selectedIndex = (before + 1).mod(rail.size)
        scope.launch { railState.animateScrollToItem(selectedIndex) }
    }
    val backdrop = remember(movie) { HomeBackdrop(movie) { completed[movie.id] = true } }
    BoxWithConstraints(Modifier.fillMaxWidth().height(viewportHeight).testTag("tv-integrated-hero")
        .pointerInput(rail) {
            var drag = 0f
            detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                if (kotlin.math.abs(drag) > 32.dp.toPx()) {
                    selectedIndex = (selectedIndex + if (drag < 0) 1 else rail.lastIndex).mod(rail.size)
                    scope.launch { railState.animateScrollToItem(selectedIndex) }
                }
            }) { change, amount -> change.consume(); drag += amount }
        }) {
        val heroScale = if (!television && !remote) minOf(maxWidth.value / 1440f, maxHeight.value / 900f)
            else minOf(unit, viewportHeight.value / if (television) 900f else 1000f)
        val thumbnailsHeight = (160 * heroScale).dp
        HomeBackground(backdrop, Modifier.fillMaxSize())
        val railSpace = LocalRailSpace.current
        Box(Modifier.fillMaxSize().testTag("tv-hero-background-action").semantics { contentDescription = "查看${movie.name}详情" }
            .focusProperties { canFocus = !remote }
            .clickable(role = Role.Button) { onMovie(movie) })
        // Anchor to the viewport. A missing badge or a shorter synopsis must not move other rows.
        Box(Modifier.fillMaxHeight()
            .padding(start = railSpace + (48 * heroScale).dp)
            .fillMaxWidth(if (!remote && maxWidth < maxHeight * 1.55f) .78f else .63f)) {
            fun at(y: Float) = Modifier.offset(y = viewportHeight * (y / 900f))
            if (movie.cardBadge.isNotBlank()) StudioBadge(movie.cardBadge, at(174f),
                orange = true, fontSize = (18 * heroScale).toInt().coerceAtLeast(10))
            val titleSize = if (movie.name.length > 15) 50 else 62
            Text(movie.name, at(230f).testTag("wide-hero-title").paddingFromBaseline(top = (68 * heroScale).dp),
                fontSize = (titleSize * heroScale).sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOf(movie.year, movie.area, movie.category).filter(String::isNotBlank)
            Row(at(320f), horizontalArrangement = Arrangement.spacedBy((16 * heroScale).dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (movie.score.isNotBlank()) Text("${movie.score}分", color = StudioColors.Gold, fontSize = (26 * heroScale).sp, fontWeight = FontWeight.Bold)
                meta.forEach { value -> Text(value, color = Color.White.copy(alpha = .8f),
                    fontSize = (24 * heroScale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            val summary = movie.description.ifBlank { movie.subTitle }
            if (summary.isNotBlank()) Text(summary,
                at(368f).fillMaxWidth().height((84 * heroScale).dp).padding(bottom = (16 * heroScale).dp).testTag("tv-hero-synopsis"), color = Muted, fontSize = (24 * heroScale).sp,
                lineHeight = (34 * heroScale).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (movie.director.isNotBlank() || movie.actor.isNotBlank()) Text(
                listOf(movie.director.takeIf(String::isNotBlank)?.let { "导演：$it" }.orEmpty(), movie.actor.takeIf(String::isNotBlank)?.let { "主演：$it" }.orEmpty())
                    .filter(String::isNotBlank).joinToString("  ·  "), at(454f).height((46 * heroScale).dp).padding(bottom = (20 * heroScale).dp),
                color = Color.White.copy(alpha = .74f), fontSize = (22 * heroScale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(at(536f).onPreviewKeyEvent { event ->
                if (remote && event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) { onTop(); true } else false
            }, horizontalArrangement = Arrangement.spacedBy((20 * heroScale).dp)) {
                HeroActions(movie, movie.id in savedIds, onPlay, onFavorite, heroScale, onFocus = { onFocused() })
            }
        }
        val density = LocalDensity.current
        val cardWidth = thumbnailsHeight * 16 / 9
        val gap = (20 * heroScale).dp
        val horizontalPadding = (32 * heroScale).dp
        val verticalPadding = (16 * heroScale).dp
        val stridePx = with(density) { (cardWidth + gap).toPx() }
        val cardPx = with(density) { cardWidth.toPx() }
        val paddingPx = with(density) { horizontalPadding.toPx() }
        val frameIndex by animateFloatAsState(focusedIndex.toFloat(), tween(220, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "heroFocusPosition")
        var focusScroll by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        val controlledBringIntoView = remember { object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
        } }
        val defaultBringIntoView = LocalBringIntoViewSpec.current
        Box(Modifier.align(Alignment.BottomCenter).padding(start = railSpace).fillMaxWidth().height(thumbnailsHeight + (40 * heroScale).dp).clipToBounds()) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides if (remote) controlledBringIntoView else defaultBringIntoView) {
        LazyRow(Modifier.fillMaxSize()
            .testTag("tv-hero-thumbnails").onFocusChanged { focused = it.hasFocus }.onPreviewKeyEvent { event ->
                val step = when (event.key) { Key.DirectionRight -> 1; Key.DirectionLeft -> -1; else -> 0 }
                val next = focusedIndex + step
                if (event.type == KeyEventType.KeyDown && step != 0 && next in rail.indices) {
                    focusedIndex = next; selectedIndex = next
                    focusScroll?.cancel()
                    focusScroll = scope.launch {
                        val center = ((railState.layoutInfo.viewportSize.width - cardPx) / 2).roundToInt()
                        if (railState.layoutInfo.visibleItemsInfo.none { it.index == next }) {
                            railState.scrollToItem(next, -center)
                            withFrameNanos { }
                        }
                        requesters[next].requestFocus()
                        val scroll = railState.firstVisibleItemIndex * stridePx + railState.firstVisibleItemScrollOffset
                        val delta = paddingPx + next * stridePx - scroll - center
                        if ((step > 0 && delta > 0) || (step < 0 && delta < 0 && scroll > 0))
                            railState.animateScrollBy(delta, tween(220, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                    }
                    true
                } else false
            }.focusGroup(), state = railState,
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = verticalPadding),
            horizontalArrangement = Arrangement.spacedBy(gap)) {
            itemsIndexed(rail, key = { _, card -> card.id }) { index, card ->
                Box(Modifier.then(rememberPageFocus("hero:" + card.id)).width(cardWidth).height(thumbnailsHeight)
                    .then(if (index == 0) Modifier.onGloballyPositioned { firstMeasured = it.isAttached } else Modifier)
                    .focusRequester(requesters[index])
                    .then(if (index == selectedIndex && preferred != null) Modifier.focusRequester(preferred) else Modifier)
                    .onFocusChanged {
                        if (it.isFocused) { onFocused(); focusedIndex = index; selectedIndex = index }
                    }
                    .clip(RoundedCornerShape((12 * heroScale).dp)).border(if (index == selectedIndex) 1.5.dp else .5.dp,
                        if (index == selectedIndex) Mint else Color.White.copy(alpha = .2f), RoundedCornerShape((12 * heroScale).dp))
                    .clickable(role = Role.Button) { onMovie(card) }) {
                    // The adjacent title already identifies this button to accessibility services.
                    StudioPoster(card, Modifier.fillMaxSize().clearAndSetSemantics {}, true, PosterSize.WIDE_CARD)
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .8f)))))
                    Text(card.name, Modifier.align(Alignment.BottomStart).padding((12 * heroScale).dp), color = Color.White,
                        fontSize = (22 * heroScale).sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        }
        if (remote && focused) Box(Modifier.graphicsLayer {
            val scroll = railState.firstVisibleItemIndex * stridePx + railState.firstVisibleItemScrollOffset
            translationX = paddingPx + frameIndex * stridePx - scroll
            translationY = verticalPadding.toPx()
        }.size(cardWidth, thumbnailsHeight).border(3.dp, Color.White, RoundedCornerShape((12 * heroScale).dp))
            .testTag("tv-hero-focus-frame"))
        }
    }
}

internal data class HomeBackdrop(val movie: Movie, val onResult: (Boolean) -> Unit)

@Composable
internal fun HomeBackground(backdrop: HomeBackdrop, modifier: Modifier = Modifier) {
    Box(modifier.testTag("home-full-background")) {
        val remote = LocalTvMode.current || LocalRemoteControls.current
        if (remote) {
            // Keep the current painter until the replacement resolves. The pending
            // image still loads, but never composites a second full-screen layer.
            var visible by remember { mutableStateOf(backdrop.movie) }
            var pending by remember(backdrop.movie) { mutableStateOf(false) }
            LaunchedEffect(backdrop.movie) {
                if (visible != backdrop.movie) {
                    kotlinx.coroutines.delay(120)
                    pending = true
                }
            }
            val layers = if (pending && visible != backdrop.movie) listOf(visible, backdrop.movie) else listOf(visible)
            for (movie in layers) key(movie) {
                StudioPoster(movie, Modifier.fillMaxSize().clearAndSetSemantics {}.drawWithContent {
                    if (movie == visible) drawContent()
                }, true, PosterSize.BACKDROP, onResult = { success ->
                    if (movie == backdrop.movie) {
                        visible = movie
                        backdrop.onResult(success)
                    }
                })
            }
        } else Crossfade(backdrop.movie, Modifier.fillMaxSize(), animationSpec = tween(280), label = "homeBackground") { movie ->
            StudioPoster(movie, Modifier.fillMaxSize(), true, PosterSize.BACKDROP,
                onResult = { if (movie.id == backdrop.movie.id) { backdrop.onResult(it) } })
        }
        Box(Modifier.fillMaxSize().tvGradient {
            drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .72f), Color.Black.copy(alpha = .22f), Color.Transparent)))
            drawRect(Brush.verticalGradient(0f to StudioColors.Television.copy(alpha = .8f),
                .25f to Color.Transparent, .65f to Color.Transparent, 1f to StudioColors.Television))
            drawRect(Brush.horizontalGradient(
                0f to Color(0xc8080c16), .17f to Color(0x99080c16), .48f to Color(0x79080c16), .85f to Color.Transparent))
        })
    }
}
