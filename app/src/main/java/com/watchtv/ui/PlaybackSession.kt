package com.watchtv.ui

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withStarted
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import com.watchtv.data.PlayInfo
import com.watchtv.data.DanmakuPreset
import com.watchtv.data.LocalStore
import com.watchtv.data.PlaybackSnapshot
import com.watchtv.data.AudioDecoderMode
import com.watchtv.data.LivePlaybackHealth
import com.watchtv.data.LivePlaybackWatchdog
import com.watchtv.data.SourceTls
import com.watchtv.data.ImagePolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackDataSourceFactory(context: Context, meter: PlaybackTraffic? = null): DefaultDataSource.Factory =
    DefaultDataSource.Factory(context, OkHttpDataSource.Factory(SourceTls.mediaClient).setUserAgent(ImagePolicy.USER_AGENT))
        .apply { if (meter != null) setTransferListener(meter) }

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackTraffic : androidx.media3.datasource.TransferListener {
    private val total = java.util.concurrent.atomic.AtomicLong()
    fun bytes() = total.get()
    override fun onBytesTransferred(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork && bytesTransferred > 0) total.addAndGet(bytesTransferred.toLong())
    }
    override fun onTransferInitializing(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferStart(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferEnd(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) = Unit
}

internal fun playbackItem(info: PlayInfo): MediaItem {
    if (!info.isLive) return MediaItem.fromUri(info.url)
    // Leave headroom behind the live edge for segment jitter. Media3 clamps this to the window.
    return MediaItem.Builder().setUri(info.url).setLiveConfiguration(MediaItem.LiveConfiguration.Builder()
        .setTargetOffsetMs(14_000L).setMaxPlaybackSpeed(1f).build()).build()
}

internal fun playbackFailureReason(errorCode: Int): String = when (errorCode) {
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "解码器启动失败"
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> "无法读取设备解码器信息"
    PlaybackException.ERROR_CODE_DECODING_FAILED -> "音视频解码过程中发生异常"
    PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED -> "播放所需的解码资源被系统收回"
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> "这条线路的音视频规格超出设备解码能力"
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "当前设备暂不支持这条线路的音视频格式"
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> "播放地址暂不可用或访问受限"
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_TIMEOUT -> "网络连接不稳定，暂时无法播放"
    else -> "这条线路暂时无法打开"
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackFailureDetails(error: PlaybackException, video: Format?, audio: Format?): String {
    val causes = generateSequence(error as Throwable) { it.cause }.take(8).joinToString(" > ") { it.javaClass.simpleName }
    val failedFormat = (error as? ExoPlaybackException)?.rendererFormat
    return "code=${error.errorCodeName}(${error.errorCode}) causes=$causes " +
        "failed=${failedFormat?.sampleMimeType} ${failedFormat?.width}x${failedFormat?.height} " +
        "video=${video?.sampleMimeType} ${video?.width}x${video?.height} " +
        "audio=${audio?.sampleMimeType} ${audio?.sampleRate}Hz/${audio?.channelCount}ch"
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun isSoftwareAvcRetryCandidate(error: PlaybackException): Boolean {
    val failure = error as? ExoPlaybackException ?: return false
    val format = failure.rendererFormat ?: return false
    return failure.type == ExoPlaybackException.TYPE_RENDERER &&
        failure.errorCode in listOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        ) && SoftwareAvcRenderer.supportsClearAvc(format)
}

@androidx.annotation.OptIn(UnstableApi::class)
@Stable
class PlaybackSession(context: Context, val info: PlayInfo, resumeMs: Long, startNow: Boolean,
    private val onProgress: (Long, Long) -> Unit, snapshot: PlaybackSnapshot? = null,
    val audioDecoderMode: AudioDecoderMode = AudioDecoderMode.AUTO, prepareImmediately: Boolean = true,
    danmakuPreset: DanmakuPreset? = null, softwareAvc: Boolean = false) {
    internal val traffic = PlaybackTraffic()
    val player = ExoPlayer.Builder(context, PlaybackRenderersFactory(context, audioDecoderMode, softwareAvc))
        .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        .apply {
            if (info.isLive) {
                setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 36_000, 3_000, 6_000)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build())
            }
            if (softwareAvc) {
                // 同一媒体有低清轨道时优先降低解码开销，只有高规格轨道时仍允许播放。
                setTrackSelector(DefaultTrackSelector(context).apply {
                    setParameters(buildUponParameters().setMaxVideoSize(1280, 720).setExceedVideoConstraintsIfNecessary(true))
                })
            }
        }
        .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(playbackDataSourceFactory(context, traffic))).build().apply {
        setAudioAttributes(AudioAttributes.DEFAULT, true)
        setHandleAudioBecomingNoisy(true)
        setMediaItem(playbackItem(info))
        if (info.isLive) seekToDefaultPosition() else seekTo(resumeMs.coerceAtLeast(0))
        setPlaybackSpeed(if (info.isLive) 1f else snapshot?.speed ?: 1f)
        volume = if (snapshot?.muted == true) 0f else snapshot?.volume ?: 1f
        if (prepareImmediately) prepare()
        playWhenReady = startNow
    }
    var error by mutableStateOf<String?>(null)
    var liveFailure by mutableStateOf<String?>(null)
    var failureSnapshot: PlaybackSnapshot? = null
    val liveWatchdog = LivePlaybackWatchdog()
    fun fail(reason: String) {
        if (info.isLive && liveFailure == null) { failureSnapshot = snapshot(); liveFailure = reason }
        error = reason
        buffering = false
        controls = true
        player.pause()
    }
    fun retry() {
        error = null; liveFailure = null; failureSnapshot = null; liveWatchdog.reset()
        player.prepare(); player.play()
    }
    var firstFrameShown by mutableStateOf(false)
    var rendering by mutableStateOf(false)
    var ready = false
    var castParked by mutableStateOf(false)
    private var beforeCast: PlaybackSnapshot? = null
    fun parkForCast() {
        if (castParked) return
        beforeCast = snapshot()
        castParked = true
        player.pause(); player.stop(); buffering = false; error = null
        liveFailure = null; failureSnapshot = null; liveWatchdog.reset()
        resumeOnForeground = false
    }
    fun restoreFromCast(positionMs: Long, shouldPlay: Boolean) {
        if (!castParked) return
        castParked = false
        ready = false; liveFailure = null; failureSnapshot = null; liveWatchdog.reset(); error = null
        buffering = true; controls = true
        if (info.isLive) player.seekToDefaultPosition() else player.seekTo(positionMs.coerceAtLeast(0))
        player.prepare(); player.playWhenReady = shouldPlay
        beforeCast = null
    }
    fun restoreCastFallback() { beforeCast?.let { restoreFromCast(it.positionMs, it.playWhenReady) } }
    var resumeOnForeground = false
    var controls by mutableStateOf(true)
    var position by mutableLongStateOf(resumeMs)
    var bufferedPosition by mutableLongStateOf(0)
    var duration by mutableLongStateOf(0)
    var playing by mutableStateOf(startNow)
    var speed by mutableFloatStateOf(if (info.isLive) 1f else snapshot?.speed ?: 1f)
    var ratio by mutableIntStateOf(snapshot?.ratio ?: AspectRatioFrameLayout.RESIZE_MODE_FIT)
    var volume by mutableFloatStateOf(snapshot?.volume ?: 1f)
    var muted by mutableStateOf(snapshot?.muted ?: false)
    var buffering by mutableStateOf(true)
    private val skipStore = context.getSharedPreferences("watchtv-film-skip", Context.MODE_PRIVATE)
    private val skipKey = "${LocalStore(context).config?.origin.orEmpty()}|${info.movie.id}"
    var introSeconds by mutableIntStateOf(if (info.isLive) 0 else skipStore.getInt("$skipKey:intro", 0))
        private set
    var outroSeconds by mutableIntStateOf(if (info.isLive) 0 else skipStore.getInt("$skipKey:outro", 0))
        private set
    private var skippedIntro = false
    private var skippedOutro = false

    fun setFilmSkip(intro: Int = introSeconds, outro: Int = outroSeconds) {
        if (info.isLive) return
        introSeconds = intro.coerceIn(0, 1800)
        outroSeconds = outro.coerceIn(0, 1800)
        skipStore.edit().putInt("$skipKey:intro", introSeconds).putInt("$skipKey:outro", outroSeconds).apply()
    }

    internal fun applyFilmSkip() {
        if (info.isLive || !player.isPlaying || !player.isCurrentMediaItemSeekable ||
            scrubPosition != null || waitingForSeekPlayback || duration <= 0) return
        val intro = introSeconds * 1000L
        val outro = outroSeconds * 1000L
        val target = com.watchtv.data.filmSkipTarget(position, duration, intro, outro) ?: return
        if (target == duration) {
            if (skippedOutro) return
            skippedOutro = true
        } else {
            if (skippedIntro) return
            skippedIntro = true
        }
        seekTo(target)
    }

    internal val previewFrames = SeekFrameCache()
    internal val vodOutput = VodOutput(player)
    internal var previewSurface: android.view.TextureView? = null
    internal fun capturePreviewFrame(): android.graphics.Bitmap? =
        if (!ready || error != null) null else runCatching { previewSurface?.takeIf { it.isAvailable }?.getBitmap(256, 144) }.getOrNull()
    var scrubPosition by mutableStateOf<Long?>(null)
    var seekRevision by mutableIntStateOf(0)
        private set
    var waitingForSeekPlayback by mutableStateOf(false)
        private set

    suspend fun awaitSeekPlayback() {
        val requestedSeek = seekRevision
        delay(350)
        var previousPosition: Long? = null
        while (waitingForSeekPlayback && seekRevision == requestedSeek) {
            val current = player.currentPosition
            if (player.isPlaying && player.playbackState == Player.STATE_READY) {
                if (previousPosition?.let { current > it } == true) {
                    waitingForSeekPlayback = false
                    return
                }
                previousPosition = current
            } else previousPosition = null
            delay(60)
        }
    }
    var gestureHint by mutableStateOf("")
    var videoAspectRatio by mutableStateOf<Float?>(null)
    internal val startedAtBeginning = resumeMs <= 0L
    internal var danmakuIntroShown = false
    var danmakuEnabled by mutableStateOf(danmakuPreset?.enabled ?: snapshot?.danmakuEnabled ?: true)
    var danmakuOpacity by mutableFloatStateOf(danmakuPreset?.opacity ?: snapshot?.danmakuOpacity ?: .8f)
    var danmakuArea by mutableFloatStateOf(danmakuPreset?.area ?: snapshot?.danmakuArea ?: .5f)
    var danmakuOffsetMs by mutableLongStateOf(danmakuPreset?.offsetMs ?: snapshot?.danmakuOffsetMs ?: 0L)
    var danmakuFontScale by mutableFloatStateOf(danmakuPreset?.fontScale ?: snapshot?.danmakuFontScale ?: 1f)
    var danmakuSpeed by mutableFloatStateOf(danmakuPreset?.speed ?: snapshot?.danmakuSpeed ?: 1f)
    var danmakuDensity by mutableFloatStateOf(danmakuPreset?.density ?: snapshot?.danmakuDensity ?: .35f)
    fun danmakuPreset() = DanmakuPreset(danmakuEnabled, danmakuOpacity, danmakuArea, danmakuOffsetMs, danmakuFontScale, danmakuSpeed, danmakuDensity)
    fun applyDanmakuPreset(preset: DanmakuPreset) {
        danmakuEnabled = preset.enabled
        danmakuOpacity = preset.opacity
        danmakuArea = preset.area
        danmakuOffsetMs = preset.offsetMs
        danmakuFontScale = preset.fontScale
        danmakuSpeed = preset.speed
        danmakuDensity = preset.density
    }
    fun snapshot(pauseForSwitch: Boolean = false): PlaybackSnapshot {
        persist()
        val result = PlaybackSnapshot(if (castParked) position else player.currentPosition.coerceAtLeast(0),
            if (castParked) playing else player.playWhenReady || resumeOnForeground, speed, ratio, volume, muted,
            danmakuEnabled, danmakuOpacity, danmakuArea, danmakuOffsetMs, danmakuFontScale, danmakuSpeed, danmakuDensity)
        if (pauseForSwitch) player.pause()
        return result
    }
    fun selectionSnapshot(line: String, episode: Int): PlaybackSnapshot = snapshot(line != info.lineId || episode != info.episode)
    fun seekTo(positionMs: Long) {
        if (info.isLive || castParked) return
        val target = positionMs.coerceAtLeast(0).let { if (duration > 0) it.coerceAtMost(duration) else it }
        waitingForSeekPlayback = true
        seekRevision++
        position = target
        player.seekTo(target)
    }
    fun resume() { if (!castParked) player.play() }
    private var savedPosition = Long.MIN_VALUE
    private var savedDuration = Long.MIN_VALUE
    fun persist() {
        val duration = if (castParked) this.duration else player.duration
        if ((!ready && !castParked) || duration <= 0 || duration == C.TIME_UNSET) return
        val position = if (castParked) this.position else player.currentPosition.coerceAtLeast(0)
        if (position == savedPosition && duration == savedDuration) return
        onProgress(position, duration)
        savedPosition = position
        savedDuration = duration
    }
    fun toggle() {
        if (castParked) return
        if (player.playbackState == Player.STATE_ENDED) { player.seekToDefaultPosition(); player.play() }
        else if (player.playWhenReady) player.pause() else player.play()
        controls = true
    }
}

