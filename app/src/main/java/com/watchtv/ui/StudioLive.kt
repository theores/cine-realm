package com.watchtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 只描述展示数据；没有配置直播服务时生产入口传空列表，不生成演示频道。
data class ChannelPresentation(val name: String, val group: String, val programme: String = "", val quality: String = "", val id: String = "$group|$name",
    val logos: List<String> = emptyList(), val schedule: com.watchtv.data.ChannelSchedule? = null, val epgHint: String = "暂无节目单",
    val hasGuideSource: Boolean? = null) {
    internal fun withGuide(guide: LiveGuideUiState): ChannelPresentation {
        val provided = hasGuideSource ?: return this
        val schedule = guide.schedules[id]
        val logo = schedule?.icon
        val images = if (!logo.isNullOrBlank() && logo !in logos) logos + logo else logos
        return copy(logos = images, schedule = schedule, epgHint = guide.hint(id, provided))
    }
}

class LiveCatalog internal constructor(internal val channels: List<ChannelPresentation>) {
    internal val grouped = channels.groupBy { it.group }
    internal val groups = grouped.keys.toList()
    internal val groupPositions = groups.withIndex().associate { (index, group) -> group to index }
}

@Composable
fun StudioLiveContent(channels: List<ChannelPresentation>, isPlaying: Boolean = false,
    previewContent: (@Composable () -> Unit)? = null, onSelect: (ChannelPresentation) -> Unit) {
    StudioLiveContent(remember(channels) { LiveCatalog(channels) }, previewContent, onSelect = onSelect)
}

