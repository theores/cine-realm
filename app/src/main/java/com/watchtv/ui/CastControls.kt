package com.watchtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withStarted
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.data.PlayInfo
import com.watchtv.data.cast.*
import kotlinx.coroutines.awaitCancellation

@Stable
data class CastControls(val enabled: Boolean = false, val state: CastState = CastState(), val open: (PlaybackSession?) -> Unit = {},
    val toggle: () -> Unit = {}, val seek: (Long) -> Unit = {}, val stop: () -> Unit = {}, val volume: (Int) -> Unit = {},
    val mute: (() -> Unit)? = null)
val LocalCastControls = compositionLocalOf { CastControls() }

internal fun samePlayback(first: PlayInfo?, second: PlayInfo?) = first != null && second != null &&
    first.movie.id == second.movie.id && first.lineId == second.lineId && first.episode == second.episode && first.url == second.url

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun CastPlaybackBinding(app: AppState, model: AppViewModel, casting: CastViewModel, state: CastState, session: PlaybackSession?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(casting, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            casting.setForeground(true)
            try { awaitCancellation() } finally { casting.setForeground(false); casting.cancelScan() }
        }
    }
    LaunchedEffect(session, state.active, state.connecting, state.media?.info?.url) {
        if (session != null && state.active) {
            if (!samePlayback(session.info, state.media?.info) && !state.connecting) {
                val snapshot = session.snapshot()
                session.parkForCast()
                casting.replaceMedia(CastMedia(session.info, snapshot.positionMs, session.duration, snapshot.playWhenReady, app.server))
            } else session.parkForCast()
        } else if (session != null && session.castParked && !state.active && !state.connecting && state.returnToLocal == null) session.restoreCastFallback()
    }
    LaunchedEffect(session, state.active, state.positionMs, state.durationMs, state.playing, state.connecting, state.transport) {
        if (session != null && state.active && samePlayback(session.info, state.media?.info)) {
            session.position = state.positionMs; session.duration = state.durationMs
            session.playing = state.playing; session.buffering = state.connecting || state.transport == "TRANSITIONING"
        }
    }
    LaunchedEffect(state.returnToLocal?.id, session) {
        state.returnToLocal?.let { returned ->
            lifecycle.withStarted { }
            if (session != null && session.castParked) {
                if (samePlayback(session.info, returned.media.info)) session.restoreFromCast(returned.positionMs, returned.playWhenReady)
                else session.restoreCastFallback()
            }
            if (!returned.media.info.isLive && returned.media.sourceOrigin == app.server && returned.media.durationMs > 0)
                model.saveProgress(returned.media.info, returned.positionMs, returned.media.durationMs)
            casting.consumeReturn(returned.id)
        }
    }
    var savedAt by remember { mutableLongStateOf(0) }
    LaunchedEffect(state.positionMs, state.active, state.positionKnown) {
        val media = state.media
        val now = System.currentTimeMillis()
        if (state.active && state.positionKnown && media != null && !media.info.isLive && media.sourceOrigin == app.server &&
            state.durationMs > 0 && now - savedAt >= 5000) {
            savedAt = now; model.saveProgress(media.info, state.positionMs, state.durationMs)
        }
    }
    LaunchedEffect(state.ended, state.active, state.media?.info?.url, app.autoNext, app.server) {
        val media = state.media
        if (state.ended && casting.state.value.active && !casting.state.value.stopping && !state.connecting && app.autoNext && media != null && !media.info.isLive &&
            media.sourceOrigin == app.server) {
            val line = media.info.lines.firstOrNull { it.id == media.info.lineId }
            if (line != null && media.info.episode < line.episodes.lastIndex) {
                if (app.screen in listOf(Screen.DETAIL, Screen.PLAYER) && samePlayback(app.detail, media.info))
                    model.play(line.id, media.info.episode + 1, true, session?.snapshot())
                else try {
                    val next = model.resolveCastEpisode(media.info, media.info.episode + 1)
                    if (casting.state.value.active && !casting.state.value.stopping && casting.state.value.ended &&
                        samePlayback(casting.state.value.media?.info, media.info))
                        casting.replaceMedia(media.copy(info = next, positionMs = 0, durationMs = 0, playWhenReady = true))
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { casting.showError("下一集暂时无法投屏") }
            }
        }
    }
}

