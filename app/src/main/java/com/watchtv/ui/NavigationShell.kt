package com.watchtv.ui

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.translate
import android.content.Context
import android.net.ConnectivityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppState
import com.watchtv.Screen
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val mainTabs = listOf(Triple(Screen.HOME, "首页", "home"), Triple(Screen.LIBRARY, "片库", "library"),
    Triple(Screen.LIVE, "直播", "live"), Triple(Screen.MINE, "我的", "profile"))
private val wideTabs = listOf(Triple(Screen.SEARCH, "搜索", "search"), Triple(Screen.HISTORY, "历史", "history")) + mainTabs
private val glassRim = Brush.verticalGradient(listOf(Color(0x66ffffff), Color(0x18ffffff)))
private val selectionGlass = Brush.verticalGradient(listOf(Color(0x39ffffff), Color(0x1affffff)))

@Composable
private fun tabPosition(index: Int) = animateFloatAsState(index.coerceAtLeast(0).toFloat(),
    if (LocalInteractionEffects.current) androidx.compose.animation.core.spring(dampingRatio = .86f, stiffness = 480f)
    else androidx.compose.animation.core.snap(), label = "selectedTab")

@Composable
private fun TabLabel(icon: String, label: String, active: Boolean, scale: Float = 1f, collapse: Float = 0f) {
    val tint = if (active) Color(0xff78caff) else Color(0xffc3c6d2)
    NavIcon(icon, tint, Modifier.size((23 * scale).dp))
    if (collapse < .99f) Text(label, Modifier.height((16 * scale * (1f - collapse)).dp)
        .graphicsLayer { alpha = 1f - collapse; translationY = 4.dp.toPx() * collapse },
        color = tint, maxLines = 1, fontSize = (11 * scale).sp, lineHeight = (16 * scale).sp, fontWeight = FontWeight.SemiBold)
}

private val LocalPageScroll = staticCompositionLocalOf<NestedScrollConnection?> { null }

@Composable
internal fun Modifier.pageScroll(): Modifier = LocalPageScroll.current?.let { nestedScroll(it) } ?: this

