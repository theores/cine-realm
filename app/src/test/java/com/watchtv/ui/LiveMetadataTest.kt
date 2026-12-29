package com.watchtv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.watchtv.AppState
import com.watchtv.data.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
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
class LiveMetadataTest {
    @get:Rule val compose = createComposeRule()
    private val now = EpgXml.time("20261128123000 +0800")!!
    private val schedule = ChannelSchedule(emptyList(), "", listOf(
        EpgProgramme(now - 7_200_000, now - 3_600_000, "早间节目"),
        EpgProgramme(now - 1_800_000, now + 1_800_000, "午间节目"),
        EpgProgramme(now + 1_800_000, now + 3_600_000, "下午节目"),
        EpgProgramme(now + 5 * 3_600_000, now + 6 * 3_600_000, "晚间节目")))

    @Test fun dayGuideLoadingCanRetryAndAnchorsTheCurrentProgramme() {
        val result = kotlinx.coroutines.CompletableDeferred<ChannelSchedule>()
        var calls = 0
        val fetch: suspend (String) -> ChannelSchedule? = {
            if (++calls == 1) result.await()
            else ChannelSchedule(emptyList(), "", (-48..5).map { i ->
                EpgProgramme(now + i * 60_000L, now + (i + 1) * 60_000L, "节目 $i")
            })
        }
        compose.setContent { WatchTheme { CompositionLocalProvider(
            LocalLiveGuide provides LiveGuideUiState(nowMs = now), LocalDayGuide provides fetch
        ) { LiveGuideDialog("频道", emptyList(), null, "今日暂无节目单", "a") {} } } }
        compose.onNodeWithText("正在加载节目单…").assertIsDisplayed()
        compose.onNodeWithText("今日暂无节目单").assertDoesNotExist()
        compose.runOnIdle { result.completeExceptionally(java.io.IOException()) }
        compose.onNodeWithText("重试加载全天节目").performClick()
        compose.onNodeWithText("节目 0").assertIsDisplayed()
    }

