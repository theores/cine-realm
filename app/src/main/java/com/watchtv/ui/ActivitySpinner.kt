package com.watchtv.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@Composable
internal fun ActivitySpinner(modifier: Modifier = Modifier, color: Color = Color.White) {
    val frame = rememberInfiniteTransition(label = "activity").animateFloat(
        0f, 12f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "tick")
    Canvas(modifier.size(24.dp).semantics { contentDescription = "正在加载" }) {
        val r = size.minDimension / 2
        val tick = frame.value.toInt()
        repeat(12) { i ->
            rotate((tick - i) * 30f) {
                drawLine(color, center - Offset(0f, r * .5f), center - Offset(0f, r * .91f),
                    r * .16f, StrokeCap.Round, alpha = 1f - i * .075f)
            }
        }
    }
}
