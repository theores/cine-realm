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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.data.PosterSize

@Composable
internal fun DetailSynopsis(description: String, pending: Boolean, expanded: Boolean, toggle: () -> Unit) {
    val wide = LocalWideMode.current
    val unit = LocalStudioScale.current
    val style = androidx.compose.material3.LocalTextStyle.current.copy(
        color = StudioColors.Secondary, fontSize = if (wide) (25 * unit).sp else 14.sp,
        lineHeight = if (wide) (34.5f * unit).sp else 19.5.sp)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = if (wide) (16 * unit).dp else 4.dp)) {
        val width = constraints.maxWidth
        val body = if (pending) "" else description.trimEnd()
        val action = SpanStyle(color = Mint, fontWeight = FontWeight.Medium)
        val collapsed = remember(measurer, width, style, body) {
            fun layout(text: AnnotatedString) = measurer.measure(text, style, maxLines = 3, constraints = Constraints(maxWidth = width))
            val initial = layout(AnnotatedString(body))
            if (!initial.hasVisualOverflow) null else {
                // Reserve the actual measured width of the inline tail, including CJK font fallback.
                fun preview(end: Int) = buildAnnotatedString {
                    val safe = if (end > 0 && body[end - 1].isHighSurrogate()) end - 1 else end
                    append(body.take(safe).trimEnd())
                    append("…\u00a0")
                    withStyle(action) { append("展开") }
                }
                var low = 0
                var high = initial.getLineEnd(initial.lineCount - 1, visibleEnd = true)
                while (low < high) {
                    val middle = (low + high + 1) ushr 1
                    if (layout(preview(middle)).hasVisualOverflow) high = middle - 1 else low = middle
                }
                preview(low)
            }
        }
        val text = when {
            collapsed == null -> AnnotatedString(body)
            !expanded -> collapsed
            else -> buildAnnotatedString {
                append(body)
                append("\u00a0")
                withStyle(action) { append("收起") }
            }
        }
        val click = if (collapsed == null) Modifier else Modifier.tvRowFocus()
            .clickable(onClickLabel = if (expanded) "收起简介" else "展开简介", onClick = toggle)
        Text(text, Modifier.fillMaxWidth().testTag("detail-synopsis").then(click)
            .then(if (wide) Modifier.heightIn(min = (112 * unit).dp) else Modifier),
            style = style, minLines = if (!wide && pending) 3 else 1, maxLines = if (expanded) Int.MAX_VALUE else 3)
    }
}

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
    val pending = state.busy && info.url.isBlank()
    // A requested player can still be absent while the navigation animation finishes.
    val starting = state.error == null && ((pending && state.detailAutoPlay) ||
        (state.detailPlaybackRequested && info.url.isNotBlank() && previewContent == null))
    val waitingForLines = pending && info.lines.isEmpty()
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
            if (previewContent != null) previewContent() else if (starting || info.url.isBlank()) {
                val card = usablePosterUrl(movie.picture)
                val backdrop = usablePosterUrl(movie.backdrop).ifBlank { card }
                if (backdrop.isNotEmpty()) PosterImage(backdrop, movie.name, Modifier.fillMaxSize(),
                    size = PosterSize.BACKDROP, placeholderCard = card)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = .62f)))))
                if (!wide) CircularBackButton(onBack, Modifier.align(Alignment.TopStart).padding(12.dp))
                if (starting) {
                    ActivitySpinner(Modifier.align(Alignment.Center).size(32.dp).testTag("detail-loading"))
                } else if (pending) {
                    var slow by remember(movie.id) { mutableStateOf(false) }
                    LaunchedEffect(movie.id) { kotlinx.coroutines.delay(350); slow = true }
                    if (slow) Row(Modifier.align(Alignment.BottomStart).padding(16.dp)
                        .testTag("detail-loading"), verticalAlignment = Alignment.CenterVertically) {
                        ActivitySpinner(Modifier.size(18.dp), color = Color.White)
                        Spacer(Modifier.width(9.dp))
                        Text(if (waitingForLines) "正在获取播放线路和选集" else "正在准备播放",
                            color = Color.White, fontSize = if (wide) (22 * unit).sp else 13.sp)
                    }
                } else if (state.error == null) {
                    Text("暂无可用播放地址", Modifier.align(Alignment.Center), color = Color.White)
                }
            } else {
                Box(Modifier.fillMaxSize().testTag("detail-preview-surface").clickable(role = Role.Button, onClick = if (wide) onFullscreen else onPlay)) {
                    StudioPoster(movie, Modifier.fillMaxSize(), true, PosterSize.BACKDROP)
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .25f)))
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
        val description = movie.description.ifBlank {
            listOfNotNull(movie.director.takeIf { it.isNotBlank() }?.let { "导演  $it" },
                movie.actor.takeIf { it.isNotBlank() }?.let { "主演  $it" }).joinToString("    ")
        }
        if (description.isNotBlank()) {
            DetailSynopsis(description, false, expanded) { expanded = !expanded }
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
        if (info.lines.isNotEmpty()) Column {
            Row(Modifier.fillMaxWidth().padding(bottom = if (wide) (12 * unit).dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("播放线路", Modifier.weight(1f),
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
    val labels = remember(line?.episodes) {
        line?.episodes.orEmpty().mapIndexed { i, ep -> episodeLabel(i, ep.name) }
    }
    val longest = remember(labels) { labels.maxOfOrNull { it.length } ?: 2 }
    val episodeList = rememberLazyListState()
    val episodes: @Composable () -> Unit = {
        val spacing = if (wide) (16 * unit).dp else 8.dp
        val height = if (wide) (64 * unit).dp.coerceAtLeast(40.dp) else 42.dp
        val textWidth = with(androidx.compose.ui.platform.LocalDensity.current) {
            (if (longest <= 3) 26 else (longest * 14).coerceAtMost(144)).sp.toDp()
        }
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val inset = if (wide) 4.dp else 16.dp
                val minimum = maxOf(if (wide) maxOf(height, (94 * unit).dp) else height, textWidth + 14.dp)
                val columns = ((maxWidth - inset * 2 + spacing) / (minimum + spacing)).toInt().coerceAtLeast(1)
                val title: @Composable () -> Unit = {
                    if (labels.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("选集 (${labels.size} 集)", fontSize = if (wide) (27 * unit).sp else 15.sp, fontWeight = FontWeight.Bold)
                    }
                    if (labels.isEmpty() && !state.busy && state.error == null) Text("暂无可用剧集", color = Muted, fontSize = 12.sp)
                }
                Column(Modifier.fillMaxSize()) {
                    if (wide) title()
                    LazyColumn(Modifier.fillMaxSize().testTag(if (wide) "tv-detail-episodes" else "detail-scroll"), state = episodeList,
                        contentPadding = if (wide) PaddingValues(inset) else PaddingValues(start = inset, end = inset, top = 16.dp, bottom = 40.dp)) {
                        if (!wide) {
                            item("synopsis", "synopsis") { Column(Modifier.padding(bottom = 20.dp)) { synopsis() } }
                            item("sources", "sources") { Column(Modifier.padding(bottom = 20.dp)) { sources() } }
                            item("title", "title") { Column { title() } }
                        }
                        items((labels.size + columns - 1) / columns, contentType = { "episodes" }) { row ->
                            Row(Modifier.fillMaxWidth().padding(top = if (row == 0) 0.dp else 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(spacing)) {
                                repeat(columns) { col ->
                                    val i = row * columns + col
                                    if (i < labels.size) EpisodeCell(labels[i], info.episode == i, height, Modifier.weight(1f), enabled = !pending) {
                                        onSelect(line!!.id, i, true)
                                    } else Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (wide) Column(Modifier.fillMaxSize()) {
        TvTopBar(state, onBack, "影视详情 · ${movie.name}", first)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val heroHeight = maxHeight * .55f
            Column(Modifier.fillMaxSize().padding(start = (60 * unit).dp, end = (60 * unit).dp, top = (12 * unit).dp, bottom = (20 * unit).dp)) {
                Row(Modifier.height(heroHeight).fillMaxWidth().testTag("tv-detail-hero").padding(bottom = (20 * unit).dp),
                    horizontalArrangement = Arrangement.spacedBy((36 * unit).dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().sheetSurface().then(previewFocus)
                        .then(if (previewFocused) Modifier.border((3 * unit).dp, Color.White, SheetShape) else Modifier)) { preview() }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { metadata() }
                }
                sources()
                Spacer(Modifier.height((16 * unit).dp))
                Box(Modifier.weight(1f).fillMaxWidth()) { episodes() }
            }
        }
    } else Column(Modifier.fillMaxSize()) {
        Box(Modifier.portraitPreview().then(previewFocus)) { preview() }
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) { heading() }
        Box(Modifier.weight(1f)) { episodes() }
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
        selected -> StudioColors.Selected
        else -> StudioColors.Surface3
    }
    Row(
        Modifier.height(if (wide) (56 * unit).dp else 38.dp).focusLift(focused, 1.035f)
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
            fontSize = if (wide) (23 * unit).sp else 13.sp,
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
internal fun EpisodeCell(label: String, selected: Boolean, height: androidx.compose.ui.unit.Dp, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(modifier.pressMotion().heightIn(min = height)
        .focusLift(focused, 1.035f).onFocusChanged { focused = it.isFocused }.clip(ControlShape).remoteHighlight(focused, ControlShape)
        .background(if (selected) StudioColors.Selected else Panel)
        .border(.65.dp, StudioColors.Hairline, ControlShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 5.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
