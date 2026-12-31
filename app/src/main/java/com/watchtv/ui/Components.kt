package com.watchtv.ui

import androidx.compose.animation.core.Animatable
import kotlinx.coroutines.launch
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.watchtv.data.Movie

val Ink = StudioColors.Mobile
val Panel = StudioColors.Surface
val Mint = StudioColors.Blue
val Muted = StudioColors.Secondary
val LocalTvMode = staticCompositionLocalOf { false }
val LocalWideMode = staticCompositionLocalOf { false }
val LocalRemoteControls = compositionLocalOf { false }
val LocalInteractionEffects = staticCompositionLocalOf { true }

internal object NoPressIndication : androidx.compose.foundation.IndicationNodeFactory {
    override fun create(interactionSource: androidx.compose.foundation.interaction.InteractionSource): androidx.compose.ui.node.DelegatableNode =
        object : Modifier.Node() {}
    override fun equals(other: Any?) = this === other
    override fun hashCode() = 0
}

internal data class PageFocusMemory(val selected: MutableState<String?>, val restoring: MutableState<Boolean>)
internal val LocalPageFocusMemory = staticCompositionLocalOf<PageFocusMemory?> { null }

@Composable
internal fun rememberPageFocus(id: String): Modifier {
    val memory = LocalPageFocusMemory.current ?: return Modifier
    if (!LocalTvMode.current && !LocalRemoteControls.current) return Modifier
    val active = LocalPageActive.current
    val requester = remember(id) { FocusRequester() }
    var placed by remember { mutableStateOf(false) }
    val restored = memory.restoring.value && memory.selected.value == id
    LaunchedEffect(restored, active, placed) {
        if (restored && active && placed) {
            withFrameNanos { }
            if (runCatching { requester.requestFocus() }.getOrDefault(false)) memory.restoring.value = false
        }
    }
    return Modifier.focusRequester(requester)
        .onGloballyPositioned { placed = it.isAttached }
        .onFocusChanged {
            if (active && it.isFocused && (!memory.restoring.value || memory.selected.value == null || memory.selected.value == id)) {
                memory.selected.value = id
                memory.restoring.value = false
            }
        }
}

val LocalStartupHeroFocus = staticCompositionLocalOf<(() -> Unit)?> { null }
val LocalPageAnimations = staticCompositionLocalOf { true }
internal val LocalReduceEffects = compositionLocalOf { false }
internal val LocalPageActive = compositionLocalOf { true }
internal val LocalPlayerPreferences = staticCompositionLocalOf { com.watchtv.data.PlayerPreferences() }
internal val LocalUpdatePlayerPreferences = staticCompositionLocalOf<((com.watchtv.data.PlayerPreferences) -> com.watchtv.data.PlayerPreferences) -> Unit> { {} }
val LocalAudioDecoderMode = staticCompositionLocalOf { com.watchtv.data.AudioDecoderMode.AUTO }
val LocalSetAudioDecoderMode = staticCompositionLocalOf<(com.watchtv.data.AudioDecoderMode) -> Unit> { {} }
val LocalLiveAutoSwitch = staticCompositionLocalOf { true }
val LocalSetLiveAutoSwitch = staticCompositionLocalOf<(Boolean) -> Unit> { {} }
val LocalLiveSwitchMessage = staticCompositionLocalOf { "" }
val LocalPlayerClockMode = staticCompositionLocalOf { com.watchtv.data.PlayerClockMode.HOURLY }
val LocalSetPlayerClockMode = staticCompositionLocalOf<(com.watchtv.data.PlayerClockMode) -> Unit> { {} }
val LocalPageTopRequest = staticCompositionLocalOf { 0 }
val LocalPreferredContentFocus = staticCompositionLocalOf<FocusRequester?> { null }
internal val LocalTvCardReturnFocus = staticCompositionLocalOf<FocusRequester?> { null }
val LocalMenuFocus = staticCompositionLocalOf<(() -> Unit)?> { null }

internal const val PosterFocusScale = 1.09f

@Composable
internal fun posterFocusGutter(): Dp = if (LocalWideMode.current && (LocalTvMode.current || LocalRemoteControls.current))
    (32 * LocalStudioScale.current).dp else 0.dp