@Composable
fun MobileShell(screen: Screen, onNavigate: (Screen) -> Unit, onSearch: () -> Unit, content: @Composable () -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    val effects = LocalInteractionEffects.current
    val threshold = with(LocalDensity.current) { 14.dp.toPx() }
    var compact by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val scroll = remember(screen, threshold) {
        object : NestedScrollConnection {
            var travel = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || consumed.y == 0f) return Offset.Zero
                if (travel * consumed.y < 0) travel = 0f
                travel += consumed.y
                if (travel <= -threshold) compact = true
                if (travel >= threshold * .55f || available.y > 0f) compact = false
                return Offset.Zero
            }
        }
    }
    val progress by animateFloatAsState(if (compact) 1f else 0f,
        if (LocalInteractionEffects.current) androidx.compose.animation.core.spring(dampingRatio = .81f, stiffness = 430f)
        else androidx.compose.animation.core.snap(), label = "compactBar")
    Box(Modifier.fillMaxSize()) {
        val blur = !LocalLimitedRendering.current && !LocalReduceEffects.current && android.os.Build.VERSION.SDK_INT >= 31 && androidx.compose.ui.platform.LocalView.current.isHardwareAccelerated
        val scene = if (blur) rememberGraphicsLayer() else null
        Box(Modifier.fillMaxSize().then(if (scene == null) Modifier else Modifier.drawWithContent {
            val page = this
            scene.record { page.drawContent() }
            drawLayer(scene)
        })) { CompositionLocalProvider(LocalPageScroll provides scroll) { content() } }
        // Read animation state below the page so collapsing the bar never rebuilds the page.
        val bar: @Composable BoxScope.() -> Unit = {
            val collapse = progress.coerceIn(0f, 1f)
            val shape = remember { RoundedCornerShape(33.dp) }
            val tint = remember(blur) { Brush.verticalGradient(if (blur)
                listOf(Color(0xaf30384a), Color(0xe1111520)) else listOf(Color(0xf0262b38), Color(0xfa111521))) }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((100 - 14 * collapse).dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x9908090f)))))
            Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 18.dp, vertical = 10.dp)
                .widthIn(max = 470.dp).fillMaxWidth(1f - .20f * progress).height((66 - 14 * progress).dp).testTag("primary-navigation")
                .clip(shape).border(.8.dp, glassRim, shape)) {
                // Replay the page behind the tab bar only. Never capture the tab bar itself.
                if (scene != null) Box(Modifier.matchParentSize().graphicsLayer {
                    renderEffect = BlurEffect(16.dp.toPx(), 16.dp.toPx(), TileMode.Clamp)
                }.drawBehind {
                    translate((size.width - scene.size.width) / 2, size.height + 10.dp.toPx() - scene.size.height) {
                        drawLayer(scene)
                    }
                })
                BoxWithConstraints(Modifier.fillMaxSize().background(tint).padding(5.dp)) {
                val tabs = mainTabs
                val tabWidth = maxWidth / tabs.size
                val index = tabs.indexOfFirst { it.first == screen }.coerceAtLeast(0)
                val position by tabPosition(index)
                Box(Modifier.graphicsLayer { translationX = tabWidth.toPx() * position }
                    .width(tabWidth).fillMaxHeight().clip(RoundedCornerShape(30.dp))
                    .background(selectionGlass))
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEach { (route, label, icon) ->
                        val active = screen == route
                        Column(Modifier.weight(1f).fillMaxHeight().pressMotion().clip(RoundedCornerShape(28.dp))
                            .semantics { selected = active; if (collapse >= .99f) contentDescription = label }.clickable(role = Role.Tab) {
                                if (effects) view.performHapticFeedback(
                                    if (android.os.Build.VERSION.SDK_INT >= 27) android.view.HapticFeedbackConstants.CLOCK_TICK
                                    else android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                                onNavigate(route)
                            },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            TabLabel(icon, label, active, 1f - .07f * collapse, collapse)
                        }
                    }
                }
                }
            }
        }
        bar()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvShell(state: AppState, onNavigate: (Screen) -> Unit, onExit: () -> Unit,
    remoteControls: Boolean = true, restoresPageFocus: Boolean = false,
    requestStartupHero: () -> Boolean = { true }, onStartupHero: () -> Unit = {}, content: @Composable () -> Unit) {
    val pickerVisible = remember { mutableStateOf(false) }
    val homeFocus = remember { FocusRequester() }
    val railTargets = remember { wideTabs.map { if (it.first == Screen.HOME) homeFocus else FocusRequester() } }
    val contentFocus = remember { FocusRequester() }
    val preferred = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var railFocused by remember { mutableStateOf(true) }
    var activeFocus by remember { mutableStateOf(homeFocus) }
    val menuFocus = remember { { activeFocus.requestFocus(); Unit } }
    var exitDialog by remember { mutableStateOf(false) }
    var startupConsumed by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val consumeStartup = { startupConsumed = true; onStartupHero() }
    val navigate by rememberUpdatedState<(Screen) -> Unit>({ route -> consumeStartup(); onNavigate(route) })
    val currentScreen by rememberUpdatedState(state.screen)
    val television = LocalTvMode.current
    val startupHero = television && !startupConsumed && state.screen == Screen.HOME && requestStartupHero()
    val hasHero = state.home.banners.isNotEmpty() || state.home.shelves.firstOrNull()?.movies?.isNotEmpty() == true
    LaunchedEffect(remoteControls) {
        if (remoteControls && !state.restoringNavigation && !(startupHero && hasHero) && (restoresPageFocus || state.screen != Screen.SEARCH)) {
            withFrameNanos { }
            runCatching { activeFocus.requestFocus() }
        }
    }
    BackHandler(enabled = remoteControls || state.screen != Screen.HOME) {
        if (!remoteControls) navigate(Screen.HOME)
        else if (!railFocused) activeFocus.requestFocus() else exitDialog = true
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val unit = LocalStudioScale.current
        val railWidth = tvRailWidth(unit)
        val viewportHeight = maxHeight
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.zIndex(if (pickerVisible.value) 0f else 1f).width(railWidth).fillMaxHeight().testTag("primary-navigation")
                .onFocusChanged { railFocused = it.hasFocus }.focusGroup()
                .onPreviewKeyEvent {
                    if (remoteControls && it.type == KeyEventType.KeyDown && it.key == Key.DirectionRight) {
                        val target = currentScreen
                        scope.launch {
                            withFrameNanos { }
                            if (currentScreen == target && railFocused) {
                                val enteredHome = target == Screen.HOME && !restoresPageFocus &&
                                    runCatching { preferred.requestFocus() }.getOrDefault(false)
                                if (!enteredHome) contentFocus.requestFocus()
                            }
                        }
                        true
                    } else false
                }.verticalScroll(rememberScrollState()).heightIn(min = viewportHeight)
                .padding(horizontal = maxOf(6.dp, (16 * unit).dp), vertical = (14 * unit).dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                val capsule = RoundedCornerShape(50)
                val gap = (8 * unit).dp
                val itemHeight = minOf(maxOf(46.dp, (107 * unit).dp),
                    ((viewportHeight - (196 * unit).dp) / wideTabs.size).coerceAtLeast(44.dp))
                val position by tabPosition(wideTabs.indexOfFirst { it.first == state.screen })
                Column(Modifier.fillMaxWidth().clip(capsule)
                    .background(Brush.verticalGradient(listOf(Color(0x49283143), Color(0x17131825))))
                    .padding(horizontal = (8 * unit).dp, vertical = (14 * unit).dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    BrandMark((76 * unit).dp, Modifier.padding(top = (6 * unit).dp), com.watchtv.BuildConfig.NAME)
                    Spacer(Modifier.height((18 * unit).dp))
                    Box {
                        Box(Modifier.graphicsLayer { translationY = (itemHeight + gap).toPx() * position }
                            .fillMaxWidth().height(itemHeight).clip(capsule).background(selectionGlass))
                        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                            wideTabs.forEachIndexed { index, (route, label, icon) ->
                                val requester = railTargets[index]
                                val active = state.screen == route
                                if (active) SideEffect { activeFocus = requester }
                                TvMenuItem(label, icon, active, unit, itemHeight, requester,
                                    railTargets.getOrNull(index-1), railTargets.getOrNull(index+1)) { navigate(route) }
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().then(if (restoresPageFocus) Modifier else Modifier.tvPagePadding(state.screen, unit))
                    .focusRequester(contentFocus).focusProperties { this.onExit = { if (remoteControls && requestedFocusDirection == FocusDirection.Left) activeFocus.requestFocus() } }.focusGroup()) {
                    CompositionLocalProvider(LocalT9Visible provides pickerVisible, LocalRailSpace provides railWidth, LocalPreferredContentFocus provides preferred, LocalMenuFocus provides menuFocus,
                        LocalStartupHeroFocus provides consumeStartup.takeIf { startupHero }) { content() }
                }
                if (!pickerVisible.value) TvTopBar(state)
            }
        }
    }
    if (exitDialog) StudioExitDialog(onDismiss = { exitDialog = false }, onExit = {
        exitDialog = false
        onExit()
    })
}

internal fun widePageGutter(unit: Float) = (48 * unit).dp

internal val LocalT9Visible = staticCompositionLocalOf<MutableState<Boolean>?> { null }
internal val LocalRailSpace = staticCompositionLocalOf { 0.dp }
internal fun tvRailWidth(unit: Float) = maxOf(74.dp, (160 * unit).dp)
internal fun Modifier.tvPagePadding(screen: Screen, unit: Float): Modifier {
    if (screen == Screen.HOME || screen == Screen.SEARCH) return this
    val gutter = widePageGutter(unit)
    return padding(start = tvRailWidth(unit) + gutter, end = gutter)
}

@Composable
internal fun StudioExitDialog(onDismiss: () -> Unit, onExit: () -> Unit, onHome: (() -> Unit)? = null) {
    val continueFocus = remember { FocusRequester() }
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val shape = RoundedCornerShape(24.dp)
    var exitRequested by remember { mutableStateOf(false) }
    var homeRequested by remember { mutableStateOf(false) }
    AnimatedStudioDialog(onClose = {
        onDismiss()
        if (exitRequested) onExit() else if (homeRequested) onHome?.invoke()
    }) { dismiss ->
        Column(Modifier.widthIn(max = 500.dp).fillMaxWidth().testTag("app-exit-dialog")
            .clip(shape).background(Brush.verticalGradient(listOf(Color(0xFF212B3D), StudioColors.Surface)))
            .border(1.dp, StudioColors.Hairline, shape).padding(24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(com.watchtv.R.drawable.brand_logo), null, Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)))
                Text(if (onHome == null) "退出${com.watchtv.BuildConfig.NAME}？" else "离开直播？", Modifier.weight(1f).semantics { heading() }, color = Color.White,
                    fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                PopupCloseButton({ dismiss {} }, Modifier.offset(x = 8.dp, y = (-8).dp).align(Alignment.Top))
            }
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FocusButton(if (onHome == null) "继续观看" else "返回映界首页", Modifier.weight(1f).heightIn(min = 48.dp)
                    .then(if (remote) Modifier.focusProperties { canFocus = true } else Modifier), requester = continueFocus,
                    primary = true, fontSize = 15.sp, onClick = { dismiss { homeRequested = onHome != null } })
                FocusButton(if (onHome == null) "返回桌面" else "退出到电视桌面", Modifier.weight(1f).heightIn(min = 48.dp), fontSize = 15.sp,
                    backgroundColor = Color.White.copy(alpha = .08f), onClick = { dismiss { exitRequested = true } })
            }
            LaunchedEffect(remote) { if (remote) { withFrameNanos { }; continueFocus.requestFocus() } }
        }
    }
}

