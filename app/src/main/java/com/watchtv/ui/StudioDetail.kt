package com.watchtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.data.PosterSize

@Composable
fun StudioDetailContent(state: AppState, onBack: () -> Unit, onPlay: () -> Unit, onFavorite: () -> Unit,
    onSelect: (String, Int, Boolean) -> Unit) = StudioDetailContent(state, onBack, onPlay, onFavorite, onSelect, onPlay, null)

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun StudioDetailContent(state: AppState, onBack: () -> Unit, onPlay: () -> Unit, onFavorite: () -> Unit,
    onSelect: (String, Int, Boolean) -> Unit, onFullscreen: () -> Unit,
    previewContent: (@Composable () -> Unit)?) {
    val info = state.detail ?: return
    val wide = LocalWideMode.current
    val unit = if (wide) LocalStudioScale.current else 1f
    val movie = info.movie
    val first = remember { FocusRequester() }
    val tv = LocalTvMode.current
    val remote = tv || LocalRemoteControls.current
    val fullscreenFocus = remember { FocusRequester() }.takeIf { tv && wide }
    var fullscreenReady by remember { mutableStateOf(false) }
    var previewFocused by remember { mutableStateOf(false) }
    val previewFocus = if (tv) (if (fullscreenFocus == null) Modifier.focusRequester(first) else Modifier)
        .onFocusChanged { previewFocused = it.hasFocus }
        .onPreviewKeyEvent {
            it.type == KeyEventType.KeyDown && it.key == Key.DirectionRight &&
                runCatching { fullscreenFocus?.requestFocus() }.getOrNull() == true
        }.focusGroup() else Modifier
    val canEnterFullscreen = !state.busy && info.url.isNotBlank()
    LaunchedEffect(movie.id, remote, fullscreenFocus, fullscreenReady, canEnterFullscreen, state.backNavigationId) {
        if (remote && (fullscreenFocus == null || (fullscreenReady && canEnterFullscreen))) {
            withFrameNanos { }
            val target = fullscreenFocus ?: first
            if (!target.requestFocus() && fullscreenFocus != null) {
                withFrameNanos { }
                target.requestFocus()
            }
        }
    }
    val line = info.lines.find { it.id == info.lineId } ?: info.lines.firstOrNull()
    var expanded by remember(movie.id) { mutableStateOf(false) }
    val record = state.history.find { it.movie.id == movie.id && it.lineId == info.lineId && it.episode == info.episode }
    val preview: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (previewContent != null) previewContent() else {
                val autoPlayPending = state.detailAutoPlay
                Box(Modifier.fillMaxSize().testTag("detail-preview-surface").clickable(role = Role.Button, onClick = if (wide) onFullscreen else onPlay)) {
                    if (!autoPlayPending) {
                        StudioPoster(movie, Modifier.fillMaxSize(), true, PosterSize.BACKDROP)
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .25f)))
                    }
                }
                InlinePlayerControls(false, state.resumeMs, record?.durationMs ?: 0L, if (wide) onFullscreen else onPlay, onFullscreen,
                    onBack = if (wide) null else onBack)
            }
        }
    }
    val heading: @Composable () -> Unit = {
        Column(Modifier.testTag("detail-heading")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(movie.name, Modifier.weight(1f), fontSize = if (wide) (54 * unit).sp else 22.sp,
                    lineHeight = if (wide) (65 * unit).sp else 27.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (movie.score.isNotBlank()) StudioBadge("${movie.score}分", Modifier.padding(start = 8.dp), gold = true)
                if (!wide) {
                    Spacer(Modifier.width(12.dp))
                    FavoriteButton(state.favorites.any { it.id == movie.id }, padding = PaddingValues(horizontal = 10.dp, vertical = 7.dp), radius = 16.dp, onClick = onFavorite)
                }
            }
            Text(listOf(movie.year, movie.area, movie.category, movie.cardBadge).filter(String::isNotBlank).joinToString(" · "),
                Modifier.padding(top = if (wide) (12 * unit).dp else 4.dp), color = Muted, fontSize = if (wide) (26 * unit).sp else 12.sp, maxLines = 2)
        }
    }
    val synopsis: @Composable () -> Unit = {
        val pending = state.busy && info.lines.isEmpty()
        Column {
            Text(if (pending) "" else movie.description.ifBlank { "暂无简介" }, Modifier.fillMaxWidth().padding(top = if (wide) (16 * unit).dp else 4.dp)
                .then(if (wide || pending) Modifier.heightIn(min = if (wide) (103.5f * unit).dp else 58.5.dp) else Modifier).testTag("detail-synopsis"),
                color = if (wide) StudioColors.Tertiary else Muted, fontSize = if (wide) (23 * unit).sp else 13.sp,
                lineHeight = if (wide) (34.5f * unit).sp else 19.5.sp, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            Box(if (wide) Modifier.height(24.dp) else Modifier) {
                if (!pending && movie.description.length > 100) Text(if (expanded) "收起 >" else "展开 >", Modifier.clickable { expanded = !expanded }.padding(top = 4.dp), color = Mint, fontSize = 12.sp)
            }
        }
    }
    val metadata: @Composable () -> Unit = {
        Column {
            heading()
            synopsis()
            if (wide) Row(Modifier.padding(top = (26 * unit).dp), horizontalArrangement = Arrangement.spacedBy((20 * unit).dp)) {
                FocusButton("▶ 全屏播放", modifier = if (fullscreenFocus != null) Modifier.onGloballyPositioned { fullscreenReady = true } else Modifier,
                    requester = fullscreenFocus, primary = true, enabled = canEnterFullscreen, fontSize = (24 * unit).sp, radius = (16 * unit).dp,
                    padding = PaddingValues(horizontal = (36 * unit).dp, vertical = (14 * unit).dp), onClick = onFullscreen)
                FavoriteButton(state.favorites.any { it.id == movie.id }, compact = false, fontSize = (24 * unit).sp, radius = (16 * unit).dp,
                    padding = PaddingValues(horizontal = (30 * unit).dp, vertical = (14 * unit).dp), onClick = onFavorite)
            }
        }
    }
    val sourcesState = rememberLazyListState()
    val displayLines = remember(info.lines, state.lineProbes) { com.watchtv.data.sortedPlaybackLines(info.lines, state.lineProbes) }
    var lastCompletion by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.lineProbeCompletion, movie.id, displayLines.isNotEmpty()) {
        if (lastCompletion != state.lineProbeCompletion && displayLines.isNotEmpty()) {
            sourcesState.scrollToItem(0)
            lastCompletion = state.lineProbeCompletion
        }
    }
    val sources: @Composable () -> Unit = {
        Column {
            Row(Modifier.fillMaxWidth().padding(bottom = if (wide) (12 * unit).dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (wide) "播放线路切换" else "播放线路", Modifier.weight(1f),
                    fontSize = if (wide) (26 * unit).sp else 14.sp, fontWeight = FontWeight.Bold)
                if (state.probingLines) {
                    Text("测速中…", color = Mint, fontSize = if (wide) (18 * unit).sp else 11.sp)
                } else if (state.lineProbes.isNotEmpty()) {
                    Text("已测速 ${state.lineProbes.size}/${info.lines.size}", color = Muted, fontSize = if (wide) (18 * unit).sp else 11.sp)
                }
            }
            LazyRow(Modifier.fillMaxWidth().testTag("detail-lines"), state = sourcesState,
                horizontalArrangement = Arrangement.spacedBy(if (wide) (16 * unit).dp else 8.dp)) {
                items(displayLines, key = { it.id }) { source ->
                    val probe = state.lineProbes[source.id]
                    val speedBadge = com.watchtv.data.probeDisplay(probe, state.probingLines)
                    val speedColor = when {
                        probe?.elapsedMs != null && probe.elapsedMs < 300 -> Color(0xFF34D399)
                        probe?.elapsedMs != null && probe.elapsedMs < 900 -> StudioColors.Orange
                        probe?.elapsedMs != null -> Muted
                        else -> Muted
                    }
                    LineChip(
                        name = source.name,
                        speedBadge = speedBadge,
                        speedColor = speedColor,
                        selected = source.id == line?.id,
                        enabled = !state.busy,
                        wide = wide,
                        unit = unit,
                    ) { onSelect(source.id, info.episode.coerceAtMost(source.episodes.lastIndex), false) }
                }
            }
        }
    }
    val episodes: @Composable () -> Unit = {
        val labels = remember(line?.episodes) { line?.episodes.orEmpty().mapIndexed { i, ep -> episodeLabel(i, ep.name) } }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(bottom = if (wide) (12 * unit).dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (wide) "选集轨道 (${line?.episodes?.size ?: 0} 集)" else "选集 (${line?.episodes?.size ?: 0})",
                    Modifier.weight(1f), fontSize = if (wide) (26 * unit).sp else 14.sp, fontWeight = FontWeight.Bold)
            }
            val spacing = if (wide) (16 * unit).dp else 8.dp
            val chips: @Composable () -> Unit = {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(if (wide) 4.dp else 0.dp)) {
                    val height = if (wide) (64 * unit).dp.coerceAtLeast(40.dp) else 42.dp
                    val longest = remember(labels) { labels.maxOfOrNull { it.length } ?: 2 }
                    val textWidth = with(androidx.compose.ui.platform.LocalDensity.current) {
                        (if (longest <= 3) 26 else (longest * 14).coerceAtMost(144)).sp.toDp()
                    }
                    val minimum = maxOf(height, textWidth + 14.dp)
                    val columns = ((maxWidth + spacing) / (minimum + spacing)).toInt().coerceAtLeast(1)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (start in labels.indices step columns) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                                repeat(columns) { col ->
                                    val i = start + col
                                    if (i < labels.size) EpisodeCell(labels[i], info.episode == i, height, Modifier.weight(1f)) {
                                        onSelect(line!!.id, i, true)
                                    } else Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
            if (labels.isEmpty()) Text("暂无可用剧集", color = Muted, fontSize = 12.sp)
            else if (wide) Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("tv-detail-episodes")) { chips() }
            else chips()
        }
    }
    if (wide) Column(Modifier.fillMaxSize().brandBackdrop(wide = true, vivid = false)) {
        TvTopBar(state, onBack, "影视详情 · ${movie.name}", first)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val heroHeight = maxHeight * .55f
            Column(Modifier.fillMaxSize().padding(start = (60 * unit).dp, end = (60 * unit).dp, top = (12 * unit).dp, bottom = (20 * unit).dp)) {
                Row(Modifier.height(heroHeight).fillMaxWidth().testTag("tv-detail-hero").padding(bottom = (20 * unit).dp),
                    horizontalArrangement = Arrangement.spacedBy((36 * unit).dp)) {
                    val shape = RoundedCornerShape((24 * unit).dp)
                    Box(Modifier.weight(1f).fillMaxHeight().clip(shape).then(previewFocus)
                        .then(if (previewFocused) Modifier.border((3 * unit).dp, Color.White, shape) else Modifier)) { preview() }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { metadata() }
                }
                sources()
                Spacer(Modifier.height((16 * unit).dp))
                Box(Modifier.weight(1f).fillMaxWidth()) { episodes() }
            }
        }
    } else Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).then(previewFocus)) { preview() }
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) { heading() }
        LazyColumn(Modifier.weight(1f).testTag("detail-scroll"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            item { synopsis() }
            item { sources() }
            item { episodes() }
        }
    }
}

