package com.watchtv.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.watchtv.AppState
import com.watchtv.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class V3InteractionTest {
    @get:Rule val compose = createComposeRule()
    private val movies = (0..14).map { Movie("$it", "样例$it") }

    @Test fun slowDetailShowsCardBeforePlaybackOnPhone() = slowDetail(false)
    @Test fun slowDetailShowsCardBeforePlaybackOnTv() = slowDetail(true)

    private fun slowDetail(wide: Boolean) {
        val card = movies.first().copy(description = "首屏已有简介")
        val previews = DetailPreviews()
        var info by mutableStateOf(previews.preview(card, null))
        compose.setContent { WatchTheme {
            CompositionLocalProvider(LocalWideMode provides wide, LocalTvMode provides wide, LocalStudioScale provides .5f) {
                Box(if (wide) Modifier.requiredSize(960.dp, 540.dp) else Modifier.requiredSize(393.dp, 774.dp)) {
                    StudioDetailContent(AppState(detail = info, busy = info.url.isBlank()), {}, {}, {}, { _, _, _ -> })
                }
            }
        } }
        compose.onNodeWithTag("detail-loading").assertExists()
        compose.onNodeWithTag("inline-player-controls").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText(card.description).assertExists()
        compose.onNodeWithTag("detail-loading").assertExists()
        compose.onNodeWithTag("detail-preview-surface").assertDoesNotExist()
        compose.onNodeWithText("选集 (0 集)").assertDoesNotExist()
        val ready = PlayInfo(card, listOf(PlayLine("a", "线路甲", listOf(Episode("正片", "private")))), "a", 0, "private")
        previews.remember(ready)
        val cached = previews.preview(movies.first(), null)
        assertEquals("", cached.url)
        assertEquals("", cached.lines.single().episodes.single().url)
        compose.runOnIdle { info = cached }
        compose.onNodeWithText("选集 (1 集)").assertExists()
        compose.onNodeWithText(card.description).assertExists()
        compose.runOnIdle { info = ready }
        compose.onNodeWithTag("detail-loading").assertDoesNotExist()
        compose.onNodeWithTag("detail-preview-surface").assertExists()
        previews.clear()
        assertTrue(previews.preview(card, null).lines.isEmpty())
    }

    @Test fun autoplayDoesNotFlashPlayButtonDuringPlayerHandoff() {
        var state by mutableStateOf(AppState(detail = PlayInfo(movies.first(), emptyList(), "", 0, "url"),
            detailPlaybackRequested = true, detailAutoPlay = true))
        compose.setContent { WatchTheme { StudioDetailContent(state, {}, {}, {}, { _, _, _ -> }) } }
        compose.onNodeWithTag("detail-loading").assertExists()
        compose.onNodeWithTag("inline-player-controls").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(detailAutoPlay = false, detailPlaybackRequested = false) }
        compose.onNodeWithTag("detail-loading").assertDoesNotExist()
        compose.onNodeWithTag("inline-player-controls").assertExists()
    }

    @Test fun phoneFiltersStayVisibleWithoutRedundantSummary() {
        val state = AppState(category = "1", categories = listOf(Category("1", "电影")),
            filters = mapOf("year" to "2026"), page = MoviePage(movies,
                filters = mapOf("year" to listOf(FilterOption("2026年", "2026")))))
        compose.setContent { WatchTheme {
            Box(Modifier.requiredSize(360.dp, 680.dp)) {
                StudioLibraryContent(state, {}, { _, _ -> }, {}, {}, {})
            }
        } }
        compose.onNodeWithTag("filter-summary").assertDoesNotExist()
        compose.onNodeWithText("收起筛选").assertDoesNotExist()
        compose.onNodeWithText("年代").assertIsDisplayed()
        compose.onNodeWithText("2026年").assertIsSelected()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun tvLongEpisodeGridHasNoRangeShortcutsAndStillPlaysLaterEpisodes() {
        val line = PlayLine("stream", "线路", (1..120).map { Episode("第${it}集", "file:///offline") })
        val info = PlayInfo(movies[0], listOf(line), line.id, 0, "file:///offline")
        var picked = -1
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    StudioDetailContent(AppState(detail = info), {}, {}, {}, { _, i, _ -> picked = i })
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("91–120").assertDoesNotExist()
        compose.onNodeWithText("1–30").assertDoesNotExist()
        compose.onNodeWithTag("tv-detail-episodes").performScrollToNode(hasText("91"))
        compose.onNodeWithText("91").assertIsDisplayed()
        compose.runOnIdle { assertEquals(-1, picked) }
        compose.onNodeWithText("91").performClick()
        compose.runOnIdle { assertEquals(90, picked) }
    }
    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun televisionLibraryReturnsToFiltersWithoutLosingTheColumn() {
        val state = AppState(category = "1", categories = listOf(Category("1", "电影")), autoLoad = false,
            page = MoviePage(movies, filters = mapOf("year" to listOf(FilterOption("2026年", "2026")))))
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    StudioLibraryContent(state, {}, { _, _ -> }, {}, {}, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("2026年").assertIsDisplayed()
        compose.onNodeWithText("样例2").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown) }
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("样例7").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(isFocused()).assert(hasText("样例12"))
        compose.onNodeWithText("样例12").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("样例7").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("样例2").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("2026年").assertIsDisplayed()
        compose.onNode(isFocused() and hasClickAction()).assertExists()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun tvLibraryCrossesBothIncompleteTwentyFourCardPageBoundaries() {
        lateinit var input: InputModeManager
        fun page(number: Int) = MoviePage((0 until number * 24).map { Movie("k$it", "编号$it") },
            current = number, pageCount = 3, filters = mapOf("sort" to listOf(FilterOption("评分","score"))))
        var data by mutableStateOf(AppState(screen = com.watchtv.Screen.LIBRARY, category = "film", page = page(1)))
        var requests = 0
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 480.dp)) {
                    TvShell(data, {}, {}) {
                        StudioLibraryContent(data, {}, { _, _ -> }, {}, { requests++; data = data.copy(busy = true) }, {})
                    }
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("默认").assertIsSelected()
        compose.onNodeWithText("评分").assertIsNotSelected()
        fun card(index: Int) = compose.onNodeWithText("编号$index")
        card(4).performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        for (i in 4..19 step 5) card(i).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        card(19).assertIsFocused()
        compose.runOnIdle { assertEquals(1, requests); data = data.copy(busy = false, page = page(2)) }
        card(24).assertIsFocused().assertIsDisplayed()
        for (i in 24..44 step 5) card(i).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        card(44).assertIsFocused()
        compose.runOnIdle { assertEquals(2, requests); data = data.copy(busy = false, page = page(3)) }
        card(49).assertIsFocused().assertIsDisplayed()
        card(49).performKeyInput { repeat(6) { pressKey(Key.DirectionUp) } }
        card(19).assertIsFocused().assertIsDisplayed()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun projectorLibraryFromSortThroughSlowPages() {
        lateinit var input: InputModeManager
        var count by mutableStateOf(24)
        var requested by mutableStateOf(false)
        compose.setContent {
            input = LocalInputModeManager.current
            val page = MoviePage(List(count) { Movie("p$it", "投影$it") }, current = count / 24, pageCount = 4,
                filters = mapOf("year" to listOf(FilterOption("今年","2026")), "sort" to listOf(FilterOption("最近更新","update_stamp"),FilterOption("评分","score"))))
            val state = AppState(screen = com.watchtv.Screen.LIBRARY, categories = listOf(Category("1","电影")), category = "1", page = page, busy = requested)
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp,540.dp)) {
                    TvShell(state, {}, {}) { StudioLibraryContent(state, {}, {_,_->}, {}, { requested = true }, {}) }
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("默认").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown) }
        for (row in 0..16) {
            val index = row * 5
            if (index >= count) compose.runOnIdle { assertTrue(requested); count += 24; requested = false }
            val card = compose.onNodeWithText("投影$index")
            card.assertIsFocused().assertIsDisplayed().performKeyInput { pressKey(Key.DirectionDown) }
        }
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun compactLiveCrossesPartialRowsAndOpensSelectedChannel() {
        lateinit var input: InputModeManager
        var selected = ""
        val stations = List(10) { ChannelPresentation("频道$it",if (it < 5) "第一组" else "第二组") }
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true,LocalCompactHome provides true,
                LocalWideMode provides true,LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp,540.dp)) {
                    StudioLiveContent(LiveCatalog(stations)) { selected = it.name }
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("tv-live-channels").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionDown); pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("频道6",selected) }
        compose.onNodeWithContentDescription("频道6").performKeyInput { pressKey(Key.DirectionLeft); pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("第二组").assertIsFocused()
    }

    @Test fun compactGuideHoldsProgrammeWhileClockAndScheduleChange() {
        lateinit var input: InputModeManager
        val now = EpgXml.time("20261128123000 +0800")!!
        var clock by mutableStateOf(now)
        var rows by mutableStateOf(List(20) { EpgProgramme(now+(it-4)*60000,now+(it-3)*60000,"节目$it") })
        var showing by mutableStateOf(false)
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true,LocalCompactHome provides true,
                LocalWideMode provides true,LocalLiveGuide provides LiveGuideUiState(nowMs = clock)) {
                if (showing) LiveGuideDialog("测试台",emptyList(),ChannelSchedule(emptyList(),"",rows),"") {}
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); showing = true }
        compose.onNodeWithContentDescription("节目4").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.runOnIdle {
            clock += 120000L
            rows = rows.map { if (it.title == "节目5") it.copy(title = "新标题") else it }
        }
        compose.onNodeWithContentDescription("新标题").assertIsFocused()
    }

    @Test fun compactPlayerGuideButtonDoesNotSwitchChannel() {
        val channel = LiveChannel("a","频道甲","央视","",listOf("file:///unused"))
        var chosen = ""
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true,LocalCompactHome provides true,
                LocalWideMode provides true) {
                Box(Modifier.requiredSize(792.dp,500.dp)) {
                    StudioPlayerChrome(channel.playInfo(), 0, 0, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> },
                        liveChannels = listOf(channel), channelRequests = 1, onChannel = { chosen = it.id })
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithContentDescription("频道甲").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("live-programme-dialog").assertIsDisplayed()
        compose.runOnIdle { assertEquals("", chosen) }
    }

    @Test fun compactTilesRespectGroupBoundariesAndGuideFocus() {
        val data = List(9) { TvTile("$it","台$it",group = if (it < 5) "A" else "B") }
        val grid = TileViewport(TileKind.CHANNEL,3,intArrayOf(0))
        grid.bind(data)
        assertEquals(listOf(0,3,5,8), grid.starts)
        fun move(code: Int) = grid.key(code,true,0)
        move(22); move(22); move(20)
        assertEquals(4, grid.index)
        move(20)
        assertEquals(6, grid.index)
        move(19)
        assertEquals(4, grid.index)
        grid.hasGuide = true
        var opened = -1
        grid.guide = { opened = it }
        move(22); move(23)
        assertEquals(4, opened)
        move(21)
        assertFalse(grid.guideButton)
        grid.bind(data.drop(1))
        assertEquals("4",grid.items[grid.index].id)
        grid.bind(data.take(2))
        assertEquals(1,grid.index)
    }

    @Test fun compactChannelUpdatesProgrammesWithoutResettingSelection() {
        val schedule = ChannelSchedule(emptyList(),"",listOf(
            EpgProgramme(0,100,"早间新闻"),EpgProgramme(100,200,"天气预报")))
        val entry = ChannelPresentation("频道","央视",id = "c",hasGuideSource = true)
        val guide = LiveGuideUiState(schedules = mapOf("c" to schedule))
        val item = entry.tile(guide,50,true)
        assertFalse(item.details!!.isInitialized())
        val first = item.details.value
        assertEquals(.5f,first.progress,.001f)
        assertTrue(first.line.contains("早间新闻"))
        assertTrue(first.next.contains("天气预报"))
        assertTrue(first.badge.contains("正在播放"))
        val second = entry.tile(guide,100,false).details!!.value
        assertTrue(second.line.contains("天气预报"))
        assertEquals("",second.next)
        val list = TileViewport(TileKind.PROGRAMME,1,intArrayOf(0))
        list.bind(List(40) { TvTile("$it","节目$it") })
        list.jump(25)
        list.key(20,true,0)
        list.bind(list.items.map { it.copy(playing = it.id == "28") })
        assertEquals(26,list.index)
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun compactSearchCardsNavigateAndOpen() {
        lateinit var input: InputModeManager
        var chosen = ""
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true,LocalCompactHome provides true,
                LocalWideMode provides true,LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp,540.dp)) {
                    StudioTvSearchContent(AppState(home = Home(banners = movies)),{_,_->},{ chosen = it.id },{},{},{},{})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("tv-search-results").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("5",chosen) }
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun compactHistoryAndFavoritesNavigateAndOpen() {
        lateinit var input: InputModeManager
        var chosen = ""
        var history by mutableStateOf(true)
        val state = AppState(history = movies.map { WatchRecord(it,"line",0,10000,60000) },favorites = movies)
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true,LocalCompactHome provides true,
                LocalWideMode provides true,LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp,540.dp)) {
                    if (history) StudioHistoryContent(state,{ chosen = it.id },{})
                    else StudioProfileContent(state,{ chosen = it.id },{},onRemoveFavorite = {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("history-grid").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("6",chosen); history = false }
        compose.onNodeWithTag("favorites-rail").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { repeat(8) { pressKey(Key.DirectionRight) }; pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("8",chosen) }
        compose.onNodeWithText("编辑").performClick()
        compose.onNodeWithTag("favorites-rail").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithContentDescription("样例9").assertExists()
        compose.onNodeWithText("撤销").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithContentDescription("样例9").assertIsFocused()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun tvLibraryCanvasEntersNearestPosterAndCrossesPageBreaks() {
        lateinit var input: InputModeManager
        var chosen = ""
        var size by mutableIntStateOf(24)
        var loads = 0
        compose.setContent {
            input = LocalInputModeManager.current
            val page = MoviePage(List(size) { Movie("p$it", "影片$it") }, current = size/24, pageCount = 4,
                filters = mapOf("sort" to listOf(FilterOption("最近更新","time"), FilterOption("评分","score")),
                    "language" to listOf(FilterOption("中文","zh"))))
            val state = AppState(screen = com.watchtv.Screen.LIBRARY, categories = listOf(Category("1","电影")), category = "1", page = page)
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalCompactHome provides true,
                LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp,540.dp)) {
                    StudioLibraryContent(state, {}, {_,_->}, { chosen = it.id }, { loads++; size += 24 }, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val start = compose.onNodeWithText("默认")
        compose.onNodeWithContentDescription("影片0").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionUp) }
        start.assertIsFocused()
        start.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown) }
        fun poster(index: Int) = compose.onNodeWithContentDescription("影片$index").assertIsFocused()
        poster(0).performKeyInput { pressKey(Key.DirectionUp) }
        val expand = compose.onNodeWithTag("library-extra-filter")
        expand.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown) }
        poster(4).performKeyInput { pressKey(Key.DirectionUp) }
        expand.assertIsFocused()
        start.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        start.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        poster(0).performKeyInput { repeat(4) { pressKey(Key.DirectionRight) } }
        poster(4).performKeyInput { repeat(4) { pressKey(Key.DirectionDown) } }
        poster(24).performKeyInput { repeat(5) { pressKey(Key.DirectionDown) } }
        poster(49).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("p49",chosen); assertEquals(2,loads) }
    }

    @Test fun tvLibraryFastTraversalKeepsColumnAndNeverLeaksIntoRail() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val state = AppState(screen = com.watchtv.Screen.LIBRARY, autoLoad = false,
            categories = listOf(Category("1", "电影")), category = "1",
            page = MoviePage((0..46).map { Movie("id$it", "影片$it") }))
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        fun card(index: Int) = compose.onNodeWithText("影片$index")
        card(4).performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        card(4).performKeyInput {
            pressKey(Key.DirectionRight)
            repeat(5) { pressKey(Key.DirectionDown) }
        }
        compose.onNode(isFocused()).assert(hasText("影片29"))
        card(29).assertIsFocused().assertIsDisplayed()
        card(29).performKeyInput { repeat(4) { pressKey(Key.DirectionDown) } }
        // No item below the fifth column in the incomplete last row.
        card(44).assertIsFocused().performKeyInput { repeat(3) { pressKey(Key.DirectionLeft) } }
        card(41).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionRight) }
        card(46).assertIsFocused().assertIsDisplayed().performKeyInput { repeat(7) { pressKey(Key.DirectionUp) } }
        card(11).assertIsFocused().assertIsDisplayed().performKeyInput {
            repeat(4) { pressKey(Key.DirectionDown) }
            repeat(2) { pressKey(Key.DirectionUp) }
            pressKey(Key.DirectionRight)
        }
        card(22).assertIsFocused().assertIsDisplayed().performKeyInput {
            pressKey(Key.DirectionLeft)
            repeat(2) { pressKey(Key.DirectionUp) }
        }
        card(11).assertIsFocused().performKeyInput { keyDown(Key.DirectionLeft); advanceEventTime(800); keyUp(Key.DirectionLeft) }
        card(10).assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("片库").assertIsFocused()
    }

    @Test fun televisionPosterFocusScrollKeepsScaledBottomInsideViewport() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 360.dp)) {
                    StudioLibraryContent(AppState(autoLoad = false, page = MoviePage(movies)), {}, { _, _ -> }, {}, {}, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("library-grid").performScrollToIndex(1)
        compose.onNodeWithText("样例4").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown) }
        compose.mainClock.advanceTimeBy(1_000)
        val selected = compose.onNodeWithText("样例9").assertIsFocused().getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("library-grid").getUnclippedBoundsInRoot()
        val bleed = (selected.bottom - selected.top) * ((PosterFocusScale - 1f) / 2f)
        assertTrue("滚动后须为聚焦卡片底部放大预留空间", selected.bottom + bleed <= viewport.bottom)
    }
    @Test fun televisionLibraryReservesSpaceForPosterScaleAtViewportEdges() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    StudioLibraryContent(AppState(autoLoad = false, page = MoviePage(movies)), {}, { _, _ -> }, {}, {}, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val viewport = compose.onNodeWithTag("library-grid").getUnclippedBoundsInRoot()
        val first = compose.onNodeWithText("样例0")
        val firstBounds = first.getUnclippedBoundsInRoot()
        val bleed = (firstBounds.right - firstBounds.left) * ((PosterFocusScale - 1f) / 2f)
        assertTrue(PosterFocusScale > 1f)
        assertTrue(firstBounds.left - bleed >= viewport.left)
        val lastColumn = compose.onNodeWithText("样例4").getUnclippedBoundsInRoot()
        assertTrue(lastColumn.right + bleed <= viewport.right)
        first.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        first.assertIsFocused()
        compose.onNodeWithTag("library-grid").performScrollToIndex(movies.size)
        val bottom = compose.onNodeWithText("样例14").getUnclippedBoundsInRoot()
        val verticalBleed = (bottom.bottom - bottom.top) * ((PosterFocusScale - 1f) / 2f)
        assertTrue(bottom.bottom + verticalBleed <= viewport.bottom)
    }
    @Test fun selectedLibraryFilterHasDifferentPixelsWhenRefocusedAndKeepsSelection() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalPageAnimations provides false, LocalWideMode provides true, LocalTvMode provides true) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    val state = AppState(categories = listOf(Category("selected", "已选中类型"), Category("other", "其他类型")),
                        category = "selected", autoLoad = false, page = MoviePage(movies))
                    StudioLibraryContent(state, {}, { _, _ -> }, {}, {}, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("其他类型").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        val previous = System.getProperty("roborazzi.test.record")
        try {
            System.setProperty("roborazzi.test.record", "true")
            val before = java.io.File("build/outputs/design/tv-selected-unfocused.png").apply { parentFile.mkdirs() }
            val after = java.io.File("build/outputs/design/tv-selected-focused.png")
            compose.onNodeWithText("已选中类型").captureRoboImage(before.path)
            compose.onNodeWithText("已选中类型").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                .assertIsFocused().assertIsSelected().captureRoboImage(after.path)
            val original = android.graphics.BitmapFactory.decodeFile(before.path)
            val focused = android.graphics.BitmapFactory.decodeFile(after.path)
            val y = focused.height / 2
            // The focus rim is a gradient. Compare its actual contrast with the selected fill.
            fun brightness(pixel: Int) = (android.graphics.Color.red(pixel) * 299 +
                android.graphics.Color.green(pixel) * 587 + android.graphics.Color.blue(pixel) * 114) / 1000
            val interior = focused.getPixel(6, y)
            assertTrue((0..2).any { x ->
                val edge = brightness(focused.getPixel(x, y))
                edge >= 210 && edge - brightness(original.getPixel(x, y)) >= 110 &&
                    edge - brightness(interior) >= 100
            })
            assertTrue(android.graphics.Color.blue(interior) > android.graphics.Color.red(interior) + 60)
            assertTrue(kotlin.math.abs(brightness(interior) - brightness(original.getPixel(6, y))) < 35)
            original.recycle(); focused.recycle()
        } finally {
            if (previous == null) System.clearProperty("roborazzi.test.record") else System.setProperty("roborazzi.test.record", previous)
        }
    }
    @Test fun posterStaysPlainWhileLoadingAndFallsBackOnlyAfterFailure() {
        val release = java.util.concurrent.CountDownLatch(1)
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    return okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                }
            }
            server.start()
            compose.mainClock.autoAdvance = false
            try {
                compose.setContent { WatchTheme { Box(Modifier.requiredSize(120.dp, 165.dp)) { PosterImage(server.url("/cover").toString(), "延迟封面") } } }
                compose.mainClock.advanceTimeBy(100)
                compose.onNodeWithTag("poster-skeleton").assertDoesNotExist()
                compose.onNodeWithText("暂无封面").assertDoesNotExist()
                compose.mainClock.advanceTimeBy(400)
                compose.onNodeWithTag("poster-skeleton").assertDoesNotExist()
                compose.onNodeWithText("暂无封面").assertDoesNotExist()
                release.countDown()
                compose.mainClock.autoAdvance = true
                compose.waitUntil(10_000) { compose.onAllNodesWithText("暂无封面").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("poster-skeleton").assertDoesNotExist()
                compose.onNodeWithText("点击重试").assertDoesNotExist()
            } finally { release.countDown(); compose.mainClock.autoAdvance = true }
        }
    }
    @Test fun successfulPosterAppearsWithoutLoadingOrFailureOverlay() {
        val bitmap = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.BLUE)
        }
        val bytes = java.io.ByteArrayOutputStream().use { output ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
            output.toByteArray()
        }
        bitmap.recycle()
        var result: Boolean? = null
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(bytes)))
            server.start()
            compose.setContent { WatchTheme { Box(Modifier.requiredSize(120.dp, 165.dp)) {
                PosterImage(server.url("/success-cover").toString(), "已加载封面", onResult = { result = it })
            } } }
            compose.waitUntil(10_000) {
                compose.waitForIdle()
                result != null
            }
            compose.runOnIdle { assertEquals(true, result) }
            compose.onNodeWithContentDescription("已加载封面").assertIsDisplayed()
            compose.onNodeWithTag("poster-skeleton").assertDoesNotExist()
            compose.onNodeWithText("暂无封面").assertDoesNotExist()
        }
    }
    @Test fun missingPosterHasNoRetryAction() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(120.dp, 165.dp)) { PosterImage("", "空封面") } } }
        compose.onNodeWithText("暂无封面").assertExists()
        compose.onNodeWithText("点击重试").assertDoesNotExist()
    }
    @Test fun failedPosterFallsBackWithoutRetryAction() {
        var failed = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(120.dp, 165.dp)) {
            PosterImage("unsupported://cover", "不可用封面", onResult = { failed = !it })
        } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("暂无封面").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertTrue(failed) }
        compose.onNodeWithText("暂无封面").assertExists()
        compose.onNodeWithText("点击重试").assertDoesNotExist()
    }
    @Test fun extraFiltersExpandInsidePageAndCanCollapse() {
        var selection = ""
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioLibraryContent(AppState(page = MoviePage(filters = mapOf("language" to listOf(FilterOption("英语", "en"))))), {}, { k, v -> selection = "$k=$v" }, {}, {}, {})
        } } }
        compose.onNodeWithText("▼ 展开更多筛选").performClick()
        compose.onNodeWithText("英语").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("language=en", selection) }
        compose.onNodeWithText("▲ 收起更多筛选").performClick()
        compose.onNodeWithText("英语").assertDoesNotExist()
    }
    @Test fun libraryAutomaticallyLoadsOncePerPageAndHonorsDisabledPreference() {
        var state by mutableStateOf(AppState(autoLoad = false, page = MoviePage(movies, current = 1, pageCount = 3)))
        var requests = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioLibraryContent(state, {}, { _, _ -> }, {}, { requests++ }, {})
        } } }
        compose.onNodeWithTag("library-grid").performScrollToIndex(15)
        compose.runOnIdle { assertEquals(0, requests); state = state.copy(autoLoad = true) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, requests) }
        compose.onNodeWithText("加载更多").assertDoesNotExist()
    }
    @Test fun globalAutoLoadAlsoControlsSearchAndEverySearchTabShowsCount() {
        var state by mutableStateOf(AppState(keyword = "测试", autoLoad = false, page = MoviePage(
            movies = listOf(movies[0].copy(category = "电影"), movies[1].copy(category = "电影"), movies[2].copy(category = "电视剧")), pageCount = 2, total = 3)))
        var more = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioSearchContent(state, { _, _ -> }, {}, {}, {}, {}, { more++ })
        } } }
        compose.onNodeWithText("筛选").assertDoesNotExist()
        compose.onNodeWithText("全部 (3)").assertExists()
        compose.onNodeWithText("电影 (2)").assertExists()
        compose.onNodeWithText("电视剧 (1)").assertExists()
        compose.runOnIdle { assertEquals(0, more); state = state.copy(autoLoad = true) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, more) }
        compose.onNodeWithText("加载更多").assertDoesNotExist()
    }
    @Test fun globalAutoLoadAlsoControlsTelevisionLibrary() {
        var state by mutableStateOf(AppState(autoLoad = false, page = MoviePage(movies = movies, pageCount = 2)))
        var more = 0
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioLibraryContent(state, {}, { _, _ -> }, {}, { more++ }, {}) }
        } } }
        compose.onNodeWithTag("library-grid").performScrollToIndex(14)
        compose.runOnIdle { assertEquals(0, more); state = state.copy(autoLoad = true) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, more) }
    }

    @Test fun seekPreviewSettingIsOffByDefaultAndUpdatesPlayerPreferences() {
        var preferences by mutableStateOf(com.watchtv.data.PlayerPreferences())
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioSettingsContent(AppState(playerPreferences = preferences), {}, {},
                updatePreferences = { update -> preferences = update(preferences) })
        } } }
        val setting = compose.onNodeWithText("进度画面预览")
        setting.performScrollTo().assertIsOff().performClick()
        setting.assertIsOn()
        compose.runOnIdle { assertTrue(preferences.seekPreviewEnabled) }
        compose.onNodeWithText("拖动进度条时预览画面").assertIsDisplayed()
    }

    @Test fun settingsOnlyContainsSourceAndGlobalPreferences() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioSettingsContent(AppState(), {}, {})
        } } }
        compose.onNodeWithText("全局滚动自动加载").assertDoesNotExist()
        compose.onNodeWithText("关于应用").assertDoesNotExist()
        compose.onNodeWithText("清理封面缓存").assertDoesNotExist()
        compose.onNodeWithText("清除当前站点观看历史").assertDoesNotExist()
    }
    @Test fun sourceFormsHaveOnlyOneInputAndNoHistoryOrExtraActions() {
        var saved = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            SourceAddressForm("https://source.example/list.m3u", {}, false, { saved++ })
        } } }
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        compose.onNodeWithText("订阅名称").assertDoesNotExist()
        compose.onNodeWithText("历史软件源").assertDoesNotExist()
        compose.onNodeWithText("添加直播源").assertDoesNotExist()
        compose.onNodeWithText("观看直播").assertDoesNotExist()
        compose.onNodeWithText("检查订阅").performClick()
        compose.runOnIdle { assertEquals(1, saved) }
    }
    @Test fun detailStartsInlineAndOnlyFullscreenControlRequestsFullscreen() {
        var inline = 0
        var fullscreen = 0
        val info = PlayInfo(movies[0], listOf(PlayLine("a", "线路一", listOf(Episode("01", "fixture://offline")))), "a", 0, "fixture://offline")
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioDetailContent(AppState(detail = info), {}, { inline++ }, {}, { _, _, _ -> }, { fullscreen++ }, null)
        } } }
        compose.onNodeWithContentDescription("播放").performClick()
        compose.runOnIdle { assertEquals(1, inline); assertEquals(0, fullscreen) }
        compose.onNodeWithContentDescription("全屏").performClick()
        compose.runOnIdle { assertEquals(1, fullscreen) }
        compose.onNodeWithText("‹ 返回").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").assertExists()
    }
    @Test fun carouselSwipesLoopInBothDirections() {
        var played = ""
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(banners = movies.take(4))), false, {}, {}, {}, { played = it.id }, {}, {})
        } } }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("home-carousel").performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * .3f, centerY), androidx.compose.ui.geometry.Offset(width * .8f, centerY), 350) }
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("▶ 立即播放").performClick()
        compose.runOnIdle { assertEquals("3", played) }
        compose.onNodeWithTag("home-carousel").performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * .8f, centerY), androidx.compose.ui.geometry.Offset(width * .3f, centerY), 350) }
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("▶ 立即播放").performClick()
        compose.runOnIdle { assertEquals("0", played) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun carouselAutomaticTransitionFinishesInsteadOfCancellingItself() {
        var played = ""
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(banners = movies.take(4))), false, {}, {}, {}, { played = it.id }, {}, {})
        } } }
        compose.mainClock.advanceTimeBy(100)
        compose.mainClock.advanceTimeBy(4_600)
        compose.onNodeWithText("▶ 立即播放").performClick()
        compose.runOnIdle { assertEquals("1", played) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun carouselMetadataUpdateKeepsEarlierImageCompletionCallbackValid() {
        var entries by mutableStateOf(movies.take(3))
        var selected by mutableIntStateOf(0)
        lateinit var completed: MutableMap<String, Boolean>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            completed = rememberHeroAutoAdvance(entries, true, { selected }, { false }, 1_000) { selected = (it + 1) % entries.size }
            androidx.compose.material3.Text("轮播$selected")
        }
        compose.mainClock.advanceTimeBy(32)
        val originalCallback = completed
        compose.runOnIdle { entries = entries.map { it.copy(description = "已更新简介") } }
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle { originalCallback["0"] = true }
        compose.mainClock.advanceTimeBy(1_100)
        compose.runOnIdle { assertEquals(1, selected) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun carouselCannotWaitForeverForMissingImageCompletion() {
        var selected by mutableIntStateOf(0)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            rememberHeroAutoAdvance(movies.take(3), true, { selected }, { false }, 1_000) { selected = (it + 1) % 3 }
            androidx.compose.material3.Text("轮播$selected")
        }
        compose.mainClock.advanceTimeBy(2_200)
        compose.runOnIdle { assertEquals(1, selected) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun tvHeroActionUpReturnsScrolledHomeToTheTop() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    HomeFeed(AppState(home = Home(banners = movies.take(1), shelves = listOf(Shelf("精选", movies.take(5))))), true, {}, {}, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("home-feed").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 150f) }
        compose.onNodeWithText("▶ 立即播放").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        val viewport = compose.onNodeWithTag("home-feed").getUnclippedBoundsInRoot()
        assertTrue(compose.onNodeWithTag("tv-integrated-hero").getUnclippedBoundsInRoot().top < viewport.top)
        compose.onNodeWithText("▶ 立即播放").performKeyInput { pressKey(Key.DirectionUp) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals(viewport.top, compose.onNodeWithTag("tv-integrated-hero").getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("▶ 立即播放").assertIsFocused()
    }
    @Test fun tvHomeAutomaticallyRotatesWhenCarouselDoesNotHaveFocus() {
        var played = ""
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                StudioHomeContent(AppState(home = Home(banners = movies.take(3))), true, {}, {}, {}, { played = it.id }, {}, {})
            }
        } } }
        compose.mainClock.advanceTimeBy(6_600)
        compose.onNodeWithText("▶ 立即播放").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertEquals("1", played) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun primaryNavigationStaysSingleAndStationaryDuringTabChanges() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), startOnCreate = false)
        val holder = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        model.navigate(com.watchtv.Screen.MINE)
        compose.mainClock.autoAdvance = false
        compose.setContent { val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) { WatchApp(state, model, false) } }
        }
        compose.mainClock.advanceTimeBy(100)
        val before = compose.onNodeWithTag("primary-navigation").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { model.navigate(com.watchtv.Screen.HOME) }
        compose.mainClock.advanceTimeBy(64)
        compose.onAllNodesWithTag("primary-navigation").assertCountEquals(1)
        assertEquals(before, compose.onNodeWithTag("primary-navigation").fetchSemanticsNode().boundsInRoot)
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { holder.clear() }
        compose.mainClock.autoAdvance = true
    }
    @Test fun tvMenuFocusDoesNotReselectCurrentPageAndCancelsTransientTargets() {
        lateinit var input: InputModeManager
        var state by mutableStateOf(AppState(screen = com.watchtv.Screen.HOME))
        val destinations = mutableListOf<com.watchtv.Screen>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    TvShell(state, { destinations += it; state = state.copy(screen = it) }, {}) { FocusButton("内容区") {} }
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithText("首页").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.runOnIdle { assertTrue(destinations.isEmpty()) }
        compose.onNodeWithText("片库").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("首页").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle { assertTrue(destinations.isEmpty()) }
        compose.onNodeWithText("片库").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle { assertTrue(destinations.isEmpty()) }
        compose.onNodeWithText("片库").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle { assertEquals(listOf(com.watchtv.Screen.LIBRARY), destinations) }
        compose.mainClock.autoAdvance = true
    }
    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun rightFromTvRailRestoresTheLastFocusedLibraryCard() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        lateinit var input: InputModeManager
        val state = AppState(screen = com.watchtv.Screen.LIBRARY, autoLoad = false, page = MoviePage(movies))
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("library-grid").performScrollToIndex(6)
        val card = compose.onNodeWithText("样例10")
        card.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        card.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("样例11").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        card.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("片库").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        card.assertIsFocused()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun compactTvReturnsToHomeShelfAfterDetail() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        var state by mutableStateOf(AppState(screen = com.watchtv.Screen.HOME, autoLoad = false,
            home = Home(banners = movies.take(1), shelves = listOf(
                Shelf("第一排", movies.drop(1).take(5)), Shelf("第二排", movies.drop(6).take(5))))))
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalLimitedRendering provides true) {
                WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithContentDescription("样例0").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionDown); pressKey(Key.DirectionRight) }
        compose.onNodeWithContentDescription("样例7").assertIsFocused()
        compose.runOnIdle { state = state.copy(screen = com.watchtv.Screen.DETAIL,
            detail = PlayInfo(movies[7], emptyList(),"",0,""), busy = true) }
        compose.runOnIdle { state = state.copy(screen = com.watchtv.Screen.HOME,
            busy = false, restoringNavigation = true, backNavigationId = 1) }
        compose.onNodeWithContentDescription("样例7").assertIsFocused()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun shelfLibraryToHomeDoesNotCorruptRetainedPage() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val home = com.watchtv.Screen.HOME
        val library = com.watchtv.Screen.LIBRARY
        var state by mutableStateOf(AppState(screen = home, autoLoad = false,
            home = Home(banners = movies.take(1), shelves = listOf(Shelf("电影", movies.take(3), "1"))),
            categories = listOf(Category("1","电影"))))
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalLimitedRendering provides true) {
                WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        repeat(3) { visit ->
            compose.runOnIdle { state = state.copy(screen = library, category = "1",
                pageEntries = state.pageEntries + ("LIBRARY" to visit + 1),
                libraryShelfEntry = visit + 1, page = MoviePage(movies)) }
            compose.onNodeWithContentDescription("样例0").assertIsFocused().performKeyInput {
                pressKey(Key.DirectionLeft); pressKey(Key.DirectionUp)
            }
            compose.onNodeWithText("首页").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { state = state.copy(screen = home, page = MoviePage(),
                pageEntries = state.pageEntries + ("HOME" to visit + 1)) }
            compose.onNodeWithTag("library-grid").assertDoesNotExist()
            compose.onNodeWithContentDescription("样例0").assertExists()
        }
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun shelfEntryAndDetailReturnRestoreLibraryPoster() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val library = com.watchtv.Screen.LIBRARY
        var state by mutableStateOf(AppState(screen = com.watchtv.Screen.HOME, autoLoad = false,
            home = Home(banners = movies.take(1)), categories = listOf(Category("1","电影"))))
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalLimitedRendering provides true) {
                WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.runOnIdle { state = state.copy(screen = library, pageEntries = mapOf("LIBRARY" to 1),
            libraryShelfEntry = 1, category = "1", busy = true) }
        compose.runOnIdle { state = state.copy(page = MoviePage(movies), busy = false) }
        compose.onNodeWithContentDescription("样例0").assertIsFocused().performKeyInput {
            pressKey(Key.DirectionDown); pressKey(Key.DirectionDown); pressKey(Key.DirectionRight)
        }
        val selected = compose.onNodeWithContentDescription("样例11")
        selected.assertIsFocused()
        compose.runOnIdle { state = state.copy(screen = com.watchtv.Screen.DETAIL,
            detail = PlayInfo(movies[11], emptyList(),"",0,""), busy = true) }
        compose.onNodeWithTag("library-grid").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(screen = library, busy = false, restoringNavigation = true, backNavigationId = 1) }
        compose.onNodeWithContentDescription("样例11").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithContentDescription("样例6").assertIsFocused()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun compactTvKeepsHomeDeckButStartsAtTopAfterLibraryVisits() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val home = com.watchtv.Screen.HOME
        val library = com.watchtv.Screen.LIBRARY
        var state by mutableStateOf(AppState(screen = home, autoLoad = false,
            home = Home(banners = movies.take(1), shelves = listOf(
                Shelf("第一排", movies.drop(1).take(5)), Shelf("第二排", movies.drop(6).take(5)))),
            page = MoviePage(movies)))
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalLimitedRendering provides true) {
                WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val hero = compose.onNodeWithContentDescription("样例0")
        hero.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        hero.performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionDown); pressKey(Key.DirectionLeft) }
        val shelf = compose.onNodeWithContentDescription("样例6")
        val original = shelf.fetchSemanticsNode().id
        repeat(2) { visit ->
            compose.runOnIdle { state = state.copy(screen = library, pageEntries = state.pageEntries + ("LIBRARY" to (visit + 1))) }
            compose.onNodeWithTag("library-grid").assertExists()
            shelf.assertDoesNotExist()
            compose.runOnIdle { state = state.copy(screen = home, pageEntries = state.pageEntries + ("HOME" to (visit + 1))) }
            assertEquals(original, hero.fetchSemanticsNode().id)
            hero.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            hero.performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionDown); pressKey(Key.DirectionLeft) }
            shelf.assertExists()
        }
        compose.runOnIdle { state = state.copy(pageTopRequests = mapOf("HOME" to 1)) }
        hero.assertExists()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun compactTvRailRestoresTheLastFocusedHomeShelfCard() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        lateinit var input: InputModeManager
        val state = AppState(screen = com.watchtv.Screen.HOME, home = Home(banners = movies.take(1),
            shelves = listOf(Shelf("第一排", movies.drop(1).take(5)), Shelf("第二排", movies.drop(6).take(5)))))
        compose.setContent {
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalLimitedRendering provides true) {
                WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val hero = compose.onNodeWithContentDescription("样例0")
        hero.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        hero.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionDown) }
        val card = compose.onNodeWithContentDescription("样例6")
        card.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("首页").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        card.assertIsFocused()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun rightFromTvRailRestoresTheLastFocusedHomeShelfCard() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        lateinit var input: InputModeManager
        val state = AppState(screen = com.watchtv.Screen.HOME, home = Home(banners = movies.take(1),
            shelves = listOf(Shelf("第一排", movies.drop(1).take(5)), Shelf("第二排", movies.drop(6).take(5)))))
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("home-feed").performScrollToIndex(2)
        val card = compose.onNodeWithText("样例6")
        card.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        card.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("首页").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        card.assertIsFocused()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun wideGridStartsAtTopAfterSwitchingAwayAndBack() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val many = (0..149).map { Movie("many-$it", "大量$it") }
        @Suppress("UNCHECKED_CAST")
        val flow = model.javaClass.getDeclaredField("mutable").apply { isAccessible = true }
            .get(model) as kotlinx.coroutines.flow.MutableStateFlow<AppState>
        flow.value = AppState(screen = com.watchtv.Screen.LIBRARY, autoLoad = false, category = "1",
            home = Home(banners = movies.take(3)), page = MoviePage(many), pageEntries = mapOf("LIBRARY" to 1))
        compose.setContent { WatchTheme {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(model.state.collectAsState().value, model, true) }
        } }
        compose.onNodeWithTag("library-grid").performScrollToIndex(90)
        compose.onNodeWithText("大量90").assertExists()
        fun switchTo(destination: com.watchtv.Screen) = compose.runOnIdle {
            model.navigate(destination)
        }
        switchTo(com.watchtv.Screen.HOME)
        compose.onNodeWithTag("library-grid").assertDoesNotExist()
        compose.onNodeWithTag("home-feed").assertExists()
        listOf(com.watchtv.Screen.LIVE, com.watchtv.Screen.MINE, com.watchtv.Screen.HISTORY, com.watchtv.Screen.SEARCH).forEach { destination ->
            switchTo(destination)
            compose.onNodeWithTag("library-grid").assertDoesNotExist()
            compose.onNodeWithTag("home-feed").assertDoesNotExist()
        }
        switchTo(com.watchtv.Screen.HISTORY)
        compose.onNodeWithTag("history-grid").assertExists()
        compose.onNodeWithTag("tv-search-stage").assertDoesNotExist()
        switchTo(com.watchtv.Screen.LIBRARY)
        compose.onNodeWithTag("home-feed").assertDoesNotExist()
        compose.onNodeWithText("大量0").assertIsDisplayed()
        compose.onNodeWithText("大量90").assertDoesNotExist()
    }
    @Test fun retainedHiddenHomePausesCarouselUntilItIsVisibleAgain() {
        var active by mutableStateOf(true)
        var selected by mutableIntStateOf(0)
        lateinit var loaded: MutableMap<String, Boolean>
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalPageActive provides active) {
            loaded = rememberHeroAutoAdvance(movies.take(3), true, { selected }, { false }, 1_000) { selected = (it + 1) % 3 }
            androidx.compose.material3.Text("轮播$selected")
        } } }
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle { movies.take(3).forEach { loaded[it.id] = true }; active = false }
        compose.mainClock.advanceTimeBy(5_000)
        compose.runOnIdle { assertEquals(0, selected); active = true }
        compose.mainClock.advanceTimeBy(32)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_100)
        compose.runOnIdle { assertEquals(1, selected) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun browserApprovalSurvivesPauseWithoutReplacingTicket() {
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry.createUnsafe(this).apply {
                currentState = androidx.lifecycle.Lifecycle.State.RESUMED
            }
        }
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val store = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":{"id":"original","secret":"private"}}"""))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":{"approved":true}}""")
                .addHeader("Set-Cookie", "ecohub_auth_token=viewer; Path=/; HttpOnly"))
            val config = ServerConfig.parse(server.url("/").toString())
            lateinit var state: PairLoginState
            var received: ViewerApi? = null
            compose.mainClock.autoAdvance = false
            compose.setContent {
                CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                    state = rememberPairLogin(model, config) { received = it }
                }
            }
            compose.mainClock.advanceTimeBy(32)
            compose.waitUntil(10000) {
                compose.mainClock.advanceTimeByFrame()
                state.link.isNotEmpty() || state.error.isNotEmpty()
            }
            assertEquals(config.origin + "/cine-login.html#original", state.link)
            compose.runOnIdle { owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.CREATED }
            compose.mainClock.advanceTimeBy(2500)
            assertEquals(1, server.requestCount)
            compose.runOnIdle { owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
            compose.waitUntil(10000) {
                compose.mainClock.advanceTimeByFrame()
                received != null || state.error.isNotEmpty()
            }
            assertEquals(2, server.requestCount)
            assertTrue(requireNotNull(received).session().contains("ecohub_auth_token=viewer"))
            assertEquals("", state.link)
            compose.runOnIdle { store.clear() }
        }
    }

    @Config(qualifiers = "w393dp-h774dp-mdpi")
    @Test fun loginBackThenSettingsKeepsOneSettingsPage() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val holder = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        model.navigate(com.watchtv.Screen.MINE)
        compose.setContent {
            val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) { WatchApp(state, model, false) } }
        }
        compose.runOnIdle { model.showAccount("") }
        compose.onNodeWithTag("primary-navigation").assertDoesNotExist()
        compose.runOnIdle { model.closeAccount() }
        compose.onNodeWithText("应用设置").performClick()
        compose.onNodeWithTag("page-SETTINGS").assertIsDisplayed()
        compose.runOnIdle { holder.clear() }
    }

    @Config(qualifiers = "w393dp-h774dp-mdpi")
    @Test fun secondaryNavigationPushesInAndPopsOutWithoutMovingUnderlyingPage() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), startOnCreate = false)
        val holder = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        model.navigate(com.watchtv.Screen.MINE)
        compose.mainClock.autoAdvance = false
        compose.setContent { val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) { WatchApp(state, model, false) } }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle { model.navigate(com.watchtv.Screen.SETTINGS) }
        compose.mainClock.advanceTimeBy(96)
        assertTrue(compose.onNodeWithTag("page-SETTINGS").fetchSemanticsNode().boundsInRoot.left > 0f)
        assertEquals(0f, compose.onNodeWithTag("page-primary").fetchSemanticsNode().boundsInRoot.left)
        compose.mainClock.advanceTimeBy(400)
        // SETUP now opens the standalone sign-in flow. Test the pop on a secondary page.
        compose.runOnIdle { model.navigate(com.watchtv.Screen.HISTORY) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { model.back() }
        compose.mainClock.advanceTimeBy(96)
        assertTrue(compose.onNodeWithTag("page-HISTORY").fetchSemanticsNode().boundsInRoot.left > 0f)
        assertEquals(0f, compose.onNodeWithTag("page-SETTINGS").fetchSemanticsNode().boundsInRoot.left)
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { model.back() }
        compose.mainClock.advanceTimeBy(400)
        compose.onAllNodesWithTag("primary-navigation").assertCountEquals(1)
        compose.runOnIdle { holder.clear() }
        compose.mainClock.autoAdvance = true
    }
    @Test fun carouselLongDragKeepsFollowingFingerPastOneCard() {
        var played = ""
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(banners = movies.take(4))), false, {}, {}, {}, { played = it.id }, {}, {})
        } } }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("home-carousel").performTouchInput {
            down(androidx.compose.ui.geometry.Offset(width * .95f, centerY))
            moveTo(androidx.compose.ui.geometry.Offset(width * .05f, centerY), 500)
        }
        compose.mainClock.advanceTimeBy(32)
        val viewport = compose.onNodeWithTag("home-carousel").fetchSemanticsNode().boundsInRoot
        val first = compose.onAllNodesWithTag("hero-card:0").fetchSemanticsNodes()
        assertTrue("长拖不能在一张卡片的距离上顶住", first.isEmpty() || first.single().boundsInRoot.right < viewport.left + viewport.width * .25f)
        compose.onNodeWithTag("home-carousel").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_200)
        compose.onNodeWithText("▶ 立即播放").performClick()
        compose.runOnIdle { assertNotEquals("0", played) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun carouselFingerDownImmediatelyInterruptsAutomaticMovement() {
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(banners = movies.take(4))), false, {}, {}, {}, {}, {}, {})
        } } }
        compose.mainClock.advanceTimeBy(4_180)
        compose.onNodeWithTag("home-carousel").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(32)
        val held = compose.onNodeWithTag("hero-card:0").fetchSemanticsNode().boundsInRoot
        compose.mainClock.advanceTimeBy(400)
        assertEquals(held, compose.onNodeWithTag("hero-card:0").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("home-carousel").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(700)
        compose.mainClock.autoAdvance = true
    }
    @Test fun carouselWaitsForFingerReleaseAndRestartsItsFullAutoDelay() {
        var played = ""
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(banners = movies.take(4))), false, {}, {}, {}, { played = it.id }, {}, {})
        } } }
        compose.mainClock.advanceTimeBy(3_600)
        compose.onNodeWithTag("home-carousel").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("▶ 立即播放").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertEquals("0", played) }
        compose.onNodeWithTag("home-carousel").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(32)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(3_500)
        compose.onNodeWithText("▶ 立即播放").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertEquals("0", played) }
        compose.mainClock.advanceTimeBy(1_700)
        compose.onNodeWithText("▶ 立即播放").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertEquals("自动翻页后应进入下一张", "1", played) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun tvRailScrollsToOffscreenCardAndUpdatesHero() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) { HomeFeed(AppState(home = Home(banners = movies.take(10))), true, {}, {}, {}) }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onAllNodesWithText("样例0").onLast().performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        repeat(7) { compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }; compose.waitForIdle() }
        compose.onAllNodesWithText("样例7").assertCountEquals(2).onLast().assertIsFocused().assertIsDisplayed()
    }
    @Test fun secondaryBackAndRepeatedNavigationDoNotCreateReturnLoops() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
        val model = com.watchtv.AppViewModel(app, startOnCreate = false)
        val holder = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        compose.setContent { Box {} }
        compose.runOnIdle {
            model.navigate(com.watchtv.Screen.MINE)
            model.navigate(com.watchtv.Screen.SETTINGS)
            model.navigate(com.watchtv.Screen.SETTINGS)
            model.navigate(com.watchtv.Screen.SETUP)
            model.back()
            assertEquals(com.watchtv.Screen.SETTINGS, model.state.value.screen)
            model.navigate(com.watchtv.Screen.LIVE_SOURCES)
            model.back()
            assertEquals(com.watchtv.Screen.SETTINGS, model.state.value.screen)
            model.back()
            assertEquals(com.watchtv.Screen.MINE, model.state.value.screen)
            holder.clear()
        }
    }
    @Test fun emptyProfileHidesActionsAndShowsBothEmptyStates() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioProfileContent(AppState(), {}, {})
        } } }
        compose.onNodeWithText("暂无观看历史").assertDoesNotExist()
        compose.onNodeWithText("全部 >").assertDoesNotExist()
        compose.onNodeWithText("清空").assertDoesNotExist()
        compose.onNodeWithText("订阅源管理").assertDoesNotExist()
    }
    @Test fun sourceAddressClearDoesNotSaveOrDeleteConfiguration() {
        var address by mutableStateOf("https://source.example/list.m3u")
        var saves = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            SourceAddressForm(address, { address = it }, false, { saves++ })
        } } }
        compose.onNodeWithContentDescription("清空源地址").performClick()
        compose.runOnIdle { assertEquals("", address); assertEquals(0, saves) }
        compose.onNodeWithText("检查订阅").assertIsNotEnabled()
    }
    @Test fun televisionSingleBannerNeverAddsShelfItemsToCarousel() {
        var played = ""
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                HomeFeed(AppState(home = Home(banners = movies.take(1), shelves = listOf(Shelf("精选", movies.take(3))))), true, { played = it.id }, {}, {})
            }
        } } }
        compose.mainClock.advanceTimeBy(100)
        compose.mainClock.advanceTimeBy(6_800)
        compose.onNodeWithText("▶ 立即播放").performClick()
        compose.runOnIdle { assertEquals("0", played) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun rapidTelevisionLiveGroupFocusOnlyMovesTheGridToTheFinalGroup() {
        lateinit var input: InputModeManager
        val channels = (1..3).flatMap { group ->
            (1..24).map { index -> ChannelPresentation("频道 ${group}-${index}", "分类 ${group}") }
        }
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioLiveContent(channels) {} }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val directory = hasAnyAncestor(hasTestTag("live-directory"))
        val first = compose.onNode(hasText("分类 1") and directory)
        first.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.autoAdvance = false
        first.performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionDown) }
        compose.onNode(hasText("分类 3") and directory).assertIsFocused()
        compose.onNodeWithText("频道 1-1").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(LiveGroupPreviewDelayMs + 64)
        compose.onNodeWithText("频道 3-1").assertIsDisplayed()
        compose.mainClock.autoAdvance = true
    }

    @Test fun televisionLiveGroupsAreAnchorsAndKeepAllChannels() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    StudioLiveContent(listOf(ChannelPresentation("频道甲", "分组甲"), ChannelPresentation("频道乙", "分组乙"))) {}
                }
            } }
        }
        compose.onNodeWithText("频道乙").assertExists()
        compose.onNodeWithText("正在播放").assertDoesNotExist()
        compose.onNode(hasText("分组甲") and hasClickAction()).assertIsNotSelected()
        compose.onAllNodesWithText("分组乙").onFirst().performClick()
        compose.onNodeWithText("频道乙").assertIsDisplayed()
        compose.onNodeWithText("频道甲").assertExists()
        val rail = compose.onNodeWithTag("tv-live-groups").fetchSemanticsNode().boundsInRoot
        val content = compose.onNodeWithTag("tv-live-channels").fetchSemanticsNode().boundsInRoot
        assertTrue(rail.right < content.left)
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onAllNodesWithText("分组乙").onFirst().performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onAllNodesWithText("分组乙").onFirst().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("频道乙").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithContentDescription("查看频道乙节目单").assertDoesNotExist()
        compose.onNodeWithText("频道乙").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onAllNodesWithText("分组乙").onFirst().assertIsFocused()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun televisionHomeOnlyEntersViewAllFromTheRightmostCard() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    HomeFeed(AppState(home = Home(banners = movies.take(1), shelves = listOf(
                        Shelf("上一栏", movies.subList(1, 4)),
                        Shelf("当前栏", movies.subList(4, 7), categoryId = "films")
                    ))), true, {}, {}, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("home-feed").performScrollToIndex(2)
        val first = compose.onNodeWithText("样例4")
        first.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        first.performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("样例1").assertIsFocused()
        compose.onNodeWithTag("home-feed").performScrollToIndex(2)
        val last = compose.onNodeWithText("样例6")
        last.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        last.performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("查看全部").assertIsFocused()
    }

    @Test fun televisionHistoryEntersTheLatestRecordInsteadOfClear() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val record = WatchRecord(movies.first(), "line", 0, 10_000, 60_000)
        val second = record.copy(movie = movies[1])
        lateinit var input: InputModeManager
        compose.setContent {
            val state by model.state.collectAsState()
            input = LocalInputModeManager.current
            WatchTheme { WatchApp(state.copy(history = listOf(record, second)), model, true) }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); model.navigate(com.watchtv.Screen.HISTORY) }
        val history = compose.onNode(hasText("历史") and hasAnyAncestor(hasTestTag("primary-navigation")))
        history.performSemanticsAction(SemanticsActions.RequestFocus) { it() }.performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("history:${record.movie.id}").assertIsFocused()
        compose.onNodeWithText("清空").assertIsNotFocused()
        compose.onNodeWithTag("history:"+record.movie.id).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("history:"+second.movie.id).assertIsFocused()
        history.performSemanticsAction(SemanticsActions.RequestFocus) { it() }.performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("history:"+second.movie.id).assertIsFocused()
    }

    @Test fun televisionDetailFocusesTheFullscreenButtonOnEntryAndReturn() {
        val info = PlayInfo(movies[0], emptyList(), "", 0, "file:///offline")
        var backId by mutableIntStateOf(-1)
        var requests = 0
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                if (backId >= 0) Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    StudioDetailContent(AppState(detail = info, backNavigationId = backId), {}, {}, {}, { _, _, _ -> }, { requests++ }, null)
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); backId = 0 }
        val fullscreen = compose.onNodeWithText("▶ 全屏播放")
        val preview = compose.onNodeWithTag("detail-preview-surface")
        preview.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        fullscreen.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, requests); backId = 1 }
        fullscreen.assertIsFocused()
    }
    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun televisionSearchIsPrimaryPageWithTwoColumns() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), startOnCreate = false)
        val holder = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        model.navigate(com.watchtv.Screen.HISTORY)
        lateinit var inputMode: InputModeManager
        compose.setContent { val state by model.state.collectAsState()
            inputMode = LocalInputModeManager.current
            WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, true) } }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("primary-navigation").assertExists()
        val searchMenu = compose.onNode(hasText("搜索") and hasAnyAncestor(hasTestTag("primary-navigation")))
        searchMenu.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle { assertEquals(com.watchtv.Screen.HISTORY, model.state.value.screen) }
        searchMenu.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(64)
        val input = compose.onNodeWithTag("tv-search-input").fetchSemanticsNode().boundsInRoot
        val body = compose.onNodeWithTag("tv-search-body").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("tv-search-middle").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        assertTrue(input.right < body.left)
        compose.onNodeWithTag("tv-search-query").assertIsNotFocused()
        searchMenu.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("tv-search-query").assertIsFocused()
        compose.onNodeWithTag("tv-search-query").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("tv-search-query").assertIsFocused()
        compose.onNodeWithText("A").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("A").assertIsFocused()
        compose.runOnIdle { holder.clear() }
    }
    @Test fun searchShowsRemoteHintWithoutExtraButtonsAndSubmitsOnConfirmation() {
        var requested = ""
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioSearchContent(AppState(searches = listOf("历史词"), hotKeywords = listOf("热搜词")),
                    { value, _ -> requested = value }, {}, {}, {}, {}, {}) }
            } }
        }
        compose.onNodeWithText("搜索历史").assertDoesNotExist()
        compose.onNodeWithText("大家都在搜").assertDoesNotExist()
        compose.onNodeWithTag("tv-search-query").performTextReplacement("谷雨")
        compose.runOnIdle { assertEquals("", requested) }
        compose.onNodeWithText("搜索").assertDoesNotExist()
        compose.onNodeWithText("输入法").assertDoesNotExist()
        compose.onNodeWithTag("tv-search-remote-hint").assertIsDisplayed()
        compose.onNodeWithTag("tv-search-query").performImeAction()
        compose.runOnIdle { assertEquals("谷雨", requested); inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("tv-search-query").performTextReplacement("三体")
        compose.onNodeWithTag("tv-search-query").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithTag("tv-search-query").performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals("三体", requested) }
    }
    @Test fun televisionSearchEditsInlineAndSubmitsWithRemoteOk() {
        var requested = ""
        lateinit var input: InputModeManager
        compose.setContent { input = LocalInputModeManager.current; WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                StudioSearchContent(AppState(), { word, _ -> requested = word }, {}, {}, {}, {}, {})
            }
        } } }
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("tv-search-query").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused().performTextReplacement("谷雨")
        compose.onNodeWithText("中文/系统输入").assertDoesNotExist()
        compose.onNodeWithText("热播推荐").assertExists()
        compose.runOnIdle { assertEquals("", requested) }
        compose.onNodeWithTag("tv-search-query").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("谷雨", requested) }
        compose.onNodeWithText("“谷雨” 搜索结果").assertExists()
    }
    @Test fun televisionSearchUsesPosterGridAndPreservesFilterAndPlayActions() {
        var selected = ""
        var played = ""
        var source = ""
        val found = listOf(movies[0].copy(category = "电影"), movies[1].copy(category = "电影"), movies[2].copy(category = "电视剧"))
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                StudioSearchContent(AppState(keyword = "样例", autoLoad = false, page = MoviePage(found, total = 3,
                    sources = listOf(SearchSource("a", "站点甲"), SearchSource("b", "站点乙")))),
                    { word, id -> source = "$word|$id" }, { selected = it.id }, { played = it.id }, {}, {}, {})
            }
        } } }
        compose.onNodeWithTag("tv-search-results").assertExists()
        compose.onNodeWithText("电影 (2)").performClick()
        compose.onNode(hasText("样例2") and hasAnyAncestor(hasTestTag("tv-search-results"))).assertDoesNotExist()
        compose.onNodeWithText("来源").performClick()
        compose.onNodeWithText("站点乙").performClick()
        compose.runOnIdle { assertEquals("样例|b", source) }
        val poster = compose.onNode(hasText("样例0") and hasAnyAncestor(hasTestTag("tv-search-results")))
        poster.performClick()
        poster.performSemanticsAction(SemanticsActions.OnLongClick) { it() }
        compose.runOnIdle { assertEquals("0", selected); assertEquals("0", played) }
        compose.onNodeWithText("选择资源来源").assertDoesNotExist()
    }
    @Test fun televisionSearchDirectionalFocusMovesBetweenKeyboardAndResults() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    StudioSearchContent(AppState(keyword = "样例", autoLoad = false, page = MoviePage(movies.take(3))), { _, _ -> }, {}, {}, {}, {}, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("F").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("F").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNode(hasText("样例0") and hasAnyAncestor(hasTestTag("tv-search-results")))
            .assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("F").assertIsFocused()
    }
    @Test fun nonTvLandscapeSearchRequestsFocusAndShowsTheSystemKeyboard() {
        var keyboardShows = 0
        val keyboard = object : androidx.compose.ui.platform.SoftwareKeyboardController {
            override fun show() { keyboardShows++ }
            override fun hide() = Unit
        }
        compose.setContent {
            WatchTheme { CompositionLocalProvider(LocalTvMode provides false, LocalWideMode provides true,
                LocalStudioScale provides .5f, androidx.compose.ui.platform.LocalSoftwareKeyboardController provides keyboard) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    TvShell(AppState(screen = com.watchtv.Screen.SEARCH), {}, {}, remoteControls = false) {
                        StudioSearchContent(AppState(), { _, _ -> }, {}, {}, {}, {}, {})
                    }
                }
            } }
        }
        compose.onNodeWithTag("tv-search-query").assertIsFocused()
        compose.runOnIdle { assertTrue(keyboardShows > 0) }
    }


    @Test fun returningToHomeMenuDoesNotRepeatStartupHeroFocus() {
        var state by mutableStateOf(AppState(screen = com.watchtv.Screen.HOME, home = Home(banners = movies.take(8))))
        lateinit var input: InputModeManager
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            input = LocalInputModeManager.current
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                TvShell(state, { state = state.copy(screen = it) }, {}) {
                    if (state.screen == com.watchtv.Screen.HOME) StudioHomeContent(state, true, {}, {}, {}, {}, {}, {})
                    else androidx.compose.material3.Text("其他页面")
                }
            }
        } } }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val first = compose.onNode(hasText("样例0") and hasAnyAncestor(hasTestTag("tv-hero-thumbnails")))
        first.assertIsFocused()
        compose.onNodeWithText("首页").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithText("片库").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()
        compose.onNodeWithText("首页").assertIsFocused()
        first.assertIsNotFocused()
        compose.onNodeWithText("首页").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        first.assertIsFocused()
    }

    @Test fun heroThumbnailsMoveFocusBeforeScrollingAtCenter() {
        val home = AppState(screen = com.watchtv.Screen.HOME, home = Home(banners = movies.take(8)))
        lateinit var input: InputModeManager
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            input = LocalInputModeManager.current
            Box(Modifier.requiredSize(960.dp, 540.dp).testTag("hero-rail-review")) {
                TvShell(home, {}, {}) { StudioHomeContent(home, true, {}, {}, {}, {}, {}, {}) }
            }
        } } }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        fun card(index: Int) = compose.onNode(hasText("样例" + index) and hasAnyAncestor(hasTestTag("tv-hero-thumbnails")))
        val before = card(0).getUnclippedBoundsInRoot().left
        card(0).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.mainClock.advanceTimeBy(500)
        card(1).assertIsFocused()
        assertEquals(before.value, card(0).getUnclippedBoundsInRoot().left.value, 1f)
        val stride = card(1).getUnclippedBoundsInRoot().left.value - before.value
        card(1).performKeyInput { repeat(3) { pressKey(Key.DirectionRight) } }
        compose.mainClock.advanceTimeBy(800)
        card(4).assertIsFocused()
        assertTrue(card(4).getUnclippedBoundsInRoot().left.value < before.value + 4 * stride - 1f)
        val frame = compose.onNodeWithTag("tv-hero-focus-frame").getUnclippedBoundsInRoot()
        val selected = card(4).getUnclippedBoundsInRoot()
        assertEquals(selected.left.value, frame.left.value, 2f)
        if (java.lang.Boolean.getBoolean("roborazzi.test.record")) {
            java.io.File("build/outputs/design").mkdirs()
            compose.onNodeWithTag("hero-rail-review").captureRoboImage("build/outputs/design/hero-rail-focus-review.png")
        }
    }

    @Test fun fullscreenVodUsesIconOnlyPauseAndPlay() {
        var playing by mutableStateOf(true)
        val info = PlayInfo(movies[0], emptyList(), "a", 0, "file:///test.mp4")
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) {
            StudioPlayerChrome(info, 10_000, 60_000, playing, 1f, true, {}, null, {}, { playing = !playing }, {}, {}, {}, {}, { _, _ -> })
        } } }
        compose.onNodeWithContentDescription("暂停").assertExists().performClick()
        compose.onNodeWithText("暂停").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放").assertExists().performClick()
        compose.runOnIdle { assertTrue(playing) }
    }

    @Test fun televisionStartupFocusesFirstHeroAndConfirmOpensDetails() {
        val home = AppState(screen = com.watchtv.Screen.HOME, home = Home(banners = movies.take(3)))
        var opened = ""
        var played = ""
        lateinit var input: InputModeManager
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            input = LocalInputModeManager.current
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                TvShell(home, {}, {}) {
                    StudioHomeContent(home, true, { opened = it.id }, {}, {}, { played = it.id }, {}, {})
                }
            }
        } } }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNode(hasText(movies.first().name) and hasAnyAncestor(hasTestTag("tv-hero-thumbnails")))
            .assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(movies.first().id, opened); assertEquals("", played) }
    }

    @Test fun t9GroupUsesDirectionKeysAndPreviewsOnlyConfirmedCharacters() {
        lateinit var input: InputModeManager
        val previews = mutableListOf<String>()
        val submissions = mutableListOf<String>()
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    StudioSearchContent(AppState(), { term, _ -> submissions.add(term) }, {}, {}, {}, {}, {},
                        onPreviewSearch = { term, _ -> previews.add(term) })
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("T9 键盘").performClick()
        val group = compose.onNodeWithTag("t9-group-5")
        val bounds = group.fetchSemanticsNode().boundsInRoot
        assertEquals(bounds.width, bounds.height, 1f)
        group.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        group.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("t9-choice-K").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("t9-choice-J").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        group.assertIsFocused()
        repeat(3) {
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("tv-search-query").assertIsNotFocused()
            group.assertIsFocused()
        }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("tv-search-query").assertTextEquals("J")
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertTrue(previews.isEmpty()); assertTrue(submissions.isEmpty()) }
        group.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("t9-choice-K").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("t9-choice-5").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("tv-search-query").assertTextEquals("J5")
    }

    @Test fun profileKeepsTwoDistinctColumnsAndLogoutIsARegularRow() {
        val profile = AppState(viewer = Viewer(7, "alice", "Alice", "", false))
        var wide by mutableStateOf(true)
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides wide) {
            Box(Modifier.requiredSize(if (wide) 960.dp else 393.dp, 800.dp)) {
                StudioProfileContent(profile, {}, {}, signOut = {})
            }
        } } }
        fun bounds(label: String) = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
        val settings = bounds("应用设置")
        val logout = bounds("退出登录")
        assertTrue(logout.left > settings.right)
        assertEquals(settings.top, logout.top, 1f)
        assertEquals(settings.height, logout.height, 1f)
        assertEquals(logout.width, bounds("关于应用").width, 1f)
        compose.runOnIdle { wide = false }
        assertEquals(bounds("应用设置").width, bounds("退出登录").width, 1f)
        assertEquals(bounds("关于应用").bottom, bounds("退出登录").top, 1f)
    }

    @Test fun liveExitOffersHomeOrDesktopByRemote() {
        lateinit var input: InputModeManager
        var result = ""
        var show by mutableStateOf(false)
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true) {
                if (show) LiveExitDialog({ show = false }, { result = "home" }, { result = "desktop" })
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); show = true }
        compose.onNodeWithText("返回映界首页").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("退出到电视桌面").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals("desktop", result)
    }

    @Test fun t9ScrimCoversTheRailAndContent() {
        val data = AppState(screen = com.watchtv.Screen.SEARCH)
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp).testTag("shell")) {
                TvShell(data, {}, {}) {
                    StudioSearchContent(data, { _, _ -> }, {}, {}, {}, {}, {})
                }
            }
        } } }
        compose.onNodeWithText("T9 键盘").performClick()
        compose.onNodeWithTag("t9-group-5").performClick()
        assertEquals(compose.onNodeWithTag("shell").fetchSemanticsNode().boundsInRoot,
            compose.onNodeWithTag("t9-scrim").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun exitDialogDefaultsToContinueAndCanExitWithTheRemote() {
        lateinit var input: InputModeManager
        var open by mutableStateOf(false)
        var exits = 0
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true) {
                if (open) StudioExitDialog({ open = false }, { exits++; open = false })
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); open = true }
        compose.onNodeWithText("继续观看").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(0, exits); open = true }
        compose.onNodeWithText("继续观看").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("返回桌面").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, exits) }
    }

    @Test fun televisionSearchFieldMovesItsCursorHorizontallyAndFocusVertically() {
        lateinit var input: InputModeManager
        val state = AppState(screen = com.watchtv.Screen.SEARCH, keyword = "样例", autoLoad = false, page = MoviePage(movies.take(3)))
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true,
                LocalRemoteControls provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    TvShell(state, {}, {}) { StudioSearchContent(state, { _, _ -> }, {}, {}, {}, {}, {}) }
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        fun arrow(key: Key) {
            compose.onNodeWithTag("tv-search-query").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                .performKeyInput { pressKey(key) }
        }
        arrow(Key.DirectionDown)
        compose.onNodeWithText("清空").assertIsFocused()
        arrow(Key.DirectionRight)
        compose.onNode(hasText("样例0") and hasAnyAncestor(hasTestTag("tv-search-results"))).assertIsFocused()
        arrow(Key.DirectionUp)
        compose.onNodeWithText("全键盘").assertIsFocused()
        compose.onNodeWithText("T9 键盘").performClick()
        arrow(Key.DirectionUp)
        compose.onNodeWithText("T9 键盘").assertIsFocused().assertIsSelected()
        arrow(Key.DirectionLeft)
        val field = compose.onNodeWithTag("tv-search-query").assertIsFocused().assertTextEquals("样例")
        assertEquals(androidx.compose.ui.text.TextRange(1), field.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.TextSelectionRange])
        arrow(Key.DirectionLeft)
        arrow(Key.DirectionLeft)
        compose.onNodeWithText("搜索").assertIsFocused()
    }
    @Test fun remoteSourceFieldCanMoveDownToSaveWithoutEditingUrl() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalRemoteControls provides true) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    SourceAddressForm("https://source.example", {}, false, {})
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("检查订阅").assertIsFocused()
        compose.onNode(hasSetTextAction()).assertTextContains("https://source.example")
    }
    @Test fun televisionSearchPreservesResultScrollWhenReturningToPage() {
        var visible by mutableStateOf(true)
        val state = AppState(keyword = "样例", autoLoad = false, page = MoviePage(movies))
        compose.setContent {
            val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    if (visible) holder.SaveableStateProvider("search") {
                        StudioSearchContent(state, { _, _ -> }, {}, {}, {}, {}, {})
                    }
                }
            } }
        }
        compose.onNodeWithTag("tv-search-results").performScrollToIndex(14)
        compose.onNodeWithText("样例14").assertIsDisplayed()
        val saved = compose.onNodeWithText("样例14").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        compose.runOnIdle { visible = true }
        compose.onNodeWithText("样例14").assertIsDisplayed()
        assertEquals(saved, compose.onNodeWithText("样例14").fetchSemanticsNode().boundsInRoot)
    }
    @Test fun televisionSearchFillsUltrawideWindowWithCommonTopBar() {
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .6f) {
            Box(Modifier.requiredSize(1100.dp, 480.dp).testTag("wide-window")) { StudioSearchContent(AppState(), { _, _ -> }, {}, {}, {}, {}, {}) }
        } } }
        val window = compose.onNodeWithTag("wide-window").fetchSemanticsNode().boundsInRoot
        val stage = compose.onNodeWithTag("tv-search-stage").fetchSemanticsNode().boundsInRoot
        assertEquals(window.left, stage.left)
        assertEquals(window.right, stage.right)
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
    }
    @Test fun televisionDetailUsesCommonTopBarAndMultipleEpisodeRows() {
        val longTitle = "20261031期 年度特别企划（下）"
        val info = PlayInfo(movies[0], listOf(PlayLine("a", "线路", (1..50).map { Episode(if (it == 50) longTitle else "第${it}集", "") })), "a", 0, "")
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .6f) {
            Box(Modifier.requiredSize(1100.dp, 480.dp)) { StudioDetailContent(AppState(detail = info), {}, {}, {}, { _, _, _ -> }) }
        } } }
        val top = compose.onNodeWithTag("tv-top-bar").fetchSemanticsNode().boundsInRoot
        val hero = compose.onNodeWithTag("tv-detail-hero").fetchSemanticsNode().boundsInRoot
        val episodes = compose.onNodeWithTag("tv-detail-episodes").fetchSemanticsNode().boundsInRoot
        assertTrue(hero.top - top.bottom < 12f)
        assertTrue(episodes.height > 65f)
        compose.onNodeWithText(longTitle).assertDoesNotExist()
        compose.onNodeWithTag("tv-detail-episodes").performScrollToNode(hasText(longTitle))
        compose.onNodeWithText(longTitle).assertIsDisplayed()
        assertTrue(compose.onNodeWithText(longTitle).fetchSemanticsNode().boundsInRoot.width > 120f)
        compose.onNodeWithTag("tv-status").assertIsDisplayed()
    }
    @Test fun revisionTvMenuPlacesHistoryAboveHome() {
        var destination = com.watchtv.Screen.HOME
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                TvShell(AppState(screen = com.watchtv.Screen.HOME, categories = listOf(Category("1", "电影"), Category("2", "电视剧"))),
                    { destination = it }, {}, remoteControls = false) {}
            }
        } } }
        compose.onNodeWithContentDescription("映界").assertIsDisplayed()
        compose.onNodeWithText("电影").assertDoesNotExist()
        compose.onNodeWithText("电视剧").assertDoesNotExist()
        val menus = listOf("搜索", "历史", "首页", "片库", "直播", "我的")
        val positions = menus.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(positions.sorted(), positions)
        compose.onNodeWithText("片库").performClick()
        compose.runOnIdle { assertEquals(com.watchtv.Screen.LIBRARY, destination) }
    }
    @Test fun revisionDetailHeadingStaysFixedWhileEpisodesScroll() {
        val info = PlayInfo(movies[0].copy(description = "简介内容".repeat(100)),
            listOf(PlayLine("a", "线路一", (1..60).map { Episode("第${it}集", "file:///offline") })), "a", 0, "file:///offline")
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioDetailContent(AppState(detail = info), {}, {}, {}, { _, _, _ -> })
        } } }
        val before = compose.onNodeWithTag("detail-heading").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("detail-scroll").performScrollToIndex(2)
        compose.onNodeWithTag("detail-scroll").performScrollToNode(hasText("60"))
        compose.onNodeWithText("60").assertIsDisplayed()
        assertEquals(before, compose.onNodeWithTag("detail-heading").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("样例0").assertIsDisplayed()
    }
    @Test fun touchTabletDefersOffscreenEpisodesAndOpensTheCorrectIndex() {
        val info = PlayInfo(movies[0], listOf(PlayLine("stream", "线路", (1..300).map {
            Episode("第${it}集", "file:///offline")
        })), "stream", 0, "file:///offline")
        var chosen: Triple<String,Int,Boolean>? = null
        compose.setContent { WatchTheme { CompositionLocalProvider(
            LocalTvMode provides false, LocalWideMode provides true, LocalStudioScale provides .7f,
            LocalLimitedRendering provides true
        ) {
            Box(Modifier.requiredSize(960.dp, 600.dp)) {
                StudioDetailContent(AppState(detail = info), {}, {}, {}, { id, index, play -> chosen = Triple(id,index,play) })
            }
        } } }
        compose.onNodeWithText("01").assertIsDisplayed()
        compose.onNodeWithText("300").assertDoesNotExist()
        compose.onNodeWithTag("tv-detail-episodes").performScrollToNode(hasText("300"))
        compose.onNodeWithText("300").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(Triple("stream",299,true),chosen) }
    }
    @Test fun revisionTvThumbnailsAreLandscapeAndInsideHero() {
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { HomeFeed(AppState(home = Home(banners = movies.take(4))), true, {}, {}, {}) }
        } } }
        compose.mainClock.advanceTimeBy(100)
        val hero = compose.onNodeWithTag("tv-integrated-hero").fetchSemanticsNode().boundsInRoot
        val thumbnail = compose.onNode(hasText("样例0") and hasAnyAncestor(hasTestTag("tv-hero-thumbnails"))).fetchSemanticsNode().boundsInRoot
        assertTrue(thumbnail.width > thumbnail.height)
        assertTrue(thumbnail.top >= hero.top && thumbnail.bottom <= hero.bottom)
        compose.mainClock.autoAdvance = true
    }
    @Test fun completedLineSortingReturnsToStartWithoutChangingSelectedLine() {
        val lines = (0..9).map { PlayLine("l$it", "播放线路$it", listOf(Episode("01", "file:///offline"))) }
        val info = PlayInfo(movies[0], lines, "l9", 0, "file:///offline")
        var state by mutableStateOf(AppState(detail = info, probingLines = true))
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioDetailContent(state, {}, {}, {}, { _, _, _ -> })
        } } }
        compose.onNodeWithTag("detail-lines").performScrollToIndex(9)
        compose.runOnIdle { state = state.copy(probingLines = false, lineProbeCompletion = 1,
            lineProbes = lines.associate { it.id to ProbedLine(it.id, (1 + lines.indexOf(it)) * 20L, info = info.copy(lineId = it.id)) }) }
        compose.onNodeWithText("播放线路0").assertIsDisplayed()
        compose.onNodeWithText("20ms").assertIsDisplayed()
        assertEquals("l9", state.detail?.lineId)
    }
    @Test fun episodeGridAdaptsToNarrowScreensAndKeepsColumnsAligned() {
        val info = PlayInfo(movies[0], listOf(PlayLine("a", "线路", (1..36).map { Episode("第${it}集", "file:///offline") })), "a", 0, "file:///offline")
        var width by mutableStateOf(360.dp)
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(width, 774.dp)) {
            StudioDetailContent(AppState(detail = info), {}, {}, {}, { _, _, _ -> })
        } } }
        for ((w, columns) in listOf(360 to 6, 393 to 7)) {
            compose.runOnIdle { width = w.dp }
            compose.onNodeWithTag("detail-scroll").performScrollToIndex(2)
            val cells = (1..36).map { compose.onNodeWithText(it.toString().padStart(2, '0')).fetchSemanticsNode().boundsInRoot }
            cells.chunked(columns).forEach { row ->
                row.forEachIndexed { col, cell ->
                    assertEquals(row.first().top, cell.top, 1f)
                    assertEquals(cells[col].center.x, cell.center.x, 1f)
                }
            }
            assertTrue(cells[columns].top > cells.first().top)
        }
    }
    @Test fun selectingSixthEpisodeDoesNotMoveSeventhToAnotherRow() {
        val info = PlayInfo(movies[0], listOf(PlayLine("a", "线路", (1..20).map { Episode("第${it}集", "file:///offline") })), "a", 0, "file:///offline")
        var state by mutableStateOf(AppState(detail = info))
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioDetailContent(state, {}, {}, {}, { _, _, _ -> })
        } } }
        compose.onNodeWithTag("detail-scroll").performScrollToIndex(2)
        val sixth = compose.onNodeWithText("06").fetchSemanticsNode().boundsInRoot
        val seventh = compose.onNodeWithText("07").fetchSemanticsNode().boundsInRoot
        assertEquals(sixth.top, seventh.top, .1f)
        compose.runOnIdle { state = state.copy(detail = info.copy(episode = 5)) }
        assertEquals(sixth, compose.onNodeWithText("06").fetchSemanticsNode().boundsInRoot)
        assertEquals(seventh, compose.onNodeWithText("07").fetchSemanticsNode().boundsInRoot)
    }
    @Test fun librarySortKeepsDefaultDistinctFromExplicitScore() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            val page = MoviePage(filters = mapOf("Sort" to listOf(
                com.watchtv.data.FilterOption("最近更新", "update_stamp"),
                com.watchtv.data.FilterOption("评分", "score"))))
            var filters by remember { mutableStateOf(emptyMap<String, String>()) }
            StudioLibraryContent(AppState(page = page, filters = filters), {}, { key, value ->
                filters = if (value.isEmpty()) emptyMap() else mapOf(key to value)
            }, {}, {}, {})
        } } }
        compose.onNodeWithText("默认").assertIsSelected()
        compose.onNodeWithText("评分").assertIsNotSelected().performClick()
        compose.onNodeWithText("默认").assertIsNotSelected()
        compose.onNodeWithText("评分").assertIsSelected()
        compose.onNodeWithText("最近更新").assertIsNotSelected().performClick()
        compose.onNodeWithText("最近更新").assertIsSelected()
        compose.onNodeWithText("默认").performClick().assertIsSelected()
        compose.onNodeWithText("评分").assertIsNotSelected()
    }
    @Test fun landscapeSearchKeepsPosterCardsAtReadableSize() {
        val page = MoviePage(movies = movies.take(6))
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                StudioSearchContent(AppState(keyword = "样例", page = page), { _, _ -> }, {}, {}, {}, {}, {})
            }
        } } }
        val card = compose.onNode(hasText("样例0") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertTrue("横屏搜索卡片应避免被五列压小", card.width >= 140f)
        assertTrue(card.height >= 200f)
    }
    @Test fun revisionAutoPreferSettingDoesNotTurnOnDetailAutoPlay() {
        var preferred = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioSettingsContent(AppState(detailAutoPlay = false, autoPreferLine = false), {}, {}, onAutoPreferLine = { preferred = it })
        } } }
        compose.onNodeWithText("线路并发测速").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(preferred) }
        compose.onNodeWithText("详情页自动播放").assertExists()
    }
    @Test fun tvSearchHidesZeroCountCategoryTabs() {
        val page = MoviePage(movies = listOf(Movie("1", "狂飙", category = "电视剧")), total = 1)
        val state = AppState(screen = com.watchtv.Screen.SEARCH, keyword = "狂飙", page = page)
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                StudioSearchContent(state, { _, _ -> }, {}, {}, {}, {}, {})
            }
        } } }
        compose.onNodeWithText("全部 (1)").assertExists()
        compose.onNodeWithText("电视剧 (1)").assertExists()
        compose.onNodeWithText("电影 (0)").assertDoesNotExist()
        compose.onNodeWithText("动漫 (0)").assertDoesNotExist()
    }
    @Test fun fullscreenClockSwitchControlsMovieAndLiveClock() {
        val movieInfo = PlayInfo(movies[0], listOf(PlayLine("a", "主线", listOf(Episode("01", "file:///offline")))), "a", 0, "file:///offline")
        val liveInfo = PlayInfo(Movie("live:1", "CCTV-1", category = "央视"), listOf(PlayLine("live", "主线", listOf(Episode("CCTV-1", "file:///live")))), "live", 0, "file:///live")
        var clockMode by mutableStateOf(PlayerClockMode.ALWAYS)
        var showControls by mutableStateOf(false)
        var isLive by mutableStateOf(false)
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalPlayerClockMode provides clockMode) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                StudioPlayerChrome(if (isLive) liveInfo else movieInfo, 0, 1000, true, 1f, showControls, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> })
            }
        } } }
        compose.onNode(hasText(":", substring = true)).assertIsDisplayed()
        compose.runOnIdle { isLive = true }
        compose.onNode(hasText(":", substring = true)).assertIsDisplayed()
        compose.runOnIdle { clockMode = PlayerClockMode.CONTROLS }
        compose.onNode(hasText(":", substring = true)).assertDoesNotExist()
        compose.runOnIdle { showControls = true }
        compose.onNodeWithTag("player-clock").assertIsDisplayed()
    }
    @Test fun widePadPreviewSurfaceAndPlayButtonBothRequestFullscreen() {
        var inline = 0
        var full = 0
        val info = PlayInfo(movies[0], listOf(PlayLine("a", "线路一", listOf(Episode("01", "fixture://offline")))), "a", 0, "fixture://offline")
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalTvMode provides false, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioDetailContent(AppState(detail = info), {}, { inline++ }, {}, { _, _, _ -> }, { full++ }, null) }
        } } }
        compose.onNodeWithTag("detail-preview-surface").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .2f, height * .2f)) }
        compose.onNodeWithContentDescription("播放").performClick()
        compose.runOnIdle { assertEquals(0, inline); assertEquals(2, full) }
    }
    @Test fun wideHeroBackgroundOnlyCoversHeroAndMovesWithIt() {
        var chosen = ""
        val movie = Movie("hero", "样例主片", year = "2026", area = "内地", category = "剧情", score = "9.2", actor = "演员甲", director = "导演乙")
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp).testTag("wide-shell")) {
                val state = AppState(screen = com.watchtv.Screen.HOME, home = Home(banners = listOf(movie), shelves = listOf(Shelf("电影", movies.take(6)), Shelf("电视剧", movies.take(6)), Shelf("综艺", movies.take(6)))))
                TvShell(state, {}, {}, remoteControls = false) { HomeFeed(state, true, { chosen = it.id }, {}, {}) }
            }
        } } }
        compose.mainClock.advanceTimeBy(100)
        assertEquals(compose.onNodeWithTag("tv-integrated-hero").fetchSemanticsNode().boundsInRoot,
            compose.onNodeWithTag("home-full-background").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("tv-hero-background-action").performClick()
        compose.runOnIdle { assertEquals("hero", chosen) }
        compose.onNodeWithText("9.2分").assertExists()
        compose.onNodeWithText("2026").assertExists()
        compose.onNodeWithText("内地").assertExists()
        compose.onNodeWithText("导演：导演乙", substring = true).assertExists()
        val background = compose.onNodeWithTag("home-full-background").fetchSemanticsNode().boundsInRoot
        val navigation = compose.onNodeWithTag("primary-navigation").fetchSemanticsNode().boundsInRoot
        assertEquals(navigation.left, background.left, 1f)
        val shell = compose.onNodeWithTag("wide-shell").fetchSemanticsNode().boundsInRoot
        assertEquals(shell.top, background.top, 1f)
        assertEquals(shell.right, background.right, 1f)
        assertEquals(80f, navigation.width, 1f)
        val logo = compose.onNodeWithContentDescription("映界").fetchSemanticsNode().boundsInRoot
        val lastMenu = compose.onNode(hasText("我的") and hasAnyAncestor(hasTestTag("primary-navigation"))).fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("v${com.watchtv.BuildConfig.VERSION_NAME}").assertDoesNotExist()
        assertTrue(logo.top >= navigation.top && lastMenu.bottom <= navigation.bottom)
        assertTrue(kotlin.math.abs((logo.top - navigation.top) - (navigation.bottom - lastMenu.bottom)) < 10f)
        val previousRecord = System.getProperty("roborazzi.test.record")
        try {
            System.setProperty("roborazzi.test.record", "true")
            val preview = java.io.File("build/outputs/design/tv-sidebar.png").apply { parentFile?.mkdirs() }
            compose.onNodeWithTag("wide-shell").captureRoboImage(preview.path)
        } finally {
            if (previousRecord == null) System.clearProperty("roborazzi.test.record") else System.setProperty("roborazzi.test.record", previousRecord)
        }
        compose.onNodeWithTag("home-feed").performScrollToIndex(1)
        compose.onNodeWithTag("home-full-background").assertIsNotDisplayed()
        compose.mainClock.autoAdvance = true
    }
    @Test fun wideSearchHasSymmetricOuterMarginsAndPhoneInputAlsoAutofocuses() {
        var wide by mutableStateOf(false)
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides wide, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(if (wide) 960.dp else 393.dp, if (wide) 540.dp else 774.dp)) {
                key(wide) { StudioSearchContent(AppState(), { _, _ -> }, {}, {}, {}, {}, {}) }
            }
        } } }
        compose.onNodeWithTag("mobile-search-query").assertIsFocused()
        compose.runOnIdle { wide = true }
        compose.onNodeWithTag("tv-search-query").assertIsFocused()
        val stage = compose.onNodeWithTag("tv-search-stage").fetchSemanticsNode().boundsInRoot
        val input = compose.onNodeWithTag("tv-search-input").fetchSemanticsNode().boundsInRoot
        val body = compose.onNodeWithTag("tv-search-body").fetchSemanticsNode().boundsInRoot
        assertEquals(input.left - stage.left, stage.right - body.right, 1f)
        assertEquals(input.top - stage.top, stage.bottom - input.bottom, 1f)
    }
    @Test fun wideFilterExpandControlDoesNotAddLargeVerticalBlankSpace() {
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioLibraryContent(AppState(page = MoviePage(filters = mapOf("language" to listOf(FilterOption("英语", "en"))))), {}, { _, _ -> }, {}, {}, {}) }
        } } }
        val bounds = compose.onNodeWithTag("library-extra-filter").fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.height < 32f)
        compose.onNodeWithTag("library-extra-filter").performClick()
        compose.onNodeWithText("英语").assertIsDisplayed()
    }
    @Test fun refineMobileLiveDirectoryAllowsScrollingAcrossGroups() {
        val channels = (0..15).map { ChannelPresentation("频道$it", if (it < 8) "目录甲" else "目录乙") }
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) { StudioLiveContent(channels) {} } } }
        compose.onNodeWithTag("mobile-live-channels").performScrollToIndex(10)
        compose.onNodeWithText("频道8").assertIsDisplayed()
        compose.onNodeWithTag("mobile-live-channels").performScrollToIndex(1)
        compose.onNodeWithText("频道0").assertIsDisplayed()
        compose.onNode(hasText("目录乙") and hasAnyAncestor(hasTestTag("live-directory"))).performClick()
        compose.onNodeWithText("频道8").assertIsDisplayed()
    }
    @Test fun refineSearchSessionDiscardsDraftAndPriorResults() {
        var state by mutableStateOf(AppState(keyword = "旧搜索", page = MoviePage(movies.take(2))))
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioSearchContent(state, { _, _ -> }, {}, {}, {}, {}, {}) }
        } } }
        compose.onNodeWithTag("tv-search-query").performTextReplacement("未提交草稿")
        compose.runOnIdle { state = state.copy(keyword = "", page = MoviePage(), searchSession = 1) }
        assertEquals("", compose.onNodeWithTag("tv-search-query").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
        compose.onNodeWithText("热播推荐").assertExists()
        compose.onNodeWithText("未提交草稿").assertDoesNotExist()
        compose.onNodeWithText("共 2 部").assertDoesNotExist()
        compose.onNodeWithText("← 返回联想词").assertDoesNotExist()
    }
    @Test fun refineScoreAndFavoriteHaveSeparateTouchSpace() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioDetailContent(AppState(detail = PlayInfo(movies[0].copy(score = "9.1"), emptyList(), "", 0, "")), {}, {}, {}, { _, _, _ -> })
        } } }
        val score = compose.onNodeWithText("9.1分").fetchSemanticsNode().boundsInRoot
        val favorite = compose.onNodeWithText("收藏").fetchSemanticsNode().boundsInRoot
        assertTrue(favorite.left > score.right)
    }
    @Test fun homeShortPullReleaseKeepsContentPositionAndDoesNotRefresh() {
        var refreshes = 0
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(banners = movies.take(1), shelves = listOf(Shelf("电影", movies.take(6))))),
                false, {}, {}, { refreshes++ }, {}, {}, {})
        } } }
        compose.mainClock.advanceTimeBy(100)
        val before = compose.onNodeWithTag("home-header").fetchSemanticsNode().boundsInRoot
        repeat(3) {
            compose.onNodeWithTag("home-feed").performTouchInput {
                down(androidx.compose.ui.geometry.Offset(width * .2f, 10f))
                moveBy(androidx.compose.ui.geometry.Offset(0f, 45f), 400)
            }
            compose.mainClock.advanceTimeBy(16)
            assertEquals(before, compose.onNodeWithTag("home-header").fetchSemanticsNode().boundsInRoot)
            compose.onNodeWithTag("home-feed").performTouchInput { up() }
            repeat(12) {
                compose.mainClock.advanceTimeBy(32)
                assertEquals(before, compose.onNodeWithTag("home-header").fetchSemanticsNode().boundsInRoot)
            }
        }
        compose.runOnIdle { assertEquals(0, refreshes) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun homeFullPullStillTriggersRefreshOnce() {
        var refreshes = 0
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(banners = movies.take(1))), false, {}, {}, { refreshes++ }, {}, {}, {})
        } } }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("home-feed").performTouchInput {
            swipe(androidx.compose.ui.geometry.Offset(width * .2f, 10f), androidx.compose.ui.geometry.Offset(width * .2f, 410f), 800)
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.runOnIdle { assertEquals(1, refreshes) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun televisionSearchGridHonorsGlobalAutoLoadAndRequestsOncePerPage() {
        var state by mutableStateOf(AppState(keyword = "样例", autoLoad = false, page = MoviePage(movies, pageCount = 3)))
        var requested = 0
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) {
                StudioSearchContent(state, { _, _ -> }, {}, {}, {}, {}, { requested++ })
            }
        } } }
        compose.onNodeWithTag("tv-search-results").performScrollToIndex(14)
        compose.runOnIdle { assertEquals(0, requested); state = state.copy(autoLoad = true) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, requested) }
        compose.onNodeWithText("加载更多").assertDoesNotExist()
    }
    @Test fun tvHomeMenuEntersCarouselRatherThanGettingStuckOnHeroButtons() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    val state = AppState(screen = com.watchtv.Screen.HOME, home = Home(banners = movies.take(10)))
                    TvShell(state, {}, {}) { HomeFeed(state, true, {}, {}, {}) }
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("首页").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("首页").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onAllNodesWithText("样例0").onLast().assertIsFocused()
    }
    @Test fun reselectSignalActuallyScrollsCurrentGridBackToTop() {
        var request by mutableIntStateOf(0)
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalPageTopRequest provides request, LocalPageAnimations provides false) {
            Box(Modifier.requiredSize(393.dp, 774.dp)) { StudioLibraryContent(AppState(autoLoad = false, page = MoviePage(movies)), {}, { _, _ -> }, {}, {}, {}) }
        } } }
        compose.onNodeWithTag("library-grid").performScrollToIndex(15)
        compose.runOnIdle { request++ }
        compose.waitForIdle()
        compose.onNodeWithText("样例0").assertIsDisplayed()
    }
    @Test fun favoriteButtonStaysAnchoredWhenDetailMetadataChanges() {
        val info = PlayInfo(movies[0], listOf(PlayLine("a", "线路", listOf(Episode("01", "fixture://offline")))), "a", 0, "fixture://offline")
        var state by mutableStateOf(AppState(detail = info))
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) { StudioDetailContent(state, {}, {}, {}, { _, _, _ -> }) } } }
        val original = compose.onNodeWithText("收藏").fetchSemanticsNode().boundsInRoot.right
        compose.runOnIdle { state = state.copy(detail = info.copy(movie = movies[0].copy(name = "很长很长的影片标题用于测试固定操作按钮", score = "9.6"))) }
        val after = compose.onNodeWithText("收藏").fetchSemanticsNode().boundsInRoot.right
        assertEquals(original, after, .5f)
    }
    @Test fun reselectingCurrentMenuRaisesPageSignalWithoutReloadingData() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), startOnCreate = false)
        val holder = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        model.navigate(com.watchtv.Screen.MINE)
        model.navigate(com.watchtv.Screen.MINE)
        model.navigate(com.watchtv.Screen.MINE)
        assertEquals(2, model.state.value.pageTopRequests["MINE"])
        assertFalse(model.state.value.busy)
        holder.clear()
    }
    @Test fun multipleLiveSourcesStayEnabledAndMergeSameChannelLines() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("watchtv-live", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val store = LiveSourceStore(app)
            store.upsert(LiveSubscription("one", "源一", "https://one.example/list"))
            store.upsert(LiveSubscription("two", "源二", "https://two.example/list"))
            store.cache("one", listOf(LiveChannel("same", "综合", "央视", "", listOf("https://one.example/live"))))
            store.cache("two", listOf(LiveChannel("same", "综合", "央视", "", listOf("https://two.example/live"))))
            assertEquals(listOf("two"), store.sources().map { it.id })
            assertEquals(listOf("https://two.example/live"), store.enabledChannels().single().urls)
            store.upsert(store.sources().single().copy(enabled = false))
            assertTrue(store.enabledChannels().isEmpty())
        } finally { prefs.edit().clear().commit() }
    }
    @Test fun preferencesAndLiveSubscriptionsPersistWithoutChangingFilmSource() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("watchtv", Context.MODE_PRIVATE)
        val live = app.getSharedPreferences("watchtv-live", Context.MODE_PRIVATE)
        prefs.edit().clear().commit(); live.edit().clear().commit()
        try {
            val store = LocalStore(app)
            assertTrue(store.detailAutoPlay); assertTrue(store.autoPreferLine); assertTrue(store.autoLoad)
            store.saveConfig(ServerConfig.parse("https://film.example/api?key=private"))
            store.detailAutoPlay = true; store.autoLoad = false
            val sources = LiveSourceStore(app)
            sources.save(listOf(LiveSubscription("one", "直播", "https://live.example/list.txt")))
            sources.cache("one", listOf(LiveChannel("a", "综合", "央视", "", listOf("https://media.example/live"))))
            assertTrue(LocalStore(app).detailAutoPlay); assertFalse(LocalStore(app).autoLoad)
            assertEquals(1, LiveSourceStore(app).enabledChannels().size)
            sources.remove("one")
            assertEquals("private", LocalStore(app).config?.key)
            assertTrue(LiveSourceStore(app).enabledChannels().isEmpty())
        } finally { prefs.edit().clear().commit(); live.edit().clear().commit() }
    }
}
