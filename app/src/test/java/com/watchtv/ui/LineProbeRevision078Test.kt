package com.watchtv.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.*
import kotlinx.coroutines.CompletableDeferred
import okhttp3.mockwebserver.*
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
class LineProbeRevision078Test {
    @get:Rule val compose = createComposeRule()
    @Test fun episodeChangeKeepsPlainTimingsAndLoadsDanmakuForTheActualMedia() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
        val refreshed = CompletableDeferred<Unit>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val data: Any = when {
                        url.encodedPath.endsWith("/provide/app") -> JSONObject().put("version", "3.0")
                        url.encodedPath.endsWith("/config/basic") -> JSONObject().put("state", 1)
                        url.encodedPath.endsWith("/home") -> JSONObject().put("content", JSONArray()).put("banners", JSONArray())
                        url.encodedPath.endsWith("/categories") || url.encodedPath.endsWith("/search/hot-keywords") -> JSONArray()
                        url.encodedPath.endsWith("/films/play-info") -> {
                            val episode = url.queryParameter("episode")?.toIntOrNull() ?: 0
                            val line = url.queryParameter("playFrom").orEmpty().ifBlank { "slow" }
                            val lines = JSONArray()
                            for (id in listOf("slow", "fast")) lines.put(JSONObject().put("id", id).put("name", id).put("linkList", JSONArray().apply {
                                repeat(2) { index -> put(JSONObject().put("episode", "第${index + 1}集").put("link", "https://media.example/$id/$index.m3u8")) }
                            }))
                            JSONObject().put("detail", JSONObject().put("id", "film").put("name", "影片").put("list", lines))
                                .put("currentPlayFrom", line).put("currentEpisode", 0).put("current", JSONObject().put("link", "https://media.example/$line/$episode.m3u8"))
                        }
                        url.encodedPath.endsWith("/film/danmaku") -> JSONArray().put(JSONObject().put("time", 1)
                            .put("text", "episode:${url.queryParameter("episode")}"))
                        else -> return MockResponse().setResponseCode(404)
                    }
                    return MockResponse().setBody(JSONObject().put("code", 0).put("data", data).toString())
                }
            }
            server.start()
            val model = AppViewModel(app, false) { _, info ->
                if (info.episode == 1) refreshed.await()
                listOf(ProbedLine("slow", if (info.episode == 0) 400 else 30), ProbedLine("fast", if (info.episode == 0) 20 else 80))
            }
            val owner = ViewModelStore().apply { put("model", model) }
            compose.setContent { Box {} }
            try {
                compose.runOnIdle { model.connect(server.url("/").toString()) }
                compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.screen == Screen.HOME }
                compose.runOnIdle { model.setAutoPreferLine(true); model.openMovie(Movie("film", "影片")) }
                compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.lineProbes.size == 2 && !model.state.value.probingLines }
                compose.runOnIdle { model.enterFullscreen(); model.loadDanmaku() }
                compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.danmaku.singleOrNull()?.text == "episode:1" }
                compose.runOnIdle {
                    val old = model.state.value
                    assertEquals("slow", old.detail!!.lineId)
                    assertEquals(listOf("fast", "slow"), sortedPlaybackLines(old.detail!!.lines, old.lineProbes).map { it.id })
                    model.play("slow", 1, true, PlaybackSnapshot(20_000, true))
                    assertEquals(2, model.state.value.lineProbes.size)
                }
                compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.detail?.episode == 1 && model.state.value.probingLines }
                compose.runOnIdle {
                    val pending = model.state.value
                    model.loadDanmaku()
                    assertEquals("400ms", probeDisplay(pending.lineProbes["slow"], true))
                    assertTrue(pending.detailPlaybackRequested)
                    assertEquals("slow", pending.detail!!.lineId)
                    refreshed.complete(Unit)
                }
                compose.waitUntil(10_000) { compose.waitForIdle(); !model.state.value.probingLines && model.state.value.lineProbeEpisodes["slow"] == 1 }
                compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.danmaku.singleOrNull()?.text == "episode:2" }
                compose.runOnIdle {
                    val current = model.state.value
                    assertEquals("slow", current.detail!!.lineId)
                    assertEquals(0L, current.resumeMs)
                    assertEquals(listOf("slow", "fast"), sortedPlaybackLines(current.detail!!.lines, current.lineProbes).map { it.id })
                    assertEquals("30ms", probeDisplay(current.lineProbes["slow"], false))
                }
            } finally { compose.runOnIdle { owner.clear() } }
        }
    }
}