private class PlaybackSessionSlot { var current: PlaybackSession? = null }

internal fun videoFullscreenOrientation(aspectRatio: Float): Int = if (aspectRatio < 1f)
    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun rememberPlaybackSession(info: PlayInfo?, resumeMs: Long, autoNext: Boolean,
    onSelect: (String, Int) -> Unit, onProgress: (PlayInfo, Long, Long) -> Unit, snapshot: PlaybackSnapshot? = null,
    restartToken: Int = 0, onLiveFailure: (PlayInfo, Int, String) -> Boolean = { _, _, _ -> false },
    suspendForCast: Boolean = false, onLiveReady: (PlayInfo, Int) -> Unit = { _, _ -> }): PlaybackSession? {
    if (info == null || info.url.isBlank()) return null
    val context = LocalContext.current
    val store = remember(context.applicationContext) { LocalStore(context.applicationContext) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val audioMode = LocalAudioDecoderMode.current
    val preferences = LocalPlayerPreferences.current
    val videoMode = preferences.videoDecoder
    val liveAutoSwitch = LocalLiveAutoSwitch.current
    val slot = remember(info.movie.id) { PlaybackSessionSlot() }
    val progress by rememberUpdatedState(onProgress)
    var softwareAvc by remember(info.movie.id, info.lineId, info.episode, info.url, restartToken, videoMode) { mutableStateOf(false) }
    val useSoftwareAvc = (softwareAvc || videoMode == com.watchtv.data.VideoDecoderMode.SOFTWARE) && SoftwareAvcRenderer.isAvailable()
    // 小窗和全屏共用会话，仅在媒体或解码方式变化时按快照重建。
    val session = remember(info.movie.id, info.lineId, info.episode, info.url, audioMode, videoMode, restartToken, useSoftwareAvc) {
        val previous = slot.current
        val sameMedia = previous?.info?.let { it.lineId == info.lineId && it.episode == info.episode && it.url == info.url } == true
        val restore = if (previous != null && (sameMedia || info.isLive))
            previous.failureSnapshot ?: previous.snapshot(pauseForSwitch = true) else snapshot
        PlaybackSession(context, info, if (sameMedia) restore?.positionMs ?: resumeMs else resumeMs,
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && (restore?.playWhenReady != false),
            onProgress = { position, duration -> progress(info, position, duration) }, snapshot = restore ?: PlaybackSnapshot(resumeMs, true, speed = preferences.speed, ratio = preferences.videoFit.resizeMode),
            audioDecoderMode = audioMode,
            prepareImmediately = false, danmakuPreset = if (info.isLive) null else (restore?.takeIf { sameMedia && softwareAvc }?.let {
                DanmakuPreset(it.danmakuEnabled, it.danmakuOpacity, it.danmakuArea, it.danmakuOffsetMs,
                    it.danmakuFontScale, it.danmakuSpeed, it.danmakuDensity)
            } ?: store.danmakuPreset), softwareAvc = useSoftwareAvc)
            .also {
                it.resumeOnForeground = !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && restore?.playWhenReady != false
                slot.current = it
            }
    }
    LaunchedEffect(preferences.videoFit, preferences.speed) {
        session.ratio = preferences.videoFit.resizeMode
        if (!info.isLive) session.speed = preferences.speed
    }
    LaunchedEffect(preferences.danmaku) { session.applyDanmakuPreset(preferences.danmaku) }
    val liveFailure by rememberUpdatedState(onLiveFailure)
    val liveReady by rememberUpdatedState(onLiveReady)
    val select by rememberUpdatedState(onSelect)
    val next by rememberUpdatedState(autoNext)
    DisposableEffect(session, lifecycle) {
        var advanced = false
        val player = session.player
        val started = android.os.SystemClock.elapsedRealtime()
        val listener = object : Player.Listener {
            private var measured = false
            override fun onRenderedFirstFrame() {
                session.firstFrameShown = true
                if (!measured && android.util.Log.isLoggable("CineFrames", android.util.Log.DEBUG)) {
                    measured = true
                    android.util.Log.d("CineFrames", "firstFrameMs=${android.os.SystemClock.elapsedRealtime() - started}")
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0)
                    session.videoAspectRatio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (session.castParked) return
                session.buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    session.ready = true; session.error = null
                }
                if (state == Player.STATE_ENDED) {
                    session.persist()
                    val line = info.lines.find { it.id == info.lineId }
                    if (next && !advanced && line != null && info.episode < line.episodes.lastIndex) {
                        advanced = true
                        select(line.id, info.episode + 1)
                    }
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (session.castParked) return
                android.util.Log.e("WatchTvPlayback", playbackFailureDetails(error, player.videoFormat, player.audioFormat))
                if (videoMode == com.watchtv.data.VideoDecoderMode.AUTO && !useSoftwareAvc && isSoftwareAvcRetryCandidate(error) && SoftwareAvcRenderer.isAvailable()) {
                    session.failureSnapshot = session.snapshot()
                    softwareAvc = true
                    android.util.Log.i("WatchTvPlayback", "同一影片线路改用 H.264 视频软解")
                    return
                }
                val status = generateSequence<Throwable>(error) { it.cause }.take(8)
                    .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.responseCode
                val reason = when (status ?: 0) {
                    401, 403 -> "播放授权失效或访问受限"
                    404, 410 -> "播放地址已失效"
                    in 500..599 -> "播放服务器暂不可用"
                    else -> playbackFailureReason(error.errorCode)
                }
                session.fail("$reason，请重试或切换其他线路。")
                session.persist()
            }
            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) {
                if (session.castParked) return
                session.playing = ready
                if (!ready) session.controls = true
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                session.rendering = isPlaying
                if (isPlaying && info.isLive && !session.castParked) liveReady(info, restartToken)
                if (!isPlaying) session.persist()
            }
        }
        val observer = LifecycleEventObserver { _, event -> when (event) {
            Lifecycle.Event.ON_STOP -> {
                session.resumeOnForeground = !session.castParked && (session.resumeOnForeground || player.playWhenReady)
                player.pause(); session.liveWatchdog.reset(); session.persist()
            }
            Lifecycle.Event.ON_START -> if (session.resumeOnForeground && !session.castParked) {
                session.resumeOnForeground = false; player.play()
            }
            else -> Unit
        } }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        // 先注册监听再准备媒体，避免快速失败的线路在切线逻辑就绪前丢失错误事件。
        if (!suspendForCast && player.playbackState == Player.STATE_IDLE && player.playerError == null) player.prepare()
        onDispose {
            session.persist()
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
            session.vodOutput.release()
        }
    }
    LaunchedEffect(session, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { while (true) { delay(5_000); if (!session.castParked) session.persist() } }
            while (true) {
                if (!session.castParked) {
                    session.position = session.player.currentPosition.coerceAtLeast(0)
                    session.bufferedPosition = session.player.bufferedPosition.coerceAtLeast(0)
                    session.duration = session.player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0
                    session.playing = session.player.playWhenReady && session.player.playbackState != Player.STATE_ENDED
                    session.applyFilmSkip()
                    if (info.isLive && session.liveFailure == null) {
                        session.liveWatchdog.check(android.os.SystemClock.elapsedRealtime(), livePlaybackHealth(session.player, session.ready))?.let(session::fail)
                    }
                }
                delay(500)
            }
        }
    }
    LaunchedEffect(session, session.seekRevision) { if (session.waitingForSeekPlayback) session.awaitSeekPlayback() }
    LaunchedEffect(session, session.liveFailure, liveAutoSwitch, session.castParked) {
        val reason = session.liveFailure
        if (info.isLive && !session.castParked && liveAutoSwitch && reason != null) lifecycle.withStarted {
            if (!liveFailure(info, restartToken, reason)) session.error = "$reason\n所有线路均已尝试，可手动切换线路或重试。"
        }
    }
    LaunchedEffect(session, session.error, session.castParked) {
        if (!info.isLive && !session.castParked && session.error == null) {
            delay(30_000)
            if (!session.ready && session.error == null) {
                session.error = "视频打开超时，请重试或更换线路。"
                session.buffering = false; session.player.pause()
            }
        }
    }
    LaunchedEffect(session, session.buffering, session.castParked) {
        if (!info.isLive && !session.castParked && session.buffering && session.ready) {
            delay(30_000)
            if (session.buffering) {
                session.error = "线路缓冲时间过长，请重试或更换线路。"
                session.buffering = false; session.player.pause()
            }
        }
    }
    LaunchedEffect(session, session.speed) { session.player.setPlaybackSpeed(session.speed) }
    LaunchedEffect(session, session.volume, session.muted) { session.player.volume = if (session.muted) 0f else session.volume.coerceIn(0f, 1f) }
    return session
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun livePlaybackHealth(player: Player, wasReady: Boolean = false): LivePlaybackHealth {
    if (!player.playWhenReady) return LivePlaybackHealth.PAUSED
    if (player.playbackState == Player.STATE_ENDED) return LivePlaybackHealth.ENDED
    if (player.playbackState != Player.STATE_READY) return if (wasReady) LivePlaybackHealth.BUFFERING else LivePlaybackHealth.OPENING
    val video = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
    val audio = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    return when {
        video.isEmpty() && audio.isEmpty() -> LivePlaybackHealth.OPENING
        video.isEmpty() -> LivePlaybackHealth.AUDIO_ONLY
        video.none { it.isSupported } -> LivePlaybackHealth.UNSUPPORTED_VIDEO
        audio.isNotEmpty() && audio.none { it.isSupported } -> LivePlaybackHealth.UNSUPPORTED_AUDIO
        else -> LivePlaybackHealth.PLAYING
    }
}
