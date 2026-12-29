package com.watchtv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke

@Composable
fun NavIcon(kind: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        fun point(x: Float, y: Float) = Offset(x * s, y * s)
        fun line(x: Float, y: Float, x2: Float, y2: Float) = drawLine(color, point(x, y), point(x2, y2), 1.7f * s)
        val stroke = Stroke(1.7f * s)
        when (kind) {
            "lock" -> {
                drawArc(color, 180f, 180f, false, point(7f,2f), Size(10f*s,13f*s), style=stroke)
                drawRoundRect(color, point(4f,9f), Size(16f*s,12f*s), CornerRadius(3f*s), style=stroke)
                line(12f,13f,12f,17f)
            }
            "phone", "tablet" -> {
                val x = if (kind == "phone") 6f else 3f
                drawRoundRect(color, point(x,2f), Size((24-2*x)*s,20*s), CornerRadius(3f*s), style=stroke)
                line(10f,19f,14f,19f)
            }
            "desktop" -> {
                drawRoundRect(color, point(2f,3f), Size(20*s,14*s), CornerRadius(2f*s), style=stroke)
                line(12f,17f,12f,21f); line(7f,21f,17f,21f)
            }
            "devices" -> {
                drawRoundRect(color, point(1f,4f), Size(13f*s,12f*s), CornerRadius(2f*s), style=stroke)
                line(7f,16f,7f,20f); line(3f,20f,11f,20f)
                drawRoundRect(color, point(16f,8f), Size(7f*s,13f*s), CornerRadius(2f*s), style=stroke)
            }
            "info" -> {
                drawCircle(color, 9.5f*s, point(12f,12f), style=stroke)
                drawCircle(color, 1.3f*s, point(12f,7.5f)); line(12f,11f,12f,17f)
            }
            "scan" -> {
                line(3f, 8f, 3f, 3f); line(3f, 3f, 8f, 3f); line(16f, 3f, 21f, 3f); line(21f, 3f, 21f, 8f)
                line(3f, 16f, 3f, 21f); line(3f, 21f, 8f, 21f); line(16f, 21f, 21f, 21f); line(21f, 21f, 21f, 16f)
                line(6f, 12f, 18f, 12f)
            }
            "sync" -> {
                drawArc(color, 35f, 145f, false, point(4f, 4f), Size(16f*s, 16f*s), style = stroke)
                drawArc(color, 215f, 145f, false, point(4f, 4f), Size(16f*s, 16f*s), style = stroke)
                line(20f, 4f, 20f, 10f); line(20f, 10f, 14f, 10f); line(4f, 20f, 4f, 14f); line(4f, 14f, 10f, 14f)
            }
            "library" -> listOf(3f to 3f, 14f to 3f, 3f to 14f, 14f to 14f).forEach { (x, y) ->
                drawRoundRect(color, point(x, y), Size(7f * s, 7f * s), CornerRadius(s), style = stroke)
            }
            "volume-down", "volume-up" -> {
                line(3f,9f,7f,9f); line(7f,9f,12f,5f); line(12f,5f,12f,19f); line(12f,19f,7f,15f);
                line(7f,15f,3f,15f); line(3f,15f,3f,9f); line(16f,12f,22f,12f)
                if (kind == "volume-up") line(19f,9f,19f,15f)
            }
            "tune" -> {
                line(3f,6f,9f,6f); line(13f,6f,21f,6f); drawCircle(color, 2f*s, point(11f,6f))
                line(3f,12f,15f,12f); line(19f,12f,21f,12f); drawCircle(color, 2f*s, point(17f,12f))
                line(3f,18f,6f,18f); line(10f,18f,21f,18f); drawCircle(color, 2f*s, point(8f,18f))
            }
            "left" -> { line(15f,5f,8f,12f); line(8f,12f,15f,19f) }
            "chevron-up" -> { line(5f,15f,12f,8f); line(12f,8f,19f,15f) }
            "chevron-down" -> { line(5f,9f,12f,16f); line(12f,16f,19f,9f) }
            "exit" -> { line(11f,3f,4f,3f); line(4f,3f,4f,21f); line(4f,21f,11f,21f); line(10f,12f,22f,12f); line(17f,7f,22f,12f); line(22f,12f,17f,17f) }
            "volume-mute" -> { line(3f,9f,7f,9f); line(7f,9f,12f,5f); line(12f,5f,12f,19f); line(12f,19f,7f,15f); line(7f,15f,3f,15f); line(3f,15f,3f,9f); line(16f,9f,22f,15f); line(22f,9f,16f,15f) }
            "power" -> {
                drawArc(color, -55f, 290f, false, topLeft = point(4f, 4f), size = androidx.compose.ui.geometry.Size(16f * s, 16f * s), style = Stroke(1.7f * s))
                line(12f, 2f, 12f, 11f)
            }
            "back" -> { line(15f, 4f, 7f, 12f); line(7f, 12f, 15f, 20f) }
            "close" -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            "refresh" -> {
                drawArc(color, 40f, 285f, false, point(4f, 4f), Size(16f*s, 16f*s), style = stroke)
                line(20f, 4f, 20f, 10f); line(20f, 10f, 14f, 10f)
            }
            "cast" -> {
                line(3f, 9f, 3f, 4f); line(3f, 4f, 21f, 4f); line(21f, 4f, 21f, 20f); line(21f, 20f, 14f, 20f)
                drawArc(color, 270f, 90f, false, point(-5f, 12f), Size(16f*s, 16f*s), style = stroke)
                drawArc(color, 270f, 90f, false, point(-1f, 16f), Size(8f*s, 8f*s), style = stroke)
                drawCircle(color, 1.2f*s, point(3f, 20f))
            }
            "fullscreen" -> { line(3f, 9f, 3f, 3f); line(3f, 3f, 9f, 3f); line(15f, 3f, 21f, 3f); line(21f, 3f, 21f, 9f); line(3f, 15f, 3f, 21f); line(3f, 21f, 9f, 21f); line(15f, 21f, 21f, 21f); line(21f, 21f, 21f, 15f) }
            "arrow-up" -> { line(12f, 20f, 12f, 4f); line(6f, 10f, 12f, 4f); line(12f, 4f, 18f, 10f) }
            "arrow-down" -> { line(12f, 4f, 12f, 20f); line(6f, 14f, 12f, 20f); line(12f, 20f, 18f, 14f) }
            "previous" -> { line(5f, 4f, 5f, 20f); drawPath(Path().apply { moveTo(19f*s,4f*s); lineTo(8f*s,12f*s); lineTo(19f*s,20f*s); close() }, color) }
            "favorite", "saved" -> drawPath(Path().apply {
                moveTo(12f * s, 20f * s)
                cubicTo(8f * s, 17f * s, 3f * s, 13f * s, 3f * s, 8f * s)
                cubicTo(3f * s, 3f * s, 9f * s, 2f * s, 12f * s, 7f * s)
                cubicTo(15f * s, 2f * s, 21f * s, 3f * s, 21f * s, 8f * s)
                cubicTo(21f * s, 13f * s, 16f * s, 17f * s, 12f * s, 20f * s)
                close()
            }, color, style = if (kind == "saved") androidx.compose.ui.graphics.drawscope.Fill else stroke)
            "chevron" -> { line(9f, 5f, 16f, 12f); line(16f, 12f, 9f, 19f) }
            "next" -> { line(19f, 4f, 19f, 20f); drawPath(Path().apply { moveTo(5f*s,4f*s); lineTo(16f*s,12f*s); lineTo(5f*s,20f*s); close() }, color) }
            "settings" -> {
                val gear = Path()
                repeat(32) { i ->
                    val radius = if (i % 4 in 1..2) 10f else 8f
                    val angle = Math.toRadians(i * 360.0 / 32 - 90)
                    val x = (12f + radius * kotlin.math.cos(angle)).toFloat() * s
                    val y = (12f + radius * kotlin.math.sin(angle)).toFloat() * s
                    if (i == 0) gear.moveTo(x, y) else gear.lineTo(x, y)
                }
                gear.close()
                drawPath(gear, color, style = stroke)
                drawCircle(color, 3f * s, point(12f, 12f), style = stroke)
            }
            "channels", "episodes" -> { listOf(5f,12f,19f).forEach { y -> drawCircle(color,s,point(4f,y)); line(9f,y,21f,y) } }
            "rewind" -> { line(10f,5f,4f,12f);line(4f,12f,10f,19f);line(20f,5f,14f,12f);line(14f,12f,20f,19f) }
            "forward" -> { line(4f,5f,10f,12f);line(10f,12f,4f,19f);line(14f,5f,20f,12f);line(20f,12f,14f,19f) }
            "speed" -> { drawArc(color,180f,180f,false,point(3f,5f),Size(18f*s,18f*s),style=stroke);line(12f,14f,17f,8f);line(4f,19f,20f,19f) }
            "danmaku" -> { drawRoundRect(color,point(3f,4f),Size(18f*s,14f*s),CornerRadius(3f*s),style=stroke);line(8f,18f,6f,22f);line(7f,9f,17f,9f);line(7f,13f,13f,13f) }
            "ratio" -> { drawRoundRect(color,point(2f,5f),Size(20f*s,14f*s),CornerRadius(2f*s),style=stroke);line(8f,5f,8f,19f);line(16f,5f,16f,19f) }
            "play" -> drawPath(Path().apply { moveTo(5f*s,3f*s); lineTo(19f*s,12f*s); lineTo(5f*s,21f*s); close() }, color)
            "confirm" -> { line(5f,12f,10f,17f); line(10f,17f,20f,7f) }
            "pause" -> { drawRect(color, point(5f,4f), Size(5f*s,16f*s)); drawRect(color, point(14f,4f), Size(5f*s,16f*s)) }
            "wifi" -> {
                drawArc(color, 215f, 110f, false, point(1f, 3f), Size(22f*s,22f*s), style = stroke)
                drawArc(color, 215f, 110f, false, point(5f, 8f), Size(14f*s,14f*s), style = stroke)
                drawCircle(color, s, point(12f,20f))
            }
            "search" -> { drawCircle(color, 8f * s, point(11f, 11f), style = stroke); line(16.7f, 16.7f, 21f, 21f) }
            "home" -> {
                val roof = Path().apply { moveTo(3f * s, 11f * s); lineTo(12f * s, 3f * s); lineTo(21f * s, 11f * s) }
                drawPath(roof, color, style = stroke)
                line(6f, 10f, 6f, 21f); line(18f, 10f, 18f, 21f); line(6f, 21f, 18f, 21f)
                line(10f, 21f, 10f, 15f); line(14f, 15f, 14f, 21f); line(10f, 15f, 14f, 15f)
            }
            "profile" -> {
                drawCircle(color, 4f * s, point(12f, 7f), style = stroke)
                drawArc(color, 180f, 180f, false, point(4f, 13f), Size(16f * s, 14f * s), style = stroke)
            }
            "guide" -> {
                for (row in 1..3) {
                    val y = row * 6f
                    drawCircle(color, 1.35f * s, point(4f, y))
                    line(9f, y, if (y == 18f) 17f else 21f, y)
                }
            }
            "history" -> { drawCircle(color, 9f * s, point(12f, 12f), style = stroke); line(12f, 6f, 12f, 12f); line(12f, 12f, 16f, 14f) }
            "trash" -> {
                line(4f, 6f, 20f, 6f); line(9f, 3f, 15f, 3f); line(9f, 3f, 9f, 6f); line(15f, 3f, 15f, 6f)
                line(6f, 6f, 7f, 21f); line(7f, 21f, 17f, 21f); line(17f, 21f, 18f, 6f)
                line(10f, 10f, 10f, 17f); line(14f, 10f, 14f, 17f)
            }
            else -> {
                drawRoundRect(color, point(3f, 6f), Size(18f * s, 14f * s), CornerRadius(2f * s), style = stroke)
                if (kind == "live") { line(8f, 2f, 12f, 6f); line(16f, 2f, 12f, 6f) }
                else { line(7f, 10f, 17f, 10f); line(7f, 14f, 14f, 14f) }
            }
        }
    }
}