@Composable
internal fun CastDeviceDialog(state: CastState, scan: () -> Unit, cancelScan: () -> Unit, select: (CastDevice) -> Unit,
    cancelConnection: () -> Unit, controls: CastControls, dismiss: () -> Unit,
    onExpand: () -> Unit = {}, onLine: (String) -> Unit = {}, onStep: (Int) -> Unit = {},
    channels: List<com.watchtv.data.LiveChannel> = emptyList(), onChannel: (com.watchtv.data.LiveChannel) -> Unit = {}, onEpisode: (Int) -> Unit = {}) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, state.active, state.stopping) {
        if (!state.active && !state.stopping) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            scan(); try { awaitCancellation() } finally { cancelScan() }
        }
    }
    DisposableEffect(Unit) { onDispose { cancelScan() } }
    if (state.active) {
        val wide = LocalWideMode.current
        var expanding by remember { mutableStateOf(false) }
        AnimatedStudioDialog({ if (expanding) onExpand() else dismiss() }, maxWidth = if (wide) 860.dp else 460.dp) { close ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(StudioColors.Surface).padding(16.dp).testTag("cast-device-dialog")) {
                PlaybackDrawerHeader("投屏控制", close = { close {} })
                CastRemotePanel(controls, { close {} }, { close { expanding = true } }, onLine, onStep, channels, onChannel, onEpisode)
            }
        }
        return
    }
    PlaybackDrawerDialog({ if (state.connecting) cancelConnection(); dismiss() }, Modifier.testTag("cast-device-dialog")) { close ->
        PlaybackDrawerHeader(if (state.active) "投屏控制" else "投屏到电视", close = close)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val shape = RoundedCornerShape(18.dp)
            Row(Modifier.fillMaxWidth().clip(shape).background(Mint.copy(alpha = .10f)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.scanning || state.connecting) ActivitySpinner(Modifier.size(22.dp), color = Mint)
                else NavIcon("cast", Mint, Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text(when { state.connecting -> "正在连接 " + state.device?.name.orEmpty(); state.scanning -> "正在查找电视";
                        state.devices.isEmpty() -> "暂未发现电视"; else -> "选择接收设备" }, fontWeight = FontWeight.SemiBold)
                    Text("电视与本机需连接同一局域网", color = Muted, fontSize = 12.sp)
                }
            }
            if (state.devices.isNotEmpty()) LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.devices, key = { it.id }) { device ->
                    StudioGroup(Modifier.fillMaxWidth().clip(shape)) {
                        if (!state.connecting && !state.stopping) StudioSettingRow(device.name, device.manufacturer, divider = false, icon = "cast") { select(device) }
                        else Text(device.name, Modifier.padding(14.dp), color = Muted)
                    }
                }
            }
            state.error?.let { Text(it, color = StudioColors.Orange, fontSize = 12.sp) }
            if (state.connecting) FocusButton("取消连接", Modifier.fillMaxWidth(), onClick = cancelConnection)
            else FocusButton(if (state.scanning) "正在搜索" else "重新搜索", Modifier.fillMaxWidth(), enabled = !state.scanning && !state.stopping, onClick = scan)
        }
    }
}

@Composable
internal fun CastFloatingButton(modifier: Modifier = Modifier, open: () -> Unit) {
    Box(modifier.size(56.dp).clip(CircleShape).background(StudioColors.Surface)
        .border(1.dp, StudioColors.Hairline, CircleShape)
        .semantics { contentDescription = "投屏控制" }.clickable(role = Role.Button, onClick = open),
        contentAlignment = Alignment.Center) { NavIcon("cast", Mint, Modifier.size(26.dp)) }
}

@Composable
internal fun CastRemotePage(controls: CastControls, back: () -> Unit, onLine: (String) -> Unit, onStep: (Int) -> Unit,
    channels: List<com.watchtv.data.LiveChannel>, onChannel: (com.watchtv.data.LiveChannel) -> Unit, onEpisode: (Int) -> Unit) {
    BackHandler(onBack = back)
    val wide = LocalWideMode.current
    Column(Modifier.fillMaxSize().background(StudioColors.Television).pageInsets(wide)
        .padding(horizontal = if (wide) 28.dp else 16.dp)) {
        SecondaryPageHeader("投屏控制", back)
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp)) {
            CastRemotePanel(controls, back, null, onLine, onStep, channels, onChannel, onEpisode)
        }
    }
}