@Composable
internal fun StudioLiveContent(catalog: LiveCatalog,
    previewContent: (@Composable () -> Unit)? = null, selectedChannelId: String? = null,
    onSelect: (ChannelPresentation) -> Unit) {
    val wide = LocalWideMode.current
    val tv = LocalTvMode.current
    val unit = if (wide) LocalStudioScale.current else 1f
    val channels = catalog.channels
    val grouped = catalog.grouped
    val groups = catalog.groups
    val columns = if (wide) 3 else 1
    val rows = remember(catalog, columns) {
        buildList {
            for ((group, members) in grouped) {
                add(group to emptyList<ChannelPresentation>())
                members.chunked(columns).forEach { add(group to it) }
            }
        }
    }
    val anchors = remember(rows) {
        rows.mapIndexedNotNull { index, (group, members) -> if (members.isEmpty()) group to index else null }.toMap()
    }
    val compact = wide && tv && LocalCompactHome.current
    val channelTiles = rememberTiles(TileKind.CHANNEL,3)
    val ordered = remember(grouped) { grouped.values.flatten() }
    val groupStarts = remember(ordered) { ordered.indices.reversed().associateBy { ordered[it].group } }
    fun jumpGroup(group: String) = channelTiles.jump(groupStarts[group] ?: 0)
    val selectedGroup = remember(groups) { mutableStateOf(groups.firstOrNull().orEmpty()) }
    var directoryFocused by remember { mutableStateOf(false) }
    val groupList = rememberLazyListState()
    val grid = rememberLazyListState()
    val groupFocus = remember(groups) { groups.associateWith { FocusRequester() } }
    val firstChannelFocus = remember(groups) { groups.associateWith { FocusRequester() } }
    val gridFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val pendingGroupPreview = remember { mutableStateOf<Job?>(null) }
    val active = LocalPageActive.current
    LaunchedEffect(rows, wide, active, compact) {
        if (!active) {
            pendingGroupPreview.value?.cancel()
            return@LaunchedEffect
        }
        if (compact) return@LaunchedEffect
        snapshotFlow { grid.firstVisibleItemIndex }.collect { index ->
            if (!active) return@collect
            if (tv && (directoryFocused || pendingGroupPreview.value?.isActive == true)) return@collect
            rows.getOrNull(index)?.let { (group, _) ->
                selectedGroup.value = group
                val at = catalog.groupPositions[group]
                if (at != null && groupList.layoutInfo.visibleItemsInfo.none { it.index == at }) groupList.scrollToItem(at)
            }
        }
    }
    PageReselectEffect { animated ->
        pendingGroupPreview.value?.cancel()
        if (compact) {
            channelTiles.jump(0)
            selectedGroup.value = groups.firstOrNull().orEmpty()
            groupList.scrollToItem(0)
        } else if (animated) {
            grid.animateScrollToItem(0)
            groupList.animateScrollToItem(0)
        } else {
            grid.scrollToItem(0)
            groupList.scrollToItem(0)
        }
    }
    val directory: @Composable () -> Unit = {
        LazyColumn(Modifier.fillMaxHeight().width(if (wide) (240 * unit).dp else 92.dp).testTag("live-directory")
            .then(if (wide) Modifier else Modifier.sheetSurface().padding(4.dp)).onFocusChanged { directoryFocused = it.hasFocus }.focusGroup(), state = groupList,
            contentPadding = if (wide) PaddingValues(top = (86 * unit).dp, bottom = (32 * unit).dp) else PaddingValues(0.dp),
            verticalArrangement = Arrangement.spacedBy(if (wide) (10 * unit).dp else 4.dp)) {
            items(groups, key = { it }) { group ->
                val currentGroup by remember(group, selectedGroup) { derivedStateOf { selectedGroup.value == group } }
                Box(Modifier.fillMaxWidth()) {
                FocusButton(group, Modifier.fillMaxWidth().onFocusChanged {
                    if (tv && it.isFocused && selectedGroup.value != group) {
                        selectedGroup.value = group
                        pendingGroupPreview.value?.cancel()
                        pendingGroupPreview.value = scope.launch {
                            delay(LiveGroupPreviewDelayMs)
                            if (compact) jumpGroup(group) else grid.requestScrollToItem(anchors[group] ?: 0)
                        }
                    }
                }.onPreviewKeyEvent {
                    if (wide && it.type == KeyEventType.KeyDown && it.key == Key.DirectionRight && channels.isNotEmpty()) {
                        pendingGroupPreview.value?.cancel()
                        scope.launch {
                            if (compact) {
                                jumpGroup(group)
                                gridFocus.requestFocus()
                                return@launch
                            }
                            grid.scrollToItem(anchors[group] ?: 0)
                            withFrameNanos { }
                            if (!runCatching { firstChannelFocus[group]?.requestFocus() == true }.getOrDefault(false)) {
                                gridFocus.requestFocus()
                            }
                        }
                        true
                    } else false
                }, requester = groupFocus[group], selected = !tv && currentGroup, compact = true,
                    fontSize = if (wide) (28 * unit).sp else 12.sp,
                    padding = PaddingValues(horizontal = if (wide) (16 * unit).dp else 8.dp, vertical = if (wide) (22 * unit).dp else 14.dp), onClick = {
                        selectedGroup.value = group
                        pendingGroupPreview.value?.cancel()
                        if (compact) jumpGroup(group) else scope.launch { grid.scrollToItem(anchors[group] ?: 0) }
                    })
                if (tv && currentGroup) Box(Modifier.align(Alignment.CenterStart).padding(start = 5.dp)
                    .width(3.dp).height(14.dp).background(Muted.copy(alpha = .55f)))
                }
            }
        }
    }
    val catalog: @Composable () -> Unit = {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(if (wide) (28 * unit).dp else 0.dp)) {
            Box(Modifier.then(if (wide) Modifier.testTag("tv-live-groups") else Modifier)) { directory() }
            Column(Modifier.weight(1f)) {
                if (channels.isEmpty()) Box(Modifier.weight(1f).padding(12.dp)) { LiveEmpty() }
                else if (compact) {
                    val guide = LocalLiveGuide.current
                    val data = remember(ordered, guide.schedules, guide.nowMs, guide.loading, guide.failed, selectedChannelId) {
                        val now = guide.nowMs.takeIf { it > 0 } ?: System.currentTimeMillis()
                        ordered.map { it.tile(guide,now,it.id == selectedChannelId) }
                    }
                    var showGuide by remember { mutableStateOf<String?>(null) }
                    showGuide?.takeIf { active }?.let { id ->
                        ordered.firstOrNull { it.id == id }?.withGuide(guide)?.let { channel ->
                            LiveGuideDialog(channel.name,channel.logos,channel.schedule,channel.epgHint,id) { showGuide = null }
                        }
                    }
                    TvTiles(channelTiles,data,Modifier.weight(1f).fillMaxWidth().padding(top = (76*unit).dp)
                        .testTag("tv-live-channels").focusRequester(gridFocus),
                        left = { groupFocus[selectedGroup.value]?.requestFocus() },
                        onHold = { showGuide = ordered[it].id },
                        onChange = { i ->
                            val group = ordered[i].group
                            if (selectedGroup.value != group) {
                                selectedGroup.value = group
                                val at = catalog.groupPositions[group]
                                if (at != null && groupList.layoutInfo.visibleItemsInfo.none { it.index == at })
                                    groupList.requestScrollToItem(at)
                            }
                        }) { onSelect(ordered[it]) }
                }
                else LazyColumn(Modifier.weight(1f).fillMaxWidth()
                    .padding(horizontal = if (wide) 0.dp else 12.dp, vertical = if (wide) 0.dp else 10.dp)
                    .testTag(if (wide) "tv-live-channels" else "mobile-live-channels")
                    .focusRequester(gridFocus).focusGroup(), state = grid, contentPadding = if (wide) PaddingValues(top = (86 * unit).dp, bottom = (32 * unit).dp) else PaddingValues(0.dp),
                    verticalArrangement = Arrangement.spacedBy(if (wide) (24 * unit).dp else 8.dp)) {
                    items(rows, key = { (group, members) -> members.firstOrNull()?.id ?: "group:" + group },
                        contentType = { (_, members) -> members.isEmpty() }) { (group, members) ->
                        if (members.isEmpty()) Text(group, Modifier.padding(vertical = 8.dp), color = Muted,
                            fontSize = if (wide) (28 * unit).sp else 12.sp, fontWeight = FontWeight.Bold)
                        else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (wide) (24 * unit).dp else 8.dp)) {
                            members.forEachIndexed { column, channel ->
                                LiveChannelCard(channel, selected = selectedChannelId == channel.id,
                                    modifier = Modifier.weight(1f).then(if (channel.id == grouped[group]?.firstOrNull()?.id)
                                        Modifier.focusRequester(firstChannelFocus.getValue(group)) else Modifier)
                                        .onFocusChanged { if (it.hasFocus) selectedGroup.value = group },
                                    onMoveLeft = if (wide && column == 0) ({
                                        runCatching { groupFocus[group]?.requestFocus() == true }.getOrDefault(false)
                                    }) else null, onPlay = { onSelect(channel) })
                            }
                            repeat(columns - members.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
    if (wide) catalog() else Column(Modifier.fillMaxSize().padding(bottom = 86.dp)) {
        Box(Modifier.portraitPreview()) {
            if (previewContent != null) previewContent() else LiveIdlePicture(Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.weight(1f)) { catalog() }
    }
}

@Composable
private fun LiveEmpty() {
    PageEmptyState("live", "还没有直播源", "服务器暂无频道和节目单", Modifier.fillMaxSize())
}

// 给遥控器连续换组留一个间隔，避免为经过的分组反复加载频道卡片。
internal const val LiveGroupPreviewDelayMs = 150L
