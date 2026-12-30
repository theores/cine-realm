package com.watchtv.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import com.watchtv.AppViewModel
import com.watchtv.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class AudioLivePlaybackTest {
    @get:Rule val compose = createComposeRule()
    private fun live(id: String = "a") = LiveChannel(id, "测试频道", "电视", "", listOf("file:///a", "file:///b", "file:///c")).playInfo()

    @Test fun decoderFailuresAreNotReportedAsUnsupportedFormats() {
        val failures = listOf(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED)
        failures.forEach { assertFalse(playbackFailureReason(it).contains("不支持")) }
        assertTrue(playbackFailureReason(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED).contains("不支持"))
        assertTrue(playbackFailureReason(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES).contains("超出"))
        assertTrue(playbackFailureReason(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS).contains("访问受限"))
        assertTrue(playbackFailureReason(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT).contains("网络"))
    }

    @Test fun playbackDiagnosticsIncludeFormatsButNeverMediaAddressesOrExceptionMessages() {
        val privateAddress = "https://private.invalid/secret.m3u8?token=private-key"
        val error = PlaybackException(privateAddress, java.io.IOException(privateAddress), PlaybackException.ERROR_CODE_DECODING_FAILED)
        val video = Format.Builder().setId(privateAddress).setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(1920).setHeight(1080).build()
        val audio = Format.Builder().setId(privateAddress).setSampleMimeType(MimeTypes.AUDIO_AAC).setSampleRate(48000).setChannelCount(2).build()
        val details = playbackFailureDetails(error, video, audio)
        assertTrue(details.contains("ERROR_CODE_DECODING_FAILED(4003)"))
        assertTrue(details.contains("IOException"))
        assertTrue(details.contains("video/avc 1920x1080"))
        assertTrue(details.contains("audio/mp4a-latm 48000Hz/2ch"))
        assertFalse(details.contains("private"))
        assertFalse(playbackFailureDetails(error, null, null).contains("https://"))
    }

    @Test fun videoDecoderFallbackIsEnabledForEveryAudioPreference() {
        val enabled = androidx.media3.exoplayer.DefaultRenderersFactory::class.java.getDeclaredField("enableDecoderFallback").apply { isAccessible = true }
        AudioDecoderMode.entries.forEach { mode ->
            assertTrue(enabled.getBoolean(PlaybackRenderersFactory(RuntimeEnvironment.getApplication(), mode)))
        }
    }

    @Test fun failedVideoFormatIsReportedEvenBeforeDecoderInitializationCompletes() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(1920).setHeight(1200).build()
        val error = androidx.media3.exoplayer.ExoPlaybackException.createForRenderer(IllegalStateException(),
            "MediaCodecVideoRenderer", 0, format, C.FORMAT_EXCEEDS_CAPABILITIES, false, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)
        assertTrue(playbackFailureDetails(error, null, null).contains("failed=video/avc 1920x1200"))
    }

    @Test fun softwareAvcRetryRequiresAnEligibleVideoDecoderFailure() {
        val avc = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(1920).setHeight(1200).setFrameRate(25f).build()
        fun failure(format: Format, code: Int = PlaybackException.ERROR_CODE_DECODING_FAILED) =
            androidx.media3.exoplayer.ExoPlaybackException.createForRenderer(IllegalStateException(),
                "MediaCodecVideoRenderer", 0, format, C.FORMAT_HANDLED, false, code)

        assertTrue(isSoftwareAvcRetryCandidate(failure(avc)))
        assertFalse(isSoftwareAvcRetryCandidate(failure(avc.buildUpon().setHeight(1440).build())))
        assertFalse(isSoftwareAvcRetryCandidate(failure(avc.buildUpon().setFrameRate(60f).build())))
        assertFalse(isSoftwareAvcRetryCandidate(failure(avc.buildUpon().setSampleMimeType(MimeTypes.AUDIO_AAC).build())))
        assertFalse(isSoftwareAvcRetryCandidate(failure(avc, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)))
    }

    @Test fun softwareAvcPrefers720pButAllowsAHighResolutionOnlySource() {
        val fixture = live()
        val info = fixture.copy(movie = fixture.movie.copy(id = "test-vod"))
        val context = RuntimeEnvironment.getApplication()
        val normal = PlaybackSession(context, info, 0, false, { _, _ -> }, prepareImmediately = false)
        val fallback = PlaybackSession(context, info, 0, false, { _, _ -> }, prepareImmediately = false, softwareAvc = true)
        try {
            assertTrue(normal.player.trackSelectionParameters.maxVideoHeight > 720)
            val parameters = fallback.player.trackSelectionParameters as
                androidx.media3.exoplayer.trackselection.DefaultTrackSelector.Parameters
            assertEquals(1280, parameters.maxVideoWidth)
            assertEquals(720, parameters.maxVideoHeight)
            assertTrue(parameters.exceedVideoConstraintsIfNecessary)
        } finally {
            normal.player.release()
            fallback.player.release()
        }
    }

    @Test fun failoverIsBoundedAndIgnoresStaleCallbacksAndDisabledPreference() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        val owner = ViewModelStore().apply { put("model", model) }
        val first = live()
        model.playLive(first)
        val token = model.state.value.liveAttemptId
        assertTrue(model.onLivePlaybackFailure(first, token, "测试失败"))
        val second = model.state.value.livePlayback!!
        assertEquals("live-1", second.lineId)
        assertFalse(model.onLivePlaybackFailure(first, token, "重复回调"))
        model.setLiveAutoSwitch(false)
        assertFalse(model.onLivePlaybackFailure(second, model.state.value.liveAttemptId, "已关闭"))
        assertEquals(second, model.state.value.livePlayback)
        model.setLiveAutoSwitch(true)
        assertTrue(model.onLivePlaybackFailure(second, model.state.value.liveAttemptId, "继续失败"))
        val third = model.state.value.livePlayback!!
        assertFalse(model.onLivePlaybackFailure(third, model.state.value.liveAttemptId, "全部失败"))
        assertEquals(third, model.state.value.livePlayback)
        model.selectLiveLine(third.lineId)
        assertTrue(model.onLivePlaybackFailure(third, model.state.value.liveAttemptId, "手动重试"))
        assertEquals("live-0", model.state.value.livePlayback!!.lineId)
        model.playLive(live("other"))
        assertFalse(model.onLivePlaybackFailure(third, token, "上一频道迟到回调"))
        owner.clear()
    }

    @Test fun liveWindowKeepsJitterHeadroomWithoutAffectingOnDemand() {
        val channel = live()
        assertEquals(14_000L, playbackItem(channel).liveConfiguration.targetOffsetMs)
        assertEquals(1f, playbackItem(channel).liveConfiguration.maxPlaybackSpeed)
        val movie = channel.copy(movie = Movie("film", "电影"))
        assertEquals(C.TIME_UNSET, playbackItem(movie).liveConfiguration.targetOffsetMs)
    }

    @Test fun reportedLiveFailuresDriveSwitchingAndStopAfterLastLine() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        val owner = ViewModelStore().apply { put("model", model) }
        model.playLive(live())
        val firstAttempt = model.state.value.liveAttemptId
        lateinit var active: PlaybackSession
        compose.setContent { val state by model.state.collectAsState()
            CompositionLocalProvider(LocalAudioDecoderMode provides AudioDecoderMode.SYSTEM, LocalLiveAutoSwitch provides state.liveAutoSwitch) {
                active = rememberPlaybackSession(state.livePlayback, 0, false, { _, _ -> }, { _, _, _ -> },
                    restartToken = state.liveAttemptId, onLiveFailure = model::onLivePlaybackFailure)!!
            }
        }
        for (offset in 1..2) {
            compose.runOnIdle { active.fail("测试连接失败") }
            compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.liveAttemptId == firstAttempt + offset }
        }
        compose.runOnIdle { active.fail("最后线路失败") }
        compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.liveSwitchMessage.contains("所有线路") }
        compose.runOnIdle {
            assertEquals(firstAttempt + 2, model.state.value.liveAttemptId)
            assertEquals("live-2", active.info.lineId)
            assertFalse(active.player.playWhenReady)
            assertTrue(active.error.orEmpty().contains("所有线路"))
        }
        compose.mainClock.advanceTimeBy(60_000)
        compose.runOnIdle { assertEquals(firstAttempt + 2, model.state.value.liveAttemptId); owner.clear() }
    }

    @Test fun previewToFullscreenKeepsAttemptAndManualSelectionStartsFreshRound() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        val owner = ViewModelStore().apply { put("model", model) }
        val first = live()
        model.previewLive(first)
        val attempt = model.state.value.liveAttemptId
        model.playLive(first)
        assertEquals(attempt, model.state.value.liveAttemptId)
        assertTrue(model.onLivePlaybackFailure(first, attempt, "失败"))
        model.selectLiveLine("live-0")
        val retry = model.state.value.liveAttemptId
        assertTrue(retry > attempt)
        assertFalse(model.onLivePlaybackFailure(first, attempt, "旧播放失败"))
        assertTrue(model.onLivePlaybackFailure(first, retry, "当前播放失败"))
        owner.clear()
    }

    @Test fun audioAndLivePreferencesRestoreAfterCreatingNewModel() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
        LocalStore(app).apply { audioDecoderMode = AudioDecoderMode.SOFTWARE; liveAutoSwitch = false }
        val model = AppViewModel(app)
        val owner = ViewModelStore().apply { put("model", model) }
        compose.setContent { Box {} }
        compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.screen == com.watchtv.Screen.SETUP }
        compose.runOnIdle {
            assertEquals(AudioDecoderMode.SOFTWARE, model.state.value.audioDecoderMode)
            assertFalse(model.state.value.liveAutoSwitch)
            owner.clear()
        }
    }

    @Test fun appAndPlayerSettingsSharePersistedValues() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", Context.MODE_PRIVATE).edit().clear().commit()
        val model = AppViewModel(app, false)
        val owner = ViewModelStore().apply { put("model", model) }
        var appSettings by mutableStateOf(true)
        compose.setContent { val state by model.state.collectAsState()
            WatchTheme { Box(Modifier.requiredSize(792.dp, 774.dp)) {
                if (appSettings) StudioSettingsContent(state, {}, {},
                    onAudioDecoderMode = model::setAudioDecoderMode, onLiveAutoSwitch = model::setLiveAutoSwitch, onStartInLive = model::setStartInLive,
                    updatePreferences = model::updatePlayerPreferences)
                else CompositionLocalProvider(LocalAudioDecoderMode provides state.audioDecoderMode,
                    LocalSetAudioDecoderMode provides model::setAudioDecoderMode, LocalLiveAutoSwitch provides state.liveAutoSwitch,
                    LocalSetLiveAutoSwitch provides model::setLiveAutoSwitch, LocalPlayerPreferences provides state.playerPreferences,
                    LocalUpdatePlayerPreferences provides model::updatePlayerPreferences) {
                    StudioPlayerChrome(live(), 0, 0, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> })
                }
            } }
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("启动直达直播"))
        compose.onNodeWithText("启动直达直播").performClick()
        compose.runOnIdle {
            assertTrue(model.state.value.startInLive)
            assertTrue(LocalStore(app).startInLive)
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("音频解码方式"))
        compose.onNodeWithText("音频解码方式").performClick()
        compose.onNodeWithText("软件解码优先").performClick()
        compose.onNodeWithText("视频解码方式").performScrollTo().performClick()
        compose.onNodeWithText(VideoDecoderMode.SOFTWARE.label).performClick()
        compose.runOnIdle {
            assertEquals(AudioDecoderMode.SOFTWARE, LocalStore(app).audioDecoderMode)
            appSettings = false
        }
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("音频解码方式").performScrollTo().performClick()
        compose.onNodeWithText("仅系统解码").performScrollTo().performClick()
        compose.onNodeWithText("视频解码方式").performScrollTo().performClick()
        compose.onNodeWithText(VideoDecoderMode.SYSTEM.label).performClick()
        compose.onNodeWithTag("player-settings-options").performScrollToNode(hasText("直播自动切换线路"))
        compose.onNodeWithText("直播自动切换线路").performClick()
        compose.runOnIdle {
            assertEquals(AudioDecoderMode.SYSTEM, model.state.value.audioDecoderMode)
            assertFalse(LocalStore(app).liveAutoSwitch)
            assertEquals(VideoDecoderMode.SYSTEM, LocalStore(app).playerPreferences.videoDecoder)
            appSettings = true
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("音频解码方式"))
        compose.onAllNodesWithText("仅系统解码  ›").assertCountEquals(2)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("直播自动切换线路"))
        compose.onNodeWithText("直播自动切换线路").assertIsOff()
        compose.runOnIdle { owner.clear() }
    }

    @Test fun audioModeRecreatesOnlySessionAndRestoresPlaybackSnapshot() {
        var mode by mutableStateOf(AudioDecoderMode.SYSTEM)
        lateinit var active: PlaybackSession
        val info = PlayInfo(Movie("film", "测试影片"), emptyList(), "a", 0, "file:///audio-mode-fixture")
        compose.setContent { CompositionLocalProvider(LocalAudioDecoderMode provides mode) {
            active = rememberPlaybackSession(info, 0, false, { _, _ -> }, { _, _, _ -> })!!
        } }
        lateinit var original: PlaybackSession
        compose.runOnIdle {
            original = active
            active.player.pause(); active.player.seekTo(12_345)
            active.speed = 1.5f; active.ratio = 3; active.volume = .4f; active.danmakuOpacity = .55f
            LocalStore(RuntimeEnvironment.getApplication()).danmakuPreset = active.danmakuPreset()
            mode = AudioDecoderMode.SOFTWARE
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertNotSame(original, active)
            assertEquals(12_345L, active.player.currentPosition)
            assertFalse(active.player.playWhenReady)
            assertEquals(1.5f, active.speed)
            assertEquals(3, active.ratio)
            assertEquals(.4f, active.volume)
            assertEquals(.55f, active.danmakuOpacity)
        }
    }

    @Test fun mpeg2BroadcastFallbackIsSeparateFromAvc() {
        val broadcast = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_MPEG2)
            .setWidth(720).setHeight(576).setFrameRate(25f).build()
        assertTrue(SoftwareAvcRenderer.supportsMpeg2(broadcast))
        assertFalse(SoftwareAvcRenderer.supportsClearAvc(broadcast))
        assertFalse(SoftwareAvcRenderer.supportsMpeg2(broadcast.buildUpon().setWidth(4096).build()))
        assertFalse(SoftwareAvcRenderer.supportsMpeg2(broadcast.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).build()))
    }

    @Test fun audioOnlyAndUnsupportedTracksAreNotConfusedWithMutedValidVideo() {
        fun group(mime: String, support: Int) = Tracks.Group(TrackGroup("track-$mime", Format.Builder().setSampleMimeType(mime).build()),
            false, intArrayOf(support), booleanArrayOf(support == C.FORMAT_HANDLED))
        var tracks = Tracks(listOf(group(MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED)))
        var requested = true
        val player = java.lang.reflect.Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getPlayWhenReady" -> requested
                "getPlaybackState" -> Player.STATE_READY
                "getCurrentTracks" -> tracks
                else -> error("测试未实现 ${method.name}")
            }
        } as Player
        assertEquals(LivePlaybackHealth.AUDIO_ONLY, livePlaybackHealth(player))
        tracks = Tracks(listOf(group(MimeTypes.VIDEO_H264, C.FORMAT_HANDLED), group(MimeTypes.AUDIO_MPEG_L2, C.FORMAT_HANDLED)))
        assertEquals(LivePlaybackHealth.PLAYING, livePlaybackHealth(player))
        tracks = Tracks(listOf(group(MimeTypes.VIDEO_H264, C.FORMAT_HANDLED), group(MimeTypes.AUDIO_MPEG_L2, C.FORMAT_UNSUPPORTED_SUBTYPE)))
        assertEquals(LivePlaybackHealth.UNSUPPORTED_AUDIO, livePlaybackHealth(player))
        requested = false
        assertEquals(LivePlaybackHealth.PAUSED, livePlaybackHealth(player))
        assertTrue(prefersCompatibleAudio(MimeTypes.AUDIO_MPEG_L2))
        assertTrue(prefersCompatibleAudio(MimeTypes.AUDIO_AC3))
        assertFalse(prefersCompatibleAudio(MimeTypes.AUDIO_AAC))
    }
}
