package com.watchtv.ui

import kotlinx.coroutines.launch

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.*
import kotlinx.coroutines.CompletableDeferred
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class LinePreferenceViewModelTest {
    @get:Rule val compose = createComposeRule()
    private val movie = Movie("film", "测试影片")
    private fun fixture(server: MockWebServer, categoryGate: java.util.concurrent.CountDownLatch? = null,
        homeGate: java.util.concurrent.CountDownLatch? = null, variety: Boolean = false,
        resumeGate: java.util.concurrent.CountDownLatch? = null) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                val data: Any = when {
                    path.endsWith("/provide/app") -> JSONObject().put("version", "3.0")
                    path.endsWith("/config/basic") -> JSONObject().put("state", 1)
                    path.endsWith("/home") -> {
                        homeGate?.await(10, java.util.concurrent.TimeUnit.SECONDS)
                        JSONObject().put("banners", JSONArray().apply {
                            if (variety) put(JSONObject().put("mid", "film").put("name", "综艺样例").put("cName", "综艺")
                                .put("remarks", "20261129期").put("subTitle", "独播"))
                        }).put("list", JSONArray())
                    }
                    path.endsWith("/categories") -> {
                        categoryGate?.await(10, java.util.concurrent.TimeUnit.SECONDS)
                        if (categoryGate == null) JSONArray() else JSONArray().put(JSONObject().put("id", "2").put("name", "电影").put("show", true))
                    }
                    path.endsWith("/search/hot-keywords") -> JSONArray()
                    path.endsWith("/films/filter") -> JSONObject().put("list", JSONArray().put(JSONObject().put("id", "prefetch").put("name", "后台片库预取")))
                    path.endsWith("/films/search") -> JSONObject().put("list", JSONArray().put(JSONObject().put("id", movie.id).put("name", movie.name)))
                        .put("total", 1).put("current", 1).put("pageCount", 1)
                    path.endsWith("/films/play-info") -> {
                        val line = request.requestUrl!!.queryParameter("playFrom").orEmpty().ifBlank { "fast" }
                        if (line == "old") resumeGate?.await(10, java.util.concurrent.TimeUnit.SECONDS)
                        val lines = JSONArray()
                        listOf("fast", "old").forEach { id -> lines.put(JSONObject().put("id", id).put("name", id)
                            .put("linkList", JSONArray().apply { repeat(if (variety) 3 else 1) { index ->
                                put(JSONObject().put("episode", "${index + 1}").put("link", "https://example.com/test-$id-$index.m3u8"))
                            } })) }
                        JSONObject().put("detail", JSONObject().put("id", movie.id).put("name", movie.name).put("list", lines))
                            .put("currentPlayFrom", line).put("currentEpisode", 0).put("current", JSONObject().put("link", "https://example.com/test-$line.m3u8"))
                    }
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(JSONObject().put("code", 0).put("data", data).toString())
            }
        }
        server.start()
    }

    @Test fun libraryEntryAndRetryRecoverCategoriesWithoutReplayingSearchAndBypassEmptyCache() {
        MockWebServer().use { server ->
            fixture(server)
            val delegate = server.dispatcher
            val categoryCalls = java.util.concurrent.atomic.AtomicInteger(0)
            val searchCalls = java.util.concurrent.atomic.AtomicInteger(0)
            val filterCalls = java.util.concurrent.atomic.AtomicInteger(0)
            val emptyFilters = java.util.concurrent.atomic.AtomicBoolean(false)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    if (path.endsWith("/categories")) {
                        if (categoryCalls.incrementAndGet() <= 2) return MockResponse().setResponseCode(503)
                        return MockResponse().setBody(JSONObject().put("code", 0).put("data", JSONArray().put(
                            JSONObject().put("id", "2").put("name", "电影").put("show", true))).toString())
                    }
                    if (path.endsWith("/films/search")) searchCalls.incrementAndGet()
                    if (path.endsWith("/films/filter")) {
                        filterCalls.incrementAndGet()
                        if (emptyFilters.get()) return MockResponse().setBody(JSONObject().put("code", 0).put("data",
                            JSONObject().put("list", JSONArray())).toString())
                    }
                    return delegate.dispatch(request)
                }
            }
            val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
            val owner = ViewModelStore().apply { put("library-retry", model) }
            compose.setContent { Box {} }
            try {
                compose.runOnIdle { model.connect(server.url("/").toString()) }
                compose.waitUntil(10_000) { compose.runOnIdle { }; model.state.value.screen == Screen.HOME && !model.state.value.busy && model.state.value.categoryError != null }
                compose.runOnIdle { model.search("原搜索") }
                compose.waitUntil(10_000) { compose.runOnIdle { }; !model.state.value.busy && model.state.value.screen == Screen.SEARCH }
                val searches = searchCalls.get()
                compose.runOnIdle { model.navigate(Screen.LIBRARY) }
                compose.waitUntil(10_000) { compose.runOnIdle { }; !model.state.value.busy && model.state.value.error != null }
                assertEquals(Screen.LIBRARY, model.state.value.screen)
                compose.runOnIdle { model.retry() }
                compose.waitUntil(10_000) { compose.runOnIdle { }; !model.state.value.busy && model.state.value.page.movies.isNotEmpty() }
                assertEquals(Screen.LIBRARY, model.state.value.screen)
                assertEquals(searches, searchCalls.get())
                assertEquals("2", model.state.value.category)
                assertNull(model.state.value.categoryError)
                emptyFilters.set(true)
                compose.runOnIdle { model.category("2", mapOf("year" to "2026"), forceReload = true) }
                compose.waitUntil(10_000) { compose.runOnIdle { }; !model.state.value.busy && model.state.value.page.movies.isEmpty() }
                val before = filterCalls.get()
                emptyFilters.set(false)
                compose.runOnIdle { model.retryLibrary() }
                compose.waitUntil(10_000) { compose.runOnIdle { }; !model.state.value.busy && model.state.value.page.movies.isNotEmpty() }
                assertTrue(filterCalls.get() > before)
                assertEquals(mapOf("year" to "2026"), model.state.value.filters)
                val defaultPage = model.state.value.categories.first().id
                compose.runOnIdle { model.navigate(Screen.MINE); model.navigate(Screen.LIBRARY) }
                compose.waitUntil(10_000) { compose.runOnIdle { }; !model.state.value.busy && model.state.value.page.movies.isNotEmpty() }
                assertEquals(defaultPage, model.state.value.category)
                assertTrue(model.state.value.filters.isEmpty())
                assertEquals(searches, searchCalls.get())
            } finally { compose.runOnIdle { owner.clear() } }
        }
    }


    @Test fun castAutoNextCanBeEnabledAtEndWithoutLeavingCurrentPage() {
        MockWebServer().use { server ->
            fixture(server)
            val delegate = server.dispatcher
            val finished = java.util.concurrent.atomic.AtomicBoolean(false)
            val launches = java.util.concurrent.atomic.AtomicInteger(0)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.getHeader("SOAPACTION").orEmpty()
                    if (action.contains("SetAVTransportURI")) { launches.incrementAndGet(); finished.set(false); return MockResponse() }
                    if (action.contains("GetTransportInfo")) return MockResponse().setBody("<Envelope><CurrentTransportState>" +
                        (if (finished.get()) "STOPPED" else "PLAYING") + "</CurrentTransportState></Envelope>")
                    if (action.contains("GetPositionInfo")) return MockResponse().setBody("<Envelope><RelTime>" +
                        (if (finished.get()) "00:02:00" else "00:01:58") + "</RelTime><TrackDuration>00:02:00</TrackDuration></Envelope>")
                    if (action.isNotBlank()) return MockResponse()
                    if (request.requestUrl!!.encodedPath.endsWith("/films/play-info")) {
                        val index = request.requestUrl!!.queryParameter("episode")?.toIntOrNull() ?: 0
                        val links = JSONArray().apply { repeat(2) { put(JSONObject().put("episode", "第" + (it + 1) + "集").put("link", server.url("/video" + it + ".mp4").toString())) } }
                        return MockResponse().setBody(JSONObject().put("code", 0).put("data", JSONObject()
                            .put("detail", JSONObject().put("id", "film").put("name", "影片").put("list", JSONArray().put(JSONObject().put("id", "fast").put("name", "主线").put("linkList", links))))
                            .put("currentPlayFrom", "fast").put("currentEpisode", index).put("current", JSONObject().put("link", server.url("/video" + index + ".mp4").toString()))).toString())
                    }
                    return delegate.dispatch(request)
                }
            }
            val app = RuntimeEnvironment.getApplication()
            val model = AppViewModel(app, false)
            val cast = com.watchtv.data.cast.CastViewModel(app)
            val owner = ViewModelStore().apply { put("model", model); put("cast", cast) }
            compose.setContent {
                val state by model.state.collectAsState()
                val remote by cast.state.collectAsState()
                CastPlaybackBinding(state, model, cast, remote, null)
                Box {}
            }
            try {
                compose.runOnIdle { model.connect(server.url("/").toString()) }
                compose.waitUntil(10_000) { compose.runOnIdle { }; model.state.value.screen == Screen.HOME && !model.state.value.busy }
                val line = PlayLine("fast", "主线", listOf(Episode("第1集", server.url("/video0.mp4").toString()), Episode("第2集", server.url("/video1.mp4").toString())))
                val info = PlayInfo(Movie("film", "影片"), listOf(line), "fast", 0, server.url("/video0.mp4").toString())
                val target = com.watchtv.data.cast.CastDevice("tv", "电视", server.url("/description").toString(),
                    java.net.InetAddress.getByName(server.hostName).hostAddress!!, server.url("/control").toString(), "urn:schemas-upnp-org:service:AVTransport:1")
                compose.runOnIdle {
                    model.setAutoNext(false); model.navigate(Screen.MINE)
                    cast.startCast(target, com.watchtv.data.cast.CastMedia(info, 0, 120_000, true, model.state.value.server))
                }
                compose.waitUntil(10_000) { compose.runOnIdle { }; cast.state.value.active && cast.state.value.positionKnown && cast.state.value.positionMs >= 118_000 }
                finished.set(true)
                compose.waitUntil(15_000) {
                    compose.mainClock.advanceTimeBy(50)
                    compose.runOnIdle { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(50, java.util.concurrent.TimeUnit.MILLISECONDS) }
                    cast.state.value.ended
                }
                assertEquals(1, launches.get())
                compose.runOnIdle { model.setAutoNext(true) }
                compose.waitUntil(10_000) { compose.runOnIdle { }; cast.state.value.media?.info?.episode == 1 && !cast.state.value.connecting && launches.get() >= 2 }
                assertEquals(Screen.MINE, model.state.value.screen)
                assertTrue(launches.get() >= 2)
            } finally { compose.runOnIdle { owner.clear() } }
        }
    }

    @Test fun savingSubscriptionDiscoversLivePlaylistWithoutBlockingAndUpdatesExistingLiveModel() {
        MockWebServer().use { server ->
            fixture(server)
            val delegate = server.dispatcher
            val requested = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val liveRequest = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.requestUrl!!.encodedPath.endsWith("/provide/live")) {
                        liveRequest.set(request)
                        requested.countDown()
                        release.await(8, java.util.concurrent.TimeUnit.SECONDS)
                        return MockResponse().setBody("""#EXTM3U
#EXTINF:-1 tvg-id="CCTV1" tvg-logo="/logo.png" group-title="央视",综合
https://media.example/live.m3u8
#EXTINF:-1 group-title="央视",综合
https://media.example/backup.m3u8""")
                    }
                    return delegate.dispatch(request)
                }
            }
            val app = RuntimeEnvironment.getApplication()
            app.getSharedPreferences("watchtv", 0).edit().clear().commit()
            app.getSharedPreferences("watchtv-live", 0).edit().clear().commit()
            val owner = ViewModelStore()
            lateinit var model: AppViewModel
            lateinit var liveModel: LiveSourceViewModel
            compose.setContent { Box {} }
            try {
                compose.runOnIdle {
                    model = AppViewModel(app, false); owner.put("discovery-app", model)
                    liveModel = LiveSourceViewModel(app); owner.put("discovery-live", liveModel)
                    model.navigate(Screen.SETUP)
                    model.connect(server.url("/hub/api/provide/app?key=secret").toString(), stayInSetup = true)
                }
                compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.sourceSavedRevision == 1 && requested.count == 0L }
                assertFalse(model.state.value.busy)
                assertEquals(Screen.SETUP, model.state.value.screen)
                assertTrue(LiveSourceStore(app).sources().isEmpty())
                release.countDown()
                compose.waitUntil(10_000) { compose.waitForIdle(); liveModel.state.value.channels.size == 1 }
                val saved = LiveSourceStore(app).sources().single()
                val url = saved.url.toHttpUrl()
                assertEquals("/hub/api/provide/live", url.encodedPath)
                assertEquals("m3u", url.queryParameter("format"))
                assertEquals("secret", url.queryParameter("key"))
                assertEquals("m3u", liveRequest.get().requestUrl!!.queryParameter("format"))
                assertEquals(2, liveModel.state.value.channels.single().urls.size)
                assertEquals("央视", liveModel.state.value.channels.single().group)
                assertNull(model.state.value.error)
            } finally { release.countDown(); compose.runOnIdle { owner.clear() } }
        }
    }

    @Test fun savingFilmSubscriptionKeepsSetupOpenAndPublishesSavedAddress() {
        MockWebServer().use { server ->
            fixture(server)
            val app = RuntimeEnvironment.getApplication()
            val model = AppViewModel(app, false)
            val owner = ViewModelStore().apply { put("source-save", model) }
            val address = server.url("/").toString().trimEnd('/')
            compose.setContent { Box {} }
            compose.runOnIdle { model.navigate(Screen.SETUP); model.connect(address, stayInSetup = true) }
            compose.waitUntil(10_000) { compose.runOnIdle { }; model.state.value.sourceSavedRevision > 0 || model.state.value.error != null }
            compose.runOnIdle {
                assertNull(model.state.value.error)
                assertEquals(Screen.SETUP, model.state.value.screen)
                assertEquals(address, model.editableServer())
                assertEquals(1, model.state.value.sourceSavedRevision)
                owner.clear()
            }
        }
    }

    @Test fun probingLinesDoesNotOverrideDefaultOrHistoricalLineAndDoesNotBlockAutoPlay() {
        MockWebServer().use { server ->
            val gate = java.util.concurrent.CountDownLatch(1)
            fixture(server, resumeGate = gate)
            val app = RuntimeEnvironment.getApplication()
            app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
            val local = LocalStore(app)
            local.saveProgress(server.url("/").toString().trimEnd('/'), WatchRecord(movie, "old", 0, 5_000, 120_000))
            var failOld = false
            var probes = 0
            val model = AppViewModel(app, false) { _, info ->
                probes++
                listOf(ProbedLine("fast", 20, info = info.copy(lineId = "fast", url = "file:///fast")),
                    if (failOld) ProbedLine("old", error = "超时") else ProbedLine("old", 300, info = info.copy(lineId = "old", url = "file:///old")))
            }
            val owner = ViewModelStore().apply { put("test", model) }
            compose.setContent { Box {} }
            compose.runOnIdle { model.connect(server.url("/").toString()) }
            compose.waitUntil(10_000) { compose.runOnIdle { }; model.state.value.screen == Screen.HOME || model.state.value.error != null }
            assertNull(model.state.value.error)
            compose.runOnIdle { model.setDetailAutoPlay(false); model.setAutoPreferLine(true); model.openMovie(movie) }
            try {
                compose.waitUntil(8_000) { compose.runOnIdle {}; model.state.value.detail?.lines?.size == 2 }
                assertTrue(model.state.value.busy)
                assertEquals("", model.state.value.detail?.url)
                assertFalse(model.state.value.detailPlaybackRequested)
            } finally { gate.countDown() }
            compose.waitUntil(10_000) { compose.runOnIdle { }; model.state.value.lineProbes.size == 2 && !model.state.value.probingLines }
            compose.runOnIdle {
                val state = model.state.value
                assertEquals("old", state.detail!!.lineId)
                assertEquals(listOf("fast", "old"), state.detail!!.lines.map { it.id })
                assertEquals(5_000L, state.resumeMs)
                assertFalse(state.detailPlaybackRequested)
                assertTrue(local.autoPreferLine)
                assertFalse(local.detailAutoPlay)
                failOld = true
                model.setDetailAutoPlay(true)
                model.openMovie(movie)
                assertEquals(2, model.state.value.detail?.lines?.size)
                assertEquals("", model.state.value.detail?.url)
            }
            compose.waitUntil(10_000) { compose.runOnIdle { }; model.state.value.lineProbes["old"]?.error == "超时" }
            compose.runOnIdle {
                assertEquals("old", model.state.value.detail!!.lineId)
                assertTrue(model.state.value.detailPlaybackRequested)
                model.setAutoPreferLine(false)
                model.openMovie(movie)
            }
            compose.waitUntil(10_000) { compose.runOnIdle { }; !model.state.value.busy && model.state.value.detail!!.lines.isNotEmpty() }
            compose.runOnIdle { assertEquals(2, probes); assertEquals("old", model.state.value.detail!!.lineId); owner.clear() }
        }
    }
    @Test fun searchRestoresResultsFromDetailAndHome() {
        MockWebServer().use { server ->
            fixture(server)
            val app = RuntimeEnvironment.getApplication()
            app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
            val model = AppViewModel(app, false)
            val owner = ViewModelStore().apply { put("test", model) }
            compose.setContent { Box {} }
            compose.runOnIdle { model.connect(server.url("/").toString()) }
            compose.waitUntil(10_000) { compose.runOnIdle {}; model.state.value.screen == Screen.HOME }
            compose.runOnIdle { model.navigate(Screen.SEARCH); model.search("测试影片") }
            compose.waitUntil(10_000) { compose.runOnIdle {}; model.state.value.page.movies.isNotEmpty() }
            compose.runOnIdle { model.openMovie(movie) }
            compose.waitUntil(10_000) { compose.runOnIdle {}; !model.state.value.busy }
            compose.runOnIdle {
                assertEquals("测试影片", model.state.value.keyword)
                model.back()
                assertEquals(Screen.SEARCH, model.state.value.screen)
                assertTrue(model.state.value.page.movies.isNotEmpty())
                assertTrue(model.state.value.searches.contains("测试影片"))
                model.navigate(Screen.HOME); model.navigate(Screen.SEARCH)
                assertEquals("测试影片", model.state.value.keyword)
                assertTrue(model.state.value.page.movies.isNotEmpty())
                owner.clear()
            }
        }
    }
    @Test fun refinePlaybackStartsBeforeSideProbeFinishesAndClockChoicePersists() {
        MockWebServer().use { server ->
            fixture(server)
            val app = RuntimeEnvironment.getApplication()
            app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().putBoolean("showPlayerClock", true).commit()
            val gate = CompletableDeferred<Unit>()
            val model = AppViewModel(app, false) { _, info -> gate.await(); listOf(ProbedLine("old", 1, info = info.copy(lineId = "old"))) }
            val owner = ViewModelStore().apply { put("test", model) }
            compose.setContent { Box {} }
            compose.runOnIdle { model.connect(server.url("/").toString()) }
            compose.waitUntil(10_000) { compose.runOnIdle {}; model.state.value.screen == Screen.HOME }
            compose.runOnIdle {
                assertEquals(PlayerClockMode.ALWAYS, model.state.value.playerClockMode)
                model.setPlayerClockMode(PlayerClockMode.HOURLY)
                assertEquals(PlayerClockMode.HOURLY, LocalStore(app).playerClockMode)
                model.setAutoPreferLine(true); model.setDetailAutoPlay(true); model.openMovie(movie)
            }
            compose.waitUntil(10_000) { compose.runOnIdle {}; model.state.value.probingLines }
            compose.runOnIdle {
                assertTrue(model.state.value.detailPlaybackRequested)
                assertEquals("fast", model.state.value.detail!!.lineId)
                gate.complete(Unit)
            }
            compose.waitUntil(10_000) { compose.runOnIdle {}; !model.state.value.probingLines }
            compose.runOnIdle { assertEquals("fast", model.state.value.detail!!.lineId); owner.clear() }
        }
    }

    @Test fun historyKeepsThirtyAndSingleDeletionDoesNotAffectOtherScopesOrFavorites() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
        val local = LocalStore(app)
        val records = (1..45).map { WatchRecord(Movie("$it", "影片$it"), "a", 0, 1000, 2000) }
        app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit()
            .putString("history@first", JSONArray(records.map(RecordCodec::encodeRecord)).toString()).commit()
        assertEquals(30, local.history("first").size)
        assertEquals(30, JSONArray(app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).getString("history@first", "[]")).length())
        local.saveProgress("second", records.first())
        local.toggleFavorite("first", records.first().movie)
        local.removeHistory("first", "1")
        assertEquals(29, LocalStore(app).history("first").size)
        assertTrue(local.history("first").none { it.movie.id == "1" })
        assertEquals(1, local.history("second").size)
        assertEquals("1", local.favorites("first").single().id)
    }
    @Test fun homeCacheReplacesDataExpiresAndStaysBoundedWithoutDeletingUserRecords() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
        val store = LocalStore(app)
        val now = 1_000_000_000_000L
        val first = Home(listOf(movie), listOf(Shelf("旧楼层", listOf(movie))))
        val replacement = Home(listOf(movie.copy(id = "new")), listOf(Shelf("新楼层", emptyList())))
        store.saveHome("a", first, now)
        store.saveHome("a", replacement, now + 1)
        assertEquals(replacement, LocalStore(app).cachedHome("a", now + 1))
        store.saveHome("b", first, now + 2)
        store.saveHome("c", first, now + 3)
        store.saveHome("d", first, now + 4)
        assertNull(store.cachedHome("a", now + 4))
        assertEquals(3, app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).all.keys.count { it.startsWith("home@") })
        assertNull(store.cachedHome("d", now + 8 * 24 * 3_600_000L))
        store.saveProgress("a", WatchRecord(movie, "a", 0, 1000, 2000))
        store.toggleFavorite("a", movie)
        store.saveHome("a", first, now)
        store.clearHomeCache()
        assertNull(store.cachedHome("a", now))
        assertEquals(1, store.history("a").size)
        assertEquals(1, store.favorites("a").size)
        store.saveHome("oversized", Home(listOf(movie.copy(description = "x".repeat(2 * 1024 * 1024)))), now)
        assertNull(store.cachedHome("oversized", now))
    }
    @Test fun clearingCacheDuringFirstLoadDoesNotLoseHomeOrWriteBackStaleData() {
        val gate = java.util.concurrent.CountDownLatch(1)
        MockWebServer().use { server ->
            fixture(server, homeGate = gate, variety = true)
            val app = RuntimeEnvironment.getApplication()
            app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
            val local = LocalStore(app)
            val config = ServerConfig.parse(server.url("/").toString())
            local.saveConfig(config)
            lateinit var model: AppViewModel
            lateinit var task: kotlinx.coroutines.Job
            lateinit var scope: kotlinx.coroutines.CoroutineScope
            val owner = ViewModelStore()
            compose.setContent { scope = androidx.compose.runtime.rememberCoroutineScope() }
            try {
                compose.runOnIdle { model = AppViewModel(app, false).apply { startSaved() }; owner.put("home", model) }
                compose.waitUntil(10000) { compose.waitForIdle(); model.state.value.screen == Screen.HOME }
                compose.runOnIdle { task = scope.launch { model.clearPosterCache() } }
                compose.waitUntil(10000) { compose.waitForIdle(); task.isCompleted }
                assertTrue(model.state.value.loadingHome)
                gate.countDown()
                compose.waitUntil(10000) { compose.waitForIdle(); !model.state.value.loadingHome }
                assertEquals("film", model.state.value.home.banners.single().id)
                assertNull(local.cachedHome(config.scope))
            } finally { gate.countDown(); compose.runOnIdle { owner.clear() } }
        }
    }
    @Test fun cachedHomeAppearsBeforeNetworkAndFreshDataReplacesEverythingWithoutLeavingHistory() {
        val gate = java.util.concurrent.CountDownLatch(1)
        MockWebServer().use { server ->
            fixture(server, homeGate = gate, variety = true)
            val app = RuntimeEnvironment.getApplication()
            app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
            val local = LocalStore(app)
            val config = ServerConfig.parse(server.url("/").toString())
            local.saveConfig(config)
            val cached = Home(listOf(movie.copy(id = "old")), listOf(Shelf("旧楼层", listOf(movie))))
            local.saveHome(config.scope, cached)
            lateinit var model: AppViewModel
            val owner = ViewModelStore()
            compose.setContent { Box {} }
            try {
                compose.runOnIdle { model = AppViewModel(app, false).apply { startSaved() }; owner.put("cached-home", model) }
                compose.waitUntil(5_000) { compose.waitForIdle(); model.state.value.screen == Screen.HOME }
                assertEquals(1L, gate.count)
                assertEquals(cached, model.state.value.home)
                compose.runOnIdle { model.navigate(Screen.HISTORY) }
                gate.countDown()
                compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.home.banners.singleOrNull()?.episodeCount == 3 }
                assertEquals(Screen.HISTORY, model.state.value.screen)
                assertTrue(model.state.value.home.shelves.isEmpty())
                assertEquals("共3集", model.state.value.home.banners.single().cardBadge)
                compose.waitUntil(5_000) { local.cachedHome(config.scope)?.banners?.singleOrNull()?.episodeCount == 3 }
                compose.runOnIdle { model.back(); assertEquals(Screen.HOME, model.state.value.screen) }
            } finally { gate.countDown(); compose.runOnIdle { owner.clear() } }
        }
    }
    @Test fun homeAppearsBeforeOptionalCategoriesAndBackgroundDoesNotReplaceSearch() {
        val gate = java.util.concurrent.CountDownLatch(1)
        MockWebServer().use { server ->
            fixture(server, gate)
            val app = RuntimeEnvironment.getApplication()
            app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
            val model = AppViewModel(app, false)
            val owner = ViewModelStore().apply { put("startup-model", model) }
            compose.setContent { Box {} }
            try {
                compose.runOnIdle { model.connect(server.url("/").toString()) }
                compose.waitUntil(5_000) { compose.waitForIdle(); model.state.value.screen == Screen.HOME }
                assertEquals(1L, gate.count)
                assertFalse(model.state.value.busy)
                assertNull(model.state.value.categoryError)
                compose.runOnIdle { model.search("测试影片") }
                compose.waitUntil(5_000) { compose.waitForIdle(); model.state.value.page.movies.isNotEmpty() }
                gate.countDown()
                compose.waitUntil(5_000) { compose.waitForIdle(); model.state.value.categories.isNotEmpty() }
                compose.runOnIdle {
                    assertEquals(Screen.SEARCH, model.state.value.screen)
                    assertEquals("测试影片", model.state.value.keyword)
                    assertEquals("film", model.state.value.page.movies.single().id)
                    assertEquals("2", model.state.value.categories.single().id)
                }
            } finally { gate.countDown(); compose.runOnIdle { owner.clear() } }
        }
    }
    @Test fun leavingDetailCancelsProbeAndCannotChangeDestinationAfterCompletion() {
        MockWebServer().use { server ->
            fixture(server)
            val app = RuntimeEnvironment.getApplication()
            app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
            val gate = CompletableDeferred<Unit>()
            var started = false
            val model = AppViewModel(app, false) { _, info ->
                started = true; gate.await()
                listOf(ProbedLine("fast", 10, info = info.copy(lineId = "fast", url = "file:///fast")))
            }
            val owner = ViewModelStore().apply { put("test", model) }
            compose.setContent { Box {} }
            compose.runOnIdle { model.connect(server.url("/").toString()) }
            compose.waitUntil(10_000) { compose.runOnIdle { }; model.state.value.screen == Screen.HOME || model.state.value.error != null }
            assertNull(model.state.value.error)
            compose.runOnIdle { model.setAutoPreferLine(true); model.openMovie(movie) }
            compose.waitUntil(10_000) { compose.runOnIdle { }; started }
            compose.runOnIdle { model.back(); gate.complete(Unit) }
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals(Screen.HOME, model.state.value.screen)
                assertFalse(model.state.value.probingLines)
                assertTrue(model.state.value.lineProbes.isEmpty())
                owner.clear()
            }
        }
    }
}
