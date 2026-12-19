package com.watchtv.data


import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LineProbeTest {
    private fun info(ids: List<String>, episode: Int = 0) = PlayInfo(Movie("film", "测试影片"),
        ids.map { PlayLine(it, it, listOf(Episode("01", "http://unused.invalid/$it"))) }, ids.first(), episode, "")
    private fun envelope(line: String, url: String) = MockResponse().setBody(JSONObject().put("code", 0).put("data", JSONObject()
        .put("detail", JSONObject().put("id", "film").put("name", "测试影片").put("list", JSONArray().put(JSONObject()
            .put("id", line).put("name", line).put("linkList", JSONArray().put(JSONObject().put("episode", "01").put("link", url))))))
        .put("currentPlayFrom", line).put("currentEpisode", 0).put("current", JSONObject().put("link", url))).toString())
    private fun media() = ByteArray(600).apply { this[3] = 24; "ftyp".toByteArray().copyInto(this, 4) }
    private fun api(server: MockWebServer) = EcoHubApi(ServerConfig(server.url("/").toString().trimEnd('/'), "secret"), "device")

    @Test fun streamsCompletedLinesBeforeSlowLineFinishes() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.requestUrl!!.encodedPath.startsWith("/api/")) {
                        val id = request.requestUrl!!.queryParameter("playFrom")!!
                        return envelope(id, server.url("/$id.mp4").toString())
                    }
                    return MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(media()))
                        .apply { if (request.requestUrl!!.encodedPath.contains("slow")) setBodyDelay(1, TimeUnit.SECONDS) }
                }
            }
            server.start()
            val fast = CompletableDeferred<ProbedLine>()
            val events = mutableListOf<String>()
            val task = async { LineProber().probe(api(server), info(listOf("slow", "fast"))) { result ->
                events += result.lineId
                if (result.lineId == "fast") fast.complete(result)
            } }
            assertNotNull(withTimeout(5_000) { fast.await() }.elapsedMs)
            assertFalse("快线结果应先于慢线完成显示", task.isCompleted)
            task.await()
            assertEquals(listOf("fast", "slow"), events)
        }
    }
    @Test fun validatesMediaAndHlsRejectsFake200WithoutLeakingSubscriptionHeaders() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    if (path.startsWith("/api/")) {
                        val id = request.requestUrl!!.queryParameter("playFrom")!!
                        return envelope(id, server.url("/$id").toString())
                    }
                    assertNull(request.getHeader("X-Provide-Key"))
                    assertNull(request.getHeader("X-Device-Id"))
                    return when (path) {
                        "/hls" -> MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nlevel.m3u8")
                        "/level.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXTINF:5,\nsegment.ts\n#EXT-X-ENDLIST")
                        "/segment.ts" -> MockResponse().setHeader("Content-Type", "video/mp2t").setBody(Buffer().write(ByteArray(600).apply { this[0] = 0x47 }))
                        "/direct" -> MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(media()))
                        "/fake" -> MockResponse().setHeader("Content-Type", "video/mp4").setBody("<html>login is required</html>")
                        "/webp" -> MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(ByteArray(600).apply {
                            "RIFF".toByteArray().copyInto(this); "WEBP".toByteArray().copyInto(this, 8)
                        }))
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start()
            val result = LineProber().probe(api(server), info(listOf("fake", "hls", "direct", "missing", "webp")))
            assertEquals(setOf("hls", "direct"), result.filter { it.elapsedMs != null }.map { it.lineId }.toSet())
            assertEquals(listOf("fake", "missing", "webp"), result.filter { it.elapsedMs == null }.map { it.lineId })
            assertTrue(result.filter { it.elapsedMs != null }.zipWithNext().all { (a, b) -> a.elapsedMs!! <= b.elapsedMs!! })
        }
    }
    @Test fun boundsConcurrentApiAndMediaProbesAndDoesNotClampMissingEpisode() = runBlocking {
        MockWebServer().use { server ->
            val active = AtomicInteger()
            val peak = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.requestUrl!!.encodedPath.startsWith("/api/")) {
                        val count = active.incrementAndGet(); peak.updateAndGet { maxOf(it, count) }
                        try { Thread.sleep(80) } finally { active.decrementAndGet() }
                        val id = request.requestUrl!!.queryParameter("playFrom")!!
                        return envelope(id, server.url("/media").toString())
                    }
                    return MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(media()))
                }
            }
            server.start()
            val result = LineProber().probe(api(server), info((1..7).map(Int::toString)))
            assertEquals(7, result.count { it.elapsedMs != null })
            assertTrue(peak.get() in 2..3)
            val before = server.requestCount
            val absent = LineProber().probe(api(server), info(listOf("a"), episode = 3))
            assertEquals("无此集", absent.single().error)
            assertEquals(before, server.requestCount)
        }
    }
    @Test fun cancellationCancelsRequestsInsteadOfReturningSuccessfulPartialResults() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = if (request.requestUrl!!.encodedPath.startsWith("/api/"))
                    envelope("a", server.url("/slow").toString()) else MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
            server.start()
            val start = System.nanoTime()
            try { withTimeout(250) { LineProber().probe(api(server), info(listOf("a"))) }; fail("外层取消应向上传播") }
            catch (_: TimeoutCancellationException) { }
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1_500)
        }
    }

}
