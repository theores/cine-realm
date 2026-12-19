package com.watchtv.ui

import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.watchtv.AppState
import com.watchtv.Screen
import com.watchtv.data.StartupStage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class StartupAndWideTest {
    @get:Rule val compose = createComposeRule()

    @Test fun startupKeepsNavigationOutUntilDataIsReady() {
        var ready by mutableStateOf(false)
        compose.setContent {
            WatchTheme {
                if (!ready) StartupScreen(StartupStage.CATALOG, null, {}, {})
                else MobileShell(Screen.HOME, {}, {}) {}
            }
        }
        compose.onNodeWithTag("startup-brand").assertIsDisplayed()
        compose.onNodeWithText("首页").assertDoesNotExist()
        compose.runOnIdle { ready = true }
        compose.onNodeWithText("首页").assertIsDisplayed()
        compose.onNodeWithTag("startup-brand").assertDoesNotExist()
    }

    @Test fun startupFailureCanRetryOrReconfigureWithoutEnteringEmptyHome() {
        var retries = 0
        var sources = 0
        compose.setContent {
            WatchTheme { StartupScreen(StartupStage.CONNECTING, "网络连接失败", { retries++ }, { sources++ }) }
        }
        compose.onNodeWithText("首页").assertDoesNotExist()
        compose.onNodeWithText("重新加载").performClick()
        compose.onNodeWithText("检查软件源").performClick()
        compose.runOnIdle { assertEquals(1, retries); assertEquals(1, sources) }
    }

    @Test fun touchWideLayoutDoesNotGrabFocusOrNavigateOnFocusChange() {
        lateinit var input: InputModeManager
        var destination = Screen.HOME
        compose.setContent {
            input = LocalInputModeManager.current
            WatchTheme { TvShell(AppState(screen = Screen.HOME), { destination = it }, {}, remoteControls = false) {} }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("首页").assertIsNotFocused()
        compose.onNodeWithText("直播").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle { assertEquals(Screen.HOME, destination) }
        compose.onNodeWithText("直播").performClick()
        compose.runOnIdle { assertEquals(Screen.LIVE, destination) }
    }
}
