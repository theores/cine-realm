package com.watchtv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput

// Observe touch without consuming it. Scrolling, long-press and accessibility remain with clickable.
@Composable
internal fun Modifier.pressMotion(enabled: Boolean = true): Modifier {
    if (!enabled || !LocalInteractionEffects.current || LocalTvMode.current) return this
    var pressed by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(if (pressed) .965f else 1f,
        if (pressed) tween(90) else spring(dampingRatio = .78f, stiffness = 520f), label = "touch")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            pressed = true
            try { waitForUpOrCancellation() } finally { pressed = false }
        }
    }
}
