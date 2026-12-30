package com.watchtv.ui

import androidx.compose.foundation.layout.Box
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.lifecycle.ViewModelStore
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@kotlin.OptIn(ExperimentalTestApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class V3PlaybackTest {
    @get:Rule val compose = createComposeRule()
    @Test fun playbackPanelsAcceptRemoteSelectionAndRestoreTheirEntryFocus() {
        lateinit var session: PlaybackSession
        lateinit var host: ComponentActivity
        lateinit var input: androidx.compose.ui.input.InputModeManager
        var preferences by mutableStateOf(com.watchtv.data.PlayerPreferences())
        var audio by mutableStateOf(AudioDecoderMode.AUTO)
        var clock by mutableStateOf(PlayerClockMode.CONTROLS)
        var selection: Pair<String, Int>? = null
        val episodes = (1..8).map { Episode("第${it}集", "file:///episode-$it") }
        val info = PlayInfo(Movie("remote-panels", "遥控面板"), listOf(PlayLine("a", "线路甲", episodes), PlayLine("b", "线路乙", episodes)), "a", 0, "file:///episode-1")
        compose.setContent {
            host = LocalActivity.current as ComponentActivity
            input = LocalInputModeManager.current
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(), info, 0, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalPageAnimations provides false,
                LocalAudioDecoderMode provides audio, LocalSetAudioDecoderMode provides { audio = it },
                LocalPlayerPreferences provides preferences, LocalUpdatePlayerPreferences provides { preferences = it(preferences) },
                LocalPlayerClockMode provides clock, LocalSetPlayerClockMode provides { clock = it }) {
                Box(Modifier.requiredSize(792.dp, 393.dp)) {
                    PlayerScreen(info, 0, false, { line, index -> selection = line to index }, { _, _ -> }, {}, session = current)
                }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); session.controls = true; session.error = null; session.buffering = false }
        compose.onRoot().performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithContentDescription("返回").assertIsDisplayed().assertIsNotFocused()
        compose.onNodeWithContentDescription("播放倍速").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNode(hasText("1.0×") and hasAnyAncestor(hasTestTag("player-settings-options")))
            .assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("1.25×").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1.25f, preferences.speed) }
        compose.runOnIdle { host.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithContentDescription("播放倍速").assertIsFocused()
        compose.onNodeWithText("0.75×").assertDoesNotExist()
        compose.runOnIdle { host.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithContentDescription("播放倍速").assertDoesNotExist()
        compose.onRoot().performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithContentDescription("播放").assertIsFocused()
        compose.onNodeWithContentDescription("播放设置").performSemanticsAction(SemanticsActions.RequestFocus) { it() }.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("画面填充").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("音频解码方式").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText(AudioDecoderMode.AUTO.label).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(AudioDecoderMode.entries[1], audio) }
        compose.onNodeWithTag("player-settings-options").performScrollToNode(hasText("视频解码方式"))
        compose.onNodeWithText("视频解码方式").performClick()
        compose.onNodeWithText(VideoDecoderMode.SYSTEM.label).performClick()
        compose.runOnIdle { assertEquals(VideoDecoderMode.SYSTEM, preferences.videoDecoder) }
        compose.onNodeWithTag("player-settings-options").performScrollToNode(hasText("全屏时间提示"))
        compose.onNodeWithText("全屏时间提示").performClick()
        compose.onNodeWithText(PlayerClockMode.entries.first().label).performClick()
        compose.runOnIdle { assertEquals(PlayerClockMode.entries.first(), clock) }
        compose.runOnIdle { host.onBackPressedDispatcher.onBackPressed() }
        compose.onRoot().performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithContentDescription("选集").performSemanticsAction(SemanticsActions.RequestFocus) { it() }.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText(episodeLabel(0, episodes[0].name)).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("a" to 1, selection) }
        compose.onNodeWithContentDescription("选集").assertIsFocused()
        compose.onNodeWithContentDescription("切换线路").performSemanticsAction(SemanticsActions.RequestFocus) { it() }.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNode(hasText("线路甲") and hasContentDescription("切换线路").not()).assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("b" to 0, selection) }
        compose.onNodeWithContentDescription("切换线路").assertIsFocused()
    }
    @Test fun fullscreenDanmakuSlidersRespondToRemoteAndPersistChanges() {
        lateinit var session: PlaybackSession
        lateinit var input: androidx.compose.ui.input.InputModeManager
        val store = LocalStore(RuntimeEnvironment.getApplication())
        val previous = store.danmakuPreset
        var preferences by mutableStateOf(com.watchtv.data.PlayerPreferences(danmaku = previous))
        try {
            compose.setContent {
                input = LocalInputModeManager.current
                val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(),
                    PlayInfo(Movie("remote-danmaku", "弹幕遥控"), emptyList(), "a", 0, "file:///offline"),
                    0, false, { _, _ -> }, prepareImmediately = false) }
                session = current
                DisposableEffect(current) { onDispose { current.player.release() } }
                WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalPageAnimations provides false, LocalPlayerPreferences provides preferences,
                    LocalUpdatePlayerPreferences provides { update -> preferences = update(preferences); store.playerPreferences = preferences }) {
                    Box(Modifier.requiredSize(792.dp, 393.dp)) {
                        PlayerScreen(current.info, 0, false, { _, _ -> }, { _, _ -> }, {}, session = current)
                    }
                } }
            }
            compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); session.controls = true; session.error = null; session.buffering = false }
            compose.onRoot().performKeyInput { pressKey(Key.Menu) }
            compose.onNodeWithContentDescription("弹幕设置").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                .performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithContentDescription("显示弹幕").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter); pressKey(Key.DirectionDown) }
            compose.runOnIdle { org.junit.Assert.assertFalse(preferences.danmaku.enabled) }
            compose.onNodeWithContentDescription("显示区域").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithContentDescription("不透明度").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            compose.runOnIdle {
                org.junit.Assert.assertTrue("左键必须实际降低不透明度", preferences.danmaku.opacity < .8f)
                assertEquals(preferences.danmaku.opacity, store.danmakuPreset!!.opacity)
            }
            compose.onNodeWithContentDescription("不透明度").performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionDown) }
            compose.onNodeWithContentDescription("字体大小").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            compose.runOnIdle { org.junit.Assert.assertTrue(preferences.danmaku.fontScale > 1f) }
            compose.onNodeWithContentDescription("字体大小").performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionRight) }
            compose.runOnIdle { assertEquals(1.048f, preferences.danmaku.fontScale, .0001f) }
        } finally { store.danmakuPreset = previous }
    }
    @Test fun fullscreenTimelineAndSettingsHaveCompleteRemoteFocusPath() {
        lateinit var session: PlaybackSession
        lateinit var host: ComponentActivity
        var exits = 0
        var preferences by mutableStateOf(PlayerPreferences(seekSeconds = 15))
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            host = LocalActivity.current as ComponentActivity
            input = LocalInputModeManager.current
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(),
                PlayInfo(Movie("remote-path", "遥控路径"), emptyList(), "a", 0, "file:///offline"),
                10_000, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalPageAnimations provides false, LocalPlayerPreferences provides preferences, LocalUpdatePlayerPreferences provides { preferences = it(preferences) }) {
                Box(Modifier.requiredSize(792.dp, 393.dp)) {
                    PlayerScreen(current.info, 10_000, false, { _, _ -> }, { _, _ -> }, { exits++ }, session = current)
                }
            } }
        }
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            session.duration = 120_000; session.position = 10_000; session.controls = true; session.error = null; session.buffering = false
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("tv-seek-time").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放设置").assertDoesNotExist()
        compose.runOnIdle { assertEquals(25_000L, session.position); session.seekTo(10_000L) }
        compose.onRoot().performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithContentDescription("播放").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithContentDescription("播放进度").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(25_000L, session.position) }
        compose.onNodeWithContentDescription("播放进度").performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(55_000L, session.position) }
        compose.runOnIdle { session.buffering = true }
        compose.onNodeWithContentDescription("播放进度").assertIsFocused()
        compose.runOnIdle { session.buffering = false }
        compose.onNodeWithContentDescription("播放进度").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithContentDescription("播放设置").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("画面填充").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("适应").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("填充").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(com.watchtv.data.VideoFit.ZOOM, preferences.videoFit) }
        compose.onNodeWithText("画面填充").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("填充").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("拉伸").assertIsFocused()
        compose.onNodeWithContentDescription("关闭面板").assertDoesNotExist()
        compose.runOnIdle { host.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("画面填充").assertIsFocused()
        compose.runOnIdle { host.onBackPressedDispatcher.onBackPressed(); assertEquals(0, exits) }
        compose.onNodeWithContentDescription("播放设置").assertDoesNotExist()
        compose.runOnIdle {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(500))
            host.onBackPressedDispatcher.onBackPressed()
            assertEquals(0, exits)
        }
        compose.onNodeWithText("再按返回键可退出播放").assertIsDisplayed()
        compose.runOnIdle {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(1_500))
            host.onBackPressedDispatcher.onBackPressed()
            assertEquals(1, exits)
        }
    }
    @Test fun hiddenVodConfirmRevealsControlsAndDoubleConfirmTogglesOnce() = assertHiddenConfirm()

    @Test fun televisionLiveOkOpensChannelsAndMenuShowsOnlyPlayerControls() {
        val first = LiveChannel("alpha", "频道甲", "测试分组", "", listOf("file:///one"))
        val second = LiveChannel("beta", "频道乙", "测试分组", "", listOf("file:///two"))
        val third = LiveChannel("gamma", "频道丙", "测试分组", "", listOf("file:///three"))
        var selected by mutableStateOf(first)
        lateinit var active: PlaybackSession
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            val info = selected.playInfo()
            val session = remember(info) {
                PlaybackSession(RuntimeEnvironment.getApplication(), info, 0, false, { _, _ -> }, prepareImmediately = false)
            }
            active = session
            DisposableEffect(session) { onDispose { session.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalPageAnimations provides false,
                LocalPlayerPreferences provides PlayerPreferences(channelDirection = ChannelDirection.REVERSED)) {
                PlayerScreen(info, 0, false, { _, _ -> }, { _, _ -> }, {}, session = session,
                    liveChannels = listOf(first, third, second), onChannel = { selected = it })
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); active.player.play() }
        compose.onNodeWithTag("player-surface").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionCenter); advanceEventTime(90); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { org.junit.Assert.assertFalse(active.player.playWhenReady) }
        compose.onNodeWithText("电视直播").assertDoesNotExist()
        compose.onNodeWithTag("player-surface").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionDown) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(second, selected) }
        compose.onNodeWithTag("live-channel-information").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放设置").assertDoesNotExist()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(420)
        compose.waitUntil(2_000) { compose.onAllNodes(hasText(second.name) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(second.name) and isFocused()).assertExists()
        compose.onNodeWithContentDescription("播放设置").assertDoesNotExist()
        compose.onRoot().performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithContentDescription("播放设置").assertIsFocused()
        compose.onNodeWithContentDescription("返回").assertIsDisplayed().assertIsNotFocused()
        compose.onNodeWithContentDescription("播放设置").performKeyInput { pressKey(Key.DirectionCenter); advanceEventTime(90); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { org.junit.Assert.assertTrue(active.player.playWhenReady) }
        compose.onNodeWithText("画面填充").assertDoesNotExist()
        compose.onNodeWithContentDescription("向下换台").assertDoesNotExist()
        compose.onNodeWithContentDescription("暂停").assertDoesNotExist()
        compose.onNodeWithText("电视直播").assertDoesNotExist()
    }

    @Test fun televisionLiveFailoverShowsOnlyCompactStatusUntilControlsAreRequested() {
        val channel = LiveChannel("retry", "重试频道", "测试分组", "", listOf("file:///one", "file:///two"))
        val original = channel.playInfo()
        val info = original.copy(lineId = original.lines[1].id, url = "file:///two")
        var message by mutableStateOf("")
        lateinit var active: PlaybackSession
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            val session = remember {
                PlaybackSession(RuntimeEnvironment.getApplication(), info, 0, false, { _, _ -> }, prepareImmediately = false)
            }
            active = session
            DisposableEffect(session) { onDispose { session.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalPageAnimations provides false,
                LocalLiveSwitchMessage provides message) {
                PlayerScreen(info, 0, false, { _, _ -> }, { _, _ -> }, {}, session = session, liveChannels = listOf(channel))
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); active.fail("旧线路中断") }
        val status = compose.onNodeWithTag("live-line-status")
        status.assertTextEquals("线路不可用")
        compose.onNodeWithContentDescription("播放设置").assertDoesNotExist()
        compose.runOnIdle {
            active.error = null
            active.buffering = true
            message = "旧线路中断，已自动切换至线路 2"
        }
        status.assertTextEquals("正在换线 · 线路 2")
        val player = compose.onNodeWithTag("player-surface")
        val bounds = player.fetchSemanticsNode().boundsInRoot
        val location = status.fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(location.top < bounds.center.y && location.left < bounds.center.x)
        compose.onNodeWithTag("live-channel-information").assertDoesNotExist()
        compose.onNodeWithContentDescription("频道列表").assertDoesNotExist()
        compose.runOnIdle { message = ""; active.buffering = false }
        status.assertDoesNotExist()
        compose.onNodeWithContentDescription("播放设置").assertDoesNotExist()
        player.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithContentDescription("播放设置").assertIsDisplayed()
    }

    private fun assertHiddenConfirm() {
        lateinit var session: PlaybackSession
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.mainClock.autoAdvance = false
        compose.setContent {
            input = LocalInputModeManager.current
            val current = remember {
                val info = PlayInfo(Movie("confirm-vod", "确认点播"), emptyList(), "a", 0, "file:///offline")
                PlaybackSession(RuntimeEnvironment.getApplication(), info, 0, false, { _, _ -> }, prepareImmediately = false)
            }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalPageAnimations provides false) {
                Box(Modifier.requiredSize(792.dp, 393.dp)) {
                    PlayerScreen(current.info, 0, false, { _, _ -> }, { _, _ -> }, {}, session = current)
                }
            } }
        }
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            session.player.play(); session.controls = false; session.error = null; session.buffering = false
        }
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithTag("player-surface").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle {
            org.junit.Assert.assertTrue("单击确认不能暂停", session.player.playWhenReady)
        }
        compose.mainClock.advanceTimeBy(32)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("播放设置").assertIsDisplayed()
        compose.onRoot().performKeyInput { advanceEventTime(100); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { org.junit.Assert.assertFalse("双击确认仅切换一次播放状态", session.player.playWhenReady) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun embeddedFocusedControlsStayVisibleAndSurfaceConfirmationEntersFullscreen() {
        lateinit var session: PlaybackSession
        lateinit var input: androidx.compose.ui.input.InputModeManager
        var fullscreen = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            input = LocalInputModeManager.current
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(),
                PlayInfo(Movie("preview-controls", "小窗"), emptyList(), "a", 0, "file:///offline"), 10_000, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalWideMode provides true) {
                Box(Modifier.requiredSize(500.dp, 300.dp)) {
                    PlayerScreen(current.info, 10_000, false, { _, _ -> }, { _, _ -> }, {}, session = current,
                        embedded = true, onFullscreen = { fullscreen++ })
                }
            } }
        }
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            session.playing = true; session.buffering = false; session.error = null; session.controls = true; session.duration = 120_000
        }
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithContentDescription("全屏").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(4_500)
        compose.onNodeWithContentDescription("全屏").assertIsFocused()
        compose.runOnIdle { org.junit.Assert.assertTrue(session.controls) }
        org.junit.Assert.assertFalse(compose.onNodeWithContentDescription("播放进度").fetchSemanticsNode().config.contains(SemanticsActions.RequestFocus))
        compose.runOnIdle { session.controls = false }
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithTag("player-surface").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, fullscreen); assertEquals(10_000L, session.player.currentPosition) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun mediaDataSourceKeepsRangeRequestsAndDoesNotForwardMovieCredentials() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 2-4/6").setBody("cde"))
            server.start()
            val source = playbackDataSourceFactory(RuntimeEnvironment.getApplication()).createDataSource()
            try {
                val spec = androidx.media3.datasource.DataSpec.Builder().setUri(server.url("/media").toString()).setPosition(2).setLength(3).build()
                assertEquals(3L, source.open(spec))
                val bytes = ByteArray(3)
                assertEquals(3, source.read(bytes, 0, bytes.size))
                assertEquals("cde", bytes.toString(Charsets.UTF_8))
                assertEquals(-1, source.read(bytes, 0, bytes.size))
                val request = server.takeRequest()
                assertEquals("bytes=2-4", request.getHeader("Range"))
                org.junit.Assert.assertNull(request.getHeader("X-Provide-Key"))
                org.junit.Assert.assertNull(request.getHeader("Authorization"))
            } finally { source.close() }
        }
    }
    @Test fun embeddedRemoteArrowsMoveFocusOutsideWithoutSeeking() {
        lateinit var session: PlaybackSession
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(),
                PlayInfo(Movie("preview", "小窗"), emptyList(), "a", 0, "file:///offline"), 10_000, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { androidx.compose.foundation.layout.Row(Modifier.requiredSize(900.dp, 300.dp)) {
                FocusButton("左侧内容", Modifier.requiredSize(150.dp, 300.dp)) {}
                Box(Modifier.requiredSize(500.dp, 300.dp)) {
                    PlayerScreen(current.info, 10_000, false, { _, _ -> }, { _, _ -> }, {}, session = current, embedded = true)
                }
                FocusButton("右侧内容", Modifier.requiredSize(150.dp, 300.dp)) {}
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); session.controls = false; session.error = null }
        compose.onNodeWithTag("player-surface").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("右侧内容").assertIsFocused()
        compose.onNodeWithTag("player-surface").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("左侧内容").assertIsFocused()
        compose.runOnIdle { assertEquals(10_000L, session.player.currentPosition) }
    }
    @Test fun liveGesturesDoNotSeekOrEnableLongPressSpeed() {
        lateinit var session: PlaybackSession
        compose.setContent {
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(),
                LiveChannel("a", "频道甲", "央视", "", listOf("file:///missing-live-fixture")).playInfo(), 0, false, { _, _ -> }) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp).testTag("gesture-area")) { PlayerGestureLayer(current, false) {} } }
        }
        var before = 0L
        compose.runOnIdle { session.duration = 120_000; session.player.seekTo(10_000); before = session.player.currentPosition; session.playing = true }
        compose.onNodeWithTag("gesture-area").performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(before, session.player.currentPosition); assertEquals(1f, session.speed); assertEquals("", session.gestureHint) }
        compose.onNodeWithTag("gesture-area").performTouchInput { longClick(center, durationMillis = 800) }
        compose.runOnIdle { assertEquals(1f, session.speed) }
    }
    @Test fun fullscreenLiveRemoteUsesChannelQueueAndPanelArrowsDoNotZap() {
        val channels = listOf(LiveChannel("a", "频道甲", "央视", "", listOf("file:///a")),
            LiveChannel("b", "频道乙", "央视", "", listOf("file:///b")), LiveChannel("c", "频道丙", "卫视", "", listOf("file:///c")))
        lateinit var session: PlaybackSession
        lateinit var input: androidx.compose.ui.input.InputModeManager
        val chosen = mutableListOf<String>()
        compose.setContent {
            input = LocalInputModeManager.current
            val active = remember { PlaybackSession(RuntimeEnvironment.getApplication(), channels[0].playInfo(), 0, false, { _, _ -> }) }
            session = active
            DisposableEffect(active) { onDispose { active.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalRemoteControls provides true) {
                Box(Modifier.requiredSize(792.dp, 393.dp)) { PlayerScreen(active.info, 0, false, { _, _ -> }, { _, _ -> }, {},
                    session = active, liveChannels = channels, onChannel = { chosen += it.id }) }
            } }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); session.error = null; session.controls = false }
        compose.onNodeWithTag("player-surface").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("频道乙").assertExists()
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle { assertEquals(listOf("b"), chosen); session.controls = false }
        compose.onRoot().performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithText("电视直播").assertExists()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle { assertEquals(listOf("b"), chosen); session.controls = false }
        compose.onNodeWithText("频道乙").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("频道乙").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(listOf("b", "b"), chosen)
            assertEquals(false, session.player.playWhenReady)
        }
        compose.onNodeWithContentDescription("播放进度").assertDoesNotExist()
    }
    @Test fun channelButtonsRespondImmediatelyAndRapidClicksAdvanceFromLastRequest() {
        val channels = listOf(LiveChannel("a", "频道甲", "央视", "", listOf("file:///a")),
            LiveChannel("b", "频道乙", "央视", "", listOf("file:///b")), LiveChannel("c", "频道丙", "卫视", "", listOf("file:///c")))
        val chosen = mutableListOf<String>()
        compose.setContent {
            val session = remember { PlaybackSession(RuntimeEnvironment.getApplication(), channels[0].playInfo(), 0, false, { _, _ -> }) }
            DisposableEffect(session) { onDispose { session.player.release() } }
            WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp)) {
                PlayerScreen(session.info, 0, false, { _, _ -> }, { _, _ -> }, {}, session = session,
                    liveChannels = channels, onChannel = { chosen += it.id })
            } }
        }
        compose.onAllNodesWithText("换台").assertCountEquals(2)
        compose.onNodeWithContentDescription("向下换台").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("b"), chosen) }
        compose.onNodeWithContentDescription("向下换台").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("b", "c"), chosen) }
        compose.onNodeWithContentDescription("向上换台").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("b", "c", "b"), chosen) }
    }
    @Test fun wideEmbeddedSurfaceTapEntersFullscreenWithoutPausing() {
        var fullscreen = 0
        lateinit var active: PlaybackSession
        compose.setContent {
            val session = remember { PlaybackSession(RuntimeEnvironment.getApplication(), PlayInfo(Movie("film", "预览"), emptyList(), "a", 0, "file:///offline"), 0, false, { _, _ -> }) }
            active = session
            DisposableEffect(session) { onDispose { session.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalWideMode provides true) {
                Box(Modifier.requiredSize(480.dp, 270.dp).testTag("wide-preview")) {
                    PlayerGestureLayer(session, true, onSurfaceTap = { fullscreen++ }) {}
                }
            } }
        }
        compose.onNodeWithTag("wide-preview").performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(1, fullscreen); assertEquals(false, active.player.playWhenReady) }
    }
    @Config(qualifiers = "w393dp-h774dp-mdpi")
    @Test fun coverCreatesNoPlayerAndFullscreenKeepsSamePlayerInstance() = checkPlayerHandoff(false)

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun landscapeVideoSurvivesTwoFullscreenRoundTrips() = checkPlayerHandoff(true)

    private fun checkPlayerHandoff(wide: Boolean) {
        val model = AppViewModel(RuntimeEnvironment.getApplication())
        val store = ViewModelStore().apply { put("model", model) }
        val info = PlayInfo(Movie("test", "测试影片"), listOf(PlayLine("a", "线路", listOf(Episode("01", "file:///offline-fixture.mp4")))),
            "a", 0, "file:///offline-fixture.mp4")
        var visible by mutableStateOf(true)
        var state by mutableStateOf(AppState(screen = Screen.DETAIL, detail = info))
        lateinit var activity: android.app.Activity
        fun views(view: android.view.View): List<androidx.media3.ui.PlayerView> =
            (if (view is androidx.media3.ui.PlayerView) listOf(view) else emptyList()) +
                if (view is android.view.ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
        compose.setContent {
            activity = androidx.activity.compose.LocalActivity.current!!
            WatchTheme { Box(if (wide) Modifier.requiredSize(960.dp, 540.dp) else Modifier.requiredSize(393.dp, 774.dp)) { if (visible) WatchApp(state, model, wide) } }
        }
        compose.runOnIdle { assertEquals(0, views(activity.window.decorView).size); state = state.copy(detailPlaybackRequested = true) }
        compose.waitForIdle()
        lateinit var original: androidx.media3.common.Player
        compose.runOnIdle { original = views(activity.window.decorView).single().player!!; state = state.copy(screen = Screen.PLAYER) }
        compose.waitForIdle()
        compose.runOnIdle {
            org.junit.Assert.assertSame(original, views(activity.window.decorView).single().player)
            original.play()
            state = state.copy(screen = Screen.DETAIL)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            org.junit.Assert.assertSame(original, views(activity.window.decorView).single().player)
            org.junit.Assert.assertTrue(original.playWhenReady)
            original.pause()
            state = state.copy(screen = Screen.PLAYER)
        }
        compose.waitForIdle()
        compose.runOnIdle { state = state.copy(screen = Screen.DETAIL) }
        compose.waitForIdle()
        compose.runOnIdle {
            org.junit.Assert.assertSame(original, views(activity.window.decorView).single().player)
            org.junit.Assert.assertFalse(original.playWhenReady)
            visible = false
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, views(activity.window.decorView).size); store.clear() }
    }
}
