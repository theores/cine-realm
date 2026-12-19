package com.watchtv.ui

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.watchtv.data.Movie
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun rememberHeroAutoAdvance(movies: List<Movie>, active: Boolean, selected: () -> Int, paused: () -> Boolean,
    intervalMs: Long, advance: suspend (Int) -> Unit): MutableMap<String, Boolean> {
    val loaded = remember { mutableStateMapOf<String, Boolean>() }
    val ids = movies.map { it.id }
    LaunchedEffect(ids) { loaded.keys.toList().filter { it !in ids }.forEach { loaded.remove(it) } }
    val currentSelected by rememberUpdatedState(selected)
    val currentPaused by rememberUpdatedState(paused)
    val currentAdvance by rememberUpdatedState(advance)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pageActive = LocalPageActive.current
    LaunchedEffect(active, pageActive, ids, lifecycle, intervalMs) {
        if (active && pageActive && ids.size > 1) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow {
                if (!currentPaused()) currentSelected() else null
            }.collectLatest { index ->
                if (index != null) {
                    withTimeoutOrNull(intervalMs) { snapshotFlow { loaded[ids[index.mod(ids.size)]] == true }.first { it } }
                    delay(intervalMs)
                    currentAdvance(index)
                }
            }
        }
    }
    return loaded
}
