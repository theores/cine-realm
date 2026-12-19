package com.watchtv.data.cast

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import com.watchtv.data.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class CastViewModelTest {
    @get:Rule val compose = createComposeRule()
    private fun target(server: MockWebServer) = CastDevice("tv", "测试电视", server.url("/description").toString(), InetAddress.getByName(server.hostName).hostAddress!!,
        server.url("/control").toString(), "urn:schemas-upnp-org:service:AVTransport:1")
    private fun media(server: MockWebServer) = CastMedia(PlayInfo(Movie("film", "影片"), emptyList(), "a", 0, server.url("/video.mp4").toString()), 12_000, 120_000, false)

    private fun awaitLaunch(model: CastViewModel) {
        // The ViewModel uses Android's main looper, not the Compose animation clock.
        compose.waitUntil(12_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
            compose.waitForIdle()
            !model.state.value.connecting
        }
    }

    @Test fun delayedPlayingAfterLostPlayReplyDoesNotResendMedia() = lostReply("Play")
    @Test fun lostUriReplyRecoversOnlyMatchingTrack() = lostReply("SetAVTransportURI")
    @Test fun staleTrackDoesNotConfirmNewCast() = lostReply("SetAVTransportURI", stale = true)
    @Test fun advancingPositionConfirmsLostReplyWithoutTransport() = lostReply("Play", progressOnly = true)

    private fun lostReply(command: String, stale: Boolean = false, progressOnly: Boolean = false) {
        MockWebServer().use { server ->
            server.start()
            val sent = AtomicInteger()
            val plays = AtomicInteger()
            val checks = AtomicInteger()
            val video = media(server).copy(positionMs = 0, playWhenReady = true)
            val uri = if (stale) server.url("/previous.mp4").toString() else video.info.url
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.getHeader("SOAPACTION").orEmpty().substringAfter('#').trim('"')
                    if (action == "SetAVTransportURI") sent.incrementAndGet()
                    if (action == "Play") plays.incrementAndGet()
                    if (action == command) return MockResponse().setResponseCode(500)
                    val fields = when (action) {
                        "GetTransportInfo" -> {
                            val phase = if (checks.incrementAndGet() < 3 || progressOnly) "TRANSITIONING" else "PLAYING"
                            "<CurrentTransportState>$phase</CurrentTransportState>"
                        }
                        "GetPositionInfo" -> "<TrackURI>$uri</TrackURI><RelTime>00:00:0${if (progressOnly) checks.get() else 0}</RelTime>"
                        "GetMediaInfo" -> "<CurrentURI>$uri</CurrentURI>"
                        else -> ""
                    }
                    return MockResponse().setBody("<Envelope>$fields</Envelope>")
                }
            }
            val model = CastViewModel(RuntimeEnvironment.getApplication())
            val owner = ViewModelStore().apply { put("model", model) }
            compose.setContent { Box {} }
            try {
                compose.runOnIdle {
                    model.startCast(target(server), video)
                    model.startCast(target(server), video)
                }
                awaitLaunch(model)
                assertEquals(!stale, model.state.value.active)
                assertEquals(stale, model.state.value.error != null)
                assertEquals(1, sent.get())
                assertEquals(if (command == "Play") 1 else 0, plays.get())
                assertTrue(checks.get() >= 2)
            } finally { compose.runOnIdle { owner.clear() } }
        }
    }

    @Test fun castingIsNotConfirmedUntilPlayAcknowledgedAndPausedStartIsPreserved() {
        val release = CountDownLatch(1)
        MockWebServer().use { server ->
            val seeks = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.getHeader("SOAPACTION").orEmpty()
                    if (action.contains("#Play\"")) release.await(5, TimeUnit.SECONDS)
                    if (action.contains("#Seek\"")) seeks.incrementAndGet()
                    return MockResponse().setBody(if (action.contains("GetTransportInfo")) "<Envelope><CurrentTransportState>PLAYING</CurrentTransportState></Envelope>" else "")
                }
            }
            server.start()
            val model = CastViewModel(RuntimeEnvironment.getApplication())
            val owner = ViewModelStore().apply { put("model", model) }
            compose.setContent { Box {} }
            try {
                compose.runOnIdle { model.startCast(target(server), media(server)) }
                compose.waitUntil(5000) { compose.waitForIdle(); server.requestCount >= 2 }
                compose.runOnIdle { assertFalse(model.state.value.active); assertTrue(model.state.value.connecting) }
                release.countDown()
                compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.active && !model.state.value.connecting }
                compose.runOnIdle {
                    assertFalse(model.state.value.playing)
                    assertEquals(12_000L, model.state.value.positionMs)
                    assertEquals(1, seeks.get())
                    model.stop()
                }
                compose.waitUntil(5000) { compose.waitForIdle(); !model.state.value.stopping }
                assertFalse(model.state.value.returnToLocal!!.playWhenReady)
            } finally { release.countDown(); compose.runOnIdle { owner.clear() } }
        }
    }

    @Test fun failedOptionalSeekDoesNotCancelCastingAndLiveNeverSeeks() {
        MockWebServer().use { server ->
            val seeks = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.getHeader("SOAPACTION").orEmpty()
                    if (action.contains("#Seek\"")) { seeks.incrementAndGet(); return MockResponse().setResponseCode(500) }
                    return MockResponse().setBody(if (action.contains("GetTransportInfo")) "<Envelope><CurrentTransportState>PLAYING</CurrentTransportState></Envelope>" else "")
                }
            }
            server.start()
            val model = CastViewModel(RuntimeEnvironment.getApplication())
            val owner = ViewModelStore().apply { put("model", model) }
            compose.setContent { Box {} }
            compose.runOnIdle { model.startCast(target(server), media(server).copy(playWhenReady = true)) }
            compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.active && !model.state.value.connecting }
            compose.runOnIdle {
                assertTrue(model.state.value.playing); assertTrue(model.state.value.error.orEmpty().contains("续播")); assertEquals(3, seeks.get())
                model.stop()
            }
            compose.waitUntil(5000) { compose.waitForIdle(); !model.state.value.stopping }
            val live = LiveChannel("a", "直播", "电视", "", listOf(server.url("/live.m3u8").toString())).playInfo()
            compose.runOnIdle { model.startCast(target(server), CastMedia(live, 25_000, 120_000, true)) }
            compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.active && !model.state.value.connecting }
            compose.runOnIdle { assertEquals(3, seeks.get()); assertEquals(0L, model.state.value.durationMs); owner.clear() }
        }
    }

    @Test fun rendererCanPlayWithoutTransportStatusOrAnAutomaticSeek() {
        MockWebServer().use { server ->
            val seeks = AtomicInteger()
            val stops = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.getHeader("SOAPACTION").orEmpty()
                    if (action.contains("#Seek\"")) seeks.incrementAndGet()
                    if (action.contains("#Stop\"")) stops.incrementAndGet()
                    if (action.contains("#GetTransportInfo\"")) return MockResponse().setResponseCode(500).setBody(
                        "<Envelope><Fault><errorCode>401</errorCode><errorDescription>Invalid Action</errorDescription></Fault></Envelope>")
                    return MockResponse()
                }
            }
            server.start()
            val model = CastViewModel(RuntimeEnvironment.getApplication())
            val owner = ViewModelStore().apply { put("model", model) }
            compose.setContent { Box {} }
            try {
                compose.runOnIdle { model.startCast(target(server), media(server).copy(playWhenReady = true)) }
                awaitLaunch(model)
                assertTrue(model.state.value.active)
                assertTrue(model.state.value.playing)
                assertEquals(0, seeks.get())
                assertEquals(0, stops.get())
            } finally { compose.runOnIdle { owner.clear() } }
        }
    }

    @Test fun failedOrCancelledLaunchDoesNotProduceLocalResumeRequestsOrAcceptLateReplies() {
        val release = CountDownLatch(1)
        val block = AtomicBoolean(false)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.getHeader("SOAPACTION").orEmpty()
                    if (action.contains("#Play\"")) {
                        if (block.get()) { release.await(5, TimeUnit.SECONDS); return MockResponse() }
                        return MockResponse().setResponseCode(500)
                    }
                    return MockResponse()
                }
            }
            server.start()
            val model = CastViewModel(RuntimeEnvironment.getApplication())
            val owner = ViewModelStore().apply { put("model", model) }
            compose.setContent { Box {} }
            try {
                compose.runOnIdle { model.startCast(target(server), media(server)) }
                awaitLaunch(model)
                assertFalse(model.state.value.active); assertNotNull(model.state.value.error); assertNull(model.state.value.returnToLocal)
                block.set(true)
                val before = server.requestCount
                compose.runOnIdle { model.startCast(target(server), media(server)) }
                compose.waitUntil(5000) { compose.waitForIdle(); server.requestCount >= before + 2 }
                compose.runOnIdle { model.cancelConnection() }
                release.countDown()
                compose.waitForIdle()
                compose.runOnIdle { assertFalse(model.state.value.active); assertFalse(model.state.value.connecting); assertNull(model.state.value.returnToLocal) }
            } finally { release.countDown(); compose.runOnIdle { owner.clear() } }
        }
    }
}