    @Test fun portraitDirectoryShowsCurrentNextAndOpensTheChannelOnly() {
        var plays = 0
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalLiveGuide provides LiveGuideUiState(nowMs = now)) {
            Box(Modifier.requiredSize(393.dp, 774.dp)) { StudioLiveContent(listOf(ChannelPresentation("频道甲", "央视", schedule = schedule))) { plays++ } }
        } } }
        compose.onNodeWithText("正播：午间节目").assertIsDisplayed()
        compose.onNodeWithTag("programme-progress", useUnmergedTree = true).assertIsDisplayed()
            .assertRangeInfoEquals(androidx.compose.ui.semantics.ProgressBarRangeInfo(.5f, 0f..1f))
        compose.onNode(hasText("下午节目", substring = true)).assertIsDisplayed()
        compose.onNodeWithContentDescription("查看频道甲节目单").assertDoesNotExist()
        compose.onNodeWithText("频道甲").performTouchInput { click(center) }
        compose.onNodeWithTag("live-programme-dialog").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, plays) }
    }

    @Test fun playerChannelPanelAlsoOffersGuideWithoutChangingChannel() {
        val channel = LiveChannel("a", "频道甲", "央视", "", listOf("file:///unused"), epgUrls = listOf("https://example.test/epg.gz"))
        var chosen = ""
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalLiveGuide provides LiveGuideUiState(mapOf("a" to schedule), nowMs = now)) {
            Box(Modifier.requiredSize(792.dp, 500.dp)) { StudioPlayerChrome(channel.playInfo(), 0, 0, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> },
                liveChannels = listOf(channel), onChannel = { chosen = it.id }) }
        } } }
        compose.onNodeWithContentDescription("频道列表").performClick()
        compose.onNodeWithContentDescription("查看频道甲节目单").performClick()
        compose.onNodeWithTag("live-programme-dialog").assertIsDisplayed()
        compose.onNodeWithText("频道甲 · 节目单").assertExists()
        compose.onNodeWithTag("live-programme-list").performScrollToIndex(3)
        compose.onNodeWithText("晚间节目").assertIsDisplayed()
        compose.onNodeWithTag("live-programme-list").performScrollToIndex(0)
        compose.onNodeWithText("早间节目").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("关闭面板").onLast().performClick()
        compose.onNodeWithTag("live-programme-dialog").assertDoesNotExist()
        compose.runOnIdle { assertEquals("", chosen) }
    }

    @Test fun refreshingTheTvGuideKeepsTheUserOnTheFocusedProgramme() {
        var current by mutableStateOf(schedule)
        var visible by mutableStateOf(false)
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalLiveGuide provides LiveGuideUiState(nowMs = now)) {
                if (visible) LiveGuideDialog("频道甲", emptyList(), current, "") {}
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); visible = true }
        fun programme(title: String) = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus) and
            hasAnyDescendant(hasText(title)))
        programme("下午节目").performSemanticsAction(SemanticsActions.RequestFocus) { it() }.assertIsFocused()
        compose.runOnIdle {
            current = schedule.copy(programmes = schedule.programmes.map {
                if (it.title == "下午节目") it.copy(title = "下午节目更新") else it
            } + EpgProgramme(now + 7_200_000, now + 8_200_000, "新节目"))
        }
        programme("下午节目更新").assertIsFocused()
    }

    @Test fun brokenPrimaryLogoFallsBackAndUsesRealImageWithoutSkeleton() {
        val bitmap = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        val bytes = java.io.ByteArrayOutputStream().use { output -> bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output); output.toByteArray() }
        bitmap.recycle()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(bytes)))
            server.start()
            compose.setContent { WatchTheme { ChannelLogo(listOf(server.url("/broken").toString(), server.url("/working.png").toString()), "测试频道", Modifier.requiredSize(40.dp, 40.dp).testTag("logo-fixture")) } }
            compose.waitUntil(10_000) {
                compose.waitForIdle()
                compose.onNodeWithTag("logo-fixture").fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "台标已加载"
            }
            assertEquals(2, server.requestCount)
            compose.onNodeWithTag("poster-skeleton").assertDoesNotExist()
        }
    }

    @Test fun hiddenRetainedPageDoesNotFetchPostersAndKeepsTheSuccessfulPainter() {
        val bitmap = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        val bytes = java.io.ByteArrayOutputStream().use { output -> bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output); output.toByteArray() }
        bitmap.recycle()
        val active = androidx.compose.runtime.mutableStateOf(false)
        val results = mutableListOf<Boolean>()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(bytes)))
            server.start()
            compose.setContent { CompositionLocalProvider(LocalPageActive provides active.value) {
                PosterImage(server.url("/visible-only.png").toString(), null, Modifier.requiredSize(40.dp), onResult = results::add)
            } }
            compose.waitForIdle()
            assertNull(server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(results.isEmpty())
            compose.runOnIdle { active.value = true }
            compose.waitUntil(10_000) { compose.waitForIdle(); results.size == 1 }
            assertEquals(listOf(true), results)
            assertEquals(1, server.requestCount)
            compose.runOnIdle { active.value = false }
            compose.waitForIdle()
            compose.runOnIdle { active.value = true }
            compose.waitForIdle()
            assertEquals(listOf(true), results)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun homeUsesManagedCategoriesAndRecommendationTitlesWithoutInventedMoreLinks() {
        var category = ""
        val home = Home(shelves = listOf(Shelf("编辑精选", listOf(Movie("a", "推荐影片")), id = "rec-a", kind = "recommend")),
            navigation = listOf(Category("9", "短剧专区")))
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            StudioHomeContent(AppState(home = home), false, {}, { category = it }, {}, {}, {}, {})
        } } }
        compose.onNodeWithTag("home-anchor:recommend:rec-a").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("", category) }
        compose.onNodeWithText("短剧专区").assertDoesNotExist()
        compose.onNodeWithText("猜你喜欢").assertDoesNotExist()
        compose.onNodeWithText("查看全部 >").assertDoesNotExist()
        compose.onAllNodesWithText("编辑精选").onLast().performScrollTo().assertIsDisplayed()
    }
    @Test fun fastGuideIsVisibleBeforeSlowGuideCompletesAndFinalSourcePriorityIsPreserved() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv-live", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val owner = androidx.lifecycle.ViewModelStore()
        val releaseSlow = java.util.concurrent.CountDownLatch(1)
        MockWebServer().use { server ->
            val format = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            val current = System.currentTimeMillis()
            val start = format.format(java.util.Date(current - 3_600_000))
            val stop = format.format(java.util.Date(current + 3_600_000))
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val slow = request.requestUrl!!.encodedPath == "/slow.xml"
                    if (slow) releaseSlow.await(15, java.util.concurrent.TimeUnit.SECONDS)
                    val title = if (slow) "优先源节目" else "快速源节目"
                    return MockResponse().setBody("""<tv><channel id="shared"><display-name>共享频道</display-name></channel><programme channel="shared" start="$start" stop="$stop"><title>$title</title></programme></tv>""")
                }
            }
            server.start()
            val slow = server.url("/slow.xml").toString()
            val fast = server.url("/fast.xml").toString()
            val store = LiveSourceStore(app)
            store.save(listOf(LiveSubscription("epg-progressive", "测试订阅", server.url("/channels").toString())))
            store.cache("epg-progressive", listOf(
                LiveChannel("combined", "频道甲", "测试", "", listOf(server.url("/combined").toString()), tvgId = "shared", epgUrls = listOf(slow, fast)),
                LiveChannel("missing", "未收录频道", "测试", "", listOf(server.url("/missing").toString()), tvgId = "absent", epgUrls = listOf(fast)),
                LiveChannel("fast", "频道乙", "测试", "", listOf(server.url("/fast").toString()), tvgId = "shared", epgUrls = listOf(fast))))
            lateinit var model: LiveSourceViewModel
            var guide by mutableStateOf<LiveSourceViewModel?>(null)
            compose.setContent { guide?.let { LiveGuideScope(it.state.collectAsState().value, it) {} } }
            try {
                compose.runOnIdle { model = LiveSourceViewModel(app); owner.put("live-epg-progressive", model) }
                compose.waitUntil(5_000) { compose.waitForIdle(); model.state.value.channels.size == 3 }
                assertFalse(model.state.value.epgBusy)
                assertEquals(0, server.requestCount)
                compose.runOnIdle { guide = model }
                compose.waitUntil(5_000) { compose.waitForIdle(); model.state.value.schedules.size == 2 }
                assertTrue(model.state.value.epgBusy)
                assertEquals("快速源节目", model.state.value.schedules["combined"]!!.current(current)!!.title)
                releaseSlow.countDown()
                compose.waitUntil(10_000) { compose.waitForIdle(); !model.state.value.epgBusy }
                assertEquals("优先源节目", model.state.value.schedules["combined"]!!.current(current)!!.title)
                assertEquals("快速源节目", model.state.value.schedules["fast"]!!.current(current)!!.title)
                assertFalse("缺少频道无需强制重拉节目单", model.state.value.schedules.containsKey("missing"))
                assertFalse(model.state.value.epgIncomplete)
                assertFalse(model.state.value.epgFailed)
            } finally { releaseSlow.countDown(); compose.runOnIdle { owner.clear() } }
        }
    }

    @Test fun liveGuideLoadsEverySourceBeyondTheOldEightUrlLimit() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv-live", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val owner = androidx.lifecycle.ViewModelStore()
        MockWebServer().use { server ->
            val format = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            val current = System.currentTimeMillis()
            val start = format.format(java.util.Date(current - 3_600_000))
            val stop = format.format(java.util.Date(current + 3_600_000))
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val index = request.requestUrl!!.pathSegments.last().substringBefore('.')
                    return MockResponse().setBody("""<tv><channel id="id$index"><display-name>频道$index</display-name></channel><programme channel="id$index" start="$start" stop="$stop"><title>节目$index</title></programme></tv>""")
                }
            }
            server.start()
            val store = LiveSourceStore(app)
            store.save(listOf(LiveSubscription("epg-many", "测试订阅", server.url("/channels").toString())))
            store.cache("epg-many", (0..8).map { index -> LiveChannel("c$index", "频道$index", "测试", "",
                listOf(server.url("/stream$index").toString()), tvgId = "id$index", epgUrls = listOf(server.url("/$index.xml").toString())) })
            lateinit var model: LiveSourceViewModel
            var guide by mutableStateOf<LiveSourceViewModel?>(null)
            compose.setContent { guide?.let { LiveGuideScope(it.state.collectAsState().value, it) {} } }
            try {
                compose.runOnIdle { model = LiveSourceViewModel(app); owner.put("live-epg", model); guide = model }
                compose.waitUntil(10_000) { compose.waitForIdle(); !model.state.value.epgBusy && model.state.value.schedules.size == 9 }
                assertEquals(9, server.requestCount)
                assertEquals("节目8", model.state.value.schedules["c8"]!!.current(current)!!.title)
                assertFalse(model.state.value.epgIncomplete)
                assertEquals(5 * 60_000L, LiveState(epgIncomplete = true).guideRefreshIntervalMs())
                assertEquals(4 * 3_600_000L, LiveState().guideRefreshIntervalMs())
            } finally { compose.runOnIdle { owner.clear() } }
        }
    }
}