internal fun Modifier.dismissOnBackdrop(onDismiss: () -> Unit): Modifier =
    focusProperties { canFocus = false }.clickable(
        interactionSource = null,
        indication = null,
        onClick = onDismiss,
    )

@Composable
internal fun Modifier.remoteInputNavigation(onUp: (() -> Unit)? = null, onDown: (() -> Unit)? = null,
    onLeft: (() -> Unit)? = null, onRight: (() -> Unit)? = null): Modifier {
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val manager = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        if (!remote || event.type != KeyEventType.KeyDown) false else {
            val target = when (event.key) {
                Key.DirectionUp -> FocusDirection.Up to onUp
                Key.DirectionDown -> FocusDirection.Down to onDown
                Key.DirectionLeft -> FocusDirection.Left to onLeft
                Key.DirectionRight -> FocusDirection.Right to onRight
                else -> null
            }
            if (target == null) false else {
                val action = target.second
                if (action != null) { action(); true } else manager.moveFocus(target.first)
            }
        }
    }
}

@Composable
fun PageReselectEffect(scroll: suspend (Boolean) -> Unit) {
    val request = LocalPageTopRequest.current
    var handled by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(request) }
    val currentScroll by rememberUpdatedState(scroll)
    LaunchedEffect(request) {
        if (handled != request) { currentScroll(false); handled = request }
    }
}

@Composable
internal fun PageEmptyState(icon: String, title: String, detail: String, modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).background(Brush.verticalGradient(listOf(Color(0xff233c54), Color(0xff151d2d))), CircleShape), contentAlignment = Alignment.Center) {
            NavIcon(icon, StudioColors.Focus, Modifier.size(28.dp))
        }
        Text(title, Modifier.padding(top = 14.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(detail, Modifier.padding(top = 8.dp, bottom = 12.dp), color = Muted, fontSize = 13.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), content = actions)
    }
}

@Composable
fun CircularBackButton(onClick: () -> Unit, modifier: Modifier = Modifier, requester: FocusRequester? = null, size: Dp = 34.dp, titleSize: TextUnit = 18.sp) {
    val tv = LocalTvMode.current
    var focused by remember { mutableStateOf(false) }
    Box(modifier.size(maxOf(44.dp, size)).then(if (requester != null && !tv) Modifier.focusRequester(requester) else Modifier)
        .focusProperties { canFocus = !tv }.onFocusChanged { focused = it.isFocused }
        .semantics { contentDescription = "返回" }.clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        val diameter = maxOf(34.dp, size - 6.dp)
        Box(Modifier.size(diameter).clip(CircleShape).background(if (focused) Mint else Color(0xA61C1E24))
            .border(if (focused) 1.5.dp else .5.dp, Color.White.copy(alpha = if (focused) 1f else .28f), CircleShape),
            contentAlignment = Alignment.Center) {
            NavIcon("back", Color.White, Modifier.size(diameter * .56f))
        }
    }
}

@Composable
internal fun SecondaryPageHeader(title: String, back: () -> Unit, requester: FocusRequester? = null,
    actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularBackButton(back, requester = requester, size = 44.dp)
        Text(title, Modifier.weight(1f).padding(start = 9.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        actions()
    }
}

@Composable
fun WatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Mint, onPrimary = Color.White, background = Ink,
        surface = Panel, onSurface = StudioColors.Primary, secondary = Color(0xFFAF52DE))) {
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            LocalTextStyle provides TextStyle(fontSize = 14.sp, fontFamily = FontFamily.SansSerif,
                platformStyle = PlatformTextStyle(includeFontPadding = false)), content = content)
    }
}

