package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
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
}
