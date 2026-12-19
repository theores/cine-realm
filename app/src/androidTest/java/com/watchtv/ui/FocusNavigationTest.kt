package com.watchtv.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class FocusNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun directionalKeysMoveFocusAndEnterActivatesButton() {
        val requester = FocusRequester()
        var selected = ""
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            WatchTheme {
                Row {
                    FocusButton("首页", requester = requester, onClick = { selected = "首页" })
                    FocusButton("搜索", onClick = { selected = "搜索" })
                }
            }
        }
        // 手机默认处于触摸模式，先模拟键盘/遥控器输入模式，再验证焦点移动。
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.waitForIdle()
        compose.runOnIdle { requester.requestFocus() }
        compose.onNodeWithText("首页").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("搜索").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals("搜索", selected) }
    }

    @Test fun touchActivatesButtonAndDisabledActionsAreBlocked() {
        var calls = 0
        compose.setContent {
            WatchTheme {
                Row {
                    FocusButton("播放", onClick = { calls++ })
                    FocusButton("下一集", enabled = false, onClick = { calls++ })
                }
            }
        }
        compose.onNodeWithText("播放").performTouchInput { click() }
        compose.onNodeWithText("下一集").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, calls) }
    }
}