@Composable
private fun CastRemotePanel(controls: CastControls, back: () -> Unit, expand: (() -> Unit)?, onLine: (String) -> Unit, onStep: (Int) -> Unit,
    channels: List<com.watchtv.data.LiveChannel>, onChannel: (com.watchtv.data.LiveChannel) -> Unit, onEpisode: (Int) -> Unit) {
    val state = controls.state
    val media = state.media
    val info = media?.info
    val live = info?.isLive == true
    val ready = !state.connecting && !state.stopping
    val haptics = LocalHapticFeedback.current
    val step = LocalPlayerPreferences.current.seekMs
    val volume = state.volume
    var restoreVolume by remember(state.device?.id) { mutableIntStateOf(volume?.takeIf { it > 0 } ?: 50) }
    LaunchedEffect(volume) { if (volume != null && volume > 0) restoreVolume = volume }
    val episodes = info?.lines?.firstOrNull { it.id == info.lineId }?.episodes.orEmpty()
    var picker by remember { mutableStateOf("") }
    fun press(action: () -> Unit) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); action() }
    fun toggleMute() {
        val action = controls.mute
        if (action != null) action() else if (volume == 0) controls.volume(restoreVolume)
        else { restoreVolume = volume ?: 50; controls.volume(0) }
    }
    val muteLabel = if (volume == 0) "取消静音" else "静音"
    val mediaLabel = if (live) "频道列表" else "选集"
    val mediaAvailable = ready && if (live) channels.isNotEmpty() else episodes.isNotEmpty()
    val lineAvailable = ready && (info?.lines?.size ?: 0) > 1
    val infoCard: @Composable (Boolean, Boolean) -> Unit = { landscape, tight ->
        Column(verticalArrangement = Arrangement.spacedBy(if (tight) 6.dp else 12.dp)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(StudioColors.Subtle).padding(if (tight) 8.dp else 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(if (tight) 36.dp else 46.dp).clip(RoundedCornerShape(13.dp)).background(Mint.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
                    NavIcon("cast", Mint, Modifier.size(24.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(state.device?.name.orEmpty(), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.error ?: if (state.playing) "正在播放" else "已暂停", color = if (state.error != null) StudioColors.Orange else Muted,
                        fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (expand != null) RemoteToolbarKey("fullscreen", "展开投屏控制", Modifier.width(44.dp), true) { expand() }
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(StudioColors.Subtle).padding(if (tight) 8.dp else 14.dp),
                verticalArrangement = Arrangement.spacedBy(if (tight) 4.dp else 8.dp)) {
                Text(media?.title.orEmpty(), fontWeight = FontWeight.SemiBold, maxLines = if (tight) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (!live) CastTimeline(controls)
            }
            if (landscape) {
                CastRemoteMenuBlock("tune", "切换线路", info?.lines?.firstOrNull { it.id == info.lineId }?.name.orEmpty(), lineAvailable, tight) { press { picker = "lines" } }
                CastRemoteMenuBlock(if (live) "channels" else "episodes", mediaLabel,
                    if (live) info?.movie?.name.orEmpty() else episodes.getOrNull(info?.episode ?: -1)?.name.orEmpty(), mediaAvailable, tight) { press { picker = "media" } }
            }
        }
    }
    val keypad: @Composable (Modifier, Boolean) -> Unit = { modifier, landscape ->
        BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(StudioColors.Subtle).padding(12.dp)) {
            val padSize = if (landscape) minOf(maxHeight, maxWidth - 120.dp).coerceIn(144.dp, 220.dp)
                else (maxHeight - 200.dp).coerceIn(144.dp, 220.dp)
            val keySize = (padSize * .27f).coerceIn(44.dp, 56.dp)
            val okSize = (padSize * .33f).coerceIn(48.dp, 72.dp)
            val directionPad: @Composable () -> Unit = {
                Box(Modifier.size(padSize).clip(CircleShape).background(Brush.verticalGradient(listOf(Mint.copy(alpha = .20f), StudioColors.Surface)))
                    .border(1.dp, Mint.copy(alpha = .30f), CircleShape).testTag("cast-direction-pad")) {
                    RemoteKey("chevron-up", "向上", Modifier.align(Alignment.TopCenter).offset(y = 4.dp), ready && (live || volume != null), keySize = keySize) {
                        press { if (live) onStep(-1) else controls.volume((volume ?: 0) + 5) }
                    }
                    RemoteKey("left", if (live) "上一频道" else "快退", Modifier.align(Alignment.CenterStart).offset(x = 4.dp), ready && (live || state.durationMs > 0), keySize = keySize) {
                        press { if (live) onStep(-1) else controls.seek((state.positionMs - step).coerceAtLeast(0)) }
                    }
                    RemoteKey("ok", if (state.playing) "暂停" else "播放", Modifier.align(Alignment.Center), ready, primary = true, keySize = okSize) { press(controls.toggle) }
                    RemoteKey("chevron", if (live) "下一频道" else "快进", Modifier.align(Alignment.CenterEnd).offset(x = (-4).dp), ready && (live || state.durationMs > 0), keySize = keySize) {
                        press { if (live) onStep(1) else controls.seek((state.positionMs + step).coerceAtMost(state.durationMs)) }
                    }
                    RemoteKey("chevron-down", "向下", Modifier.align(Alignment.BottomCenter).offset(y = (-4).dp), ready && (live || volume != null), keySize = keySize) {
                        press { if (live) onStep(1) else controls.volume((volume ?: 0) - 5) }
                    }
                }
            }
            if (landscape) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(48.dp).height(padSize), verticalArrangement = Arrangement.SpaceBetween) {
                    RemoteToolbarKey("volume-mute", muteLabel, Modifier.fillMaxWidth(), ready && volume != null, selected = volume == 0) { press(::toggleMute) }
                    RemoteToolbarKey("exit", "断开投屏", Modifier.fillMaxWidth(), !state.stopping) { press { controls.stop(); back() } }
                }
                directionPad()
                Column(Modifier.width(48.dp).height(padSize), verticalArrangement = Arrangement.SpaceBetween) {
                    RemoteToolbarKey("volume-up", "提高音量", Modifier.fillMaxWidth(), ready && volume != null) { press { controls.volume((volume ?: 0) + 5) } }
                    RemoteToolbarKey("volume-down", "降低音量", Modifier.fillMaxWidth(), ready && volume != null) { press { controls.volume((volume ?: 0) - 5) } }
                }
            } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    RemoteToolbarKey("volume-mute", muteLabel, Modifier.width(48.dp), ready && volume != null, selected = volume == 0) { press(::toggleMute) }
                    RemoteToolbarKey("exit", "断开投屏", Modifier.width(48.dp), !state.stopping) { press { controls.stop(); back() } }
                }
                Spacer(Modifier.weight(1f))
                directionPad()
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RemoteToolbarKey("volume-down", "降低音量", Modifier.weight(1f), ready && volume != null) { press { controls.volume((volume ?: 0) - 5) } }
                    RemoteToolbarKey("volume-up", "提高音量", Modifier.weight(1f), ready && volume != null) { press { controls.volume((volume ?: 0) + 5) } }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RemoteToolbarKey("tune", "切换线路", Modifier.weight(1f), lineAvailable) { press { picker = "lines" } }
                    RemoteToolbarKey(if (live) "channels" else "episodes", mediaLabel, Modifier.weight(1f), mediaAvailable) { press { picker = "media" } }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = 680.dp)) {
        val landscape = maxWidth >= 560.dp
        val tight = maxHeight < 300.dp
        if (landscape) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.weight(.45f)) { infoCard(true, tight) }
            keypad(Modifier.weight(.55f).fillMaxHeight(), true)
        } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            infoCard(false, false)
            keypad(Modifier.weight(1f), false)
        }
    }
    if (picker.isNotEmpty() && info != null) StudioPopup(if (picker == "lines") "切换线路" else if (live) "频道列表" else "选集", { picker = "" }) { dismiss ->
        val options = Modifier.fillMaxWidth().heightIn(max = 360.dp)
        when {
            picker == "lines" -> SettingsChoices(info.lines, info.lines.firstOrNull { it.id == info.lineId }, { it?.name.orEmpty() }, { "" }, options) {
                line -> line?.let { dismiss { onLine(it.id) } }
            }
            live -> SettingsChoices(channels, channels.firstOrNull { "live:" + it.id == info.movie.id }, { it?.name.orEmpty() }, { it?.group.orEmpty() }, options) {
                channel -> channel?.let { dismiss { onChannel(it) } }
            }
            else -> SettingsChoices(episodes.indices.toList(), info.episode, { episodes[it].name }, { "" }, options) { index -> dismiss { onEpisode(index) } }
        }
    }
}

