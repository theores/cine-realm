package com.watchtv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.watchtv.data.AudioDecoderMode
import com.watchtv.data.VideoDecoderMode
import com.watchtv.data.VideoFit
import com.watchtv.data.ChannelDirection
import com.watchtv.data.playerSeekOptions
import com.watchtv.data.playerSpeedOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.animation.core.MutableTransitionState
import kotlinx.coroutines.flow.first
import com.watchtv.data.PlayerClockMode
import com.watchtv.data.playerClockVisible
import com.watchtv.data.playerControlsCanAutoHide
import com.watchtv.data.PlayInfo
import com.watchtv.data.LiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle

internal val LocalLiveControlToggle = compositionLocalOf<(() -> Unit)?> { null }

internal fun Modifier.playerDrawerSurface(): Modifier {
    val shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
    return sheetSurface(shape, raised = true).padding(18.dp)
}

@Composable
internal fun PlaybackDrawerHeader(title: String, subtitle: String = "", close: () -> Unit, closeModifier: Modifier = Modifier, detail: String = "", clock: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank() || detail.isNotBlank()) {
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(subtitle, Modifier.weight(1f, fill = false), color = Muted, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (detail.isNotBlank()) Text(detail, color = StudioColors.Secondary, fontSize = 11.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (clock != null) Box(Modifier.padding(end = 10.dp, top = 3.dp)) { clock() }
        PopupCloseButton(close, closeModifier.offset(x = 7.dp, y = (-6).dp))
    }
}

private val playerDrawerEnter = slideInHorizontally(tween(240)) { it } + fadeIn(tween(200))
private val playerDrawerExit = slideOutHorizontally(tween(190)) { it } + fadeOut(tween(170))
private val playerSettingChoicePanels = setOf("audio", "video", "fit", "seek", "direction", "clock", "skip")

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun StudioPlayerChrome(info: PlayInfo, position: Long, duration: Long, playing: Boolean, speed: Float,
    show: Boolean, onShow: (Boolean) -> Unit, error: String?, onBack: () -> Unit, onToggle: () -> Unit,
    onSeek: (Long) -> Unit, onSpeed: () -> Unit, onRatio: () -> Unit, onRetry: () -> Unit, onSelect: (String, Int) -> Unit,
    session: PlaybackSession? = null, danmakuStatus: String = "", liveChannels: List<LiveChannel> = emptyList(),
    onChannel: (LiveChannel) -> Unit = {}, onLiveStep: (Int) -> Unit = {}, channelRequests: Int = 0,
    onPanelChanged: (Boolean) -> Unit = {}, lineProbes: Map<String, com.watchtv.data.ProbedLine> = emptyMap(), probingLines: Boolean = false,
    lineProbeEpisodes: Map<String, Int> = emptyMap(), controlInteraction: Int = 0,
    closePanelRequests: Int = 0, tvBackManaged: Boolean = false, hideIdleClock: Boolean = false,
    centerOccupied: Boolean = false, onTimelineFocus: (Boolean) -> Unit = {}) {
    var panel by remember { mutableStateOf("") }
    var settingsEntryPanel by remember { mutableStateOf("") }
    val settingsList = rememberLazyListState()
    val settingsEntryFocus = remember { FocusRequester() }
    var lastPanel by remember { mutableStateOf("") }
    var returnPanel by remember { mutableStateOf("") }
    var group by remember(info.movie.category) { mutableStateOf(info.movie.category) }
    val open by rememberUpdatedState(onPanelChanged)
    LaunchedEffect(panel) { open(panel.isNotEmpty()) }
    DisposableEffect(Unit) { onDispose { open(false) } }
    LaunchedEffect(channelRequests) { if (channelRequests > 0 && info.isLive) panel = "channels" }
    LaunchedEffect(closePanelRequests) { if (closePanelRequests > 0) panel = "" }
    SideEffect {
        if (panel.isNotEmpty()) lastPanel = panel
        if (!show) returnPanel = ""
        else if (panel.isNotEmpty()) returnPanel = panel
    }
    val displayedPanel = panel.ifEmpty { lastPanel }
    val first = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    val currentOptionFocus = remember { FocusRequester() }
    val panelCloseFocus = remember { FocusRequester() }
    val timelineFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val sourcesFocus = remember { FocusRequester() }
    val episodesFocus = remember { FocusRequester() }
    val speedFocus = remember { FocusRequester() }
    val danmakuFocus = remember { FocusRequester() }
    val danmakuFirstFocus = remember { FocusRequester() }
    val tv = LocalTvMode.current
    val remote = tv || LocalRemoteControls.current
    val line = info.lines.find { it.id == info.lineId } ?: info.lines.firstOrNull()
    val live = info.isLive
    val castControls = LocalCastControls.current
    val casting = castControls.state.active && samePlayback(info, castControls.state.media?.info)
    val guideState = LocalLiveGuide.current
    val currentChannel = remember(liveChannels, info.movie.id, info.url) {
        liveChannels.firstOrNull { "live:${it.id}" == info.movie.id } ?: liveChannels.firstOrNull { info.url in it.urls }
    }
    var guideChannel by remember { mutableStateOf<LiveChannel?>(null) }
    LaunchedEffect(casting) { if (casting && panel in listOf("speed", "danmaku")) panel = "" }
    LaunchedEffect(show, remote, panel, error) {
        if (show && remote && panel.isEmpty()) {
            withFrameNanos { }
            val target = when (if (tv) returnPanel else lastPanel) {
                "settings", in playerSettingChoicePanels -> settingsFocus
                "sources" -> sourcesFocus
                "episodes" -> episodesFocus
                "speed" -> speedFocus
                "danmaku" -> danmakuFocus
                else -> when {
                    error != null -> retryFocus
                    tv && live -> settingsFocus
                    live && (centerOccupied || session?.buffering == true || casting) -> settingsFocus
                    else -> first
                }
            }
            runCatching { target.requestFocus() }
        }
    }
    LaunchedEffect(panel, remote) {
        if (panel.isNotEmpty() && remote && panel !in playerSettingChoicePanels && panel !in listOf("speed", "intro", "outro") &&
            (!tv || panel !in listOf("channels", "episodes", "sources"))) {
            withFrameNanos { }
            val target = when {
                !tv -> panelCloseFocus
                panel == "danmaku" -> danmakuFirstFocus
                else -> panelFocus
            }
            val restored = panel == "settings" && settingsEntryPanel.isNotEmpty() &&
                runCatching { settingsEntryFocus.requestFocus() }.getOrDefault(false)
            if (!restored) runCatching { target.requestFocus() }
        }
    }
    BackHandler(enabled = panel.isNotEmpty()) {
        when (panel) {
            "intro", "outro" -> panel = "skip"
            in playerSettingChoicePanels -> panel = "settings"
            "settings", "channels" -> {
                panel = ""
                if (tvBackManaged) onShow(false)
            }
            else -> panel = ""
        }
    }
    PlayerControlsAutoHide(show, playing, panel.isNotEmpty(), error, session?.scrubPosition, session?.gestureHint,
        session?.buffering == true, casting, controlInteraction) { onShow(false) }
    CompositionLocalProvider(LocalLiveControlToggle provides onToggle.takeIf { tv && live && panel.isEmpty() }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxWidth < 650.dp
            val portrait = maxHeight > maxWidth
            val clockMode = LocalPlayerClockMode.current
            val setClockMode = LocalSetPlayerClockMode.current
            val preferences = LocalPlayerPreferences.current
            val updatePreferences = LocalUpdatePlayerPreferences.current
            val audioMode = LocalAudioDecoderMode.current
            val setAudioMode = LocalSetAudioDecoderMode.current
            val liveAutoSwitch = LocalLiveAutoSwitch.current
            val setLiveAutoSwitch = LocalSetLiveAutoSwitch.current
            val switchMessage = LocalLiveSwitchMessage.current
            val compactLiveStatus = tv && live && !show && panel.isEmpty() && (switchMessage.isNotBlank() || error != null)
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            val hudVisible = show || (error != null && !(tv && live)) || panel.isNotEmpty()
            LaunchedEffect(lifecycle, clockMode, hudVisible) {
                if (clockMode == PlayerClockMode.CONTROLS && !hudVisible) return@LaunchedEffect
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) { now = System.currentTimeMillis(); delay(60_000L - now.mod(60_000L)) }
                }
            }
            val showClock = remember(clockMode, hudVisible, now) { playerClockVisible(clockMode, hudVisible, now) }
            if (show || (error != null && !(tv && live)) || (panel.isNotEmpty() && !tv)) {
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(72.dp)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .82f), Color.Transparent)))
                    .padding(horizontal = if (compact) 16.dp else 28.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PlayerAction("back", "返回", modifier = Modifier.focusProperties { canFocus = !tv }, onClick = onBack)
                    if (live) {
                        LiveIndicator(playing, session?.buffering == true, error, switchMessage)
                        if (error != null) PlayerAction("refresh", "重新连接", onClick = onRetry)
                        Spacer(Modifier.weight(1f))
                    } else Column(Modifier.weight(1f)) {
                        Text(info.movie.name, color = Color.White, fontSize = if (compact) 16.sp else 20.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(line?.episodes?.getOrNull(info.episode)?.name.orEmpty(),
                            color = Color.White.copy(alpha = .65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (line != null) PlayerAction("ratio", "切换线路", if (compact) "" else line.name, requester = sourcesFocus) { panel = "sources" }
                    if (castControls.enabled) PlayerAction("cast", "投屏", if (casting) "投屏中" else if (compact) "" else "投屏",
                        selected = casting, enabled = casting || (session != null && (info.url.startsWith("http://") || info.url.startsWith("https://")))) { castControls.open(session) }
                    PlayerAction("settings", "播放设置", requester = settingsFocus) { settingsEntryPanel = ""; panel = "settings" }
                    if (showClock) PlayerClockText(now, compact = compact)
                }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .88f))))
                    .padding(horizontal = if (compact) 16.dp else 28.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!live) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(timeLabel(position), color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        PlayerTimeline(position, duration, onSeek, Modifier.weight(1f).focusRequester(timelineFocus)
                            .onFocusChanged { onTimelineFocus(it.isFocused) }
                            .focusProperties { down = first; up = settingsFocus }, onScrub = { session?.scrubPosition = it }, seekStepMs = preferences.seekMs)
                        Text(if (duration > 0) timeLabel(duration) else "--:--", color = Color.White.copy(alpha = .6f), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!live) PlayerAction(if (playing) "pause" else "play", if (playing) "暂停" else "播放", label = "",
                            modifier = Modifier.focusProperties { up = if (casting) settingsFocus else timelineFocus }, requester = first, prominent = true, onClick = onToggle)
                        if (live) {
                            LivePlaybackChannelInfo(info, currentChannel, Modifier.weight(1f), compact)
                            if (!tv) {
                                PlayerAction("arrow-up", "向上换台", "换台", enabled = liveChannels.size > 1) { onLiveStep(-1) }
                                PlayerAction("arrow-down", "向下换台", "换台", enabled = liveChannels.size > 1) { onLiveStep(1) }
                                PlayerAction("channels", "频道列表", "频道") { panel = "channels" }
                            }
                        } else {
                            if (!compact) {
                                PlayerAction("rewind", "后退${preferences.seekSeconds}秒") { onSeek((position - preferences.seekMs).coerceAtLeast(0)) }
                                PlayerAction("forward", "前进${preferences.seekSeconds}秒") { onSeek((position + preferences.seekMs).coerceAtMost(duration.coerceAtLeast(position))) }
                            }
                            if (line != null && line.episodes.size > 1) {
                                PlayerAction("previous", "上一集", enabled = info.episode > 0) { onSelect(line.id, info.episode - 1) }
                                PlayerAction("next", "下一集", enabled = info.episode < line.episodes.lastIndex) { onSelect(line.id, info.episode + 1) }
                            }
                            Spacer(Modifier.weight(1f))
                            if (session != null) PlayerAction("danmaku", "弹幕设置", if (compact) "" else "弹幕", requester = danmakuFocus, selected = session.danmakuEnabled, enabled = !casting) { panel = "danmaku" }
                            PlayerAction("episodes", "选集", if (compact) "" else "选集", requester = episodesFocus) { panel = "episodes" }
                            PlayerAction("speed", "播放倍速", "${speed}×", requester = speedFocus, enabled = !casting) { panel = "speed" }
                        }
                    }
                }
            } else if (showClock && !hideIdleClock) {
                Box(Modifier.align(Alignment.TopEnd).padding(top = if (compact) 14.dp else 20.dp, end = if (compact) 16.dp else 28.dp)) {
                    PlayerClockText(now, compact = compact)
                }
            }
            if (compactLiveStatus) {
                val status = if (error != null) {
                    com.watchtv.data.liveStatusLabel(playing, false, error)
                } else {
                    listOfNotNull("正在换线", line?.name?.takeIf { it.isNotBlank() }).joinToString(" · ")
                }
                Text(status, Modifier.align(Alignment.TopStart).padding(20.dp).testTag("live-line-status")
                    .clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = .75f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    color = if (error == null) Color.White else StudioColors.Orange, fontSize = 14.sp)
            }
            if (!centerOccupied && live && !casting && panel.isEmpty() && !playing && error == null && session?.buffering != true) {
                CenterPlayButton(onToggle, Modifier.align(Alignment.Center), first)
            }
            if (error != null && panel.isEmpty()) {
                PlaybackError(live, error, onRetry, Modifier.align(Alignment.Center),
                    if (info.lines.size > 1) ({ panel = "sources" }) else null, retryRequester = retryFocus)
            }
            val drawerVisibility = remember { MutableTransitionState(false) }
            drawerVisibility.targetState = panel.isNotEmpty()
            val body: @Composable ColumnScope.() -> Unit = {
                    PlaybackDrawerHeader(
                        title = when (displayedPanel) { "channels" -> "电视直播"; "episodes" -> "选集"; "sources" -> "播放线路"; "audio" -> "音频解码方式"; "video" -> "视频解码方式"; "fit" -> "画面填充"; "clock" -> "全屏时间提示"; "seek" -> "进度移动时距"; "direction" -> "换台方向"; "danmaku" -> "弹幕设置"; "skip" -> "跳过片头片尾"; "intro" -> "跳过片头"; "outro" -> "跳过片尾"; "speed" -> "播放速度"; else -> "播放设置" },
                        subtitle = if (live || displayedPanel == "danmaku") info.movie.name
                            else "${info.movie.name} · ${line?.episodes?.getOrNull(info.episode)?.name.orEmpty()}",
                        detail = if (displayedPanel == "danmaku") listOf(line?.episodes?.getOrNull(info.episode)?.name.orEmpty(), danmakuStatus)
                            .filter(String::isNotBlank).joinToString("  ·  ") else "",
                        close = { panel = "" },
                        clock = if (!portrait && showClock) ({ PlayerClockText(now, compact = true) }) else null,
                        closeModifier = Modifier.focusRequester(panelCloseFocus).onPreviewKeyEvent {
                            if (remote && it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                                runCatching { (if (panel == "danmaku") danmakuFirstFocus else panelFocus).requestFocus() }
                                true
                            } else false
                        }
                    )
                    Box(Modifier.weight(1f, fill = !portrait).fillMaxWidth().focusRequester(panelFocus).focusGroup()) {
                    val choiceModifier = (if (portrait) Modifier.fillMaxWidth() else Modifier.fillMaxSize()).testTag("player-settings-options")
                    when (displayedPanel) {
                        "channels" -> {
                            val groups = remember(liveChannels) { liveChannels.map { it.group }.distinct() }
                            val groupList = rememberLazyListState()
                            val channelList = rememberLazyListState()
                            val compactChannels = tv && LocalCompactHome.current
                            val channelTiles = rememberTiles(TileKind.CHANNEL,1)
                            val channelFocus = remember { FocusRequester() }
                            val currentChannelFocus = remember { FocusRequester() }
                            val selectedGroupFocus = remember { FocusRequester() }
                            val channels = remember(liveChannels) { liveChannels.groupBy { it.group }.values.flatten() }
                            fun groupIndex(name: String) = channels.indexOfFirst { it.group == name }.coerceAtLeast(0)
                            suspend fun showGroup(name: String) {
                                val at = groupIndex(name)
                                if (compactChannels) channelTiles.jump(at) else channelList.scrollToItem(at)
                            }
                            var directoryFocused by remember { mutableStateOf(false) }
                            val channelScope = rememberCoroutineScope()
                            var pendingGroupPreview by remember { mutableStateOf<Job?>(null) }
                            LaunchedEffect(channels,compactChannels) {
                                if (compactChannels) return@LaunchedEffect
                                snapshotFlow { channelList.firstVisibleItemIndex }.collect { index ->
                                    if (!tv || !directoryFocused) channels.getOrNull(index)?.let { group = it.group }
                                }
                            }
                            LaunchedEffect(panel, channels, info.movie.id) {
                                if (groups.isNotEmpty()) groupList.scrollToItem(groups.indexOf(group).coerceAtLeast(0))
                                val index = channels.indexOfFirst { "live:${it.id}" == info.movie.id }.coerceAtLeast(0)
                                if (compactChannels) channelTiles.jump(index) else if (channels.isNotEmpty()) channelList.scrollToItem(index)
                                if (tv && panel == "channels") {
                                    withFrameNanos { }
                                    if (!runCatching { currentChannelFocus.requestFocus() }.getOrDefault(false)) {
                                        runCatching { panelFocus.requestFocus() }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                LazyColumn(Modifier.width(100.dp).fillMaxHeight().onFocusChanged { directoryFocused = it.hasFocus }.focusGroup(), state = groupList, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(groups, key = { it }) { name ->
                                        PlayerOption(name, Modifier.fillMaxWidth().then(if (name == group) Modifier.focusRequester(selectedGroupFocus) else Modifier)
                                            .onFocusChanged {
                                                if (tv && it.isFocused && name != group) {
                                                    group = name
                                                    pendingGroupPreview?.cancel()
                                                    pendingGroupPreview = channelScope.launch {
                                                        delay(LiveGroupPreviewDelayMs)
                                                        if (compactChannels) channelTiles.jump(groupIndex(name))
                                                        else channelList.requestScrollToItem(groupIndex(name))
                                                    }
                                                }
                                            }.onPreviewKeyEvent {
                                                if (it.type != KeyEventType.KeyDown || it.key != Key.DirectionRight || channels.isEmpty()) false
                                                else {
                                                    if (pendingGroupPreview?.isActive == true) {
                                                        pendingGroupPreview?.cancel()
                                                        channelScope.launch {
                                                            showGroup(name)
                                                            withFrameNanos { }
                                                            channelFocus.requestFocus()
                                                        }
                                                    } else channelFocus.requestFocus()
                                                    true
                                                }
                                            },
                                            selected = name == group) {
                                            group = name
                                            pendingGroupPreview?.cancel()
                                            channelScope.launch { showGroup(name) }
                                        }
                                    }
                                }
                                if (compactChannels && channels.isNotEmpty()) {
                                    val data = remember(channels, guideState.schedules, guideState.nowMs, guideState.loading,
                                        guideState.failed, info.movie.id, playing, session?.buffering, error) {
                                        val now = guideState.nowMs.takeIf { it > 0 } ?: System.currentTimeMillis()
                                        channels.map { channel ->
                                            ChannelPresentation(channel.name, channel.group, id = channel.id,
                                                logos = channelLogos(channel,guideState), schedule = guideState.schedules[channel.id],
                                                epgHint = guideState.hint(channel)).tile(guideState,now,
                                                "live:${channel.id}" == info.movie.id && playing && session?.buffering != true && error == null)
                                        }
                                    }
                                    TvTiles(channelTiles,data,Modifier.weight(1f).fillMaxHeight()
                                        .focusRequester(channelFocus).focusRequester(currentChannelFocus),
                                        left = { runCatching { selectedGroupFocus.requestFocus() } },
                                        onChange = { i ->
                                            val name = channels[i].group
                                            if (name != group) {
                                                group = name
                                                groupList.requestScrollToItem(groups.indexOf(name).coerceAtLeast(0))
                                            }
                                        }, onGuide = { guideChannel = channels[it] }) {
                                        onChannel(channels[it])
                                        panel = ""
                                    }
                                } else LazyColumn(Modifier.weight(1f).fillMaxHeight().focusRequester(channelFocus).focusGroup(), state = channelList,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(channels, key = { it.id }) { channel ->
                                        val selected = "live:${channel.id}" == info.movie.id
                                        LiveChannelRow(channel, selected = selected && (!tv || (playing && session?.buffering != true && error == null)),
                                            modifier = Modifier.then(if (selected) Modifier.focusRequester(currentChannelFocus) else Modifier),
                                            onMoveLeft = { runCatching { selectedGroupFocus.requestFocus() }.getOrDefault(false) },
                                            onGuide = { guideChannel = channel }, onPlay = { onChannel(channel); panel = "" })
                                    }
                                    if (channels.isEmpty()) item { Text("暂无可用频道", color = Muted, fontSize = 13.sp) }
                                }
                            }
                        }
                        "episodes" -> {
                            val episodes = line?.episodes.orEmpty()
                            val episodeGrid = rememberLazyGridState()
                            LaunchedEffect(panel, info.episode) {
                                if (tv && panel == "episodes") {
                                    if (info.episode in episodes.indices) episodeGrid.scrollToItem(info.episode)
                                    withFrameNanos { }
                                    if (!runCatching { currentOptionFocus.requestFocus() }.getOrDefault(false)) panelFocus.requestFocus()
                                }
                            }
                            LazyVerticalGrid(GridCells.Adaptive(46.dp), Modifier.fillMaxSize(), state = episodeGrid,
                            contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(episodes.indices.toList(), key = { it }) { index ->
                                    val selected = index == info.episode
                                    EpisodeChip(episodeLabel(index, episodes[index].name), selected,
                                        Modifier.then(if (selected) Modifier.focusRequester(currentOptionFocus) else Modifier)) { onSelect(line?.id ?: info.lineId, index); panel = "" }
                                }
                            }
                        }
                        "skip" -> session?.let { activeSession ->
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                PlayerOption("跳过片头", Modifier.fillMaxWidth(), trailing = skipDuration(activeSession.introSeconds)) { panel = "intro" }
                                PlayerOption("跳过片尾", Modifier.fillMaxWidth(), trailing = skipDuration(activeSession.outroSeconds)) { panel = "outro" }
                                Text("设置应用于这部影片的所有剧集。", color = Muted, fontSize = 13.sp)
                            }
                        }
                        "intro", "outro" -> session?.let { FilmSkipChoices(it, displayedPanel == "intro", panel == displayedPanel) { panel = "skip" } }
                        "audio" -> SettingsChoices(AudioDecoderMode.entries, audioMode, { it.label }, { it.description }, choiceModifier, panel == "audio") {
                            setAudioMode(it); panel = "settings"
                        }
                        "video" -> SettingsChoices(VideoDecoderMode.entries, preferences.videoDecoder, { it.label }, { it.description }, choiceModifier, panel == "video") {
                            mode -> updatePreferences { it.copy(videoDecoder = mode) }; panel = "settings"
                        }
                        "fit" -> {
                            val fit = VideoFit.entries.firstOrNull { it.resizeMode == session?.ratio } ?: preferences.videoFit
                            SettingsChoices(VideoFit.entries, fit, { it.label }, { it.description }, choiceModifier, panel == "fit") { choice ->
                                session?.ratio = choice.resizeMode
                                updatePreferences { it.copy(videoFit = choice) }
                                panel = "settings"
                            }
                        }
                        "seek" -> SettingsChoices(playerSeekOptions, preferences.seekSeconds, { "${it} 秒" }, ::seekOptionDetail, choiceModifier, panel == "seek") {
                            seconds -> updatePreferences { it.copy(seekSeconds = seconds) }; panel = "settings"
                        }
                        "direction" -> SettingsChoices(ChannelDirection.entries, preferences.channelDirection, { it.label }, { it.description }, choiceModifier, panel == "direction") {
                            direction -> updatePreferences { it.copy(channelDirection = direction) }; panel = "settings"
                        }
                        "clock" -> SettingsChoices(PlayerClockMode.entries, clockMode, { it.label }, { it.description }, choiceModifier, panel == "clock") {
                            setClockMode(it); panel = "settings"
                        }
                        "speed" -> SettingsChoices(if (session == null) listOf(speed) else playerSpeedOptions, session?.speed ?: speed,
                            { "${it}×" }, ::speedOptionDetail, choiceModifier, panel == "speed") { rate ->
                            if (session == null) onSpeed() else {
                                session.speed = rate
                                updatePreferences { it.copy(speed = rate) }
                            }
                        }
                        else -> {
                            val panelList = key(displayedPanel) { rememberLazyListState() }
                            val sources = remember(info.lines, lineProbes) { com.watchtv.data.sortedPlaybackLines(info.lines, lineProbes) }
                            LaunchedEffect(panel, info.lineId, sources) {
                                if (tv && panel == "sources") {
                                    val index = sources.indexOfFirst { it.id == info.lineId }
                                    if (index >= 0) panelList.scrollToItem(index)
                                    withFrameNanos { }
                                    if (!runCatching { currentOptionFocus.requestFocus() }.getOrDefault(false)) panelFocus.requestFocus()
                                }
                            }
                            LazyColumn(choiceModifier, state = if (displayedPanel == "settings") settingsList else panelList,
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (displayedPanel) {
                                "sources" -> items(sources, key = { it.id }) { source ->
                                    PlaybackLineOption(source, info.lineId, lineProbes, probingLines, live = live,
                                        modifier = Modifier.then(if (source.id == info.lineId) Modifier.focusRequester(currentOptionFocus) else Modifier)) {
                                        onSelect(source.id, info.episode.coerceAtMost(source.episodes.lastIndex)); panel = ""
                                    }
                                }
                                "danmaku" -> if (!live && session != null) item {
                                    DanmakuSettings(preferences.danmaku, { preset -> updatePreferences { it.copy(danmaku = preset) } }, danmakuFirstFocus)
                                }
                                else -> {
                                    if (!casting) {
                                        item { PlayerOption("画面填充", Modifier.fillMaxWidth()
                                            .then(if (settingsEntryPanel == "fit") Modifier.focusRequester(settingsEntryFocus) else Modifier), trailing = preferences.videoFit.label) {
                                            if (session == null) onRatio() else {
                                                settingsEntryPanel = "fit"
                                                panel = "fit"
                                            }
                                        } }
                                    }
                                    item { Text("解码", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                                    item { PlayerOption("音频解码方式", Modifier.fillMaxWidth()
                                        .then(if (settingsEntryPanel == "audio") Modifier.focusRequester(settingsEntryFocus) else Modifier), trailing = audioMode.label) {
                                        settingsEntryPanel = "audio"; panel = "audio"
                                    } }
                                    item { PlayerOption("视频解码方式", Modifier.fillMaxWidth()
                                        .then(if (settingsEntryPanel == "video") Modifier.focusRequester(settingsEntryFocus) else Modifier), trailing = preferences.videoDecoder.label) {
                                        settingsEntryPanel = "video"; panel = "video"
                                    } }
                                    item { Text(if (live) "直播操作" else "播放操作", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                                    if (live) {
                                        item { PlayerOption("直播自动切换线路", Modifier.fillMaxWidth(),
                                            trailing = if (liveAutoSwitch) "开启" else "关闭", showArrow = false) { setLiveAutoSwitch(!liveAutoSwitch) } }
                                        item { PlayerOption("换台方向", Modifier.fillMaxWidth()
                                            .then(if (settingsEntryPanel == "direction") Modifier.focusRequester(settingsEntryFocus) else Modifier), trailing = preferences.channelDirection.label) {
                                            settingsEntryPanel = "direction"; panel = "direction"
                                        } }
                                    } else {
                                        if (session != null && !casting) item {
                                            PlayerOption("跳过片头片尾", Modifier.fillMaxWidth()
                                                .then(if (settingsEntryPanel == "skip") Modifier.focusRequester(settingsEntryFocus) else Modifier),
                                                trailing = if (session.introSeconds == 0 && session.outroSeconds == 0) "未开启" else "已开启") {
                                                settingsEntryPanel = "skip"; panel = "skip"
                                            }
                                        }
                                        item { PlayerOption("进度移动时距", Modifier.fillMaxWidth()
                                            .then(if (settingsEntryPanel == "seek") Modifier.focusRequester(settingsEntryFocus) else Modifier), trailing = "${preferences.seekSeconds} 秒") {
                                            settingsEntryPanel = "seek"; panel = "seek"
                                        } }
                                    }
                                    item { PlayerOption("全屏时间提示", Modifier.fillMaxWidth()
                                        .then(if (settingsEntryPanel == "clock") Modifier.focusRequester(settingsEntryFocus) else Modifier), trailing = clockMode.label) {
                                        settingsEntryPanel = "clock"
                                        panel = "clock"
                                    } }
                                }
                            }
                            }
                        }
                    }
                    }
            }
            if (portrait) {
                var mounted by remember { mutableStateOf(false) }
                if (panel.isNotEmpty()) mounted = true
                if (mounted) PortraitPlaybackPanel({ mounted = false; panel = "" }, visible = panel.isNotEmpty(), content = body)
            } else PlaybackDrawer(drawerVisibility, { panel = "" }, widePanel = displayedPanel == "channels",
                modifier = Modifier.focusProperties { onExit = { if (remote && panel.isNotEmpty()) cancelFocusChange() } }.focusGroup(),
                dismissOnTap = !tv, content = body)

        }
    }
    guideChannel?.let { selected ->
        val channel = liveChannels.firstOrNull { it.id == selected.id } ?: selected
        LiveGuideDialog(channel.name, channelLogos(channel, guideState), guideState.schedules[channel.id], guideState.hint(channel), channel.id) { guideChannel = null }
    }
}

@Composable
internal fun LivePlaybackChannelInfo(info: PlayInfo, channel: LiveChannel?, modifier: Modifier = Modifier, compact: Boolean = true) {
    val guide = LocalLiveGuide.current
    val schedule = channel?.let { guide.schedules[it.id] }
    val now = guide.nowMs.takeIf { it > 0 } ?: System.currentTimeMillis()
    Row(modifier.testTag("live-channel-information"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ChannelLogo(channel?.let { channelLogos(it, guide) } ?: listOf(info.movie.picture).filter(String::isNotBlank),
            info.movie.name, Modifier.size(if (compact) 48.dp else 64.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(info.movie.name, color = Color.White, fontSize = if (compact) 16.sp else 20.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ChannelProgrammeText(currentProgramme(schedule, now, channel?.let { guide.hint(it) } ?: info.movie.category),
                nextProgramme(schedule, now))
        }
    }
}

@Composable
private fun PlayerAction(icon: String, description: String, label: String = "", modifier: Modifier = Modifier,
    requester: FocusRequester? = null, prominent: Boolean = false, selected: Boolean = false, enabled: Boolean = true, minWidth: Dp = 44.dp, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val liveToggle = LocalLiveControlToggle.current
    val click by rememberUpdatedState(onClick)
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Job?>(null) }
    var pressedAt by remember { mutableStateOf<Long?>(null) }
    DisposableEffect(liveToggle != null) { onDispose { pending?.cancel() } }
    val confirmModifier = if (liveToggle == null) Modifier else Modifier.onPreviewKeyEvent { event ->
        val confirm = event.key in listOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
        if (!confirm) false else {
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                val double = pending?.isActive == true && pressedAt?.let { event.nativeKeyEvent.eventTime - it in 0..300L } == true
                pending?.cancel()
                if (double) { pressedAt = null; liveToggle() }
                else {
                    pressedAt = event.nativeKeyEvent.eventTime
                    pending = scope.launch { delay(350); pressedAt = null; click() }
                }
            }
            true
        }
    }
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.then(confirmModifier).height(44.dp).widthIn(min = minWidth).then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
        .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = description }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        val color = if (!enabled) Color.White.copy(alpha = .3f) else if (selected) Mint else Color.White
        Row(Modifier.height(32.dp).clip(shape).background(if (prominent) Color.Black.copy(alpha = .35f) else Color.Transparent)
            .remoteHighlight(focused, shape).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon.isNotEmpty()) NavIcon(icon, color, Modifier.size(18.dp))
            if (label.isNotBlank()) Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.PlaybackDrawer(visible: MutableTransitionState<Boolean>, close: () -> Unit,
    modifier: Modifier = Modifier, widePanel: Boolean = false, dismissOnTap: Boolean = true,
    content: @Composable ColumnScope.() -> Unit) {
    val width = if (maxHeight > maxWidth) minOf(380.dp, maxWidth * .9f)
        else minOf(if (widePanel) 420.dp else 360.dp, maxWidth * .58f)
    val television = LocalTvMode.current
    val effects = LocalInteractionEffects.current && !(television && (LocalLimitedRendering.current || LocalReduceEffects.current))
    val shade = androidx.compose.animation.core.animateFloatAsState(if (visible.targetState) .45f else 0f,
        if (effects) tween(if (visible.targetState) 220 else 190) else androidx.compose.animation.core.snap(), label = "drawer scrim")
    if (visible.currentState || visible.targetState || !visible.isIdle) {
        Box(Modifier.matchParentSize().drawBehind { drawRect(Color.Black, alpha = if (television) .32f else shade.value) }
            .then(if (dismissOnTap) Modifier.semantics { contentDescription = "关闭操作面板" }.dismissOnBackdrop(close) else Modifier))
    }
    AnimatedVisibility(visible, Modifier.align(Alignment.CenterEnd), enter = if (effects) playerDrawerEnter else androidx.compose.animation.EnterTransition.None,
        exit = if (effects) playerDrawerExit else androidx.compose.animation.ExitTransition.None) {
        Column(Modifier.width(width).fillMaxHeight().then(modifier).playerDrawerSurface().pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent() }
        }, content = content)
    }
}

@Composable
private fun PortraitPlaybackPanel(onDismiss: () -> Unit, modifier: Modifier = Modifier, visible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit) {
    AnimatedStudioDialog(onDismiss, visible) {
        Column(modifier.fillMaxWidth().wrapContentHeight().sheetSurface(RoundedCornerShape(26.dp), true)
            .padding(18.dp), content = content)
    }
}

@Composable
internal fun PlaybackDrawerDialog(onDismiss: () -> Unit, modifier: Modifier = Modifier, sidePanel: Boolean = false,
    content: @Composable ColumnScope.(() -> Unit) -> Unit) {
    if (!LocalWideMode.current && !sidePanel) {
        var closing by remember { mutableStateOf(false) }
        PortraitPlaybackPanel(onDismiss, modifier, !closing) { content { closing = true } }
        return
    }
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    val dismiss = { visible.targetState = false }
    val onClosed by rememberUpdatedState(onDismiss)
    LaunchedEffect(visible) {
        snapshotFlow { visible.isIdle && !visible.currentState && !visible.targetState }.first { it }
        onClosed()
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        KeepDialogImmersive(window, true)
        SideEffect { window?.setDimAmount(0f); window?.setWindowAnimations(0) }
        BoxWithConstraints(Modifier.fillMaxSize()) { PlaybackDrawer(visible, dismiss, modifier) { content(dismiss) } }
    }
}

private fun skipDuration(seconds: Int) = if (seconds == 0) "关闭" else timeLabel(seconds * 1_000L)

@Composable
private fun FilmSkipChoices(session: PlaybackSession, intro: Boolean, active: Boolean, done: () -> Unit) {
    val selected = if (intro) session.introSeconds else session.outroSeconds
    val captureMs = remember(session, intro) { if (intro) session.position else session.duration - session.position }
    val current = (captureMs / 1000).toInt().takeIf { session.duration > 0 && it in 1..1800 }
    val values = (listOf(0, 15, 30, 45, 60, 90, 120, selected) + listOfNotNull(current)).distinct().sorted()
    SettingsChoices(values, selected, ::skipDuration, {
        when {
            it == 0 -> if (intro) "从片头开始播放" else "完整播放片尾"
            it == current -> if (intro) "当前播放位置" else "当前剩余时长"
            intro -> "播放时跳过开头 ${it} 秒"
            else -> "剩余 ${it} 秒时结束本集"
        }
    }, Modifier.fillMaxSize().testTag("player-settings-options"), active) { seconds ->
        if (intro) session.setFilmSkip(intro = seconds) else session.setFilmSkip(outro = seconds)
        done()
    }
}

@Composable
private fun PlaybackLineOption(source: com.watchtv.data.PlayLine, selected: String, probes: Map<String, com.watchtv.data.ProbedLine>,
    probing: Boolean, modifier: Modifier = Modifier, live: Boolean = false, onClick: () -> Unit) {
    val probe = probes[source.id]
    val timing = com.watchtv.data.probeDisplay(probe, probing)
    val detail = timing.ifBlank { if (live) "" else if (source.episodes.isEmpty()) "切换播放线路" else "共 ${source.episodes.size} 集" }
    SettingsChoiceRow(source.name, detail, source.id == selected, modifier, onClick)
}

@Composable
private fun EpisodeChip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.fillMaxWidth().height(42.dp).onFocusChanged { focused = it.isFocused }.clip(shape)
        .background(if (selected) Mint.copy(alpha = .20f) else Color.White.copy(alpha = .06f))
        .border(.5.dp, if (selected) Mint else StudioColors.Hairline, shape).remoteHighlight(focused, shape)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) Mint else Color.White, fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PlayerOption(text: String, modifier: Modifier = Modifier, selected: Boolean = false, trailing: String? = null, showArrow: Boolean = true, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.heightIn(min = 44.dp).onFocusChanged { focused = it.isFocused }.clip(shape)
        .background(if (selected) Mint.copy(alpha = .12f) else Color.White.copy(alpha = .055f))
        .border(.5.dp, if (selected) Mint.copy(alpha = .3f) else Color.Transparent, shape).remoteHighlight(focused, shape)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, Modifier.weight(1f), color = if (selected) Mint else Color.White,
            fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) {
            Text(trailing, color = Muted, fontSize = 12.sp, maxLines = 1)
            if (showArrow) NavIcon("chevron", Muted, Modifier.size(12.dp))
        }
        if (selected) Box(Modifier.size(5.dp).clip(CircleShape).background(Mint))
    }
}

