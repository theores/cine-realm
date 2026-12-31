package com.watchtv.ui

import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.watchtv.data.*
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LiveGuideUiState(val schedules: Map<String, ChannelSchedule> = emptyMap(), val loading: Boolean = false,
    val failed: Boolean = false, val nowMs: Long = 0, val refresh: () -> Unit = {}) {
    fun hint(channel: LiveChannel) = hint(channel.id, channel.epgUrls.isNotEmpty())
    internal fun hint(channelId: String, hasGuideSource: Boolean) = when {
        !hasGuideSource -> "订阅未提供节目单"
        loading -> "节目单加载中"
        failed -> "节目单暂不可用"
        schedules[channelId] == null -> "未匹配到节目单"
        else -> "当前暂无节目"
    }
}
internal val LocalDayGuide = compositionLocalOf<suspend (String) -> ChannelSchedule?> { { null } }
val LocalLiveGuide = compositionLocalOf { LiveGuideUiState() }

@Composable
fun LiveGuideScope(state: LiveState, model: LiveSourceViewModel, content: @Composable () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val active = LocalPageActive.current
    LaunchedEffect(model, lifecycle, active, state.channels) {
        if (active) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { model.updateGuideClock(); model.refreshGuides(force = false); delay(30_000) }
        }
    }
    CompositionLocalProvider(LocalDayGuide provides model::dayGuide, LocalLiveGuide provides LiveGuideUiState(state.schedules, state.epgBusy, state.epgFailed,
        state.guideNowMs) { model.refreshGuides() }, content = content)
}

private val preferredLogos = LruCache<String, String>(256)

@Composable
fun ChannelLogo(urls: List<String>, name: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val key = remember(urls) { urls.joinToString("|") }
    val candidates = remember(urls) { (listOfNotNull(preferredLogos.get(key)?.takeIf { it in urls }) + urls).filter(String::isNotBlank).distinct() }
    var index by remember(candidates) { mutableIntStateOf(0) }
    var loaded by remember(candidates, index) { mutableStateOf(false) }
    val url = candidates.getOrNull(index)
    val active = LocalPageActive.current
    val request = remember(context, url) { url?.let { PosterRepository.request(context, it, PosterSize.LOGO, crossfadeMillis = ArtworkFadeMillis) } }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(StudioColors.Subtle).semantics {
        stateDescription = if (loaded) "台标已加载" else if (url == null) "暂无台标" else "台标加载中"
    }, contentAlignment = Alignment.Center) {
        if (!loaded) NavIcon("live", StudioColors.Tertiary, Modifier.size(18.dp))
        if (request != null && (active || loaded)) AsyncImage(request, "${name}台标", modifier = Modifier.fillMaxSize().padding(3.dp), imageLoader = PosterRepository.get(context),
            contentScale = ContentScale.Fit, onSuccess = { loaded = true; url?.let { preferredLogos.put(key, it) } }, onError = { index++ })
    }
}

internal fun channelLogos(channel: LiveChannel, guide: LiveGuideUiState) = (channel.logoCandidates + listOfNotNull(guide.schedules[channel.id]?.icon))
    .filter(String::isNotBlank).distinct()
internal fun programmeTime(time: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(time))
internal fun currentProgramme(schedule: ChannelSchedule?, now: Long, hint: String) = schedule?.current(now)?.let { "正播：${it.title}" } ?: hint
internal fun nextProgramme(schedule: ChannelSchedule?, now: Long) = schedule?.next(now)?.let { "接下来 ${programmeTime(it.startMs)}：${it.title}" }.orEmpty()

internal data class ProgrammeSummary(val current: String, val next: String, val fraction: Float?)

internal fun ChannelPresentation.programmeSummary(now: Long): ProgrammeSummary {
    val show = schedule?.current(now)
    return ProgrammeSummary(
        show?.let { "正播：${it.title}" } ?: programme.ifBlank { epgHint },
        nextProgramme(schedule, now),
        show?.let { ((now - it.startMs).toFloat() / (it.endMs - it.startMs).coerceAtLeast(1L)).coerceIn(0f, 1f) }
    )
}

internal fun programmeStatus(start: Long, end: Long, now: Long) = when {
    end <= now -> "已播出"
    start <= now -> "正在播出"
    else -> "待播出"
}

