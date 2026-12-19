package com.watchtv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.platform.testTag
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.*
import com.watchtv.data.cast.*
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

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class CastUiTest {
    @get:Rule val compose = createComposeRule()
    private val device = CastDevice("tv", "客厅电视", "http://127.0.0.1/description", "127.0.0.1", "http://127.0.0.1/control", "urn:schemas-upnp-org:service:AVTransport:1")

    @Test fun liveCastHasNoFakeSeekOrLocalSpeedAndReturnActionRemainsVisible() {
        val info = LiveChannel("a", "频道甲", "电视", "", listOf("https://example.test/live.m3u8")).playInfo()
        var stops = 0
        val controls = CastControls(enabled = true, state = CastState(active = true, device = device, media = CastMedia(info, 0, 0, true), playing = true), stop = { stops++ })
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalCastControls provides controls) {
            Box(Modifier.requiredSize(792.dp, 393.dp)) {
                CastPlaybackHud(controls)
                StudioPlayerChrome(info, 0, 0, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> })
            }
        } } }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).assertCountEquals(0)
        compose.onNodeWithContentDescription("播放倍速").assertDoesNotExist()
        compose.onNodeWithContentDescription("弹幕设置").assertDoesNotExist()
        compose.onNodeWithText("回到本机").performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }

    @Test fun landscapeRemoteCanOpenLiveChannelPicker() {
        val first = LiveChannel("a", "频道甲", "电视", "", listOf("https://example.test/a.m3u8"))
        val second = LiveChannel("b", "频道乙", "电视", "", listOf("https://example.test/b.m3u8"))
        val info = first.playInfo()
        var selected = ""
        val controls = CastControls(enabled = true, state = CastState(active = true, device = device, media = CastMedia(info, 0, 0, true), playing = true))
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true) {
            Box(Modifier.requiredSize(792.dp, 410.dp)) {
                CastRemotePage(controls, {}, {}, {}, listOf(first, second), { selected = it.id }, {})
            }
        } } }
        compose.onNodeWithContentDescription("断开投屏").assertIsDisplayed()
        compose.onNodeWithContentDescription("向下").assertIsDisplayed()
        compose.onAllNodes(hasScrollAction()).assertCountEquals(0)
        compose.onNodeWithText("遥控器").assertDoesNotExist()
        val pad = compose.onNodeWithTag("cast-direction-pad").getUnclippedBoundsInRoot()
        val lines = compose.onNodeWithContentDescription("切换线路").getUnclippedBoundsInRoot()
        val channels = compose.onNodeWithContentDescription("频道列表").getUnclippedBoundsInRoot()
        val mute = compose.onNodeWithContentDescription("静音").getUnclippedBoundsInRoot()
        val exit = compose.onNodeWithContentDescription("断开投屏").getUnclippedBoundsInRoot()
        val up = compose.onNodeWithContentDescription("提高音量").getUnclippedBoundsInRoot()
        val down = compose.onNodeWithContentDescription("降低音量").getUnclippedBoundsInRoot()
        assertTrue(lines.right < pad.left && channels.right < pad.left)
        assertTrue(mute.right < pad.left && exit.right < pad.left && mute.top < exit.top)
        assertTrue(up.left > pad.right && down.left > pad.right && up.top < down.top)
        compose.onNodeWithText("频道列表").assertIsDisplayed().performClick()
        compose.onNodeWithText("频道乙").performClick()
        compose.runOnIdle { assertEquals("b", selected) }
    }


    @Test fun portraitRemoteUsesSymmetricIconRowsAndRestoresMutedVolume() {
        val line = PlayLine("a", "线路", listOf(Episode("第1集", "file:///one"), Episode("第2集", "file:///two")))
        val info = PlayInfo(Movie("film", "点播影片"), listOf(line), "a", 0, "file:///one")
        var volume by mutableIntStateOf(65)
        var stopped = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp).testTag("cast-remote-review")) {
            val controls = CastControls(enabled = true, state = CastState(active = true, device = device,
                media = CastMedia(info, 10_000, 120_000, true), playing = true, volume = volume),
                volume = { volume = it }, stop = { stopped++ })
            CastRemotePage(controls, {}, {}, {}, emptyList(), {}, {})
        } } }
        if (java.lang.Boolean.getBoolean("roborazzi.test.record")) {
            java.io.File("build/outputs/design").mkdirs()
            compose.onNodeWithTag("cast-remote-review").captureRoboImage("build/outputs/design/cast-remote-controls-review.png")
        }
        compose.onNodeWithText("OK").assertExists()
        compose.onNodeWithText("65%").assertDoesNotExist()
        compose.onAllNodes(hasScrollAction()).assertCountEquals(0)
        compose.onNodeWithText("自动连播").assertDoesNotExist()
        compose.onNodeWithText("遥控器").assertDoesNotExist()
        val pad = compose.onNodeWithTag("cast-direction-pad").getUnclippedBoundsInRoot()
        val mute = compose.onNodeWithContentDescription("静音").getUnclippedBoundsInRoot()
        val exit = compose.onNodeWithContentDescription("断开投屏").getUnclippedBoundsInRoot()
        val down = compose.onNodeWithContentDescription("降低音量").getUnclippedBoundsInRoot()
        val up = compose.onNodeWithContentDescription("提高音量").getUnclippedBoundsInRoot()
        val lines = compose.onNodeWithContentDescription("切换线路").getUnclippedBoundsInRoot()
        val episodes = compose.onNodeWithContentDescription("选集").getUnclippedBoundsInRoot()
        assertTrue(mute.bottom < pad.top && exit.bottom < pad.top)
        assertTrue(mute.left < exit.left)
        assertTrue(down.top > pad.bottom && up.top > pad.bottom)
        assertEquals(down.top.value, up.top.value, 1f)
        assertEquals(lines.top.value, episodes.top.value, 1f)
        assertTrue(lines.top > down.bottom && lines.left < episodes.left)
        compose.onNodeWithContentDescription("静音").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(0, volume) }
        compose.onNodeWithContentDescription("取消静音").performClick()
        compose.runOnIdle { assertEquals(65, volume) }
        compose.onNodeWithContentDescription("断开投屏").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, stopped) }
    }


    @Config(qualifiers = "w792dp-h393dp-land-mdpi")
    @Test fun landscapeControlDialogFitsWithoutPageScrolling() {
        val info = LiveChannel("a", "频道甲", "电视", "", listOf("https://example.test/a.m3u8")).playInfo()
        val state = CastState(active = true, device = device, media = CastMedia(info, 0, 0, true), playing = true, volume = 65)
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true) {
            CastDeviceDialog(state, {}, {}, {}, {}, CastControls(enabled = true, state = state), {})
        } } }
        compose.onNodeWithContentDescription("断开投屏").assertIsDisplayed()
        compose.onNodeWithContentDescription("向下").assertIsDisplayed()
        compose.onNodeWithContentDescription("静音").assertIsDisplayed()
        compose.onAllNodes(hasScrollAction()).assertCountEquals(0)
        if (java.lang.Boolean.getBoolean("roborazzi.test.record")) {
            java.io.File("build/outputs/design").mkdirs()
            compose.onNodeWithTag("cast-device-dialog").captureRoboImage("build/outputs/design/cast-remote-landscape-review.png")
        }
    }

    @Test fun discoveredDeviceIsSelectedExplicitlyInsteadOfAutoCasting() {
        var picked = ""
        compose.setContent { WatchTheme { CastDeviceDialog(CastState(devices = listOf(device)), {}, {}, { picked = it.id }, {}, CastControls(), {}) } }
        compose.runOnIdle { assertEquals("", picked) }
        compose.onNodeWithText("客厅电视").performClick()
        compose.runOnIdle { assertEquals("tv", picked) }
    }

    @Test fun confirmedCastParksLocalDecoderAndStopRestoresRemotePositionAndPreferences() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.getHeader("SOAPACTION").orEmpty()
                    return when {
                        action.contains("GetTransportInfo") -> MockResponse().setBody("<Envelope><CurrentTransportState>PLAYING</CurrentTransportState></Envelope>")
                        action.contains("GetPositionInfo") -> MockResponse().setBody("<Envelope><RelTime>00:00:20</RelTime><TrackDuration>00:02:00</TrackDuration></Envelope>")
                        request.path == "/video.mp4" -> MockResponse().setResponseCode(404)
                        else -> MockResponse()
                    }
                }
            }
            server.start()
            val app = RuntimeEnvironment.getApplication()
            val cast = CastViewModel(app)
            val model = AppViewModel(app, false)
            val owner = ViewModelStore().apply { put("cast", cast); put("model", model) }
            val info = PlayInfo(Movie("film", "影片"), emptyList(), "a", 0, server.url("/video.mp4").toString())
            val target = device.copy(location = server.url("/description").toString(), address = InetAddress.getByName(server.hostName).hostAddress!!,
                transportUrl = server.url("/control").toString())
            lateinit var local: PlaybackSession
            compose.setContent { val state by cast.state.collectAsState()
                val session = remember { PlaybackSession(app, info, 10_000, true, { _, _ -> }, audioDecoderMode = AudioDecoderMode.SYSTEM, prepareImmediately = false) }
                local = session
                DisposableEffect(session) { onDispose { session.player.release() } }
                CastPlaybackBinding(AppState(screen = Screen.PLAYER, detail = info), model, cast, state, session)
                Box {}
            }
            compose.runOnIdle {
                local.speed = 1.5f; local.ratio = 3; local.volume = .4f
                assertTrue(local.player.playWhenReady)
                cast.startCast(target, CastMedia(info, 10_000, 120_000, true))
            }
            compose.waitUntil(10_000) { compose.waitForIdle(); cast.state.value.positionKnown && local.castParked }
            compose.runOnIdle {
                assertFalse(local.player.playWhenReady)
                assertEquals(androidx.media3.common.Player.STATE_IDLE, local.player.playbackState)
                assertEquals(20_000L, local.position)
                cast.stop()
            }
            compose.waitUntil(10_000) { compose.waitForIdle(); !local.castParked && !cast.state.value.stopping }
            compose.runOnIdle {
                assertTrue(local.player.playWhenReady)
                assertEquals(20_000L, local.player.currentPosition)
                assertEquals(1.5f, local.speed); assertEquals(3, local.ratio); assertEquals(.4f, local.volume)
                owner.clear()
            }
        }
    }
}