@Composable
private fun LiveIndicator(playing: Boolean, buffering: Boolean = false, error: String? = null, message: String = "") {
    val label = com.watchtv.data.liveStatusLabel(playing, buffering, error, message)
    val color = when { error != null -> StudioColors.Orange; buffering -> Mint; playing -> Color(0xFFFF526D); else -> Muted }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (buffering && error == null) ActivitySpinner(Modifier.size(14.dp), color)
        else Box(Modifier.size(5.dp).clip(CircleShape).background(color))
        Text(label, color = Color.White.copy(alpha = .8f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PlayerClockText(now: Long, compact: Boolean) {
    val label = remember(now / 60_000) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
    Box(Modifier.testTag("player-clock-no-backdrop")) {
        Text(label, Modifier.testTag("player-clock"), color = Color.White.copy(alpha = .9f), fontSize = if (compact) 12.sp else 14.sp,
            fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
@Composable
private fun CenterPlayButton(onToggle: () -> Unit, modifier: Modifier = Modifier, requester: FocusRequester? = null) {
    var focused by remember { mutableStateOf(false) }
    Box(modifier.size(56.dp).then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
        .onFocusChanged { focused = it.isFocused }.focusLift(focused, 1.08f).clip(CircleShape)
        .background(Color(0xA12B3040)).remoteHighlight(focused, CircleShape)
        .border(1.dp, Color.White.copy(alpha = .24f), CircleShape)
        .semantics { contentDescription = "播放" }.clickable(role = Role.Button, onClick = onToggle),
        contentAlignment = Alignment.Center) { NavIcon("play", Color.White, Modifier.size(25.dp)) }
}

@Composable
internal fun InlinePlayerControls(playing: Boolean, position: Long, duration: Long, onToggle: () -> Unit,
    onFullscreen: () -> Unit, buffering: Boolean = false, error: String? = null, live: Boolean = false,
    onSeek: ((Long) -> Unit)? = null, onScrub: (Long?) -> Unit = {}, onSources: (() -> Unit)? = null,
    centerOccupied: Boolean = false,
    onRetry: (() -> Unit)? = null, onCast: (() -> Unit)? = null, casting: Boolean = false, onBack: (() -> Unit)? = null) {
    val message = if (live) LocalLiveSwitchMessage.current else ""
    Box(Modifier.fillMaxSize().testTag("inline-player-controls")) {
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (onBack != null) InlineChromeAction("back", "返回", onBack)
            Spacer(Modifier.weight(1f))
            if (onSources != null) InlineChromeAction("ratio", "切换线路", onSources)
            if (onCast != null) InlineChromeAction(if (casting) "power" else "cast", if (casting) "投屏控制" else "投屏", onCast)
        }
        if (!centerOccupied && !buffering && error == null && !playing) CenterPlayButton(onToggle, Modifier.align(Alignment.Center))
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(52.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f))))
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (live) {
                LiveIndicator(playing, buffering, error, message)
                if (error != null && onRetry != null) InlineChromeAction("refresh", "重新连接", onRetry)
                Spacer(Modifier.weight(1f))
            } else {
                Box(Modifier.widthIn(min = 44.dp), contentAlignment = Alignment.Center) {
                    Text(timeLabel(position), color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
                PlayerTimeline(position, duration, onSeek ?: {}, Modifier.weight(1f), onScrub = onScrub, enabled = onSeek != null, keyboardSeek = false)
                Text(if (duration > 0) timeLabel(duration) else "--:--", color = Color.White.copy(alpha = .65f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            InlineChromeAction("fullscreen", "全屏", onFullscreen)
        }
    }
}

@Composable
private fun InlineChromeAction(icon: String, label: String, action: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).tvRowFocus(CircleShape)
        .semantics { contentDescription = label }.clickable(role = Role.Button, onClick = action), contentAlignment = Alignment.Center) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = .42f))
            .border(.5.dp, Color.White.copy(alpha = .24f), CircleShape), contentAlignment = Alignment.Center) {
            NavIcon(icon, Color.White, Modifier.size(19.dp))
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun EmbeddedPlayerChrome(session: PlaybackSession, onFullscreen: () -> Unit, onPlayAction: (() -> Unit)? = null,
    onSelect: (String, Int) -> Unit = { _, _ -> }, onRetry: () -> Unit = session::retry,
    lineProbes: Map<String, com.watchtv.data.ProbedLine> = emptyMap(), probingLines: Boolean = false,
    centerOccupied: Boolean = false, displayError: String? = session.error,
    lineProbeEpisodes: Map<String, Int> = emptyMap(), onBack: (() -> Unit)? = null, onPreviewSeek: (Long) -> Unit = {}) {
    val cast = LocalCastControls.current
    val casting = cast.state.active && samePlayback(session.info, cast.state.media?.info)
    val playing = if (casting) cast.state.playing else session.playing
    var sources by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    PlayerControlsAutoHide(session.controls, session.playing, sources || focused, session.error, session.scrubPosition,
        session.gestureHint, session.buffering, false) { session.controls = false }
    Box(Modifier.fillMaxSize().onFocusChanged { focused = it.hasFocus }.focusGroup()) {
        if (casting || session.controls || !playing || displayError != null) {
            InlinePlayerControls(playing, session.scrubPosition ?: if (casting) cast.state.positionMs else session.position,
                if (casting) cast.state.durationMs else session.duration, if (casting) cast.toggle else onPlayAction ?: session::toggle, onFullscreen,
                !casting && session.buffering, displayError, session.info.isLive, centerOccupied = centerOccupied,
                onSeek = if (session.info.isLive) null else ({ target ->
                    onPreviewSeek(target)
                    if (casting) cast.seek(target) else session.seekTo(target)
                }), onScrub = { session.scrubPosition = it },
                onSources = if (session.info.isLive && session.info.lines.size > 1) ({ sources = true }) else null,
                onCast = if (cast.enabled && session.info.url.startsWith("http")) ({ cast.open(session) }) else null, onRetry = onRetry, casting = casting, onBack = onBack)
            displayError?.let { PlaybackError(session.info.isLive, it, onRetry, Modifier.align(Alignment.Center), switchLine = if (session.info.isLive && session.info.lines.size > 1) ({ sources = true }) else null, compact = true) }
        }
    }
    if (sources) {
        val remote = LocalTvMode.current || LocalRemoteControls.current
        val selectedLine = remember { FocusRequester() }
        val lines = remember(session.info.lines, lineProbes) { com.watchtv.data.sortedPlaybackLines(session.info.lines, lineProbes) }
        val list = rememberLazyListState(lines.indexOfFirst { it.id == session.info.lineId }.coerceAtLeast(0))
        PlaybackDrawerDialog({ sources = false }) { close ->
            PlaybackDrawerHeader("播放线路", session.info.movie.name, close)
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = LocalWideMode.current), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(lines, key = { it.id }) { source ->
                    PlaybackLineOption(source, session.info.lineId, lineProbes, probingLines,
                        if (source.id == session.info.lineId) Modifier.focusRequester(selectedLine) else Modifier, live = session.info.isLive) {
                        onSelect(source.id, session.info.episode.coerceAtMost(source.episodes.lastIndex))
                        close()
                    }
                }
            }
            if (remote) LaunchedEffect(Unit) { withFrameNanos { }; runCatching { selectedLine.requestFocus() } }
        }
    }
}

@Composable
internal fun PlaybackError(live: Boolean, detail: String, retry: () -> Unit, modifier: Modifier = Modifier,
    switchLine: (() -> Unit)? = null, compact: Boolean = false, retryRequester: FocusRequester? = null) {
    val shape = RoundedCornerShape(if (compact) 14.dp else 22.dp)
    Column(modifier.padding(horizontal = 12.dp).widthIn(max = 360.dp).clip(shape).background(Color(0xF51B202B))
        .border(.5.dp, StudioColors.Hairline, shape).padding(horizontal = 20.dp, vertical = if (compact) 10.dp else 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 10.dp)) {
        if (!compact) NavIcon(if (live) "live" else "play", Muted, Modifier.size(30.dp))
        Text(if (live) "频道暂时无法播放" else "视频暂时无法播放", color = Color.White,
            fontSize = if (compact) 15.sp else 19.sp, fontWeight = FontWeight.SemiBold)
        if (detail.isNotBlank()) Text(detail, color = Muted, fontSize = 12.sp, maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FocusButton("重试播放", compact = true, primary = true, requester = retryRequester, onClick = retry)
            if (switchLine != null) FocusButton("切换线路", compact = true, onClick = switchLine)
        }
    }
}

@Composable
private fun PlayerControlsAutoHide(show: Boolean, playing: Boolean, panelOpen: Boolean, error: String?,
    scrubPosition: Long?, gestureHint: String?, buffering: Boolean, casting: Boolean, interaction: Int = 0, onHide: () -> Unit) {
    val hide by rememberUpdatedState(onHide)
    LaunchedEffect(show, playing, panelOpen, error, scrubPosition, gestureHint, buffering, casting, interaction) {
        if (playerControlsCanAutoHide(show, playing, panelOpen, error, scrubPosition, gestureHint, buffering, casting)) {
            delay(3_500)
            hide()
        }
    }
}

@Composable
internal fun PlayerTimeline(position: Long, duration: Long, onSeek: (Long) -> Unit, modifier: Modifier,
    onScrub: (Long?) -> Unit = {}, enabled: Boolean = true, keyboardSeek: Boolean = true, seekStepMs: Long = 10_000) {
    var focused by remember { mutableStateOf(false) }
    var keyboardPosition by remember(position) { mutableLongStateOf(position) }
    var pending by remember { mutableStateOf<Long?>(null) }
    val seek by rememberUpdatedState(onSeek)
    val scrub by rememberUpdatedState(onScrub)
    val fraction = if (duration > 0) ((pending ?: position).toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(modifier.height(24.dp).onFocusChanged { focused = it.isFocused }.onKeyEvent {
        if (enabled && keyboardSeek && it.type == KeyEventType.KeyDown && duration > 0 && it.key in listOf(Key.DirectionLeft, Key.DirectionRight)) {
            keyboardPosition = (keyboardPosition + if (it.key == Key.DirectionRight) seekStepMs else -seekStepMs).coerceIn(0, duration)
            seek(keyboardPosition); true
        } else false
    }.focusable(enabled && keyboardSeek)
        .then(if (focused) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp) else Modifier).semantics {
        contentDescription = "播放进度"
        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        setProgress { value -> if (enabled && duration > 0) { seek((value.coerceIn(0f, 1f) * duration).toLong()); true } else false }
    }.pointerInput(duration, enabled) { detectTapGestures { if (enabled && duration > 0) seek(((it.x / size.width).coerceIn(0f, 1f) * duration).toLong()) } }
        .pointerInput(duration, enabled) { detectHorizontalDragGestures(onDragEnd = {
            pending?.let(seek); pending = null; scrub(null)
        }, onDragCancel = { pending = null; scrub(null) }) { change, _ ->
            change.consume()
            if (enabled && duration > 0) { pending = ((change.position.x / size.width).coerceIn(0f, 1f) * duration).toLong(); scrub(pending) }
        } }, contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(if (focused) 6.dp else 4.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = .25f))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Mint))
        }
    }
}
