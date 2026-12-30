package com.watchtv.ui

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LiveStartupTest {
    @get:Rule val compose = createComposeRule()
    private val paths = CopyOnWriteArrayList<String>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val store get() = LocalStore(app)
    private lateinit var config: ServerConfig
    private fun waitFor(test: () -> Boolean) = compose.waitUntil(15_000) { compose.waitForIdle(); test() }

    private fun withLive(last: String = "", empty: Boolean = false, slow: CountDownLatch? = null,
                         restricted: Boolean = false, check: (AppViewModel) -> Unit) {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    paths += path
                    val data = when {
                        path.endsWith("/config/basic") -> """{"state":1,"privateAccess":$restricted,"liveEnabled":true}"""
                        path.endsWith("/live/channels") -> {
                            slow?.await(12, TimeUnit.SECONDS)
                            if (empty) """{"channels":[]}""" else """{"channels":[
                                {"key":"bad","name":"无线路","streams":[]},
                                {"key":"one","name":"第一频道","streams":[{"url":"https://one.example/live"}]},
                                {"key":"two","name":"第二频道","streams":[{"url":"https://two.example/live"}]}]}"""
                        }
                        path.endsWith("/home") -> """{"banners":[],"list":[]}"""
                        path.endsWith("/categories") || path.endsWith("/hot-keywords") -> "[]"
                        else -> return MockResponse().setResponseCode(404)
                    }
                    return MockResponse().setBody("""{"code":0,"data":$data}""")
                }
            }
            server.start()
            app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
            config = ServerConfig.parse(server.url("/").toString()).copy(viewerId = -1)
            store.saveAccount(config)
            store.startInLive = true
            store.saveHome(config.scope, Home(banners = listOf(Movie("stale", "不应加载"))))
            store.toggleFavorite(config.scope, Movie("favorite", "收藏项"))
            store.rememberSearch(config.scope, "旧搜索")
            if (last.isNotBlank()) store.rememberLiveChannel(config.scope, "site-" + LiveSourceParser.id(config.origin + "#" + last))
            val model = AppViewModel(app, false)
            val live = LiveSourceViewModel(app)
            val owner = ViewModelStore().apply { put("model", model); put("live", live) }
            val seen = mutableListOf<Screen>()
            try {
                compose.setContent {
                    val state = model.state.collectAsState().value
                    androidx.compose.runtime.SideEffect { seen += state.screen }
                    if (state.screen != Screen.STARTUP) BindLiveChannels(model, state, live)
                }
                compose.runOnIdle { model.startSaved() }
                waitFor { paths.any { it.endsWith("/config/basic") } && (restricted || paths.any { it.endsWith("/live/channels") }) }
                compose.runOnIdle {
                    assertFalse(seen.contains(Screen.HOME))
                    assertTrue(model.state.value.home.banners.isEmpty())
                    assertFalse(model.state.value.loadingHome)
                    assertTrue(model.state.value.favorites.isEmpty() && model.state.value.searches.isEmpty())
                }
                check(model)
            } finally {
                slow?.countDown()
                compose.runOnIdle { owner.clear() }
            }
        }
    }

    private fun noOnDemand() {
        assertTrue(paths.toString(), paths.all { it.endsWith("/config/basic") || it.endsWith("/live/channels") })
        assertEquals(1, paths.count { it.endsWith("/live/channels") })
    }

    @Test fun restoresLastSuccessfulChannelWithoutRequestingAnyOnDemandContentUntilHome() = withLive("two") { model ->
        waitFor { model.state.value.livePlayback != null }
        compose.runOnIdle {
            val state = model.state.value
            assertEquals(Screen.LIVE_PLAYER, state.screen)
            assertEquals("第二频道", state.livePlayback!!.movie.name)
            noOnDemand()
            model.back()
            assertEquals(Screen.LIVE, model.state.value.screen)
            assertEquals(state.livePlayback, model.state.value.livePlayback)
            model.navigate(Screen.HOME)
        }
        waitFor { paths.any { it.endsWith("/home") } && !model.state.value.loadingHome }
        assertEquals(1, paths.count { it.endsWith("/home") })
        waitFor { model.state.value.favorites.singleOrNull()?.id == "favorite" && model.state.value.searches.singleOrNull() == "旧搜索" }
    }

    @Test fun firstLaunchSkipsBrokenEntriesAndOnlySuccessfulCurrentAttemptIsRemembered() = withLive { model ->
        waitFor { model.state.value.livePlayback != null }
        compose.runOnIdle {
            val state = model.state.value
            val channel = state.livePlayback!!
            assertEquals("第一频道", channel.movie.name)
            model.onLivePlaybackReady(channel, state.liveAttemptId - 1)
            assertNull(store.lastLiveChannel(config.scope))
            model.onLivePlaybackReady(channel, state.liveAttemptId)
            assertEquals(channel.movie.id.removePrefix("live:"), store.lastLiveChannel(config.scope))
            assertNull(store.lastLiveChannel(config.copy(viewerId = 42).scope))
            model.setStartInLive(false)
            assertFalse(store.startInLive)
            noOnDemand()
        }
    }

    @Test fun removedChannelUsesFirstAvailable() = withLive("gone") { model ->
        waitFor { model.state.value.livePlayback != null }
        assertEquals("第一频道", model.state.value.livePlayback!!.movie.name)
        noOnDemand()
    }

    @Test fun emptyListExitsFullscreenToTheLivePage() = withLive(empty = true) { model ->
        waitFor { model.state.value.screen == Screen.LIVE }
        assertNull(model.state.value.livePlayback)
        noOnDemand()
    }

    @Test fun leavingWhileLoadingCannotStealPlaybackBack() {
        val gate = CountDownLatch(1)
        withLive(slow = gate) { model ->
            compose.runOnIdle { model.back() }
            gate.countDown()
            waitFor { model.state.value.screen == Screen.LIVE }
            compose.runOnIdle {
                model.finishLiveStartup(model.siteChannels.value, listOf(LiveChannel("late", "迟到", "", "", listOf("https://example.com/live"))))
                assertNull(model.state.value.livePlayback)
                noOnDemand()
            }
        }
    }

    @Test fun newlyPrivateSiteRequiresLoginAndStopsPlayback() = withLive(restricted = true) { model ->
        waitFor { model.state.value.signedOut }
        assertNull(model.state.value.livePlayback)
        assertNull(store.config)
        assertEquals(config.origin, model.accountPanel.value)
    }
}
