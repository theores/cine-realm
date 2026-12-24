package com.watchtv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

@Composable
internal fun AccessSurface(
    title: String,
    back: (() -> Unit)? = null,
    switchSite: (() -> Unit)? = null,
    resolving: Boolean = false,
    busy: Boolean = false,
    side: (@Composable () -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val wide = LocalWideMode.current
    val motion = LocalInteractionEffects.current
    val progress = remember { Animatable(if (resolving && motion) 0f else 1f) }
    LaunchedEffect(resolving, motion) {
        if (!resolving) {
            if (motion) progress.animateTo(1f, tween(380)) else progress.snapTo(1f)
        }
    }
    val reveal = Modifier.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 16.dp.toPx()
    }
    val split = wide && side == null
    Box(Modifier.fillMaxSize().brandBackdrop(wide).windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        Row(Modifier.zIndex(1f).fillMaxWidth(if (split) .44f else 1f).padding(horizontal = 18.dp, vertical = 4.dp).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (back != null) RoundControl("返回", "back", back)
            if (wide && side != null) BrandSignature(30.dp)
            Spacer(Modifier.weight(1f))
            if (switchSite != null) AccountAction("服务器地址", plain = true, enabled = !busy && !resolving, click = switchSite)
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = if (split) 0.dp else 52.dp), contentAlignment = Alignment.Center) {
            val travel = (maxHeight / 2 - 68.dp).coerceAtLeast(0.dp)
            val form: @Composable () -> Unit = {
                Column(Modifier.widthIn(max = 420.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(horizontal = if (wide) 16.dp else 26.dp,
                        vertical = if (wide) 6.dp else 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!wide) BrandMark(80.dp, Modifier.graphicsLayer {
                        translationY = (1f - progress.value) * travel.toPx()
                    }, com.watchtv.BuildConfig.NAME)
                    if (!resolving) Column(reveal.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 12.dp)) {
                        Text(title, Modifier.align(if (wide) Alignment.Start else Alignment.CenterHorizontally)
                            .padding(top = if (wide) 0.dp else 12.dp, bottom = if (wide) 2.dp else 14.dp),
                            fontSize = if (wide) 24.sp else 27.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        body()
                    }
                }
            }
            if (wide) {
                if (resolving) BrandMark(80.dp)
                else Row(Modifier.widthIn(max = 980.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(reveal.weight(.92f).fillMaxHeight().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                        if (side != null) side() else BrandSignature(76.dp, stacked = true)
                    }
                    Box(Modifier.weight(1.12f).fillMaxHeight(), contentAlignment = Alignment.Center) { form() }
                }
            } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { form() }
        }
    }
}