@Composable
private fun TvMenuItem(label: String, icon: String, active: Boolean, unit: Float, height: androidx.compose.ui.unit.Dp, requester: FocusRequester,
    previous: FocusRequester?, next: FocusRequester?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Column(Modifier.fillMaxWidth().height(height).pressMotion().focusRequester(requester)
        .focusProperties { up = previous ?: FocusRequester.Cancel; down = next ?: FocusRequester.Cancel }
        .onFocusChanged { focused = it.isFocused }.focusLift(focused, 1.03f)
        .clip(shape).background(if (focused) Color.White.copy(.10f) else Color.Transparent).drawWithContent {
            drawContent()
            if (focused) {
                val stroke = 2.dp.toPx()
                drawRoundRect(StudioColors.Focus, topLeft = androidx.compose.ui.geometry.Offset(stroke/2, stroke/2),
                    size = androidx.compose.ui.geometry.Size(size.width-stroke, size.height-stroke),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius((size.minDimension-stroke)/2),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            }
        }
        .semantics { selected = active }.clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = if (LocalTvMode.current) null else androidx.compose.foundation.LocalIndication.current,
            role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        TabLabel(icon, label, active, (1.8f * unit).coerceIn(.85f, height.value / 44f))
    }
}

@Composable
internal fun TvTopBar(state: AppState = AppState(), onBack: (() -> Unit)? = null, title: String = "", requester: FocusRequester? = null) {
    val unit = LocalStudioScale.current
    Box(Modifier.fillMaxWidth().height(maxOf(42.dp, (70 * unit).dp)).testTag("tv-top-bar")) {
        val tv = LocalTvMode.current
        if (onBack != null || (tv && title.isNotBlank())) Row(Modifier.align(Alignment.TopStart).padding(start = (60 * unit).dp, top = (3 * unit).dp).fillMaxWidth(.75f),
            verticalAlignment = Alignment.CenterVertically) {
            val titleSize = maxOf(15f, 24 * unit).sp
            if (onBack != null) CircularBackButton(onBack, requester = requester, size = maxOf(30.dp, (48 * unit).dp), titleSize = titleSize)
            if (title.isNotBlank()) Text(title, Modifier.padding(start = if (onBack != null) (16 * unit).dp else 0.dp), color = Muted,
                fontSize = titleSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TvStatus(state, Modifier.align(Alignment.TopEnd).padding(top = (8 * unit).dp, end = (8 * unit).dp))
    }
}

@Composable
internal fun TvStatus(state: AppState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var clock by remember { mutableStateOf("") }
    var network by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        while (true) {
            clock = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            network = if (android.os.Build.VERSION.SDK_INT >= 23) manager.activeNetwork != null else {
                @Suppress("DEPRECATION")
                manager.activeNetworkInfo?.isConnected == true
            }
            delay(30_000)
        }
    }
    val unit = LocalStudioScale.current
    Row(modifier.testTag("tv-status").clip(RoundedCornerShape((20 * unit).dp)).background(StudioColors.Television.copy(alpha = .6f))
        .border(.5.dp, StudioColors.Subtle, RoundedCornerShape((20 * unit).dp))
        .padding(horizontal = (16 * unit).dp, vertical = (6 * unit).dp),
        horizontalArrangement = Arrangement.spacedBy((14 * unit).dp), verticalAlignment = Alignment.CenterVertically) {
        NavIcon("wifi", if (network || LocalStudioClock.current != null) Muted else StudioColors.Tertiary, Modifier.size((22 * unit).dp))
        Text(LocalStudioClock.current ?: clock, color = Muted, fontSize = (22 * unit).sp, fontWeight = FontWeight.SemiBold)
    }
}
