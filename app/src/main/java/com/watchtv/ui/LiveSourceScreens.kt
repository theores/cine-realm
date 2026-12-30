package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.watchtv.data.PlayInfo

@Composable
fun LiveScreen(onPlay: (PlayInfo) -> Unit, onManageSources: () -> Unit,
    onPreview: (PlayInfo) -> Unit = onPlay, previewContent: (@Composable () -> Unit)? = null,
    selectedChannelId: String? = null) {
    val model: LiveSourceViewModel = liveSourceModel()
    val active = LocalPageActive.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val initial = remember(model) { model.state.value }
    val state by produceState(initial, model, lifecycle, active) {
        if (active) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.state.collect { value = it }
        }
    }
    val wide = LocalWideMode.current
    LaunchedEffect(model, active) { if (active) model.refreshIfNeeded() }
    if (state.channels.isEmpty()) {
        if (state.busy) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ActivitySpinner() }
            return
        }
        val configured = state.sources.isNotEmpty() || state.error != null
        PageEmptyState("live",
            if (!configured) "暂无直播频道" else "暂时无法加载直播",
            state.error ?: "稍后再试，或刷新频道列表", Modifier.fillMaxSize()) {
            FocusButton("刷新频道", primary = true, enabled = !state.busy, onClick = { model.refresh() })
        }
    } else Column(Modifier.fillMaxSize()) {
        if (state.error != null) Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(state.error!!, Modifier.weight(1f), color = StudioColors.Orange, fontSize = 11.sp)
            FocusButton("重试", compact = true, enabled = !state.busy, onClick = { model.refresh() })
        }
        LiveGuideScope(state, model) {
            Box(Modifier.weight(1f)) { StudioLiveContent(state.catalog, previewContent, selectedChannelId) { item ->
                state.channels.find { it.id == item.id }?.playInfo()?.let { if (wide) onPlay(it) else onPreview(it) }
            } }
        }
    }
}
