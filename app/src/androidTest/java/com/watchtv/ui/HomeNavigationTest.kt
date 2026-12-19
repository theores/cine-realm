package com.watchtv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.foundation.layout.requiredSize
import com.watchtv.data.Home
import com.watchtv.data.Movie
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import com.watchtv.AppState
import com.watchtv.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class HomeNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun measureConfiguredPrimaryNavigationFirstDraw() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("measurePrimaryNavigation") == "true")
        val model = com.watchtv.AppViewModel(InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as android.app.Application)
        val owner = androidx.lifecycle.ViewModelStore().apply { put("navigation-measure", model) }
        val requested = java.util.concurrent.atomic.AtomicReference<Screen?>(null)
        val tappedAt = java.util.concurrent.atomic.AtomicLong(0)
        val firstDrawMs = java.util.concurrent.atomic.AtomicLong(-1)
        val composedMs = java.util.concurrent.atomic.AtomicLong(-1)
        val appliedMs = java.util.concurrent.atomic.AtomicLong(-1)
        val cardLimit = InstrumentationRegistry.getArguments().getString("libraryCardLimit")?.toIntOrNull()
        val traceNavigation = InstrumentationRegistry.getArguments().getString("tracePrimaryNavigation") == "true"
        val navigationRounds = InstrumentationRegistry.getArguments().getString("navigationRounds")?.toIntOrNull()?.coerceIn(1, 10) ?: 2
        val navigationBudgetMs = InstrumentationRegistry.getArguments().getString("navigationBudgetMs")?.toLongOrNull()
        lateinit var navigationInput: InputModeManager
        try {
            compose.setContent {
            navigationInput = LocalInputModeManager.current
                val state by model.state.collectAsState()
                val uiState = if (cardLimit != null && state.screen == Screen.LIBRARY)
                    state.copy(autoLoad = false, page = state.page.copy(movies = state.page.movies.take(cardLimit))) else state
                if (tappedAt.get() > 0 && state.screen == requested.get()) {
                    composedMs.compareAndSet(-1, (System.nanoTime() - tappedAt.get()) / 1_000_000)
                }
                SideEffect {
                    if (tappedAt.get() > 0 && uiState.screen == requested.get()) {
                        appliedMs.compareAndSet(-1, (System.nanoTime() - tappedAt.get()) / 1_000_000)
                    }
                }
                WatchTheme {
                    Box(Modifier.fillMaxSize().pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (requested.get() != null && event.changes.any { it.changedToUpIgnoreConsumed() }) tappedAt.set(System.nanoTime())
                            }
                        }
                    }.drawWithContent {
                        drawContent()
                        val started = tappedAt.get()
                        if (started > 0 && uiState.screen == requested.get()) {
                            firstDrawMs.compareAndSet(-1, (System.nanoTime() - started) / 1_000_000)
                        }
                    }) { WatchApp(uiState, model, true) }
                }
            }
            compose.waitUntil(45_000) { model.state.value.screen == Screen.HOME && !model.state.value.busy }
            if (InstrumentationRegistry.getArguments().getString("awaitLibraryPrefetch") == "true") {
                compose.waitUntil(45_000) { model.state.value.categories.isNotEmpty() && model.state.value.page.movies.isNotEmpty() }
            }
            requested.set(Screen.LIBRARY)
            compose.onNodeWithText("片库").performTouchInput { click() }
            compose.waitUntil(10_000) { firstDrawMs.get() >= 0 }
            InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                putString("stream", "WATCHTV_NAV_FIRST_ENTRY target=LIBRARY firstDrawMs=${firstDrawMs.get()} dataReady=${!model.state.value.busy && model.state.value.page.movies.isNotEmpty()}")
            })
            if (navigationBudgetMs != null && InstrumentationRegistry.getArguments().getString("awaitLibraryPrefetch") == "true") {
                org.junit.Assert.assertTrue("片库首次进入 ${firstDrawMs.get()}ms 超过预算 ${navigationBudgetMs}ms", firstDrawMs.get() <= navigationBudgetMs)
            }
            requested.set(null)
            compose.waitUntil(45_000) { !model.state.value.busy && model.state.value.page.movies.isNotEmpty() }
            compose.runOnIdle { model.navigate(Screen.HOME) }
            compose.waitForIdle()
            for (target in List(navigationRounds) { listOf(Screen.LIBRARY, Screen.HOME) }.flatten()) {
                requested.set(target); tappedAt.set(0); firstDrawMs.set(-1); composedMs.set(-1); appliedMs.set(-1)
                val traceFile = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "navigation-${target.name}.trace")
                if (traceNavigation) android.os.Debug.startMethodTracingSampling(traceFile.absolutePath, 16 * 1024 * 1024, 1_000)
                try {
                    compose.onNodeWithText(if (target == Screen.LIBRARY) "片库" else "首页").performTouchInput { click() }
                    compose.waitUntil(10_000) { firstDrawMs.get() >= 0 }
                } finally {
                    if (traceNavigation) android.os.Debug.stopMethodTracing()
                }
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                    putString("stream", "WATCHTV_NAV_SAMPLE target=$target cards=${cardLimit ?: -1} composedMs=${composedMs.get()} appliedMs=${appliedMs.get()} firstDrawMs=${firstDrawMs.get()}")
                })
                if (navigationBudgetMs != null && !traceNavigation) org.junit.Assert.assertTrue(
                    "$target 已访问页面切换 ${firstDrawMs.get()}ms 超过预算 ${navigationBudgetMs}ms", firstDrawMs.get() <= navigationBudgetMs)
                requested.set(null)
            }
            if (InstrumentationRegistry.getArguments().getString("verifyHomeRemote") == "true") {
                compose.runOnIdle { navigationInput.requestInputMode(InputMode.Keyboard) }
                compose.onNodeWithText("首页").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }.performClick()
                compose.onNodeWithTag("home-feed").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, 150f) }
                compose.onNodeWithText("▶ 立即播放").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
                val viewport = compose.onNodeWithTag("home-feed").getUnclippedBoundsInRoot()
                org.junit.Assert.assertTrue(compose.onNodeWithTag("tv-integrated-hero").getUnclippedBoundsInRoot().top < viewport.top)
                compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
                compose.mainClock.advanceTimeBy(1_000)
                compose.waitForIdle()
                assertEquals(viewport.top, compose.onNodeWithTag("tv-integrated-hero").getUnclippedBoundsInRoot().top)
                compose.onNodeWithText("▶ 立即播放").assertIsFocused()
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply { putString("stream", "WATCHTV_HOME_REMOTE_CHECK returnToTop=true") })
            }
            if (InstrumentationRegistry.getArguments().getString("captureLibraryFocus") == "true") {
                compose.runOnIdle { navigationInput.requestInputMode(InputMode.Keyboard) }
                compose.onNodeWithText("片库").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
                    .performClick()
                compose.waitForIdle()
                compose.onNodeWithTag("library-grid").assertIsDisplayed()
                val posters = model.state.value.page.movies
                for ((label, movie) in listOf("first" to posters.first(), "last-column" to posters[4], "next-row" to posters[9])) {
                    if (label == "next-row") compose.onNodeWithText(posters[4].name).performKeyInput { pressKey(Key.DirectionDown) }
                    else compose.onNodeWithText(movie.name).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
                    compose.onNodeWithText(movie.name).assertIsFocused()
                    compose.mainClock.advanceTimeBy(500)
                    compose.waitForIdle()
                    compose.onNodeWithTag("library-grid").assertIsDisplayed()
                    compose.runOnIdle { assertEquals(Screen.LIBRARY, model.state.value.screen) }
                    val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    val file = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "library-focus-$label.png")
                    java.io.FileOutputStream(file).use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    screenshot.recycle()
                    InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply { putString("stream", "WATCHTV_FOCUS_SCREENSHOT path=${file.absolutePath}") })
                }
            }
        } finally { compose.runOnIdle { owner.clear() } }
    }

    @Test fun themeProvidesReadableDefaultTextWithoutSurface() {
        var color = Color.Unspecified
        compose.setContent { WatchTheme { color = LocalContentColor.current } }
        compose.runOnIdle { assertEquals(Color(0xFFF5F5F7), color); assertNotEquals(Color.Black, color) }
    }

    @Test fun mobileHasFourTabsAndSeparateSearchEntry() {
        var route = Screen.HOME
        compose.setContent {
            WatchTheme { MobileShell(Screen.HOME, { route = it }, { route = Screen.SEARCH }) { StudioHomeHeader { route = Screen.SEARCH } } }
        }
        listOf("首页", "片库", "直播", "我的").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("直播").performClick()
        compose.runOnIdle { assertEquals(Screen.LIVE, route) }
        compose.onNodeWithText("我的").performClick()
        compose.runOnIdle { assertEquals(Screen.MINE, route) }
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.runOnIdle { assertEquals(Screen.SEARCH, route) }
    }

    @Test fun slowBannerIsNotCancelledByAutomaticPageRotation() {
        val server = MockWebServer()
        val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                release.await(30, TimeUnit.SECONDS)
                return MockResponse().setBody("image")
            }
        }
        var played = ""
        var visible by mutableStateOf(true)
        server.start()
        try {
            val first = Movie("first", "慢图一", picture = server.url("/one.png").toString())
            val second = Movie("second", "慢图二", picture = server.url("/two.png").toString())
            compose.mainClock.autoAdvance = false
            compose.setContent {
                WatchTheme { if (visible) HomeFeed(AppState(home = Home(banners = listOf(first, second))), false, { played = it.id }, {}, {}) }
            }
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("▶ 立即播放").performClick()
            compose.runOnIdle { assertEquals("first", played) }
            compose.mainClock.advanceTimeBy(4_500)
            compose.onNodeWithText("▶ 立即播放").performClick()
            compose.runOnIdle { assertEquals("first", played) }
        } finally {
            // 先释放页面并取消图片请求，再关闭慢响应服务，避免测试结束时仍有请求等待。
            compose.mainClock.autoAdvance = true
            InstrumentationRegistry.getInstrumentation().runOnMainSync { visible = false }
            compose.waitForIdle()
            release.countDown()
            server.shutdown()
        }
    }

    @Test fun tvHeroMetadataFollowsFocusedCarouselCard() {
        lateinit var input: InputModeManager
        val movies = listOf(Movie("preview1", "布局样例一"), Movie("preview2", "布局样例二"))
        compose.setContent {
            input = LocalInputModeManager.current
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(960.dp, 540.dp))) {
                WatchTheme {
                    CompositionLocalProvider(LocalTvMode provides true) {
                        HomeFeed(AppState(home = Home(banners = movies)), true, {}, {}, {})
                    }
                }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.waitForIdle()
        compose.onAllNodesWithText("布局样例二").assertCountEquals(1).onFirst()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        compose.waitForIdle()
        compose.onAllNodesWithText("布局样例二").assertCountEquals(2)
        compose.onAllNodesWithText("布局样例一").assertCountEquals(1)
    }

    @Test fun tvStartsAtHomeAndDirectionKeysCrossBetweenRailAndContent() {
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme {
                CompositionLocalProvider(LocalTvMode provides true) {
                    TvShell(AppState(screen = Screen.HOME), {}, {}) {
                        Box(Modifier.fillMaxSize()) { FocusButton("首个影片", onClick = {}) }
                    }
                }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.waitForIdle()
        // 切换到键盘模式后重新进入首页焦点，避免手机触摸模式清除启动焦点。
        compose.onNodeWithText("首页").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("首页").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("首个影片").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("首页").assertIsFocused()
        compose.onNodeWithText("首页").performKeyInput { pressKey(Key.DirectionRight) }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("首页").assertIsFocused()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("确认退出映界？").assertIsDisplayed()
        compose.onNodeWithText("继续观看").performClick()
    }
}
