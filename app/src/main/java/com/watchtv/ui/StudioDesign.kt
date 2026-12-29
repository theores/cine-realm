package com.watchtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.data.Movie
import com.watchtv.data.PosterSize

internal const val SurfaceEnterMs = 240
internal const val SurfaceExitMs = 180

object StudioColors {
    val Mobile = Color(0xFF08090F)
    val Television = Color(0xFF0C0E16)
    val Surface = Color(0xEE1B1E29)
    val Surface3 = Color(0xF3262936)
    val TvSurface = Color(0xFF1B1F2D)
    val Primary = Color(0xFFF6F7FC)
    val Secondary = Color(0xFFA1A6B3)
    val Tertiary = Color(0xFFA2A9BD)
    val Focus = Color(0xff9edaff)
    val Selected = Color(0xff245fb3)
    val Blue = Color(0xFF58B6FF)
    val Gold = Color(0xFFFFD60A)
    val Orange = Color(0xFFFF9F0A)
    val Red = Color(0xFFFF453A)
    val Hairline = Color.White.copy(alpha = .12f)
    val Subtle = Color.White.copy(alpha = .07f)
}

val LocalStudioScale = staticCompositionLocalOf { .5f }
val LocalStudioClock = staticCompositionLocalOf<String?> { null }

fun posterGradient(movie: Movie): Brush {
    val colors = when ((movie.id.hashCode() and Int.MAX_VALUE) % 6) {
        0 -> listOf(Color(0xFF2D3748), Color(0xFF1A202C))
        1 -> listOf(Color(0xFF1E3A8A), Color(0xFF0F172A))
        2 -> listOf(Color(0xFF4A044E), Color(0xFF1F2937))
        3 -> listOf(Color(0xFF064E3B), Color(0xFF0F172A))
        4 -> listOf(Color(0xFF701A75), Color(0xFF18181B))
        else -> listOf(Color(0xFF7C2D12), Color(0xFF1C1917))
    }
    return Brush.linearGradient(colors)
}

@Composable
fun StudioPoster(movie: Movie, modifier: Modifier = Modifier, backdrop: Boolean = false, size: PosterSize = PosterSize.CARD, onResult: ((Boolean) -> Unit)? = null) {
    val url = if (backdrop) usablePosterUrl(movie.backdrop).ifBlank { usablePosterUrl(movie.picture) } else usablePosterUrl(movie.picture).ifBlank { usablePosterUrl(movie.backdrop) }
    PosterImage(url, movie.name, if (url.isBlank()) modifier.background(remember(movie.id) { posterGradient(movie) }) else modifier,
        onResult = onResult, size = size)
}

@Composable
fun StudioBadge(text: String, modifier: Modifier = Modifier, gold: Boolean = false, blue: Boolean = false, fontSize: Int = 10, orange: Boolean = false) {
    val bright = gold || orange
    val background = if (orange) Brush.linearGradient(List(2) { StudioColors.Orange }) else if (gold) Brush.linearGradient(listOf(StudioColors.Orange, StudioColors.Gold))
        else Brush.linearGradient(List(2) { if (blue) Mint.copy(alpha = .2f) else Color.Black.copy(alpha = .65f) })
    Text(text, modifier.clip(RoundedCornerShape(5.dp)).background(background)
        .then(if (!bright) Modifier.border(.5.dp, StudioColors.Hairline, RoundedCornerShape(5.dp)) else Modifier)
        .padding(horizontal = 6.dp, vertical = 2.dp), color = if (bright) Color.Black else if (blue) Mint else Color.White,
        fontSize = fontSize.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
}

@Composable
fun StudioSection(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = Color.White, fontSize = if (LocalWideMode.current) 19.sp else 18.sp, fontWeight = FontWeight.Bold)
        if (action != null) Text(action, Modifier.clickable(role = Role.Button, onClick = onAction).padding(vertical = 4.dp), color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun StudioGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val inset = if (LocalTvMode.current || LocalRemoteControls.current) 4.dp else 0.dp
    Column(modifier.sheetSurface().padding(inset), content = content)
}

@Composable
fun StudioSettingRow(title: String, value: String = "", divider: Boolean = true, roomy: Boolean = false, icon: String? = null, description: String? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column {
        Row(modifier.then(rememberPageFocus("row:" + title)).fillMaxWidth().tvRowFocus().then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = if (roomy) 18.dp else 13.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                NavIcon(icon, Mint, Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
            }
            Text(title, Modifier.weight(1f), color = Color.White, fontSize = if (roomy) 16.sp else 15.sp, fontWeight = FontWeight.Medium)
            Text("$value  ›", color = StudioColors.Tertiary, fontSize = if (roomy) 15.sp else 13.sp)
        }
        if (divider) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(.5.dp).background(StudioColors.Hairline))
    }
}

private val focusRim = androidx.compose.ui.graphics.Brush.verticalGradient(
    listOf(Color.White, StudioColors.Focus))

@Composable
internal fun Modifier.remoteHighlight(focused: Boolean, shape: androidx.compose.ui.graphics.Shape): Modifier =
    if (focused && (LocalTvMode.current || LocalRemoteControls.current)) background(Color.White.copy(alpha = .065f), shape).border(2.dp, focusRim, shape) else this

@Composable
internal fun Modifier.tvRowFocus(shape: RoundedCornerShape = RoundedCornerShape(16.dp)): Modifier {
    if (!LocalTvMode.current && !LocalRemoteControls.current) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.remoteHighlight(focused, shape)
}

private val episodeNumber = Regex("^(?:第\\s*)?(\\d+)\\s*(?:集|期|话|回)?$")
fun episodeLabel(index: Int, label: String): String {
    val number = episodeNumber.matchEntire(label.trim())?.groupValues?.get(1)?.toIntOrNull()
    return number?.toString()?.padStart(2, '0') ?: label.ifBlank { (index + 1).toString().padStart(2, '0') }
}

fun timeLabel(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0) / 1000)
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%02d:%02d".format(seconds / 60, seconds % 60)
}
