package com.watchtv.ui

import androidx.compose.runtime.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@Composable
internal fun ActivitySpinner(modifier: Modifier = Modifier, color: Color = Color.White) {
    // A loading indicator must keep ticking on TVs with system animation duration set to zero.
    val frame = remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(75)
            frame.intValue = (frame.intValue + 1) % 12
        }
    }
    Canvas(modifier.size(24.dp).semantics { contentDescription = "正在加载" }) {
        val r = size.minDimension / 2
        val tick = frame.intValue
        repeat(12) { i ->
            rotate((tick - i) * 30f) {
                drawLine(color, center - Offset(0f, r * .5f), center - Offset(0f, r * .91f),
                    r * .16f, StrokeCap.Round, alpha = 1f - i * .075f)
            }
        }
    }
}
