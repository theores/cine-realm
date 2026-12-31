package com.watchtv.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
internal fun FeedbackPill(message: String, icon: String = "check", undo: (() -> Unit)? = null,
                         duration: Long = 1800L, onUndoExit: () -> Unit = {}, finished: () -> Unit) {
    var undoFocused by remember { mutableStateOf(false) }
    val motion = LocalInteractionEffects.current
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val onEnd by rememberUpdatedState(finished)
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        visible = true
        delay(duration)
        if (undoFocused) onUndoExit()
        visible = false
        if (motion) delay(SurfaceExitMs.toLong())
        onEnd()
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
        .padding(horizontal = 16.dp, vertical = 12.dp)
        .padding(bottom = if (undo != null && !LocalWideMode.current) 88.dp else 0.dp),
        contentAlignment = if (undo == null) Alignment.TopCenter else Alignment.BottomCenter) {
        AnimatedVisibility(visible,
            enter = if (motion) fadeIn(tween(160)) + scaleIn(spring(dampingRatio = .82f, stiffness = 500f), initialScale = .91f) +
                slideInVertically { if (undo == null) -it / 2 else it / 2 } else EnterTransition.None,
            exit = if (motion) fadeOut(tween(SurfaceExitMs)) + scaleOut(tween(SurfaceExitMs), targetScale = .96f) else ExitTransition.None) {
            Row(Modifier.widthIn(max = 380.dp).shadow(14.dp, CircleShape)
                .background(Color(0xf228282c), CircleShape).border(.5.dp, Color.White.copy(.16f), CircleShape)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(start = 15.dp, end = if (undo == null) 18.dp else 5.dp).heightIn(min = 46.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon == "check") Canvas(Modifier.size(20.dp)) {
                    drawCircle(Color(0xff32d74b))
                    fun p(x: Float, y: Float) = Offset(size.width * x, size.height * y)
                    drawLine(Color.White, p(.26f,.51f), p(.43f,.67f), 2.dp.toPx(), StrokeCap.Round)
                    drawLine(Color.White, p(.43f,.67f), p(.75f,.34f), 2.dp.toPx(), StrokeCap.Round)
                } else NavIcon(icon, Color.White.copy(.84f), Modifier.size(18.dp))
                Text(message, Modifier.weight(1f, fill = false).padding(vertical = 9.dp), color = Color.White,
                    fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (undo != null) {
                    val focus = remember { FocusRequester() }
                    Text("撤销", Modifier.focusRequester(focus).onFocusChanged { undoFocused = it.isFocused }.tvRowFocus(CircleShape)
                        .clickable(role = Role.Button) { if (undoFocused) onUndoExit(); undo() }.padding(horizontal = 13.dp, vertical = 12.dp),
                        color = Color(0xff68b5ff), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    if (remote) LaunchedEffect(Unit) { focus.requestFocus() }
                }
            }
        }
    }
}
