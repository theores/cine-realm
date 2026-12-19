package com.watchtv.ui

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.watchtv.data.LiveSourceParser
import com.watchtv.data.LiveSourceStore
import com.watchtv.data.PlayInfo
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class LiveSubscriptionDeviceScenario {
    @get:Rule val compose = createComposeRule()
    @Test fun importAndSelectLocalSubscription() {
        val args = InstrumentationRegistry.getArguments()
        val url = args.getString("liveFixtureUrl").orEmpty()
        assumeTrue("此场景需显式传入本地测试订阅地址", url.startsWith("http://127.0.0.1:"))
        val keep = args.getString("keepFixtureSource") == "true"
        val store = LiveSourceStore(InstrumentationRegistry.getInstrumentation().targetContext)
        if (args.getString("cleanupFixture") == "true") { store.remove(LiveSourceParser.id(url)); return }
        assumeTrue("本地回归只在没有用户直播源时运行", store.sources().isEmpty())
        val id = LiveSourceParser.id(url)
        val model = com.watchtv.AppViewModel(InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as android.app.Application, startOnCreate = false)
        val holder = androidx.lifecycle.ViewModelStore().apply { put("scenario", model) }
        model.navigate(com.watchtv.Screen.MINE)
        model.navigate(com.watchtv.Screen.SETTINGS)
        model.navigate(com.watchtv.Screen.LIVE_SOURCES)
        var passed = false
        try {
            compose.setContent {
                val state by model.state.collectAsState()
                WatchTheme { WatchApp(state, model, false) }
            }
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
            compose.onAllNodes(hasSetTextAction())[0].performTextReplacement(url.substringBeforeLast('/') + "/missing")
            compose.onNodeWithText("保存源地址").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("直播订阅操作失败", substring = true).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(store.sources().isEmpty())
            compose.onAllNodes(hasSetTextAction())[0].performTextReplacement(url)
            compose.onNodeWithText("保存源地址").performClick()
            compose.waitUntil(10_000) { store.sources().any { it.id == id } && model.state.value.screen == com.watchtv.Screen.HOME }
            compose.runOnIdle { assertEquals(1, store.channels(id).size); model.navigate(com.watchtv.Screen.LIVE) }
            compose.onAllNodesWithText("本地回归频道").onLast().performClick()
            compose.waitUntil(5_000) { model.state.value.livePlayback != null }
            compose.runOnIdle { assertTrue(model.state.value.livePlayback!!.url.endsWith("/test.wav")) }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(" / ", substring = true).fetchSemanticsNodes().any { node ->
                    node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().any {
                        Regex("00:(0[1-9]|[12][0-9]) / 00:(29|30)").matches(it.text)
                    }
                }
            }
            compose.runOnIdle { model.navigate(com.watchtv.Screen.HOME); holder.clear() }
            passed = true
        } finally {
            if (!keep || !passed) store.remove(id)
        }
    }
}
