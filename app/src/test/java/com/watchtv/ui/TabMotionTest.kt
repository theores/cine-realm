package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.watchtv.Screen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w393dp-h774dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabMotionTest {
    @get:Rule val compose = createComposeRule()
    @Test fun updateOffersBackgroundDownloadThenInstallNowOrLater() {
        val finishCheck = java.util.concurrent.CountDownLatch(1)
        val updater = com.watchtv.data.AppUpdates(org.robolectric.RuntimeEnvironment.getApplication(),
            okhttp3.OkHttpClient.Builder().addInterceptor {
                // Keep the check pending until its intermediate UI state has been observed.
                finishCheck.await(10, java.util.concurrent.TimeUnit.SECONDS)
                throw java.io.IOException("offline")
            }.build())
        val release = com.watchtv.data.Release("2.0.0", 2000000, "更新说明", "", 1024, "a".repeat(64))
        updater.state.value = com.watchtv.data.UpdateState(com.watchtv.data.Step.Available, release)
        compose.setContent { WatchTheme { UpdateDialog(updater) } }
        compose.onNodeWithText("后台下载").assertIsDisplayed()
        compose.onNodeWithText("跳过此版").assertDoesNotExist()
        compose.onNodeWithText("稍后").assertDoesNotExist()
        compose.runOnIdle {
            updater.state.value = com.watchtv.data.UpdateState(com.watchtv.data.Step.Downloading, release, 44, hidden = true)
        }
        compose.onNodeWithText("正在下载").assertDoesNotExist()
        compose.runOnIdle { updater.checkForUpdates(true) }
        compose.onNodeWithText("44%").assertIsDisplayed()
        compose.onNodeWithText("后台下载").performClick()
        compose.onNodeWithText("正在下载").assertDoesNotExist()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(44, updater.state.value?.progress)
            updater.state.value = com.watchtv.data.UpdateState(com.watchtv.data.Step.Ready, release, justDownloaded = true)
        }
        compose.onNodeWithText("新版本已就绪").assertIsDisplayed()
        compose.onNodeWithText("立即安装").assertIsDisplayed()
        compose.onNodeWithText("稍后安装").performClick()
        compose.onNodeWithText("新版本已就绪").assertDoesNotExist()
        try {
            compose.runOnIdle {
                updater.checkForUpdates(true)
                org.junit.Assert.assertEquals(com.watchtv.data.Step.Checking, updater.state.value?.step)
            }
        } finally {
            finishCheck.countDown()
        }
        compose.waitUntil(10000) { compose.waitForIdle(); updater.state.value?.step == com.watchtv.data.Step.Ready }
        compose.onNodeWithText("立即安装").assertIsDisplayed()
        compose.runOnIdle { updater.close() }
    }
    @Test fun currentNoticeExpiresOnOriginalDeadlineAcrossPageChanges() {
        val updater = com.watchtv.data.AppUpdates(org.robolectric.RuntimeEnvironment.getApplication())
        val allowDialog = androidx.compose.runtime.mutableStateOf(true)
        updater.state.value = com.watchtv.data.UpdateState(com.watchtv.data.Step.Current)
        compose.mainClock.autoAdvance = false
        compose.setContent { WatchTheme { UpdateDialog(updater, allowDialog.value) } }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("已是最新版本").assertIsDisplayed()
        repeat(4) {
            allowDialog.value = !allowDialog.value
            compose.mainClock.advanceTimeBy(300)
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("已是最新版本").assertDoesNotExist()
        org.junit.Assert.assertNull(updater.state.value)
    }

    @Test fun localListsAndTabSwitchesPreserveBarSize() {
        val screen = androidx.compose.runtime.mutableStateOf(Screen.HOME)
        compose.setContent {
            WatchTheme {
                MobileShell(screen.value, { screen.value = it }, {}) {
                    val feed = if (screen.value == Screen.HOME) Modifier.pageScroll() else Modifier
                    LazyColumn(feed.fillMaxSize().testTag("feed")) {
                        items(100) { Text("item $it", Modifier.height(64.dp)) }
                    }
                }
            }
        }
        val bar = compose.onNodeWithTag("primary-navigation")
        compose.onNodeWithTag("feed").performTouchInput { swipeUp() }
        compose.onNodeWithContentDescription("直播").performClick()
        compose.waitForIdle()
        bar.assertHeightIsEqualTo(52.dp)
        compose.onNodeWithTag("feed").performTouchInput { swipeDown() }
        compose.waitForIdle()
        bar.assertHeightIsEqualTo(52.dp)
        compose.onNodeWithContentDescription("首页").performClick()
        compose.waitForIdle()
        bar.assertHeightIsEqualTo(52.dp)
    }

    @Test fun browsingCollapsesTheBarAndReverseRestoresIt() {
        compose.setContent {
            WatchTheme {
                MobileShell(Screen.HOME, {}, {}) {
                    LazyColumn(Modifier.fillMaxSize().pageScroll().testTag("feed")) {
                        items(100) { Text("item $it", Modifier.height(64.dp)) }
                    }
                }
            }
        }
        val bar = compose.onNodeWithTag("primary-navigation")
        bar.assertHeightIsEqualTo(66.dp)
        compose.onNodeWithTag("feed").performTouchInput { swipeUp() }
        compose.waitForIdle()
        bar.assertHeightIsEqualTo(52.dp)
        compose.onNodeWithText("首页").assertDoesNotExist()
        compose.onNodeWithContentDescription("首页").assertHasClickAction()
        compose.onNodeWithTag("feed").performTouchInput { swipeDown() }
        compose.waitForIdle()
        bar.assertHeightIsEqualTo(66.dp)
        compose.onNodeWithText("首页").assertIsDisplayed()
    }

    @Test fun scrolledHomeKeepsPositionDuringExit() = checkTabExit(Screen.HOME, "home-feed")
    @Test fun scrolledLibraryKeepsPositionDuringExit() = checkTabExit(Screen.LIBRARY, "library-grid")

    private fun checkTabExit(from: Screen, tag: String) {
        val model = com.watchtv.AppViewModel(org.robolectric.RuntimeEnvironment.getApplication(), startOnCreate = false)
        val movies = (1..60).map { com.watchtv.data.Movie("$it", "影片$it") }
        @Suppress("UNCHECKED_CAST")
        val page = model.javaClass.getDeclaredField("mutable").apply { isAccessible = true }
            .get(model) as kotlinx.coroutines.flow.MutableStateFlow<com.watchtv.AppState>
        page.value = com.watchtv.AppState(screen = from, category = "film", autoLoad = false,
            pageEntries = mapOf(from.name to 1),
            home = com.watchtv.data.Home(banners = movies.take(1), shelves = movies.chunked(6).mapIndexed { i, group ->
                com.watchtv.data.Shelf("分组$i", group)
            }), page = com.watchtv.data.MoviePage(movies = movies))
        compose.setContent { WatchTheme { WatchApp(page.collectAsState().value, model, false) } }
        val feed = compose.onNodeWithTag(tag)
        feed.performScrollToIndex(6)
        fun offset() = feed.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        val before = offset()
        org.junit.Assert.assertTrue(before > 0f)
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { model.navigate(Screen.MINE) }
        repeat(7) {
            compose.mainClock.advanceTimeByFrame()
            org.junit.Assert.assertEquals("exit frame $it", before, offset(), .01f)
        }
        compose.mainClock.autoAdvance = true
        feed.assertDoesNotExist()
        compose.runOnIdle { model.navigate(from) }
        feed.assertIsDisplayed()
        org.junit.Assert.assertEquals("new tab entry", 0f, offset(), .01f)
    }
}
