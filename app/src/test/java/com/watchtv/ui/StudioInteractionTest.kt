package com.watchtv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.watchtv.AppState
import com.watchtv.Screen
import com.watchtv.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class StudioInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val movie = Movie("1", "测试影片", description = "影片简介")
    private val info = PlayInfo(movie, listOf(
        PlayLine("a", "主线路", (1..3).map { Episode("第0${it}集", "fixture://$it") }),
        PlayLine("b", "备用源", listOf(Episode("正片", "fixture://backup")))), "a", 2, "fixture://offline")

    @Test fun returningFromSettingsKeepsProfileEntryAndFocus() {
        val model = com.watchtv.AppViewModel(org.robolectric.RuntimeEnvironment.getApplication(), false)
        model.navigate(Screen.MINE)
        val original = model.state.value.pageEntries[Screen.MINE.name]
        model.navigate(Screen.SETTINGS)
        model.back()
        assertEquals(Screen.MINE, model.state.value.screen)
        assertEquals(original, model.state.value.pageEntries[Screen.MINE.name])
        assertTrue(model.state.value.restoringNavigation)
        model.navigate(Screen.HISTORY)
        model.navigate(Screen.MINE)
        assertEquals(original!! + 1, model.state.value.pageEntries[Screen.MINE.name])
        assertFalse(model.state.value.restoringNavigation)
    }

    @Test fun savedProfileFocusReturnsToSettingsEntry() {
        var visible by androidx.compose.runtime.mutableStateOf(true)
        var restoring by androidx.compose.runtime.mutableStateOf(false)
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent { WatchTheme {
            input = androidx.compose.ui.platform.LocalInputModeManager.current
            val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            if (visible) holder.SaveableStateProvider("mine") {
                val selected = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
                val restore = androidx.compose.runtime.remember(restoring) { androidx.compose.runtime.mutableStateOf(restoring) }
                androidx.compose.runtime.CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true,
                    LocalPageFocusMemory provides PageFocusMemory(selected, restore)) {
                    Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioProfileContent(AppState(), {}, {}) }
                }
            }
        } }
        compose.runOnIdle { input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
        compose.onNodeWithText("应用设置").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("应用设置").assertIsFocused()
        compose.runOnIdle { visible = false }
        compose.runOnIdle { restoring = true; visible = true }
        compose.onNodeWithText("应用设置").assertIsFocused()
    }

    @Test fun televisionPopupHasNoCloseButton() {
        compose.setContent { WatchTheme { androidx.compose.runtime.CompositionLocalProvider(LocalTvMode provides true) {
            StudioPopup("设置", {}) { FocusButton("确定", onClick = {}) }
        } } }
        compose.onNodeWithContentDescription("关闭面板").assertDoesNotExist()
        compose.onNodeWithText("确定").assertIsDisplayed()
    }

    @Test fun historyScrollAndFocusSurviveSecondaryPageRoundTrip() {
        var visible by androidx.compose.runtime.mutableStateOf(true)
        var restoring by androidx.compose.runtime.mutableStateOf(false)
        lateinit var input: androidx.compose.ui.input.InputModeManager
        val records = (0..24).map { WatchRecord(Movie("record-$it", "历史$it"), "a", 0, 1000, 2000) }
        compose.setContent { WatchTheme {
            input = androidx.compose.ui.platform.LocalInputModeManager.current
            val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            if (visible) holder.SaveableStateProvider("history") {
                val selected = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
                val restore = androidx.compose.runtime.remember(restoring) { androidx.compose.runtime.mutableStateOf(restoring) }
                androidx.compose.runtime.CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true,
                    LocalPageFocusMemory provides PageFocusMemory(selected, restore)) {
                    Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioHistoryContent(AppState(history = records), {}, {}) }
                }
            }
        } }
        compose.runOnIdle { input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
        compose.onNodeWithTag("history-grid").performScrollToIndex(19)
        compose.onNodeWithTag("history:record-18").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        val before = compose.onNodeWithTag("history:record-18").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { visible = false }
        compose.runOnIdle { restoring = true; visible = true }
        compose.onNodeWithTag("history:record-18").assertIsFocused()
        assertEquals(before, compose.onNodeWithTag("history:record-18").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun profileHistoryRequiresConfirmationAndSettingsRemainFunctional() {
        var clears = 0
        var backs = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHistoryContent(AppState(screen = Screen.HISTORY, history = listOf(WatchRecord(movie, "a", 0, 1000, 2000))), {},
                { clears++ }, onBack = { backs++ })
        } } }
        val back = compose.onNodeWithContentDescription("返回")
        val header = compose.onNodeWithText("最近观看 (1)").fetchSemanticsNode().boundsInRoot
        assertEquals(back.fetchSemanticsNode().boundsInRoot.center.y, header.center.y, 1f)
        back.performClick()
        compose.runOnIdle { assertEquals(1, backs) }
        compose.onNodeWithText("观看历史").assertDoesNotExist()
        compose.onNodeWithText("清空").performClick()
        compose.runOnIdle { assertEquals(0, clears) }
        compose.onNodeWithText("确认清空").performClick()
        compose.runOnIdle { assertEquals(1, clears) }
        compose.onNodeWithText("清理缓存").assertDoesNotExist()
    }
    @Test fun searchHistoryRunsRealSearchCallbackInsteadOfStaticNavigation() {
        var requested = ""
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioSearchContent(AppState(searches = listOf("谷雨")), { query, _ -> requested = query }, {}, {}, {}, {}, {})
        } } }
        compose.onNodeWithText("谷雨").performClick()
        compose.runOnIdle { assertEquals("谷雨", requested) }
    }
    @Config(sdk = [21, 28, 35], qualifiers = "w960dp-h540dp-land-mdpi")
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    @Test fun statusSupportsLegacyAndModernNetworkApis() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(960.dp, 60.dp)) { TvStatus(AppState()) } } }
        compose.onNodeWithTag("tv-status").assertExists()
    }
    @Config(sdk = [21, 28, 35], qualifiers = "w393dp-h774dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    @Test fun sharedSearchShowsNormalizedSubmissionWithoutStaleMovies() {
        var requested = ""
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioSearchContent(AppState(keyword = "旧查询", page = MoviePage(movies = listOf(movie.copy(name = "旧结果")))),
                { query, _ -> requested = query }, {}, {}, {}, {}, {})
        } } }
        compose.onNodeWithText("旧结果").assertExists()
        compose.onNodeWithTag("mobile-search-query").performTextReplacement(" 谷雨 ")
        compose.onNodeWithTag("mobile-search-query").performImeAction()
        compose.onNodeWithTag("mobile-search-query").assertTextEquals("谷雨")
        compose.onNodeWithText("旧结果").assertDoesNotExist()
        compose.runOnIdle { assertEquals("谷雨", requested) }
        compose.onNodeWithTag("mobile-search-query").performTextReplacement("新查询")
        compose.onNodeWithText("搜索 “新查询”").assertExists()
    }
    @Test fun favoriteRemovalCanBeCancelledWithoutPlayingOrDeleting() {
        var favorites by androidx.compose.runtime.mutableStateOf(listOf(movie, movie.copy(id = "2", name = "第二部")))
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioProfileContent(AppState(favorites = favorites), { fail("opened movie") }, {},
                onRemoveFavorite = { selected -> favorites = favorites.filterNot { it.id == selected.id } })
        } } }
        compose.onNodeWithText(movie.name).performTouchInput { longClick() }
        compose.onNodeWithText("完成").performClick()
        compose.waitForIdle()
        assertEquals(2, favorites.size)
        compose.onNodeWithText("编辑").performClick()
        compose.onNodeWithContentDescription("取消收藏 " + movie.name).performClick()
        compose.onNodeWithText("撤销").performClick()
        compose.onNodeWithText(movie.name).assertIsDisplayed()
        compose.onNodeWithContentDescription("取消收藏 " + movie.name).performClick()
        compose.onNodeWithText("撤销").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(5000)
        compose.waitForIdle()
        assertEquals(listOf("2"), favorites.map { it.id })
    }

    @Test fun historyStaysHiddenDuringSyncAndReturnsOnFailure() {
        val record = WatchRecord(movie, "a", 0, 1000, 2000)
        var state by androidx.compose.runtime.mutableStateOf(AppState(history = listOf(record), removingHistory = setOf(movie.id)))
        compose.setContent { WatchTheme { StudioHistoryContent(state, {}, {}, {}) } }
        compose.onNodeWithTag("history:1").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(removingHistory = emptySet(), syncMessage = "同步失败") }
        compose.onNodeWithTag("history:1").assertIsDisplayed()
    }

    @Test fun historyGridLongPressDeletesOnlySelectedRecordWithoutPlaying() {
        var records by androidx.compose.runtime.mutableStateOf(listOf(WatchRecord(movie, "a", 0, 1000, 2000),
            WatchRecord(movie.copy(id = "2", name = "另一影片"), "b", 1, 3000, 5000)))
        var played = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHistoryContent(AppState(history = records), { played++ }, {}, { id -> records = records.filter { it.movie.id != id } })
        } } }
        val first = compose.onNodeWithTag("history:1").fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithTag("history:2").fetchSemanticsNode().boundsInRoot
        assertEquals(first.top, second.top, .1f)
        compose.onNodeWithTag("history:1").performTouchInput { longClick() }
        compose.onNodeWithTag("history-delete-overlay:1").assertIsDisplayed()
        assertEquals(2, records.size)
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithTag("history-delete-overlay:1").assertDoesNotExist()
        assertEquals(2, records.size)
        compose.onNodeWithTag("history:1").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("删除测试影片的观看记录").performClick()
        compose.onNodeWithText("撤销").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(5000)
        compose.onNodeWithTag("history:1").assertDoesNotExist()
        compose.onNodeWithTag("history:2").assertExists()
        assertEquals(listOf("2"), records.map { it.movie.id })
        assertEquals(0, played)
    }
    @Test fun profileDoesNotDisplayHistoryEvenWhenRecordsExist() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioProfileContent(AppState(history = listOf(WatchRecord(movie, "a", 0, 1000, 2000))), {}, {})
        } } }
        compose.onNodeWithTag("history-grid").assertDoesNotExist()
        compose.onNodeWithTag("history:1").assertDoesNotExist()
        compose.onNodeWithText("应用设置").assertExists()
    }
    @Test fun failedPosterIsRequestedAgainAfterTheCardIsRecreated() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            repeat(2) { server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(404)) }
            val url = server.url("/missing-poster.jpg").toString()
            var visible by androidx.compose.runtime.mutableStateOf(true)
            var results = 0
            compose.setContent {
                WatchTheme {
                    if (visible) PosterImage(url, "测试封面", Modifier.requiredSize(110.dp, 165.dp), onResult = { results++ })
                }
            }

            compose.waitUntil(10_000) { compose.runOnIdle { }; results == 1 }
            compose.onNodeWithText("暂无封面").assertIsDisplayed()
            assertEquals(1, server.requestCount)
            compose.runOnIdle { visible = false }
            compose.onNodeWithText("暂无封面").assertDoesNotExist()
            compose.runOnIdle { visible = true }
            compose.waitUntil(10_000) { compose.runOnIdle { }; results == 2 }
            assertEquals(2, server.requestCount)
            compose.onNodeWithText("暂无封面").assertIsDisplayed()
        }
    }

    @Test fun absentPosterAddressImmediatelyShowsFallback() {
        var outcome: Boolean? = null
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(120.dp, 180.dp)) {
            StudioPoster(movie.copy(picture = " null ", backdrop = "undefined"), Modifier.requiredSize(120.dp, 180.dp),
                backdrop = true, onResult = { outcome = it })
        } } }
        compose.onNodeWithText("暂无封面").assertIsDisplayed()
        compose.runOnIdle { assertEquals(false, outcome) }
    }
    @Test fun episodeKeepsOriginalIndexAndChangingLineClampsEpisode() {
        var selected = Triple("", -1, false)
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioDetailContent(AppState(detail = info), {}, {}, {}, { line, episode, start -> selected = Triple(line, episode, start) })
        } } }
        compose.onNodeWithText("正序 ↑↓").assertDoesNotExist()
        compose.onNodeWithText("03").performClick()
        compose.runOnIdle { assertEquals(Triple("a", 2, true), selected) }
        compose.onNodeWithText("备用源").performClick()
        compose.runOnIdle { assertEquals(Triple("b", 0, false), selected) }
    }
    @Test fun scaledWideRailTouchTargetsDoNotActivateAdjacentRows() {
        var route = Screen.HOME
        compose.setContent { WatchTheme {
            androidx.compose.runtime.CompositionLocalProvider(LocalStudioScale provides (752f / 1920f)) {
                Box(Modifier.requiredSize(752.dp, 360.dp)) {
                    TvShell(AppState(screen = Screen.HOME), { route = it }, {}, remoteControls = false) {}
                }
            }
        } }
        compose.onNodeWithText("搜索").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(Screen.SEARCH, route) }
        compose.onNodeWithText("我的").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(Screen.MINE, route) }
        compose.onNodeWithText("直播").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(Screen.LIVE, route) }
    }
    @Test fun remotePlayerWhenPlayingFocusesPauseInsteadOfBack() {
        val remote = androidx.compose.runtime.mutableStateOf(false)
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            input = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.CompositionLocalProvider(LocalRemoteControls provides remote.value) {
                WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp)) {
                    StudioPlayerChrome(info, 5000, 12000, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> })
                } }
            }
        }
        compose.runOnIdle {
            input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            remote.value = true
        }
        compose.onNodeWithContentDescription("暂停").assertIsFocused()
        compose.onNodeWithContentDescription("返回").assertIsNotFocused()
    }
    @Test fun favoritesStartAtTopWithoutAccountAndAllItemsRemainInHorizontalRail() {
        val saved = (0..11).map { Movie("$it", "收藏$it") }
        var chosen = ""
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioProfileContent(AppState(favorites = saved), { chosen = it.id }, {})
        } } }
        compose.onNodeWithText("本地影迷").assertDoesNotExist()
        compose.onNodeWithText("本机记录 · 未开启云同步").assertDoesNotExist()
        compose.onNodeWithText("全部 >").assertDoesNotExist()
        compose.onNodeWithText("收起").assertDoesNotExist()
        compose.onNodeWithText("我的收藏 (12部)").assertIsDisplayed()
        compose.onNodeWithTag("favorites-rail").performScrollToIndex(11)
        compose.onNodeWithText("收藏11").performClick()
        compose.runOnIdle { assertEquals("11", chosen) }
    }
    @Test fun liveChromeHasNoTimelineSpeedOrEpisodesAndUsesGroupedChannelDrawer() {
        val channels = listOf(LiveChannel("a", "频道甲", "央视", "", listOf("file:///a")),
            LiveChannel("b", "频道乙", "央视", "", listOf("file:///b")), LiveChannel("c", "频道丙", "卫视", "", listOf("file:///c")))
        var chosen = ""
        var step = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp)) {
            StudioPlayerChrome(channels[0].playInfo(), 6000, 60000, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> },
                liveChannels = channels, onChannel = { chosen = it.id }, onLiveStep = { step = it })
        } } }
        compose.onNodeWithContentDescription("播放进度").assertDoesNotExist()
        compose.onNodeWithContentDescription("前进10秒").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放倍速").assertDoesNotExist()
        compose.onNodeWithContentDescription("选集").assertDoesNotExist()
        compose.onNodeWithContentDescription("向下换台").performClick()
        compose.runOnIdle { assertEquals(1, step) }
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("播放速度").assertDoesNotExist()
        compose.onNodeWithText("画面填充").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭面板").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("频道列表").performClick()
        compose.onNodeWithText("频道乙").assertIsDisplayed()
        compose.onNodeWithText("卫视").performClick()
        compose.onNodeWithText("频道丙").performClick()
        compose.runOnIdle { assertEquals("c", chosen) }
    }
    @Test fun playerSettingsDrawerFitsPortraitAndKeepsVodActions() {
        var selected = ""
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioPlayerChrome(info, 5000, 12000, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { line, _ -> selected = line })
        } } }
        compose.onNodeWithContentDescription("播放进度").assertExists()
        compose.onNodeWithContentDescription("切换线路").performClick()
        compose.onNodeWithText("备用源").performClick()
        compose.runOnIdle { assertEquals("b", selected) }
    }
    @Test fun revisionLiveStatusChangesWithPlaybackAndHidesWithControls() {
        var playing by androidx.compose.runtime.mutableStateOf(true)
        var visible by androidx.compose.runtime.mutableStateOf(true)
        var error by androidx.compose.runtime.mutableStateOf<String?>(null)
        val live = LiveChannel("a", "频道甲", "央视", "", listOf("file:///a")).playInfo()
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp)) {
            StudioPlayerChrome(live, 0, 0, playing, 1f, visible, {}, error, {}, {}, {}, {}, {}, {}, { _, _ -> })
        } } }
        compose.onNodeWithText("正在直播").assertExists()
        compose.runOnIdle { playing = false }
        compose.onNodeWithText("已暂停").assertExists()
        compose.onNodeWithText("正在直播").assertDoesNotExist()
        compose.runOnIdle { error = "网络不可用" }
        compose.onNodeWithText("线路不可用").assertExists()
        compose.runOnIdle { error = null; playing = true; visible = false }
        compose.onNodeWithText("正在直播").assertDoesNotExist()
    }
    @Test fun revisionPlayerSettingsHaveNoMuteOrInstructionParagraph() {
        val live = LiveChannel("a", "频道甲", "央视", "", listOf("file:///a")).playInfo()
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp)) {
            StudioPlayerChrome(live, 0, 0, false, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> })
        } } }
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("静音").assertDoesNotExist()
        compose.onNodeWithText("取消静音").assertDoesNotExist()
        compose.onNodeWithText("双击播放/暂停", substring = true).assertDoesNotExist()
        compose.onNodeWithText("画面填充").assertIsDisplayed()
    }
    @Test fun mobileSearchUsesSharedPosterCardsAndKeepsDetailAndPlayActions() {
        var detail = ""
        var played = ""
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioSearchContent(AppState(keyword = "测试", page = MoviePage(listOf(movie.copy(score = "9.2", year = "2026")))),
                { _, _ -> }, { detail = it.id }, { played = it.id }, {}, {}, {})
        } } }
        compose.onNodeWithText("9.2").assertIsDisplayed()
        compose.onNodeWithText("2026").assertIsDisplayed()
        compose.onNodeWithText("测试影片").performClick()
        compose.onNodeWithText("测试影片").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick) { it() }
        compose.runOnIdle { assertEquals("1", detail); assertEquals("1", played) }
    }
    @Test fun wideFullscreenSourceDrawerShowsSideProbeTimings() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) {
            StudioPlayerChrome(info, 5000, 12000, false, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> },
                lineProbes = mapOf("a" to ProbedLine("a", 170), "b" to ProbedLine("b", error = "超时")))
        } } }
        compose.onNodeWithContentDescription("切换线路").performClick()
        compose.onNode(hasText("主线路") and hasText("170ms")).assertIsDisplayed()
        compose.onNode(hasText("备用源") and hasText("超时")).assertIsDisplayed()
    }
    @Test fun smallPlayerAlignsCornerControlsInBothOrientations() {
        var wide by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { WatchTheme { androidx.compose.runtime.CompositionLocalProvider(LocalWideMode provides wide) {
            Box(Modifier.requiredSize(if (wide) 640.dp else 390.dp, 220.dp)) {
                InlinePlayerControls(true, 10_000, 60_000, {}, {}, onSeek = {}, onCast = {}, onBack = {})
            }
        } } }
        repeat(2) {
            val back = compose.onNodeWithContentDescription("返回").fetchSemanticsNode().boundsInRoot
            val cast = compose.onNodeWithContentDescription("投屏").fetchSemanticsNode().boundsInRoot
            val full = compose.onNodeWithContentDescription("全屏").fetchSemanticsNode().boundsInRoot
            assertEquals(back.center.y, cast.center.y, .5f)
            assertEquals(cast.center.x, full.center.x, .5f)
            compose.runOnIdle { wide = true }
        }
    }

    @Test fun smallPlayerHidesPlaybackToggleWhilePlaying() {
        var playing by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 221.dp)) {
            InlinePlayerControls(playing, 10_000, 60_000, { playing = !playing }, {}, onSeek = {})
        } } }
        val fullscreen = compose.onNodeWithContentDescription("全屏").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("播放").performClick()
        compose.onNodeWithContentDescription("暂停").assertDoesNotExist()
        assertEquals(fullscreen, compose.onNodeWithContentDescription("全屏").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("播放进度").assertExists()
    }
    @Test fun refineSpeedPanelAndSettingsAreSeparateAndClockPreferenceIsShared() {
        var mode = PlayerClockMode.CONTROLS
        compose.setContent { WatchTheme { androidx.compose.runtime.CompositionLocalProvider(LocalSetPlayerClockMode provides { mode = it }) {
            Box(Modifier.requiredSize(792.dp, 393.dp)) { StudioPlayerChrome(info, 5000, 12000, false, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> }) }
        } } }
        compose.onNodeWithContentDescription("播放倍速").performClick()
        compose.onNodeWithText("画面填充").assertDoesNotExist()
        compose.onNodeWithText("全屏时间提示").assertDoesNotExist()
        compose.onNodeWithContentDescription("关闭面板").performClick()
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("播放速度").assertDoesNotExist()
        compose.onNodeWithTag("player-settings-options").performScrollToNode(hasText("全屏时间提示"))
        compose.onNodeWithText("全屏时间提示").performClick()
        compose.onNodeWithTag("player-settings-options").performScrollToNode(hasText("始终显示"))
        compose.onNodeWithText("始终显示").performClick()
        compose.runOnIdle { assertEquals(PlayerClockMode.ALWAYS, mode) }
    }
    @Test fun overlaySeekPauseAndSourceDrawerKeepTheirActions() {
        var toggles = 0
        var seek = -1L
        var selected = ""
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp)) {
            StudioPlayerChrome(info, 5000, 12000, false, 1f, true, {}, null, {}, { toggles++ }, { seek = it }, {}, {}, {}, { line, _ -> selected = line })
        } } }
        compose.onNodeWithContentDescription("播放").performClick()
        compose.runOnIdle { assertEquals(1, toggles) }
        compose.onNodeWithContentDescription("前进10秒").performClick()
        compose.runOnIdle { assertEquals(12000L, seek) }
        compose.onNodeWithContentDescription("切换线路").performClick()
        compose.onNodeWithText("备用源").performClick()
        compose.runOnIdle { assertEquals("b", selected) }
    }
}
