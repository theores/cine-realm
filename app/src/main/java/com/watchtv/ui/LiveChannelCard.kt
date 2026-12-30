package com.watchtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun LiveIdlePicture(modifier: Modifier = Modifier) {
    Box(modifier.testTag("live-idle-picture").brandBackdrop(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BrandSignature(40.dp)
            Text("选择频道开始观看", color = StudioColors.Secondary, fontSize = 14.sp)
        }
    }
}

@Composable
internal fun LiveChannelCard(entry: ChannelPresentation, selected: Boolean, modifier: Modifier = Modifier,
    onMoveLeft: (() -> Boolean)? = null, onGuide: (() -> Unit)? = null, onPlay: () -> Unit) {
    val wide = LocalWideMode.current
    val unit = LocalStudioScale.current
    val guide = LocalLiveGuide.current
    val channel = remember(entry, guide.schedules[entry.id], guide.loading, guide.failed) { entry.withGuide(guide) }
    var focused by remember { mutableStateOf(false) }
    val cardFocus = if (onGuide != null) remember { FocusRequester() } else null
    val guideFocus = if (onGuide != null) remember { FocusRequester() } else null
    val tv = LocalTvMode.current
    val now = guide.nowMs.takeIf { it > 0 } ?: System.currentTimeMillis()
    Column(modifier.fillMaxWidth().heightIn(min = if (wide) (180 * unit).dp.coerceAtLeast(88.dp) else 88.dp)
        .then(if (cardFocus != null) Modifier.focusRequester(cardFocus) else Modifier).onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent {
            if (!focused || it.type != KeyEventType.KeyDown) false
            else when (it.key) {
                Key.DirectionLeft -> onMoveLeft?.invoke() == true
                Key.DirectionRight -> tv && wide && guideFocus?.requestFocus() == true
                else -> false
            }
        }.focusLift(focused, 1.025f).clip(ControlShape)
        .background(if (focused) Color(0xff36445d) else if (selected) Color(0xff1d3554) else Panel)
        .semantics { this.selected = selected }
        .border(if (focused || selected) 2.dp else .6.dp,
            if (focused) StudioColors.Focus else if (selected) Mint else StudioColors.Hairline, ControlShape)
        .clickable(onClick = onPlay).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChannelLogo(channel.logos, channel.name, Modifier.size(if (wide) 30.dp else 28.dp))
            Text(channel.name, Modifier.weight(1f), fontSize = if (wide) (30 * unit).sp else 14.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (channel.quality.isNotBlank()) StudioBadge(channel.quality, fontSize = 9)
            if (onGuide != null && cardFocus != null && guideFocus != null) GuideButton(channel.name, Modifier.focusRequester(guideFocus).onPreviewKeyEvent {
                if (wide && it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft) cardFocus.requestFocus() else false
            }, onGuide)
        }
        Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ChannelProgrammeText(currentProgramme(channel.schedule, now, channel.programme.ifBlank { channel.epgHint }),
                nextProgramme(channel.schedule, now), Modifier.weight(1f))
            if (tv && selected) StudioBadge("正在播放", fontSize = 9)
        }
        channel.schedule?.current(now)?.let { show ->
            val fraction = ((now - show.startMs).toFloat() / (show.endMs - show.startMs).coerceAtLeast(1L)).coerceIn(0f, 1f)
            val track = androidx.compose.foundation.shape.RoundedCornerShape(50)
            Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(3.dp).clip(track)
                .background(Color.White.copy(.12f)).testTag("programme-progress").progressSemantics(fraction)) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight()
                    .background(if (selected || focused) Mint else StudioColors.Focus.copy(.66f), track))
            }
        }
    }
}
