package com.watchtv.ui

import android.view.KeyEvent
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.watchtv.R
import com.watchtv.data.PlayInfo
import com.watchtv.data.DanmakuComment
import com.watchtv.data.LiveChannel
import com.watchtv.data.LiveChannelNavigation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    info: PlayInfo,
    resumeMs: Long,
    autoNext: Boolean,
    onSelect: (String, Int) -> Unit,
    onProgress: (Long, Long) -> Unit,
    onBack: () -> Unit,
    session: PlaybackSession? = null,
    embedded: Boolean = false,
    onFullscreen: () -> Unit = {},
    comments: List<DanmakuComment> = emptyList(),
    danmakuStatus: String = "",
    switching: Boolean = false,
    switchError: String? = null,
    onSwitchRetry: () -> Unit = {},
    liveChannels: List<LiveChannel> = emptyList(),
    onChannel: (LiveChannel) -> Unit = {},
    lineProbes: Map<String, com.watchtv.data.ProbedLine> = emptyMap(), probingLines: Boolean = false,
    lineProbeEpisodes: Map<String, Int> = emptyMap(),
    embeddedBack: (() -> Unit)? = null,
    directLive: Boolean = false,
) {
    val active = session ?: rememberPlaybackSession(info, resumeMs, autoNext, onSelect,
        onProgress = { _, position, duration -> onProgress(position, duration) }) ?: return
    val player = active.player
    val live = info.isLive
    val tvPlayer = LocalTvMode.current && !embedded
    val preferences = LocalPlayerPreferences.current
    val liveSwitchMessage = if (tvPlayer && live) LocalLiveSwitchMessage.current else ""
    val cast = LocalCastControls.current
    val remoteCast = cast.state.active && samePlayback(info, cast.state.media?.info)
    var channelRequests by remember { mutableIntStateOf(0) }
    var closePanelRequests by remember { mutableIntStateOf(0) }
    var panelOpen by remember { mutableStateOf(false) }
    var timelineFocused by remember { mutableStateOf(false) }
    var pendingChannel by remember(info.movie.id) { mutableStateOf<LiveChannel?>(null) }
    var requestedChannel by remember(info.movie.id) { mutableStateOf<LiveChannel?>(null) }
    val keyScope = rememberCoroutineScope()
    val liveToggle by rememberUpdatedState<() -> Unit>({ if (remoteCast) cast.toggle() else active.toggle() })
    var pendingLiveConfirm by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var revealedAt by remember(info.movie.id, embedded) { mutableStateOf<Long?>(null) }
    var consumedConfirmKey by remember(info.movie.id, embedded) { mutableIntStateOf(KeyEvent.KEYCODE_UNKNOWN) }
    var controlInteraction by remember { mutableIntStateOf(0) }
    var tvControls by remember { mutableStateOf(false) }
    var exitPressedAt by remember { mutableStateOf<Long?>(null) }
    var seekHint by remember { mutableStateOf<Long?>(null) }
    var seekRequest by remember { mutableIntStateOf(0) }
    var showLiveInfo by remember { mutableStateOf(false) }
    var liveInfoRequest by remember { mutableIntStateOf(0) }
    val changeChannel by rememberUpdatedState(onChannel)
    LaunchedEffect(pendingChannel) {
        pendingChannel?.let { channel ->
            delay(250)
            changeChannel(channel)
            if (tvPlayer) pendingChannel = null
        }
    }
    fun stepChannel(delta: Int, delayed: Boolean = true) {
        LiveChannelNavigation.adjacent(liveChannels, requestedChannel?.playInfo() ?: info, delta * preferences.channelDirection.multiplier)?.let { channel ->
            requestedChannel = channel
            if (delayed) pendingChannel = channel else {
                pendingChannel = null
                if (tvPlayer) tvControls = false else active.controls = true
                if (tvPlayer) liveInfoRequest++
                changeChannel(channel)
            }
        }
    }
    var error by active::error
    var controls by active::controls
    val showControls = if (tvPlayer) tvControls else controls
    var playing by active::playing
    var speed by active::speed
    var ratio by active::ratio
    val surfaceFocus = remember { FocusRequester() }
    val widePreview = embedded && LocalWideMode.current && !live
    val enterFullscreen = { if (widePreview && !remoteCast) active.resume(); onFullscreen() }
    LaunchedEffect(player, embedded, showControls, panelOpen) {
        if (!embedded && !showControls && !panelOpen) { withFrameNanos { }; surfaceFocus.requestFocus() }
    }
    fun persist() = active.persist()
    LaunchedEffect(seekRequest) {
        if (seekHint != null) { delay(1_500); seekHint = null }
    }
    LaunchedEffect(tvPlayer, live, info.movie.id, pendingChannel, liveInfoRequest) {
        if (tvPlayer && live) {
            showLiveInfo = true
            delay(3_500)
            showLiveInfo = false
        }
    }
    LaunchedEffect(exitPressedAt) {
        if (exitPressedAt != null) {
            delay(TvPlaybackExitMillis)
            exitPressedAt = null
        }
    }
    DisposableEffect(info.movie.id) { onDispose { pendingLiveConfirm?.cancel() } }
    BackHandler(enabled = tvPlayer) {
        pendingLiveConfirm?.cancel()
        revealedAt = null
        val now = SystemClock.elapsedRealtime()
        if (tvControls || panelOpen) {
            tvControls = false
            if (panelOpen) { panelOpen = false; closePanelRequests++ }
            revealedAt = null
            exitPressedAt = null
        } else if (live && directLive) {
            onBack()
        } else if (exitPressedAt?.let { now - it < TvPlaybackExitMillis } == true) {
            exitPressedAt = null
            persist()
            onBack()
        } else {
            exitPressedAt = now
        }
    }
    Box(Modifier.fillMaxSize().testTag("player-surface").background(Color.Black).focusRequester(surfaceFocus).onPreviewKeyEvent { event ->
        val keyCode = event.nativeKeyEvent.keyCode
        val confirm = keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        val withinDoubleClick = revealedAt?.let { event.nativeKeyEvent.eventTime - it in 0..300L } == true
        if (tvPlayer) {
            val down = event.type == KeyEventType.KeyDown
            val fresh = down && event.nativeKeyEvent.repeatCount == 0
            if (down && keyCode != KeyEvent.KEYCODE_BACK) {
                exitPressedAt = null
                controlInteraction++
                if (!confirm) {
                    revealedAt = null
                    pendingLiveConfirm?.cancel()
                }
            }
            if (confirm && keyCode == consumedConfirmKey) {
                if (event.type == KeyEventType.KeyUp) consumedConfirmKey = KeyEvent.KEYCODE_UNKNOWN
                return@onPreviewKeyEvent true
            }
            if (fresh && live && confirm && !tvControls && !panelOpen) {
                consumedConfirmKey = keyCode
                pendingLiveConfirm?.cancel()
                if (withinDoubleClick) {
                    revealedAt = null
                    liveToggle()
                } else {
                    revealedAt = event.nativeKeyEvent.eventTime
                    pendingLiveConfirm = keyScope.launch {
                        kotlinx.coroutines.delay(350)
                        revealedAt = null
                        pendingChannel = null
                        requestedChannel = null
                        channelRequests++
                    }
                }
                return@onPreviewKeyEvent true
            }
            if (fresh && !live && confirm && !panelOpen && (!tvControls || withinDoubleClick || timelineFocused)) {
                consumedConfirmKey = keyCode
                if (withinDoubleClick) {
                    revealedAt = null
                    if (remoteCast) cast.toggle() else active.toggle()
                } else {
                    revealedAt = event.nativeKeyEvent.eventTime
                    tvControls = true
                }
                return@onPreviewKeyEvent true
            }
            if (keyCode == KeyEvent.KEYCODE_MENU) {
                if (fresh) {
                    if (live && panelOpen) { panelOpen = false; closePanelRequests++ }
                    tvControls = true
                }
                return@onPreviewKeyEvent true
            }
            if (down && live && !panelOpen && (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN ||
                    (!tvControls && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)))) {
                if (fresh) {
                    tvControls = false
                    stepChannel(if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1,
                        delayed = false)
                }
                return@onPreviewKeyEvent true
            }
            if (down && !tvControls && !panelOpen && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                if (!live) {
                    val current = seekHint ?: if (remoteCast) cast.state.positionMs else player.currentPosition
                    val limit = if (remoteCast) cast.state.durationMs else player.duration
                    val step = if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) preferences.seekMs else -preferences.seekMs
                    val target = (current + step).coerceAtLeast(0).let { if (limit > 0) it.coerceAtMost(limit) else it }
                    if (remoteCast) cast.seek(target) else active.seekTo(target)
                    seekHint = target
                    seekRequest++
                }
                return@onPreviewKeyEvent true
            }
            if (keyCode !in listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
                    KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)) {
                return@onPreviewKeyEvent false
            }
        }
        if (event.type == KeyEventType.KeyDown) controlInteraction++
        if (event.type == KeyEventType.KeyDown && !confirm) revealedAt = null
        if (!embedded && confirm && keyCode == consumedConfirmKey) {
            if (event.type == KeyEventType.KeyUp) consumedConfirmKey = KeyEvent.KEYCODE_UNKNOWN
            true
        } else if (!embedded && confirm && event.type == KeyEventType.KeyDown && !panelOpen && (!controls || withinDoubleClick)) {
            consumedConfirmKey = keyCode
            if (event.nativeKeyEvent.repeatCount == 0) {
                if (controls && withinDoubleClick) {
                    revealedAt = null
                    if (remoteCast) cast.toggle() else active.toggle()
                } else {
                    revealedAt = event.nativeKeyEvent.eventTime
                    pendingChannel = null; requestedChannel = null
                    controls = true
                }
            }
            true
        } else if (event.type != KeyEventType.KeyDown) false
        else if (embedded && event.nativeKeyEvent.keyCode in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)) false
        else if (remoteCast && event.nativeKeyEvent.keyCode in listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE,
                KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)) {
            when (event.nativeKeyEvent.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> cast.toggle()
                KeyEvent.KEYCODE_MEDIA_PLAY -> if (!cast.state.playing) cast.toggle()
                KeyEvent.KEYCODE_MEDIA_PAUSE -> if (cast.state.playing) cast.toggle()
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (!live) cast.seek(cast.state.positionMs + preferences.seekMs)
                KeyEvent.KEYCODE_MEDIA_REWIND -> if (!live) cast.seek((cast.state.positionMs - preferences.seekMs).coerceAtLeast(0))
            }
            true
        }
        else if (live && event.nativeKeyEvent.keyCode in listOf(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)) true
        else if (live && !embedded && !panelOpen && event.nativeKeyEvent.keyCode in listOf(KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN)) {
            stepChannel(if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_CHANNEL_UP) -1 else 1); true
        } else if (live && !embedded && !controls && !panelOpen) when (event.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { stepChannel(-1); true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { stepChannel(1); true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_MENU -> { pendingChannel = null; requestedChannel = null; controls = true; channelRequests++; true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { controls = true; true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { active.toggle(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); true }
            else -> false
        } else when (event.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER -> { if (!controls && !panelOpen) { active.toggle(); true } else false }
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (!controls && !panelOpen && !live) { active.seekTo((player.currentPosition - preferences.seekMs).coerceAtLeast(0)); true } else false }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (!controls && !panelOpen && !live) { active.seekTo((player.currentPosition + preferences.seekMs).coerceAtMost(player.duration.coerceAtLeast(player.currentPosition))); true } else false }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> { if (!controls && !panelOpen) { controls = true; true } else false }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { active.toggle(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (!live) active.seekTo(player.currentPosition + preferences.seekMs); true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (!live) active.seekTo(player.currentPosition - preferences.seekMs); true }
            else -> false
        }
    }.onKeyEvent { event ->
        if (embedded && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)) {
            enterFullscreen(); true
        } else false
    }.focusable()) {
            val seekTarget = if (live) null else active.scrubPosition ?: seekHint
            val failure = (switchError?.takeIf { it.startsWith("所有线路") } ?: error).takeUnless { remoteCast }
            val exitHint = tvPlayer && !showControls && !panelOpen && exitPressedAt != null
            val channelInfo = tvPlayer && live && showLiveInfo && !showControls && !panelOpen &&
                liveSwitchMessage.isBlank() && failure == null && !exitHint
            // Some decoders omit the first-frame callback. Never leave a spinner
            // over a stream that is already advancing.
            var frameGraceExpired by remember(active) { mutableStateOf(false) }
            val awaitingVideo = embedded && !live && !remoteCast && active.playing &&
                !active.firstFrameShown && !frameGraceExpired &&
                active.player.currentTracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_VIDEO)
            if (awaitingVideo && active.rendering) LaunchedEffect(active) {
                delay(1500)
                frameGraceExpired = true
            }
            val overlay = playerOverlay(
                blocked = panelOpen || exitHint, switching = switching, failed = failure != null,
                seeking = seekTarget != null, gesture = active.gestureHint.isNotEmpty(),
                channel = !tvPlayer && pendingChannel != null, switchFailed = switchError != null,
                casting = remoteCast, buffering = active.buffering || awaitingVideo,
                liveStatus = live && (showControls || (!tvPlayer && liveSwitchMessage.isNotBlank())))
            val visibleError = failure.takeIf { overlay == PlayerOverlay.ERROR }
            val pausedCast = overlay == PlayerOverlay.CAST && embedded && !cast.state.playing
            val occupied = overlay != PlayerOverlay.NONE && !pausedCast
            PlayerGestureLayer(active, embedded, onSurfaceTap = if (widePreview) enterFullscreen else null, cast = cast.takeIf { remoteCast }) {
                if (remoteCast) Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    if (overlay == PlayerOverlay.CAST && !pausedCast) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NavIcon("cast", Mint, Modifier.size(32.dp))
                        Text("正在投屏 · " + cast.state.device?.name.orEmpty(), color = Color.White, fontSize = 14.sp)
                    }
                } else {
            // Live TV can use a hardware surface. Landscape VOD shares its output with the rounded preview.
            val retained = !live && LocalWideMode.current
            val surface = tvPlayer && live
            key(active, surface, retained) {
            AndroidView(
                factory = { viewContext ->
                    (LayoutInflater.from(viewContext).inflate(if (retained) R.layout.player_retained else if (surface) R.layout.player_surface else R.layout.player_view, null, false) as PlayerView).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        if (retained) active.vodOutput.attach(this)
                        useController = false
                        controllerAutoShow = false
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        setShowFastForwardButton(!live)
                        setShowRewindButton(!live)
                        isFocusable = false
                        isFocusableInTouchMode = false
                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = {
                    val video = it.playbackTexture(retained)
                    if (retained) active.vodOutput.detach(video)
                    if (active.previewSurface === video) active.previewSurface = null
                    it.player = null
                    it.keepScreenOn = false
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    if (view.resizeMode != ratio) view.resizeMode = ratio
                    if (view.keepScreenOn != playing) view.keepScreenOn = playing
                    active.previewSurface = view.playbackTexture(retained)
                },
            )
            }
            }
            }
            if (!embedded && !live && !remoteCast) DanmakuOverlay(active, comments)
            if (embedded) EmbeddedPlayerChrome(active, enterFullscreen, if (widePreview) enterFullscreen else null,
                onSelect = { line, episode -> persist(); onSelect(line, episode) },
                onRetry = { if (live) onSelect(info.lineId, info.episode) else active.retry() }, onPreviewSeek = { seekHint = it; seekRequest++ }, lineProbes = lineProbes, probingLines = probingLines,
                lineProbeEpisodes = lineProbeEpisodes, onBack = embeddedBack, centerOccupied = occupied, displayError = visibleError)
            else if (!embedded) {
                // HUD 隐藏时无需因进度轮询重新组合播放器和原生视频视图。
                val timelineVisible = !live && (showControls || panelOpen || error != null)
                val position = if (timelineVisible) active.scrubPosition ?: if (remoteCast) cast.state.positionMs else active.position else 0L
                val duration = if (timelineVisible) (if (remoteCast) cast.state.durationMs else active.duration) else 0L
                StudioPlayerChrome(info, position, duration, if (remoteCast) cast.state.playing else playing, speed, showControls, { if (tvPlayer) tvControls = it else controls = it }, visibleError,
                centerOccupied = occupied,
                onBack = { persist(); onBack() },
                onToggle = if (remoteCast) cast.toggle else active::toggle,
                onSeek = { if (!live) {
                    seekHint = it.coerceAtLeast(0); seekRequest++
                    if (remoteCast) cast.seek(it.coerceAtLeast(0)) else active.seekTo(it.coerceAtLeast(0))
                } },
                onSpeed = { speed = when (speed) { 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; else -> 1f } },
                onRatio = { ratio = when (ratio) { AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM; AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL; else -> AspectRatioFrameLayout.RESIZE_MODE_FIT } },
                onRetry = { if (live) onSelect(info.lineId, info.episode) else active.retry() },
                onSelect = { selectedLine, episode -> persist(); onSelect(selectedLine, episode) }, session = active, danmakuStatus = danmakuStatus,
                liveChannels = liveChannels, onChannel = {
                    pendingChannel = null
                    requestedChannel = null
                    if (tvPlayer) { tvControls = false; liveInfoRequest++ }
                    onChannel(it)
                }, onLiveStep = { stepChannel(it, delayed = false) },
                channelRequests = channelRequests, onPanelChanged = { panelOpen = it }, lineProbes = lineProbes, probingLines = probingLines,
                lineProbeEpisodes = lineProbeEpisodes, controlInteraction = controlInteraction, closePanelRequests = closePanelRequests,
                tvBackManaged = tvPlayer, hideIdleClock = tvPlayer && live && (showLiveInfo || liveSwitchMessage.isNotBlank() || error != null),
                onTimelineFocus = { timelineFocused = it })
            }
            if (channelInfo) {
                val channel = pendingChannel ?: liveChannels.firstOrNull { "live:${it.id}" == info.movie.id }
                LivePlaybackChannelInfo(pendingChannel?.playInfo() ?: info, channel,
                    Modifier.align(Alignment.BottomStart).padding(24.dp).widthIn(max = 460.dp)
                        .clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = .8f)).padding(12.dp))
            }
            if (exitHint) {
                Text("再按返回键可退出播放", Modifier.align(Alignment.BottomCenter).padding(24.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = .8f)).padding(12.dp),
                    color = Color.White, fontSize = 20.sp)
            }
            if (!live) SeekPreview(active, seekTarget.takeIf { overlay == PlayerOverlay.SEEK },
                if (remoteCast) cast.state.durationMs else active.duration, embedded,
                allowFrames = !remoteCast && preferences.seekPreviewEnabled,
                modifier = Modifier.align(Alignment.Center).offset(y = if (embedded) (-8).dp else (-12).dp))
            val center = Modifier.align(Alignment.Center).clip(RoundedCornerShape(22.dp))
                .background(Color(0xdf171c27)).padding(horizontal = 16.dp, vertical = 10.dp)
            when (overlay) {
                PlayerOverlay.BUFFERING -> if (embedded) ActivitySpinner(Modifier.align(Alignment.Center).size(32.dp))
                    else PlaybackLoading(active.traffic, Modifier.align(Alignment.Center))
                PlayerOverlay.GESTURE -> Text(active.gestureHint, center, color = Color.White, fontSize = 15.sp)
                PlayerOverlay.CHANNEL -> Text(pendingChannel?.name.orEmpty(), center, color = Color.White, fontSize = 18.sp)
                PlayerOverlay.SWITCHING, PlayerOverlay.SWITCH_FAILED -> Row(center,
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (switching) {
                        if (embedded) ActivitySpinner(Modifier.size(16.dp)) else PlaybackLoading(active.traffic, Modifier)
                    }
                    Text(if (switching) "正在切换线路" else "切换失败，已保留原线路", color = Color.White, fontSize = 13.sp)
                    if (!switching) FocusButton("重试", compact = true, onClick = onSwitchRetry)
                }
                else -> Unit
            }
    }
}

