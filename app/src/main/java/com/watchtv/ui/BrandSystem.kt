package com.watchtv.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

internal val ActionGradient = Brush.linearGradient(listOf(Color(0xff1579ed), StudioColors.Blue))
internal val SheetShape = RoundedCornerShape(21.dp)
internal val ControlShape = RoundedCornerShape(16.dp)

internal fun Modifier.portraitPreview() =
    fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).aspectRatio(16f / 9f).sheetSurface()

internal fun Modifier.sheetSurface(shape: Shape = SheetShape, raised: Boolean = false) =
    clip(shape).background(if (raised) StudioColors.Surface3 else StudioColors.Surface)
        .border(.65.dp, Brush.verticalGradient(listOf(Color.White.copy(.15f), Color.White.copy(.05f))), shape)

// Rasterize the static gradients once at low resolution. The TV GPU only
// samples a single texture while the list, focus ring or backdrop moves.
internal fun Modifier.tvGradient(visible: () -> Boolean = { true }, paint: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) = drawWithCache {
    val pixels = IntSize(320, (320 * size.height / size.width.coerceAtLeast(1f)).toInt().coerceIn(1, 320))
    val bitmap = ImageBitmap(pixels.width, pixels.height)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
        this, layoutDirection, Canvas(bitmap), pixels.toSize(), paint)
    bitmap.prepareToDraw()
    onDrawBehind { if (visible()) drawImage(bitmap, dstSize = IntSize(size.width.toInt(), size.height.toInt())) }
}

internal fun Modifier.brandBackdrop(wide: Boolean = false, vivid: Boolean = true, visible: () -> Boolean = { true }) = if (wide && !vivid) tvGradient(visible) { brandBrushes(size, true, false).forEach { drawRect(it) } } else drawWithCache {
    val brushes = brandBrushes(size, wide, vivid)
    onDrawBehind { brushes.forEach { drawRect(it) } }
}

private fun brandBrushes(size: androidx.compose.ui.geometry.Size, wide: Boolean, vivid: Boolean): List<Brush> {
    val anchor = if (wide) .24f else .5f
    val radius = size.minDimension * if (wide) .84f else .97f
    val base = Brush.verticalGradient(listOf(Color(0xff10131e), Color(0xff06070c), Color(0xff090a10)))
    val cyan = Brush.radialGradient(listOf(Color(0xff217ce2).copy(if (vivid) .34f else .105f), Color.Transparent),
        Offset(size.width * (anchor - .22f), size.height * .09f), radius.coerceAtLeast(1f))
    val purple = Brush.radialGradient(listOf(Color(0xff9a48df).copy(if (vivid) .28f else .07f), Color.Transparent),
        Offset(size.width * (anchor + .24f), size.height * .24f), (radius * .84f).coerceAtLeast(1f))
    return listOf(base, cyan, purple)
}

@Composable
internal fun BrandMark(size: Dp, modifier: Modifier = Modifier, label: String? = null) {
    val shape = RoundedCornerShape(size * .246f)
    Image(painterResource(com.watchtv.R.drawable.brand_logo), label,
        modifier.size(size).clip(shape).border(.7.dp, Color.White.copy(.13f), shape))
}

@Composable
internal fun BrandSignature(size: Dp, modifier: Modifier = Modifier, stacked: Boolean = false) {
    if (stacked) Column(modifier, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(17.dp)) {
        BrandMark(size)
        Text(com.watchtv.BuildConfig.NAME, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
        if (com.watchtv.BuildConfig.NAME == "映界") Text("CINE REALM", color = Color(0xffb4c4e7), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 4.sp)
    } else Row(modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BrandMark(size, label = com.watchtv.BuildConfig.NAME)
        Text(com.watchtv.BuildConfig.NAME, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
internal fun RoundControl(label: String, icon: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(44.dp).tvRowFocus(RoundedCornerShape(22.dp)).sheetSurface(CircleShape, true)
        .semantics { contentDescription = label }.clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) { NavIcon(icon, Color.White, Modifier.size(21.dp)) }
}

@Composable
internal fun Modifier.focusLift(focused: Boolean, factor: Float = 1.045f): Modifier {
    if (!LocalInteractionEffects.current || (!LocalTvMode.current && !LocalRemoteControls.current)) return this
    if (LocalReduceEffects.current || LocalLimitedRendering.current) return this
    val scale by animateFloatAsState(if (focused) factor else 1f,
        spring(dampingRatio = .88f, stiffness = 560f), label = "focusLift")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
internal fun AccessLayout(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val wide = LocalWideMode.current
    Box(modifier.fillMaxSize().brandBackdrop(wide).windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(.85f), contentAlignment = Alignment.Center) { BrandSignature(94.dp, stacked = true) }
            Box(Modifier.weight(1.15f).padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.widthIn(max = 504.dp).fillMaxWidth().sheetSurface().padding(18.dp), content = content)
            }
        } else Box(Modifier.widthIn(max = 520.dp).fillMaxSize().align(Alignment.TopCenter).padding(horizontal = 22.dp), content = content)
    }
}
