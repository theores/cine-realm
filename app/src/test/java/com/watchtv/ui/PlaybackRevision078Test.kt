package com.watchtv.ui

import android.app.Activity
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import com.github.takahirom.roborazzi.captureRoboImage
import com.watchtv.AppState
import com.watchtv.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalTestApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class PlaybackRevision078Test {
    @get:Rule val compose = createComposeRule()
    private val film = PlayInfo(Movie("film", "测试影片"), emptyList(), "a", 0, "file:///offline-fixture")

    @Test fun twoFingerPinchChangesFillWithoutSeekingPausingOrChangingSpeed() {
        lateinit var session: PlaybackSession
        compose.setContent {
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(), film, 10_000, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            Box(Modifier.requiredSize(792.dp, 393.dp).testTag("gesture")) { PlayerGestureLayer(current, false) {} }
        }
        compose.runOnIdle { session.speed = 1.5f; session.duration = 120_000 }
        compose.onNodeWithTag("gesture").performTouchInput {
            down(0, Offset(width * .45f, centerY)); down(1, Offset(width * .55f, centerY))
            moveTo(0, Offset(width * .2f, centerY)); moveTo(1, Offset(width * .8f, centerY)); up(0); up(1)
        }
        compose.runOnIdle { assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, session.ratio); assertEquals(10_000L, session.player.currentPosition); assertFalse(session.player.playWhenReady); assertEquals(1.5f, session.speed) }
        compose.onNodeWithTag("gesture").performTouchInput {
            down(0, Offset(width * .2f, centerY)); down(1, Offset(width * .8f, centerY))
            moveTo(0, Offset(width * .45f, centerY)); moveTo(1, Offset(width * .55f, centerY)); up(0); up(1)
        }
        compose.runOnIdle { assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, session.ratio); assertNull(session.scrubPosition); assertEquals(10_000L, session.player.currentPosition) }
    }

    @Test fun secondFingerJoiningLaterRestoresSingleFingerVolumeChanges() {
        val app = RuntimeEnvironment.getApplication()
        val audio = app.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        val originalVolume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        lateinit var session: PlaybackSession
        compose.setContent {
            val current = remember { PlaybackSession(app, film, 10_000, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            Box(Modifier.requiredSize(792.dp, 393.dp).testTag("gesture")) { PlayerGestureLayer(current, false) {} }
        }
        try {
            compose.runOnIdle { session.volume = .4f; session.muted = true }
            compose.onNodeWithTag("gesture").performTouchInput {
                down(0, Offset(width * .8f, height * .8f)); moveTo(0, Offset(width * .8f, height * .4f))
                down(1, Offset(width * .2f, height * .4f)); moveTo(1, Offset(width * .1f, height * .4f)); up(0); up(1)
            }
            compose.runOnIdle {
                assertEquals(originalVolume, audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
                assertEquals(.4f, session.volume); assertTrue(session.muted); assertEquals(10_000L, session.player.currentPosition)
            }
        } finally { if (!audio.isVolumeFixed) audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, originalVolume, 0) }
    }

    @Test fun embeddedPinchIsIgnoredButFullscreenLiveSupportsIt() {
        var embedded by mutableStateOf(true)
        lateinit var session: PlaybackSession
        compose.setContent {
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(), LiveChannel("a", "直播", "电视", "", listOf("file:///live")).playInfo(), 0, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            Box(Modifier.requiredSize(792.dp, 393.dp).testTag("gesture")) { PlayerGestureLayer(current, embedded) {} }
        }
        fun expand() { compose.onNodeWithTag("gesture").performTouchInput {
            down(0, Offset(width * .45f, centerY)); down(1, Offset(width * .55f, centerY))
            moveTo(0, Offset(width * .2f, centerY)); moveTo(1, Offset(width * .8f, centerY)); up(0); up(1)
        } }
        expand()
        compose.runOnIdle { assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, session.ratio); embedded = false }
        expand()
        compose.runOnIdle { assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, session.ratio); assertEquals(0L, session.player.currentPosition); assertEquals(1f, session.speed) }
    }

    @Test fun tabletLiveCatalogHasNoPreviewAndPhoneDirectoryHasSpacing() {
        var wide by mutableStateOf(true)
        val channels = listOf(ChannelPresentation("频道", "分组"))
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides wide) {
            Box(Modifier.requiredSize(if (wide) 960.dp else 393.dp, if (wide) 540.dp else 774.dp)) { StudioLiveContent(channels) {} }
        } } }
        compose.onNodeWithTag("live-idle-picture").assertDoesNotExist()
        compose.onNodeWithTag("tv-live-channels").assertExists()
        compose.runOnIdle { wide = false }
        val picture = compose.onNodeWithTag("live-idle-picture").fetchSemanticsNode().boundsInRoot
        val directory = compose.onNodeWithTag("live-directory").fetchSemanticsNode().boundsInRoot
        assertTrue(directory.top - picture.bottom >= 10f)
    }

    @Config(qualifiers = "sw600dp-w1280dp-h800dp-land-mdpi")
    @Test fun landscapePageChangesHaveNoPushOrFadeTransition() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val store = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        model.navigate(com.watchtv.Screen.MINE)
        compose.mainClock.autoAdvance = false
        compose.setContent { val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(800.dp, 900.dp)) { WatchApp(state, model, false) } }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle { model.navigate(com.watchtv.Screen.SETTINGS) }
        compose.mainClock.advanceTimeBy(64)
        assertEquals(0f, compose.onNodeWithTag("page-SETTINGS").fetchSemanticsNode().boundsInRoot.left, .1f)
        compose.onNodeWithTag("page-primary").assertDoesNotExist()
        compose.runOnIdle { store.clear() }
        compose.mainClock.autoAdvance = true
    }

    @Config(qualifiers = "sw600dp-w800dp-h1280dp-port-mdpi")
    @Test fun portraitTabletUsesBottomNavigationEvenWhenDeviceIsMarkedAsTelevision() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val owner = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        model.navigate(com.watchtv.Screen.MINE)
        compose.setContent {
            val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(800.dp, 1280.dp)) { WatchApp(state, model, true) } }
        }
        val navigation = compose.onNodeWithTag("primary-navigation").fetchSemanticsNode().boundsInRoot
        assertTrue(navigation.width > navigation.height)
        assertEquals(470f, navigation.width, 1f)
        assertEquals(400f, navigation.center.x, 1f)
        compose.runOnIdle { model.navigate(com.watchtv.Screen.SEARCH) }
        compose.onNodeWithTag("tv-search-query").assertDoesNotExist()
        compose.onNodeWithTag("tv-search-stage").assertDoesNotExist()
        compose.onNodeWithTag("mobile-search-query").assertIsDisplayed()
        compose.runOnIdle { owner.clear() }
    }

    @Config(qualifiers = "sw360dp-w792dp-h393dp-land-mdpi")
    @Test fun landscapePhoneUsesSideNavigationAndWideSearch() {
        val model = com.watchtv.AppViewModel(RuntimeEnvironment.getApplication(), false)
        val owner = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
        model.navigate(com.watchtv.Screen.MINE)
        compose.setContent {
            val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp)) { WatchApp(state, model, false) } }
        }
        val navigation = compose.onNodeWithTag("primary-navigation").fetchSemanticsNode().boundsInRoot
        assertTrue(navigation.height > navigation.width)
        compose.runOnIdle { model.navigate(com.watchtv.Screen.SEARCH) }
        compose.onNodeWithTag("tv-search-query").assertExists()
        compose.runOnIdle { owner.clear() }
    }

    @Test fun pausedWidePreviewStartsPlaybackOnSingleTapIntoFullscreen() {
        var full = 0
        lateinit var session: PlaybackSession
        compose.setContent {
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(), film, 0, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalWideMode provides true) { Box(Modifier.requiredSize(480.dp, 270.dp)) {
                PlayerScreen(film, 0, false, { _, _ -> }, { _, _ -> }, {}, session = current, embedded = true, onFullscreen = { full++ })
            } } }
        }
        compose.onNodeWithTag("player-surface").performTouchInput { click(Offset(width * .2f, height * .2f)) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(1, full); assertTrue(session.player.playWhenReady) }
    }

    @Test fun lifecycleRestoresPlayingButNeverStartsUserPausedPlayback() {
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        lateinit var session: PlaybackSession
        compose.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) {
            session = rememberPlaybackSession(film, 10_000, false, { _, _ -> }, { _, _, _ -> })!!
        } }
        compose.runOnIdle { session.player.play(); owner.registry.currentState = Lifecycle.State.CREATED; assertFalse(session.player.playWhenReady) }
        compose.runOnIdle { owner.registry.currentState = Lifecycle.State.RESUMED; assertTrue(session.player.playWhenReady); session.player.pause() }
        compose.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED; owner.registry.currentState = Lifecycle.State.RESUMED; assertFalse(session.player.playWhenReady) }
    }

    @Test fun wideDanmakuCanvasDrawsTextWithoutHighlightedBoxes() {
        lateinit var session: PlaybackSession
        val comments = listOf(DanmakuComment(0, "弹幕验证", 0xFFFF0000, 1, true))
        compose.setContent {
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(), film, 1000, false, { _, _ -> }, prepareImmediately = false).apply { position = 1000; controls = false; buffering = false; danmakuIntroShown = true } }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
                Box(Modifier.requiredSize(792.dp, 393.dp).testTag("danmaku-fixture")) { DanmakuOverlay(current, comments) }
            } }
        }
        compose.waitUntil(10_000) { compose.waitForIdle(); compose.onNodeWithTag("danmaku-overlay").fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "已排布 1 条弹幕" }
        val image = File.createTempFile("danmaku-wide", ".png")
        val previousRecord = System.getProperty("roborazzi.test.record")
        try {
            System.setProperty("roborazzi.test.record", "true")
            compose.onNodeWithTag("danmaku-fixture").captureRoboImage(image.path)
            val bitmap = BitmapFactory.decodeFile(image.path)
            var red = 0
            var earliest = bitmap.height
            var maxRun = 0
            for (y in 0 until 45) {
                var run = 0
                for (x in 0 until bitmap.width) {
                    val color = bitmap.getPixel(x, y)
                    if (android.graphics.Color.red(color) > 100 && android.graphics.Color.green(color) < 80 && android.graphics.Color.blue(color) < 80) {
                        red++; earliest = minOf(earliest, y); run++; maxRun = maxOf(maxRun, run)
                    } else run = 0
                }
            }
            bitmap.recycle()
            assertTrue("应实际绘制红色弹幕而不是只声明加载", red > 20)
            assertTrue("弹幕应靠近顶部", earliest < 40)
            assertTrue("高亮弹幕不能残留长方形框线", maxRun < 40)
        } finally {
            if (previousRecord == null) System.clearProperty("roborazzi.test.record") else System.setProperty("roborazzi.test.record", previousRecord)
            image.delete()
        }
    }

    @Test fun danmakuSettingsExposeDensityAndCarryAllValuesInSnapshot() {
        lateinit var session: PlaybackSession
        compose.setContent {
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(), film, 0, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            var preset by remember { mutableStateOf(current.danmakuPreset()) }
            WatchTheme {
                Box(Modifier.requiredSize(400.dp, 774.dp)) {
                    androidx.compose.foundation.lazy.LazyColumn {
                        item { DanmakuSettings(preset, { next ->
                            preset = next
                            current.applyDanmakuPreset(next)
                            com.watchtv.data.LocalStore(RuntimeEnvironment.getApplication()).danmakuPreset = next
                        }) }
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("密集度").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.2f) }
        compose.onNodeWithContentDescription("字体大小").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(1.2f) }
        compose.onNodeWithContentDescription("弹幕速度").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(1.5f) }
        compose.runOnIdle {
            val snapshot = session.snapshot()
            assertEquals(.2f, snapshot.danmakuDensity, .01f); assertEquals(1.2f, snapshot.danmakuFontScale, .01f); assertEquals(1.5f, snapshot.danmakuSpeed, .01f)
            val preset = com.watchtv.data.LocalStore(RuntimeEnvironment.getApplication()).danmakuPreset
            assertEquals(session.danmakuPreset(), preset)
        }
    }
    @Test fun pausedDanmakuKeepsExactPixelsDuringScrubAndResynchronizesOnRelease() {
        lateinit var session: PlaybackSession
        compose.setContent {
            val current = remember {
                PlaybackSession(RuntimeEnvironment.getApplication(), film, 3000, false, { _, _ -> }, prepareImmediately = false)
                    .apply { position = 2500; buffering = false; danmakuDensity = 1f; danmakuIntroShown = true }
            }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            Box(Modifier.requiredSize(792.dp, 393.dp).testTag("paused-danmaku-fixture")) {
                DanmakuOverlay(current, listOf(DanmakuComment(1000, "暂停不跳动", 0xFFFF0000)))
            }
        }
        compose.onNodeWithTag("danmaku-overlay").assertExists()
        val before = File.createTempFile("danmaku-paused-before", ".png")
        val after = File.createTempFile("danmaku-paused-after", ".png")
        val record = System.getProperty("roborazzi.test.record")
        try {
            System.setProperty("roborazzi.test.record", "true")
            compose.onNodeWithTag("paused-danmaku-fixture").captureRoboImage(before.path)
            compose.runOnIdle { session.position = 0 }
            compose.onNodeWithTag("paused-danmaku-fixture").captureRoboImage(after.path)
            val first = BitmapFactory.decodeFile(before.path)
            val second = BitmapFactory.decodeFile(after.path)
            try { assertTrue("暂停不能因缓存时间回退而重排弹幕", first.sameAs(second)) }
            finally { first.recycle(); second.recycle() }
            compose.runOnIdle { session.scrubPosition = 18_000 }
            compose.runOnIdle { session.player.seekTo(18_000); session.position = 18_000 }
            compose.onNodeWithTag("paused-danmaku-fixture").captureRoboImage(after.path)
            val original = BitmapFactory.decodeFile(before.path)
            val dragging = BitmapFactory.decodeFile(after.path)
            try { assertTrue("拖动时应冻结弹幕", original.sameAs(dragging)) }
            finally { dragging.recycle() }
            compose.runOnIdle { session.scrubPosition = null }
            compose.onNodeWithTag("paused-danmaku-fixture").captureRoboImage(after.path)
            val released = BitmapFactory.decodeFile(after.path)
            try { assertFalse("松开后应按目标时间重新排布", original.sameAs(released)) }
            finally { original.recycle(); released.recycle() }
        } finally {
            if (record == null) System.clearProperty("roborazzi.test.record") else System.setProperty("roborazzi.test.record", record)
            before.delete(); after.delete()
        }
    }

    @Test fun clockHasNoBackgroundRegardlessOfDanmaku() {
        lateinit var session: PlaybackSession
        compose.setContent {
            val current = remember { PlaybackSession(RuntimeEnvironment.getApplication(), film, 0, false, { _, _ -> }, prepareImmediately = false) }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { Box(Modifier.requiredSize(792.dp, 393.dp)) { StudioPlayerChrome(film, 0, 0, false, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> }, session = current) } }
        }
        compose.onNodeWithTag("player-clock-no-backdrop").assertIsDisplayed()
        compose.runOnIdle { session.danmakuEnabled = false }
        compose.onNodeWithTag("player-clock-backdrop").assertDoesNotExist()
        compose.onNodeWithTag("player-clock-no-backdrop").assertIsDisplayed()
    }

    @Test fun fullscreenOrientationFollowsVideoAspectRatio() {
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, videoFullscreenOrientation(9f / 16f))
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, videoFullscreenOrientation(16f / 9f))
    }
    @Test fun timelineReleasePublishesSeekPositionBeforeClearingPreview() {
        lateinit var session: PlaybackSession
        var positionWhenPreviewCleared = -1L
        compose.setContent {
            val current = remember {
                PlaybackSession(RuntimeEnvironment.getApplication(), film, 10_000, false, { _, _ -> }, prepareImmediately = false)
                    .apply { duration = 120_000 }
            }
            session = current
            DisposableEffect(current) { onDispose { current.player.release() } }
            WatchTheme { Box(Modifier.requiredSize(600.dp, 80.dp)) {
                PlayerTimeline(current.scrubPosition ?: current.position, current.duration, current::seekTo,
                    Modifier.fillMaxWidth().testTag("seek-release-fixture"), onScrub = {
                        if (it == null) positionWhenPreviewCleared = current.position
                        current.scrubPosition = it
                    })
            } }
        }
        compose.onNodeWithTag("seek-release-fixture").performTouchInput {
            down(Offset(width * .1f, centerY)); moveTo(Offset(width * .75f, centerY)); up()
        }
        compose.runOnIdle {
            assertTrue(session.position > 60_000)
            assertEquals(session.position, positionWhenPreviewCleared)
            assertEquals(session.position, session.player.currentPosition)
            assertNull(session.scrubPosition)
        }
        val progress = compose.onNodeWithTag("seek-release-fixture").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(.75f, progress, .03f)
    }
    @Test fun startingThemeProvidesCustomSystemIconAndDarkBackground() {
        val context = android.view.ContextThemeWrapper(RuntimeEnvironment.getApplication(), com.watchtv.R.style.Theme_WatchTV_Starting)
        val attributes = context.obtainStyledAttributes(intArrayOf(android.R.attr.windowSplashScreenBackground, android.R.attr.windowSplashScreenAnimatedIcon))
        try {
            assertEquals(android.graphics.Color.parseColor("#0B0D14"), attributes.getColor(0, 0))
            assertEquals(com.watchtv.R.drawable.startup_icon, attributes.getResourceId(1, 0))
            assertNotNull(context.getDrawable(com.watchtv.R.drawable.startup_background))
            assertNotNull(context.getDrawable(com.watchtv.R.drawable.startup_icon))
        } finally { attributes.recycle() }
    }
}