@Composable
fun FocusButton(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    requester: FocusRequester? = null,
    primary: Boolean = false,
    compact: Boolean = false,
    radius: Dp? = null,
    fontSize: TextUnit? = null,
    padding: PaddingValues? = null,
    backgroundColor: Color? = null,
    icon: String? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(radius ?: if (compact) 20.dp else 16.dp)
    val active = focused || selected
    val fill by animateColorAsState(backgroundColor ?: if (primary) Mint else if (selected) Mint.copy(alpha = .2f) else Panel,
        if (LocalInteractionEffects.current) tween(150) else androidx.compose.animation.core.snap(), label = "buttonFill")
    Box(modifier.pressMotion(enabled).then(rememberPageFocus("button:" + text)).then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
        .onFocusChanged { focused = it.isFocused }.clip(shape)
        .then(if (primary && enabled && backgroundColor == null) Modifier.background(ActionGradient) else Modifier.background(fill))
        .then(if (primary) Modifier else Modifier.border(if (selected) 1.dp else .5.dp,
            if (selected) Mint else StudioColors.Hairline, shape)).remoteHighlight(focused, shape)
        .semantics { this.selected = selected }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(padding ?: PaddingValues(horizontal = if (compact) 12.dp else 14.dp, vertical = if (compact) 6.dp else 8.dp)), contentAlignment = Alignment.Center) {
        val tint = if (!enabled) StudioColors.Tertiary else if (primary) Color.White else if (selected) Mint else StudioColors.Primary
        val size = fontSize ?: if (compact) 12.sp else 13.sp
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) NavIcon(icon, if (icon == "saved") Color(0xffff6386) else tint, Modifier.size((size.value * 1.16f).dp))
            Text(text, color = tint, fontSize = size, fontWeight = if (active || primary) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun FavoriteButton(saved: Boolean, modifier: Modifier = Modifier, compact: Boolean = true,
    radius: Dp? = null, fontSize: TextUnit? = null, padding: PaddingValues? = null,
    backgroundColor: Color? = null, onClick: () -> Unit) {
    FocusButton(if (saved) "已收藏" else "收藏", modifier, compact = compact, radius = radius, icon = if (saved) "saved" else "favorite",
        fontSize = fontSize, padding = padding, backgroundColor = if (saved) Color(0xff522638) else backgroundColor, onClick = onClick)
}

internal val posterCardShape = RoundedCornerShape(object : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float =
        minOf(shapeSize.minDimension * .11f, with(density) { 17.dp.toPx() })
})

private val posterShade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .3f), Color.Black.copy(alpha = .92f)))

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MovieCard(movie: Movie, modifier: Modifier = Modifier, onFocused: (() -> Unit)? = null, compact: Boolean = false,
    posterHeight: androidx.compose.ui.unit.Dp? = null, onLongClick: (() -> Unit)? = null, gridFocus: Boolean = false, onClick: () -> Unit) {
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val wide = LocalWideMode.current
    val unit = LocalStudioScale.current
    val shape = posterCardShape
    val height = posterHeight ?: if (compact) 120.dp else if (wide) (390 * unit).dp else 165.dp
    val lightFocus = LocalTvMode.current || remote && (LocalLimitedRendering.current || LocalReduceEffects.current)
    val titleFocus = remember { mutableStateOf(false) }
    val focusEffect = if (remote) {
        var focused by titleFocus
        // Only animate the two cards whose focus changed. The draw layer reads the
        // animated value directly, so a key repeat need not rebuild the poster.
        val scale = remember { Animatable(1f) }
        val motion = rememberCoroutineScope()
        val effects = LocalInteractionEffects.current
        val visibleArea = if (gridFocus) null else remember { BringIntoViewRequester() }
        var focusSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        val shadowPixels = with(LocalDensity.current) { (14 * unit).dp.toPx() }
        if (visibleArea != null && focused) LaunchedEffect(height, unit) {
            if (focusSize == androidx.compose.ui.unit.IntSize.Zero) withFrameNanos { }
            val size = focusSize
            if (size.width > 0 && size.height > 0) {
                val margin = if (lightFocus) 2f else shadowPixels
                val extraX = size.width * (PosterFocusScale - 1f) / 2f + margin
                val extraY = size.height * (PosterFocusScale - 1f) / 2f + margin
                visibleArea.bringIntoView(androidx.compose.ui.geometry.Rect(-extraX, -extraY, size.width + extraX, size.height + extraY))
            }
        }
        val restoreFocus = rememberPageFocus("movie:" + movie.id)
        val rim = if (lightFocus) Modifier.drawWithCache {
            val stroke = 2.dp.toPx()
            val radius = androidx.compose.ui.geometry.CornerRadius(minOf(size.minDimension * .11f, 17.dp.toPx()) - stroke/2)
            val style = androidx.compose.ui.graphics.drawscope.Stroke(stroke)
            onDrawWithContent {
                drawContent()
                if (focused) drawRoundRect(StudioColors.Focus, androidx.compose.ui.geometry.Offset(stroke/2,stroke/2),
                    Size(size.width-stroke, size.height-stroke), radius, style = style)
            }
        } else Modifier.remoteHighlight(focused, shape)
        val visibility = if (visibleArea == null) Modifier else
            Modifier.bringIntoViewRequester(visibleArea).onSizeChanged { focusSize = it }
        visibility.then(restoreFocus).then(if (gridFocus) Modifier else Modifier.zIndex(if (focused) 1f else 0f)).graphicsLayer {
                scaleX = scale.value; scaleY = scale.value
                shadowElevation = if (!lightFocus && focused) shadowPixels else 0f
                ambientShadowColor = Mint.copy(alpha = .45f)
                spotShadowColor = Color.Black.copy(alpha = .75f)
                this.shape = shape
                clip = true
            }.onFocusChanged { state ->
                if (focused != state.hasFocus) {
                    focused = state.hasFocus
                    val destination = if (focused) PosterFocusScale else 1f
                    motion.launch {
                        when {
                            !effects -> scale.snapTo(destination)
                            lightFocus -> scale.animateTo(destination, androidx.compose.animation.core.tween(
                                if (destination > 1f) 205 else 150, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
                            else -> scale.animateTo(destination, androidx.compose.animation.core.spring(dampingRatio = .87f, stiffness = 520f))
                        }
                    }
                }
                if (state.isFocused) onFocused?.invoke()
            }.then(rim)
    } else if (onFocused != null) Modifier.onFocusChanged { if (it.isFocused) onFocused() } else Modifier
    val click = if (lightFocus) Modifier.combinedClickable(
        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
        indication = null, role = Role.Button, onClick = onClick, onLongClick = onLongClick)
    else Modifier.combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
    Box(modifier.height(height).pressMotion().then(if (remote) focusEffect else focusEffect.clip(shape)).then(click)) {
        MovieCardContent(movie, compact, wide, unit, titleFocus, !lightFocus && LocalInteractionEffects.current)
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.MovieCardContent(
    movie: Movie, compact: Boolean, wide: Boolean, unit: Float, titleFocus: State<Boolean>, allowMarquee: Boolean
) {
        StudioPoster(movie, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(posterShade))
        if (compact) Text("已收藏", Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(5.dp))
            .background(StudioColors.Red.copy(alpha = .85f)).padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        val badge = remember(movie, compact) { if (compact) "" else movie.cardBadge }
        if (badge.isNotEmpty()) StudioBadge(badge, Modifier.align(Alignment.TopStart).padding(8.dp).widthIn(max = if (wide) (190 * unit).dp else 90.dp))
        if (movie.score.isNotEmpty() && !compact) StudioBadge(movie.score, Modifier.align(Alignment.TopEnd).padding(8.dp), gold = true, fontSize = if (wide) (22 * unit).toInt().coerceAtLeast(10) else 11)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = if (compact) 6.dp else if (wide) (20 * unit).dp else 10.dp,
            vertical = if (compact) 6.dp else if (wide) (16 * unit).dp else 8.dp)) {
            MovieCardTitle(movie.name, titleFocus, allowMarquee, compact, wide, unit)
            if (!compact) Row(Modifier.padding(top = 3.dp)) {
                Text(movie.subTitle.ifBlank { movie.category }, Modifier.weight(1f), color = Muted,
                    fontSize = if (wide) (24 * unit).sp else 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (movie.year.isNotBlank()) Text(movie.year, color = Muted, fontSize = if (wide) (22 * unit).sp else 11.sp)
            }
        }
}

// Read focus here so moving the remote doesn't recompose the poster and badges.
@Composable
private fun MovieCardTitle(name: String, focus: State<Boolean>, allowMarquee: Boolean, compact: Boolean, wide: Boolean, unit: Float) {
    val marquee = allowMarquee && focus.value
    Text(name, if (marquee) Modifier.basicMarquee(iterations = 1, initialDelayMillis = 850) else Modifier,
        color = Color.White, fontSize = if (compact) 11.sp else if (wide) (29 * unit).sp else 13.sp,
        lineHeight = if (wide) (35 * unit).sp else 17.sp, fontWeight = FontWeight.Bold,
        maxLines = if (LocalTvMode.current || (focus.value && !marquee)) 2 else 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun StatusPanel(title: String, message: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(message, color = Muted)
        if (action != null) FocusButton(action, onClick = onAction)
    }
}