@Composable
private fun CastRemoteMenuBlock(icon: String, title: String, value: String, enabled: Boolean, tight: Boolean, click: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = if (tight) 48.dp else 56.dp).clip(shape).background(StudioColors.Subtle)
        .tvRowFocus(shape).semantics { contentDescription = title }.clickable(enabled = enabled, role = Role.Button, onClick = click)
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NavIcon(icon, if (enabled) Mint else Muted, Modifier.size(22.dp))
        Text(title, fontSize = 14.sp, color = if (enabled) Color.White else Muted)
        Text(value, Modifier.weight(1f), color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
        NavIcon("chevron", Muted, Modifier.size(14.dp))
    }
}

@Composable
private fun RemoteKey(icon: String, label: String, modifier: Modifier, enabled: Boolean, primary: Boolean = false, keySize: androidx.compose.ui.unit.Dp = if (primary) 64.dp else 54.dp, click: () -> Unit) {
    val color = if (primary) Mint else StudioColors.Surface
    Box(modifier.size(keySize).clip(CircleShape).background(color.copy(alpha = if (enabled) 1f else .55f))
        .tvRowFocus(CircleShape).border(1.dp, StudioColors.Hairline, CircleShape)
        .semantics { contentDescription = label }.clickable(enabled = enabled, role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center) {
        if (primary) Text("OK", color = if (enabled) Color.White else Muted, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        else NavIcon(icon, if (enabled) Color.White else Muted, Modifier.size(22.dp))
    }
}
@Composable
private fun RemoteToolbarKey(icon: String, label: String, modifier: Modifier, enabled: Boolean, selected: Boolean = false, grouped: Boolean = false, click: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.height(48.dp).clip(shape).background(if (selected) Mint.copy(alpha = .18f) else if (grouped) Color.Transparent else StudioColors.Surface).tvRowFocus(shape)
        .semantics { contentDescription = label; this.selected = selected }.clickable(enabled = enabled, role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        NavIcon(icon, if (!enabled) Muted else if (icon == "exit") StudioColors.Orange else Mint, Modifier.size(22.dp))
    }
}

@Composable
private fun CastTimeline(controls: CastControls) {
    val state = controls.state
    var scrub by remember(state.media?.info?.url) { mutableStateOf<Long?>(null) }
    Column {
        PlayerTimeline(state.positionMs, state.durationMs, controls.seek, Modifier.fillMaxWidth(), onScrub = { scrub = it },
            enabled = !state.connecting && !state.stopping && state.durationMs > 0)
        Text(if (state.positionKnown) "${timeLabel(scrub ?: state.positionMs)} / ${timeLabel(state.durationMs)}" else "设备尚未返回进度", color = Muted, fontSize = 11.sp)
    }
}

@Composable
internal fun CastPlaybackHud(controls: CastControls, modifier: Modifier = Modifier) {
    val state = controls.state
    Column(modifier.widthIn(max = 360.dp).clip(RoundedCornerShape(20.dp)).background(StudioColors.Surface.copy(alpha = .96f)).padding(16.dp).testTag("cast-playback-hud"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NavIcon("cast", Mint, Modifier.size(24.dp))
            Text("投屏至 ${state.device?.name.orEmpty()}", Modifier.weight(1f), color = StudioColors.Primary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(if (state.connecting) "正在续投…" else if (state.ended) "播放结束" else if (state.transport == "TRANSITIONING") "设备缓冲中" else if (state.playing) "正在播放" else "已暂停", color = Mint, fontSize = 11.sp)
        if (state.media?.info?.isLive == false) CastTimeline(controls)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FocusButton("控制", compact = true, onClick = { controls.open(null) })
            FocusButton("回到本机", compact = true, enabled = !state.stopping, onClick = controls.stop)
        }
        state.error?.let { Text(it, color = StudioColors.Orange, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}