@Composable
private fun LineChip(
    name: String,
    speedBadge: String,
    speedColor: Color,
    selected: Boolean,
    enabled: Boolean,
    wide: Boolean,
    unit: Float,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    val bg = when {
        selected -> Color(0xff245fb3)
        else -> StudioColors.Surface3
    }
    Row(
        Modifier.height(if (wide) (48 * unit).dp else 36.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(bg)
            .border(.5.dp, StudioColors.Hairline, shape).remoteHighlight(focused, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (wide) (18 * unit).dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (wide) (8 * unit).dp else 6.dp),
    ) {
        Text(
            name,
            color = Color.White,
            fontSize = if (wide) (20 * unit).sp else 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
        if (speedBadge.isNotEmpty()) {
            Text(
                speedBadge,
                Modifier.clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = .28f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                color = if (selected) Color.White else speedColor,
                fontSize = if (wide) (14 * unit).sp else 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun EpisodeCell(label: String, selected: Boolean, height: androidx.compose.ui.unit.Dp, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(modifier.pressMotion().heightIn(min = height)
        .onFocusChanged { focused = it.isFocused }.clip(ControlShape).remoteHighlight(focused, ControlShape)
        .background(if (selected) Color(0xff245fb3) else Panel)
        .border(.65.dp, StudioColors.Hairline, ControlShape)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 5.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