@Composable
internal fun ChannelProgrammeText(current: String, next: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(current, color = StudioColors.Secondary, fontSize = if (LocalWideMode.current) (24 * LocalStudioScale.current).sp else 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (next.isNotBlank()) Text(next, color = StudioColors.Tertiary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun LiveChannelRow(channel: LiveChannel, selected: Boolean, modifier: Modifier = Modifier,
    onMoveLeft: (() -> Boolean)? = null, onGuide: () -> Unit, onPlay: () -> Unit) {
    val guide = LocalLiveGuide.current
    LiveChannelCard(ChannelPresentation(channel.name, channel.group, id = channel.id, logos = channelLogos(channel, guide),
        schedule = guide.schedules[channel.id], epgHint = guide.hint(channel)), selected, modifier, onMoveLeft, onGuide, onPlay)
}

@Composable
internal fun GuideButton(name: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Box(modifier.size(if (LocalTvMode.current) 36.dp else 40.dp)
        .semantics { contentDescription = "查看${name}节目单" }
        .onFocusChanged { focused = it.isFocused }.focusLift(focused)
        .background(if (focused) StudioColors.Selected else Color.Transparent, shape)
        .remoteHighlight(focused, shape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        NavIcon("guide", if (focused) Color.White else StudioColors.Secondary, Modifier.size(19.dp))
    }
}

@Composable
internal fun LiveGuideDialog(name: String, logos: List<String>, schedule: ChannelSchedule?, hint: String, channelId: String = "", onDismiss: () -> Unit) {
    val guide = LocalLiveGuide.current
    val now = guide.nowMs.takeIf { it > 0 } ?: System.currentTimeMillis()
    val fetch = LocalDayGuide.current
    var day by remember(channelId) { mutableStateOf<ChannelSchedule?>(null) }
    var failed by remember(channelId) { mutableStateOf(false) }
    var request by remember(channelId) { mutableIntStateOf(0) }
    val today = remember(now / 60_000) { SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date(now)) }
    var fetching by remember(channelId, today, request) { mutableStateOf(channelId.isNotEmpty()) }
    LaunchedEffect(channelId, today, request) {
        if (channelId.isEmpty()) return@LaunchedEffect
        failed = false
        try { day = fetch(channelId) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { fetching = false }
    }
    val programmes = remember(day, schedule, now / 60_000) {
        day?.today(now).orEmpty().ifEmpty { schedule?.today(now).orEmpty() }
    }
    val programmeKeys = remember(programmes) {
        val occurrences = mutableMapOf<Long, Int>()
        programmes.map { programme ->
            val count = occurrences[programme.startMs] ?: 0
            occurrences[programme.startMs] = count + 1
            "${programme.startMs}|$count"
        }
    }
    val list = rememberLazyListState()
    val programmeFocus = remember { FocusRequester() }
    val remote = LocalRemoteControls.current || LocalTvMode.current
    val compact = LocalTvMode.current && LocalCompactHome.current
    val guideTiles = rememberTiles(TileKind.PROGRAMME,1,channelId + today)
    val initialIndex = programmes.indexOfLast { it.startMs <= now }.coerceAtLeast(0)
    var userMoved by remember(channelId, name, today) { mutableStateOf(false) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) userMoved = true }
    val anchor = programmes.getOrNull(initialIndex)?.startMs
    LaunchedEffect(channelId, name, today, programmes.firstOrNull()?.startMs, anchor, initialIndex, remote, userMoved) {
        if (!userMoved && programmes.isNotEmpty()) {
            if (compact) guideTiles.jump(initialIndex) else list.scrollToItem(initialIndex)
            if (remote) { withFrameNanos { }; runCatching { programmeFocus.requestFocus() } }
        }
    }
    PlaybackDrawerDialog(onDismiss, sidePanel = true) { close ->
        Column(Modifier.fillMaxSize().testTag("live-programme-dialog")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ChannelLogo(logos, name, Modifier.size(36.dp))
                Column(Modifier.weight(1f)) {
                    Text("$name · 节目单", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date(now)), color = Muted, fontSize = 12.sp)
                }
                PopupCloseButton(close)
            }
            if (day == null && (schedule?.stale == true || ((guide.failed || failed) && schedule == null))) Text(
                if (schedule != null) "节目单更新失败，正在显示缓存" else "节目单暂不可用",
                Modifier.padding(top = 12.dp), color = StudioColors.Orange, fontSize = 11.sp)
            if (failed && !fetching) FocusButton("重试加载全天节目", compact = true) { request++ }
            if (programmes.isEmpty()) Text(when { fetching || guide.loading -> "正在加载节目单…"; schedule != null -> "今日暂无节目单"; else -> hint.ifBlank { "今日暂无节目单" } }, Modifier.padding(vertical = 28.dp), color = Muted, fontSize = 13.sp)
            else if (compact) {
                val entries = remember(programmes,now) {
                    val clock = SimpleDateFormat("HH:mm",Locale.getDefault())
                    programmes.mapIndexed { i,p ->
                        val current = p.startMs <= now && p.endMs > now
                        TvTile(programmeKeys[i],p.title,line = clock.format(Date(p.startMs)),
                            next = programmeStatus(p.startMs,p.endMs,now),
                            playing = current)
                    }
                }
                TvTiles(guideTiles,entries,Modifier.weight(1f).fillMaxWidth().padding(vertical = 14.dp)
                    .testTag("live-programme-list").focusRequester(programmeFocus), onChange = { userMoved = true })
            }
            else LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().padding(vertical = 14.dp).testTag("live-programme-list")
                .onPreviewKeyEvent {
                    if (it.nativeKeyEvent.keyCode in android.view.KeyEvent.KEYCODE_DPAD_UP..android.view.KeyEvent.KEYCODE_DPAD_DOWN) userMoved = true
                    false
                }, state = list,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(programmes, key = { index, _ -> programmeKeys[index] }) { index, programme ->
                    val current = programme.startMs <= now && programme.endMs > now
                    var focused by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().then(if (index == initialIndex) Modifier.focusRequester(programmeFocus) else Modifier)
                        .onFocusChanged { focused = it.isFocused }.focusable().clip(RoundedCornerShape(10.dp))
                        .background(if (current) Mint.copy(alpha = .12f) else StudioColors.Subtle)
                        .border(if (focused) 2.dp else 0.dp, if (focused) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
                        .padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(programmeTime(programme.startMs), color = if (current) Mint else Muted, fontSize = 13.sp)
                        Column(Modifier.weight(1f)) {
                            Text(programme.title, color = if (programme.endMs <= now) Muted else StudioColors.Primary, fontSize = 14.sp)
                            Text(programmeStatus(programme.startMs,programme.endMs,now), color = if (current) Mint else StudioColors.Tertiary, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}