internal enum class PlayerOverlay { NONE, BLOCKED, SWITCHING, ERROR, SEEK, GESTURE, CHANNEL, SWITCH_FAILED, CAST, BUFFERING }

internal fun playerOverlay(
    blocked: Boolean = false, switching: Boolean = false, failed: Boolean = false,
    seeking: Boolean = false, gesture: Boolean = false, channel: Boolean = false,
    switchFailed: Boolean = false, casting: Boolean = false, buffering: Boolean = false,
    liveStatus: Boolean = false,
) = when {
    blocked -> PlayerOverlay.BLOCKED
    switching -> PlayerOverlay.SWITCHING
    failed -> PlayerOverlay.ERROR
    seeking -> PlayerOverlay.SEEK
    gesture -> PlayerOverlay.GESTURE
    channel -> PlayerOverlay.CHANNEL
    switchFailed -> PlayerOverlay.SWITCH_FAILED
    casting -> PlayerOverlay.CAST
    liveStatus && buffering -> PlayerOverlay.BLOCKED
    buffering -> PlayerOverlay.BUFFERING
    else -> PlayerOverlay.NONE
}


private const val TvPlaybackExitMillis = 2_000L

@OptIn(UnstableApi::class)
private fun PlayerView.playbackTexture(retained: Boolean): android.view.TextureView? =
    (if (retained) findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame).getChildAt(0)
        else videoSurfaceView) as? android.view.TextureView

internal fun formatLoadingRate(bytes: Long, elapsedMs: Long): String {
    val kb = bytes.coerceAtLeast(0) * 1000.0 / (1024 * elapsedMs.coerceAtLeast(1))
    return if (kb < 1024) "${kb.toLong()} KB/s"
        else String.format(java.util.Locale.ROOT, "%.1f MB/s", kb / 1024)
}

@Composable
internal fun PlaybackLoading(traffic: PlaybackTraffic?, modifier: Modifier) {
    val speed by produceState("0 KB/s", traffic) {
        if (traffic == null) return@produceState
        var last = traffic.bytes()
        var start = android.os.SystemClock.elapsedRealtime()
        while (true) {
            delay(500)
            val now = android.os.SystemClock.elapsedRealtime()
            val count = traffic.bytes()
            value = formatLoadingRate(count - last, now - start)
            start = now
            last = count
        }
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        ActivitySpinner(Modifier.size(32.dp))
        Text(speed, Modifier.padding(top = 8.dp).background(Color.Black.copy(alpha = .52f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp), color = Color.White, fontSize = 12.sp)
    }
}
