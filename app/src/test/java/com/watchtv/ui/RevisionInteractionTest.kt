package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.*
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class RevisionInteractionTest {
    @Test fun televisionDetectionRecognizesLargeTouchlessProjectorsThatReportNormalMode() {
        val configuration = android.content.res.Configuration().apply {
            uiMode = android.content.res.Configuration.UI_MODE_TYPE_NORMAL
            touchscreen = android.content.res.Configuration.TOUCHSCREEN_NOTOUCH
            screenWidthDp = 1280
            screenHeightDp = 695
            screenLayout = android.content.res.Configuration.SCREENLAYOUT_SIZE_XLARGE
        }
        assertTrue(com.watchtv.usesTelevisionControls(configuration, false))
        configuration.touchscreen = android.content.res.Configuration.TOUCHSCREEN_FINGER
        assertFalse(com.watchtv.usesTelevisionControls(configuration, false))
        assertTrue(com.watchtv.usesTelevisionControls(configuration, true))
        configuration.touchscreen = android.content.res.Configuration.TOUCHSCREEN_NOTOUCH
        configuration.screenLayout = android.content.res.Configuration.SCREENLAYOUT_SIZE_NORMAL
        assertFalse(com.watchtv.usesTelevisionControls(configuration, false))
        configuration.uiMode = android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        assertTrue(com.watchtv.usesTelevisionControls(configuration, false))
    }
    @get:Rule val compose = createComposeRule()

    @Test fun televisionDeleteAndKeyboardInsertFollowCaretAndSelection() {
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioSearchContent(AppState(), { _, _ -> }, {}, {}, {}, {}, {}) }
        } } }
        val input = compose.onNodeWithTag("tv-search-query")
        input.performTextReplacement("ABCD")
        input.performTextInputSelection(TextRange(2))
        compose.onNodeWithText("删除").performClick()
        input.assertTextEquals("ACD")
        assertEquals(TextRange(1), input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        compose.onNodeWithText("X").performClick()
        input.assertTextEquals("AXCD")
        assertEquals(TextRange(2), input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        input.performTextInputSelection(TextRange(1, 3))
        compose.onNodeWithText("删除").performClick()
        input.assertTextEquals("AD")
        compose.onNodeWithText("退格").assertDoesNotExist()
    }

    @Test fun homeAnchorsIncludeRecommendationGroupsAndNeverNavigateToLibrary() {
        var navigations = 0
        val shelves = (1..5).map { index -> Shelf("推荐组$index", listOf(Movie("m$index", "影片$index")), id = "r$index", kind = "recommend") }
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(shelves = shelves, navigation = listOf(Category("wrong", "不该出现的分类")))), false,
                {}, { navigations++ }, {}, {}, {}, {})
        } } }
        compose.onNodeWithTag("home-anchor:recommend:r5").performScrollTo().performClick()
        compose.onNodeWithText("影片5").assertIsDisplayed()
        compose.onNodeWithText("不该出现的分类").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, navigations) }
    }

    @Test fun wideCarouselDoesNotAppendOtherShelfMovies() {
        val hero = Movie("banner", "唯一轮播")
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioHomeContent(AppState(home = Home(banners = listOf(hero),
                shelves = listOf(Shelf("其他推荐", listOf(Movie("other", "不属于轮播")))))), true, {}, {}, {}, {}, {}, {}) }
        } } }
        compose.mainClock.advanceTimeBy(100)
        compose.onNode(hasText("不属于轮播") and hasAnyAncestor(hasTestTag("tv-hero-thumbnails"))).assertDoesNotExist()
        compose.onNode(hasText("唯一轮播") and hasAnyAncestor(hasTestTag("tv-hero-thumbnails"))).assertExists()
        compose.mainClock.autoAdvance = true
    }
    @Test fun carouselBadgeTracksCompletionAndMetadataShowsYearInsteadOfDuplicateCount() {
        var movie by mutableStateOf(Movie("hero-state", "状态样例", category = "国产剧", year = "2026", score = "9.2", remarks = "更新至8集", episodeCount = 8, completed = false, subTitle = "独播"))
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = Home(banners = listOf(movie))), false, {}, {}, {}, {}, {}, {})
        } } }
        compose.onAllNodesWithText("更新至8集").assertCountEquals(1)
        compose.onNodeWithText("国产剧 · 评分 9.2 · 2026").assertExists()
        compose.runOnIdle { movie = movie.copy(completed = true) }
        compose.onAllNodesWithText("共8集").assertCountEquals(1)
        compose.onNodeWithText("更新至8集").assertDoesNotExist()
    }
    @Config(qualifiers = "w393dp-h774dp-port-mdpi")
    @Test fun portraitHomeHistoryEntryIsLeftOfSearchAndOpensASecondaryPage() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        val owner = ViewModelStore().apply { put("history-navigation", model) }
        model.navigate(Screen.HOME)
        compose.setContent {
            val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) { WatchApp(state, model, false) } }
        }
        val history = compose.onNodeWithContentDescription("观看历史").fetchSemanticsNode().boundsInRoot
        val search = compose.onNodeWithContentDescription("搜索").fetchSemanticsNode().boundsInRoot
        assertTrue(history.right <= search.left)
        compose.onNodeWithContentDescription("观看历史").performClick()
        compose.onNodeWithTag("history-grid").assertExists()
        compose.onNodeWithTag("primary-navigation").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle { assertEquals(Screen.HOME, model.state.value.screen); model.navigate(Screen.MINE) }
        compose.onNodeWithTag("history-grid").assertDoesNotExist()
        compose.runOnIdle { owner.clear() }
    }

    @Test fun settingsCacheNeedsConfirmationAndAnimationToggleIsRemoved() {
        var clears = 0
        var bytes by mutableLongStateOf(2_621_440L)
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioSettingsContent(AppState(cacheSizeBytes = bytes), {}, {}, onClearCache = { clears++; bytes = 0 })
        } } }
        compose.onNodeWithText("页面切换动效").assertDoesNotExist()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("清理缓存"))
        compose.onNodeWithText("清理缓存").assert(hasText("2.50 MB  ›")).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0, clears) }
        compose.onNodeWithText("清理首页、频道列表、卡片和图片缓存，保留收藏和观看记录。")
            .performTouchInput { click() }
        compose.onNodeWithText("清理缓存？").assertIsDisplayed()
        compose.onNode(isDialog()).performTouchInput { click(androidx.compose.ui.geometry.Offset(20f, 20f)) }
        compose.onNodeWithText("清理缓存？").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, clears) }
        compose.onNodeWithText("清理缓存").performScrollTo().performClick()
        compose.onNodeWithText("确认清理").performClick()
        compose.runOnIdle { assertEquals(1, clears) }
        compose.onNodeWithText("清理缓存").assert(hasText("0.00 MB  ›"))
    }
    @Config(qualifiers = "w393dp-h774dp-port-mdpi")
    @Test fun dialogSlidesBetweenScreenBottomAndCenterWhenAnOptionIsChosen() {
        var open by mutableStateOf(true)
        var selected = 0
        var accepted = 0
        val workDone = CompletableDeferred<Unit>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            WatchTheme {
                if (open) AnimatedStudioDialog({ open = false }) { dismiss ->
                    Box(Modifier.size(240.dp, 120.dp).testTag("motion-card")) {
                        FocusButton("确认选择", onClick = {
                            dismiss { selected++; workDone.await(); accepted++ }
                        })
                    }
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        val dialog = compose.onNode(isDialog()).getUnclippedBoundsInRoot()
        val card = compose.onNodeWithTag("motion-card", useUnmergedTree = true)
        val initial = card.getUnclippedBoundsInRoot()
        compose.mainClock.advanceTimeBy(100)
        val moving = card.getUnclippedBoundsInRoot()
        compose.mainClock.advanceTimeBy(250)
        val settled = card.getUnclippedBoundsInRoot()

        assertTrue("The card starts below the viewport: $initial, $dialog", initial.top >= dialog.bottom - 1.dp)
        assertTrue(moving.top < initial.top)
        assertTrue(moving.top > settled.top)
        assertEquals((dialog.top.value + dialog.bottom.value) / 2f, (settled.top.value + settled.bottom.value) / 2f, 1f)
        assertEquals((dialog.left.value + dialog.right.value) / 2f, (settled.left.value + settled.right.value) / 2f, 1f)

        compose.onNodeWithText("确认选择").performClick()
        compose.runOnIdle { assertEquals(1, selected); assertEquals(0, accepted) }
        compose.mainClock.advanceTimeBy(250)
        assertEquals(settled, card.getUnclippedBoundsInRoot())
        compose.onNodeWithText("确认选择").performClick()
        compose.runOnIdle {
            assertEquals(1, selected)
            workDone.complete(Unit)
        }
        compose.runOnIdle { assertEquals(1, accepted) }

        val positions = List(8) {
            compose.mainClock.advanceTimeByFrame()
            card.getUnclippedBoundsInRoot().top
        }
        assertTrue("The card moves downward before leaving: $positions from ${settled.top}",
            positions.any { it > settled.top && it < dialog.bottom })
        compose.runOnIdle { assertEquals(1, accepted) }

        compose.mainClock.advanceTimeBy(220)
        card.assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, accepted) }
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun landscapeHistoryIsPrimaryAndKeepsTheSidebar() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        val owner = ViewModelStore().apply { put("wide-history-navigation", model) }
        model.navigate(Screen.HOME)
        compose.setContent {
            val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(960.dp, 540.dp)) { WatchApp(state, model, false) } }
        }
        compose.onNodeWithText("历史").performClick()
        compose.onNodeWithTag("history-grid").assertExists()
        compose.onNodeWithTag("primary-navigation").assertExists()
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        compose.onNodeWithText("首页").performClick()
        compose.runOnIdle { assertEquals(Screen.HOME, model.state.value.screen); owner.clear() }
    }
    @Test fun startupOffersRetryOnlyOnFailure() {
        val error = androidx.compose.runtime.mutableStateOf<String?>(null)
        compose.setContent { WatchTheme { StartupScreen(error.value, {}, {}) } }
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithText("重试").assertDoesNotExist()
        compose.onNodeWithText("重新加载").assertDoesNotExist()
        compose.onNodeWithText("连接站点所需时间较长").assertDoesNotExist()
        compose.runOnIdle { error.value = "连接超时" }
        compose.onNodeWithText("重新加载").assertIsDisplayed()
    }
    @Test fun tabletHeroKeepsRowsFixedAcrossSeriesAndMovies() {
        var film by mutableStateOf(Movie("hero", "此刻的生活", category = "国产剧", episodeCount = 30, description = "剧情"))
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .55f) {
            Box(Modifier.requiredSize(1024.dp, 768.dp)) { StudioHomeContent(AppState(home = Home(banners = listOf(film))), true, {}, {}, {}, {}, {}, {}) }
        } } }
        fun positions() = listOf(
            compose.onNodeWithTag("wide-hero-title").fetchSemanticsNode().boundsInRoot.top,
            compose.onNodeWithTag("tv-hero-synopsis").fetchSemanticsNode().boundsInRoot.top,
            compose.onNodeWithText("▶ 立即播放").fetchSemanticsNode().boundsInRoot.top
        )
        compose.onNodeWithText("共30集", useUnmergedTree = true).assertExists()
        val series = positions()
        compose.runOnIdle { film = Movie("hero", "七犬特攻", category = "喜剧片", description = "剧情", score = "8.1") }
        compose.onNodeWithText("共30集", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(series, positions())
        compose.runOnIdle { film = Movie("hero", "长标题".repeat(10)) }
        assertEquals(series.last(), compose.onNodeWithText("▶ 立即播放").fetchSemanticsNode().boundsInRoot.top, .1f)
        assertEquals(series.first(), compose.onNodeWithTag("wide-hero-title").fetchSemanticsNode().boundsInRoot.top, .1f)
    }
    @Test fun wideHeroKeepsActionsFixedWhenSynopsisAndCreditsChange() {
        var movie by mutableStateOf(Movie("hero-layout", "标题", description = "短简介"))
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioHomeContent(AppState(home = Home(banners = listOf(movie))), true, {}, {}, {}, {}, {}, {}) }
        } } }
        val before = compose.onNodeWithText("▶ 立即播放").fetchSemanticsNode().boundsInRoot
        val synopsis = compose.onNodeWithTag("tv-hero-synopsis").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { movie = movie.copy(description = "完整剧情描述".repeat(100), actor = "演员甲", director = "导演乙") }
        assertEquals(before, compose.onNodeWithText("▶ 立即播放").fetchSemanticsNode().boundsInRoot)
        assertEquals(synopsis, compose.onNodeWithTag("tv-hero-synopsis").fetchSemanticsNode().boundsInRoot)
    }
    @Test fun statusHasEqualTopAndRightMargins() {
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(960.dp, 60.dp)) { TvTopBar() } } }
        val bounds = compose.onNodeWithTag("tv-status").fetchSemanticsNode().boundsInRoot
        assertEquals(bounds.top, 960f - bounds.right, .1f)
    }
    @Test fun pendingDetailShowsCatalogSynopsisUntilFullTextArrives() {
        val movie = Movie("detail-layout", "影片", description = "卡片短摘要")
        var state by mutableStateOf(AppState(busy = true, detail = PlayInfo(movie, emptyList(), "", 0, "")))
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalStudioScale provides .5f) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioDetailContent(state, {}, {}, {}, { _, _, _ -> }) }
        } } }
        compose.onNodeWithText("卡片短摘要").assertExists()
        val before = compose.onNodeWithTag("detail-synopsis").fetchSemanticsNode().boundsInRoot.height
        val description = "完整剧情".repeat(150)
        compose.runOnIdle { state = state.copy(busy = false, detail = PlayInfo(movie.copy(description = description),
            listOf(PlayLine("a", "线路", listOf(Episode("01", "file:///offline")))), "a", 0, "file:///offline")) }
        compose.onNodeWithText("卡片短摘要").assertDoesNotExist()
        compose.onNodeWithText("完整剧情", substring = true).assertExists()
        compose.onNodeWithText("展开", substring = true).assertHasClickAction()
        assertEquals(before, compose.onNodeWithTag("detail-synopsis").fetchSemanticsNode().boundsInRoot.height, 1f)
    }

    @Test fun synopsisHasAnInlineTailAndTheWholeBlockTogglesByTouchAndDpad() {
        var expanded by mutableStateOf(false)
        lateinit var input: androidx.compose.ui.input.InputModeManager
        val body = "这是第一句。" + "一场🌧️过后，沿着小路一路往南。".repeat(12)
        compose.setContent {
            input = androidx.compose.ui.platform.LocalInputModeManager.current
            WatchTheme { Box(Modifier.width(302.dp)) { DetailSynopsis(body, false, expanded) { expanded = !expanded } } }
        }
        val text = compose.onNodeWithTag("detail-synopsis")
        text.assertTextContains("展开", substring = true)
        val result = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
        assertEquals(3, result.single().lineCount)
        assertFalse(result.single().hasVisualOverflow)
        text.performTouchInput { click(androidx.compose.ui.geometry.Offset(8f, 8f)) }
        text.assertTextContains(body, substring = true).assertTextContains("收起", substring = true)
        compose.runOnIdle { input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
        text.performSemanticsAction(SemanticsActions.RequestFocus) { it() }.assertIsFocused()
        text.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }
        text.assertTextContains("展开", substring = true)
        compose.runOnIdle { assertFalse(expanded) }
    }
    @Test fun portraitChannelSelectionDoesNotWaitForThePlayer() {
        val catalog = LiveCatalog(listOf(ChannelPresentation("频道甲", "目录"), ChannelPresentation("频道乙", "目录")))
        var selected by mutableStateOf<String?>(null)
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 800.dp)) {
            StudioLiveContent(catalog, selectedChannelId = selected) { selected = it.id }
        } } }
        compose.onNodeWithText("频道甲").performClick().assertIsSelected()
        compose.onNodeWithText("频道乙").performClick().assertIsSelected()
        compose.onNodeWithText("频道甲").assertIsNotSelected()
    }
    @Test fun passwordVisibilityIsAnIconAndTheThreeLabelsLineUp() {
        compose.setContent { WatchTheme { Column(Modifier.width(360.dp)) {
            AccountInput("当前密码", "", true, hint = "旧密码") {}
            AccountInput("新密码", "", true, hint = "输入新密码") {}
            AccountInput("确认密码", "", true, hint = "再次确认") {}
            LoginField("密码", "登录密码", "example", true, true, null, {})
        } } }
        val left = listOf("旧密码", "输入新密码", "再次确认").map {
            compose.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left
        }
        assertEquals(1, left.distinct().size)
        compose.onNodeWithText("显示").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("显示密码", useUnmergedTree = true).assertCountEquals(4)[3].performClick()
        compose.onNodeWithContentDescription("隐藏密码", useUnmergedTree = true).assertHasClickAction()
    }

    @Test fun liveFullscreenBackKeepsPlayerAndSmallWindowCanSwitchLines() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        val owner = ViewModelStore().apply { put("model", model) }
        val live = LiveChannel("a", "直播频道", "电视", "", listOf("file:///first", "file:///second")).playInfo()
        model.previewLive(live)
        val token = model.state.value.liveAttemptId
        lateinit var current: PlaybackSession
        compose.setContent { val state by model.state.collectAsState()
            val session = rememberPlaybackSession(state.livePlayback, 0, false, { _, _ -> }, { _, _, _ -> }, restartToken = state.liveAttemptId)!!
            current = session
            WatchTheme { Box(Modifier.requiredSize(if (state.screen == Screen.LIVE_PLAYER) 792.dp else 393.dp, 393.dp)) {
                if (state.screen == Screen.LIVE_PLAYER) PlayerScreen(session.info, 0, false, model::selectLiveLine, { _, _ -> }, model::back, session = session)
                else PlayerScreen(session.info, 0, false, model::selectLiveLine, { _, _ -> }, model::back, session = session, embedded = true, onFullscreen = { model.playLive(session.info) })
            } }
        }
        val original = current.player
        compose.onNodeWithContentDescription("全屏").performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle {
            assertEquals(Screen.LIVE, model.state.value.screen)
            assertEquals(live, model.state.value.livePlayback)
            assertEquals(token, model.state.value.liveAttemptId)
            assertSame(original, current.player)
            current.controls = true
        }
        val sources = compose.onNodeWithContentDescription("切换线路").fetchSemanticsNode().boundsInRoot
        val fullscreen = compose.onNodeWithContentDescription("全屏").fetchSemanticsNode().boundsInRoot
        assertTrue(sources.bottom < fullscreen.top)
        compose.onNodeWithContentDescription("切换线路").performClick()
        compose.onNodeWithText("共 1 集").assertDoesNotExist()
        compose.onNodeWithText("线路 2").performClick()
        compose.runOnIdle { assertEquals("live-1", model.state.value.livePlayback!!.lineId); owner.clear() }
    }

    @Test fun liveShowsOnlyResumeInCenterAndKeepsProgrammeVisibleOnFailure() {
        val channel = LiveChannel("a", "频道甲", "央视", "", listOf("file:///a"))
        var error by mutableStateOf<String?>(null)
        var playing by mutableStateOf(true)
        var toggles = 0
        val now = 100_000L
        val guide = LiveGuideUiState(mapOf("a" to ChannelSchedule(emptyList(), "", listOf(EpgProgramme(0, 200_000, "当前节目")))), nowMs = now)
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalLiveGuide provides guide, LocalLiveSwitchMessage provides "旧线路失败，已自动切换") {
            Box(Modifier.requiredSize(792.dp, 393.dp)) { StudioPlayerChrome(channel.playInfo(), 0, 0, playing, 1f, true, {}, error, {}, { toggles++; playing = !playing }, {}, {}, {}, {}, { _, _ -> }, liveChannels = listOf(channel)) }
        } } }
        compose.onNodeWithContentDescription("暂停").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放").assertDoesNotExist()
        compose.runOnIdle { playing = false }
        val resume = compose.onNodeWithContentDescription("播放").fetchSemanticsNode().boundsInRoot
        assertEquals(196.5f, resume.center.y, 3f)
        compose.runOnIdle { assertEquals(0, toggles); error = "当前线路不可用，请切线" }
        compose.onNodeWithText("线路不可用").assertIsDisplayed()
        compose.onNodeWithText("正播：当前节目").assertIsDisplayed()
        compose.onNodeWithText("旧线路失败，已自动切换").assertDoesNotExist()
        val status = compose.onNodeWithText("线路不可用").fetchSemanticsNode().boundsInRoot
        val info = compose.onNodeWithTag("live-channel-information").fetchSemanticsNode().boundsInRoot
        assertTrue(status.bottom < info.top)
    }
}
