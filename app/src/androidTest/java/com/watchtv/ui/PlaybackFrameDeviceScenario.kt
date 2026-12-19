package com.watchtv.ui

import android.os.SystemClock
import android.view.LayoutInflater
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.test.platform.app.InstrumentationRegistry
import com.watchtv.R
import com.watchtv.data.LiveSourceStore
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
class PlaybackFrameDeviceScenario {
    @get:Rule val compose = createComposeRule()

    @Test fun sampleConfiguredLiveVideoFrames() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("measureVideoFrames") == "true")
        val channels = LiveSourceStore(InstrumentationRegistry.getInstrumentation().targetContext).enabledChannels()
        val channel = channels.firstOrNull { it.name == "CCTV-1" } ?: channels.firstOrNull()
        val vod = args.getString("videoKind") == "vod"
        val requestedLine = args.getString("lineId").orEmpty()
        val requestedEpisode = args.getString("episodeIndex")?.toInt() ?: 0
        assumeTrue("设备需有已配置的直播频道", vod || channel != null)
        val info = if (vod) {
            val store = com.watchtv.data.LocalStore(InstrumentationRegistry.getInstrumentation().targetContext)
            assumeTrue("设备需有已配置的影视源", store.config != null)
            kotlinx.coroutines.runBlocking {
                val api = com.watchtv.data.EcoHubApi(store.config!!, store.deviceId).connect()
                val movieId = args.getString("movieId")?.takeIf { it.isNotBlank() } ?: api.home().let { home ->
                    (home.banners.firstOrNull() ?: home.shelves.first().movies.first()).id
                }
                api.play(movieId, requestedLine, requestedEpisode).also {
                    assertTrue("必须命中指定线路", requestedLine.isBlank() || it.lineId == requestedLine)
                    assertTrue("必须命中指定集数", it.episode == requestedEpisode)
                }
            }
        } else channel!!.playInfo()
        val surface = args.getString("videoSurface") == "surface"
        val chrome = args.getString("productionChrome") == "true"
        val resumeMs = args.getString("resumeMs")?.toLongOrNull()?.coerceAtLeast(0) ?: 0
        var active: PlaybackSession? = null
        var input: androidx.compose.ui.input.InputModeManager? = null
        var selectedChannel: String? = null
        compose.setContent {
            input = LocalInputModeManager.current
            val session = rememberPlaybackSession(info, resumeMs, false, { _, _ -> }, { _, _, _ -> })
            SideEffect { active = session }
            if (chrome && session != null) WatchTheme {
                CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true,
                    LocalRemoteControls provides true, LocalPageAnimations provides false) {
                    PlayerScreen(info, 0, false, { _, _ -> }, { _, _ -> }, {}, session = session, liveChannels = channels,
                        onChannel = { selectedChannel = it.id })
                }
            } else
            AndroidView(factory = { context ->
                (if (surface) PlayerView(context) else LayoutInflater.from(context).inflate(R.layout.player_view, null, false) as PlayerView)
                    .apply { useController = false; isFocusable = false }
            }, modifier = Modifier.fillMaxSize(), onRelease = { it.player = null }, update = { it.player = session?.player })
        }
        compose.waitUntil(45_000) {
            compose.runOnIdle {
                val player = active?.player
                player?.isPlaying == true && (player.videoDecoderCounters?.renderedOutputBufferCount ?: 0) >= 20
            }
        }
        if (args.getString("verifyRemoteControls") == "true") {
            assertTrue("遥控验收必须使用完整生产控件", chrome)
            val store = com.watchtv.data.LocalStore(InstrumentationRegistry.getInstrumentation().targetContext)
            val originalPreset = store.danmakuPreset
            try {
                compose.runOnIdle { input!!.requestInputMode(InputMode.Keyboard) }
                compose.onNodeWithTag("player-surface").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                    .performKeyInput { pressKey(Key.DirectionCenter) }
                compose.runOnIdle {
                    assertTrue("单击OK不能暂停", active!!.player.playWhenReady)
                }
                compose.onNodeWithContentDescription("播放设置").assertIsDisplayed()
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                compose.onNodeWithTag("player-surface").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                    .performKeyInput { pressKey(Key.DirectionCenter); advanceEventTime(100); pressKey(Key.DirectionCenter) }
                compose.runOnIdle { assertTrue("双击OK仅切换一次播放状态", !active!!.player.playWhenReady) }
                compose.onNodeWithContentDescription("播放").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                    .performKeyInput { pressKey(Key.DirectionCenter) }
                compose.runOnIdle { assertTrue("显示控件后的普通确认可以恢复播放", active!!.player.playWhenReady) }
                if (vod) {
                    val beforeSeek = compose.runOnIdle { active!!.position }
                    compose.onNodeWithContentDescription("播放进度").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
                    compose.runOnIdle { assertTrue("右键须实际快进", active!!.position >= beforeSeek + 9_000) }
                    compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
                    compose.onNodeWithContentDescription("播放设置").assertIsFocused()
                } else compose.onNodeWithContentDescription("播放设置").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                compose.onNodeWithContentDescription("播放设置").performKeyInput { pressKey(Key.DirectionCenter) }
                compose.onNodeWithText("适应").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionCenter) }
                compose.runOnIdle { org.junit.Assert.assertEquals(4, active!!.ratio) }
                saveRemoteScreenshot(if (vod) "remote-vod-settings" else "remote-live-settings")
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                compose.onNodeWithContentDescription("播放设置").assertDoesNotExist()
                if (vod) {
                    compose.onRoot().performKeyInput { pressKey(Key.Menu) }
                    compose.onNodeWithContentDescription("弹幕设置").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                        .performKeyInput { pressKey(Key.DirectionCenter) }
                    compose.onNodeWithContentDescription("显示弹幕").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
                    compose.onNodeWithContentDescription("显示区域").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
                    val beforeOpacity = compose.runOnIdle { active!!.danmakuOpacity }
                    compose.onNodeWithContentDescription("不透明度").assertIsFocused().performKeyInput {
                        pressKey(if (beforeOpacity > .2f) Key.DirectionLeft else Key.DirectionRight)
                    }
                    compose.runOnIdle {
                        assertTrue("原生设备滑条必须改变实际值", active!!.danmakuOpacity != beforeOpacity)
                        org.junit.Assert.assertEquals(active!!.danmakuOpacity, store.danmakuPreset!!.opacity)
                    }
                    saveRemoteScreenshot("remote-vod-danmaku")
                    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                    compose.onNodeWithContentDescription("弹幕设置").assertDoesNotExist()
                } else {
                    compose.onRoot().performKeyInput { pressKey(Key.Menu) }
                    compose.onNode(hasText(channel!!.name) and isFocused()).assertExists()
                    saveRemoteScreenshot("remote-live-channels")
                    compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
                    compose.runOnIdle { org.junit.Assert.assertEquals(channel.id, selectedChannel) }
                }
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                    putString("stream", "WATCHTV_REMOTE_CHECK kind=${if (vod) "vod" else "live"} singleOk=true doubleOk=true settings=true ${if (vod) "timeline=true danmaku=true" else "channels=true"}")
                })
            } finally { if (vod) store.danmakuPreset = originalPreset }
            compose.waitUntil(45_000) { compose.runOnIdle { active!!.player.isPlaying } }
        }
        val durationMs = args.getString("sampleMs")?.toLongOrNull()?.coerceIn(5_000, 120_000) ?: 10_000
        var started = 0L
        var bufferingSince: Long? = null
        var bufferedWaitMs = 0L
        var rebufferCount = 0
        val observer = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val now = SystemClock.elapsedRealtime()
                if (playbackState == Player.STATE_BUFFERING) {
                    bufferingSince = now
                    rebufferCount++
                } else {
                    bufferingSince?.let { bufferedWaitMs += now - it }
                    bufferingSince = null
                }
            }
        }
        val sampledPlayer = compose.runOnIdle { active!!.player }
        val (beforeRendered, beforeDropped, beforePosition) = compose.runOnIdle {
            started = SystemClock.elapsedRealtime()
            if (sampledPlayer.playbackState == Player.STATE_BUFFERING) bufferingSince = started
            sampledPlayer.addListener(observer)
            val counters = sampledPlayer.videoDecoderCounters!!
            counters.ensureUpdated()
            Triple(counters.renderedOutputBufferCount, counters.droppedBufferCount, sampledPlayer.currentPosition)
        }
        try {
            compose.waitUntil(durationMs + 10_000) { SystemClock.elapsedRealtime() - started >= durationMs }
            compose.runOnIdle {
                assertTrue("采样期间播放器会话必须保持一致", active?.player === sampledPlayer)
                val counters = sampledPlayer.videoDecoderCounters
                assertNotNull(counters)
                counters!!.ensureUpdated()
                val rendered = counters.renderedOutputBufferCount - beforeRendered
                val dropped = counters.droppedBufferCount - beforeDropped
                val format = sampledPlayer.videoFormat
                val display = (InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay
                val now = SystemClock.elapsedRealtime()
                val waiting = bufferedWaitMs + (bufferingSince?.let { now - it } ?: 0)
                val result = "WATCHTV_FRAME_SAMPLE kind=${if (vod) "vod" else "live"} chrome=$chrome " +
                    "surface=${if (surface) "surface" else "texture"} elapsedMs=${now - started} rendered=$rendered dropped=$dropped " +
                    "playbackMs=${sampledPlayer.currentPosition - beforePosition} rebufferCount=$rebufferCount bufferingMs=$waiting " +
                    "size=${format?.width}x${format?.height} sourceFps=${format?.frameRate} displayHz=${display.refreshRate} supportedHz=${display.supportedRefreshRates.joinToString()}"
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply { putString("stream", result) })
                assertTrue("采样期间必须有实际视频帧输出", rendered > 0)
            }
        } finally {
            compose.runOnIdle { sampledPlayer.removeListener(observer) }
        }
    }

    private fun saveRemoteScreenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val image = instrumentation.uiAutomation.takeScreenshot()
        val file = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png")
        java.io.FileOutputStream(file).use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        instrumentation.sendStatus(2, android.os.Bundle().apply { putString("stream", "WATCHTV_REMOTE_SCREENSHOT path=${file.absolutePath}") })
    }
}
