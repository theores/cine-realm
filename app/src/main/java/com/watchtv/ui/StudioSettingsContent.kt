package com.watchtv.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.watchtv.data.ChannelDirection
import com.watchtv.data.PlayerPreferences
import com.watchtv.data.VideoFit
import com.watchtv.data.VideoDecoderMode
import com.watchtv.data.playerSeekOptions
import com.watchtv.data.playerSpeedOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.data.AudioDecoderMode
import com.watchtv.data.PlayerClockMode

@Composable
fun SettingsScreen(state: AppState, model: AppViewModel) {
    LaunchedEffect(model) { model.refreshCacheSize() }
    StudioSettingsContent(state,
        model::setDetailAutoPlay, model::setAutoNext, model::setAutoPreferLine, model::setPlayerClockMode,
        model::setAudioDecoderMode, model::setLiveAutoSwitch, model::clearPosterCache, model::updatePlayerPreferences, model::setVodAutoSwitch, model::setInteractionEffects,
        onSignOut = { model.signOut() }, onStartInLive = model::setStartInLive)
}

@Composable
fun StudioSettingsContent(state: AppState,
    onAutoPlay: (Boolean) -> Unit, onAutoNext: (Boolean) -> Unit,
    onAutoPreferLine: (Boolean) -> Unit = {},
    onPlayerClockMode: (com.watchtv.data.PlayerClockMode) -> Unit = {},
    onAudioDecoderMode: (com.watchtv.data.AudioDecoderMode) -> Unit = {}, onLiveAutoSwitch: (Boolean) -> Unit = {},
    onClearCache: suspend () -> Unit = {}, updatePreferences: ((PlayerPreferences) -> PlayerPreferences) -> Unit = {}, onVodAutoSwitch: (Boolean) -> Unit = {}, onInteractionEffects: (Boolean) -> Unit = {}, onSignOut: (() -> Unit)? = null,
    onStartInLive: (Boolean) -> Unit = {}) {
    val preferences = state.playerPreferences
    var playerOptions by remember { mutableStateOf("") }
    val closeOptions = { playerOptions = "" }
    var clearCache by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item { StudioSection("播放与进度"); StudioGroup(Modifier.fillMaxWidth()) {
            PreferenceSwitch("详情页自动播放", "关闭时先显示封面，不加载视频流", state.detailAutoPlay, onAutoPlay)
            PreferenceSwitch("自动连播", "当前剧集结束后播放下一集", state.autoNext, onAutoNext)
            ApplicationSettingRow("默认播放速度", "${preferences.speed}×") { playerOptions = "默认播放速度" }
            ApplicationSettingRow("快进与快退时长", "${preferences.seekSeconds} 秒") { playerOptions = "快进与快退时长" }
            PreferenceSwitch("进度画面预览", "拖动进度条时预览画面", preferences.seekPreviewEnabled,
                { enabled -> updatePreferences { it.copy(seekPreviewEnabled = enabled) } })
        } }
        item { StudioSection("点播选线"); StudioGroup(Modifier.fillMaxWidth()) {
            PreferenceSwitch("点播自动切换线路", "当前线路播放失败时尝试其他线路", state.vodAutoSwitch, onVodAutoSwitch)
            PreferenceSwitch("线路并发测速", "按响应速度排序，保留当前播放线路", state.autoPreferLine, onAutoPreferLine)
        } }
        item { StudioSection("直播"); StudioGroup(Modifier.fillMaxWidth()) {
            PreferenceSwitch("启动时全屏直播", "续播上次频道，找不到时播放首个频道", state.startInLive, onStartInLive)
            PreferenceSwitch("直播自动切换线路", "播放失败、超时或无画面时尝试其他线路", state.liveAutoSwitch, onLiveAutoSwitch)
            ApplicationSettingRow("换台方向", preferences.channelDirection.label, divider = false) { playerOptions = "换台方向" }
        } }
        item { StudioSection("画面与弹幕"); StudioGroup(Modifier.fillMaxWidth()) {
            ApplicationSettingRow("画面填充", preferences.videoFit.label) { playerOptions = "画面填充" }
            ApplicationSettingRow("全屏时间提示", state.playerClockMode.label, onClick = { playerOptions = "全屏时间提示" })
            ApplicationSettingRow("弹幕设置", if (preferences.danmaku.enabled) "开启" else "关闭", divider = false) { playerOptions = "弹幕设置" }
        } }
        item { StudioSection("音视频解码"); StudioGroup(Modifier.fillMaxWidth()) {
            ApplicationSettingRow("视频解码方式", preferences.videoDecoder.label) { playerOptions = "视频解码方式" }
            ApplicationSettingRow("音频解码方式", state.audioDecoderMode.label, divider = false, onClick = { playerOptions = "音频解码方式" })
        } }
        item { StudioSection("通用"); StudioGroup(Modifier.fillMaxWidth()) {
            PreferenceSwitch("操作效果反馈", "", state.interactionEffects, onInteractionEffects)
            LocalUpdates.current?.let { updater ->
                val enabled by updater.autoInstall.collectAsState()
                PreferenceSwitch("自动安装更新", "下载完成后自动打开安装程序，仍需系统确认", enabled, updater::changeAutoInstall)
            }
            ApplicationSettingRow("清理缓存", state.cacheSizeBytes?.let { String.format(java.util.Locale.ROOT, "%.2f MB", it / 1_048_576.0) } ?: "…", divider = false, onClick = { clearCache = true })
        } }
        if (state.viewer != null && onSignOut != null) item {
            var confirming by remember { mutableStateOf(false) }
            StudioGroup(Modifier.fillMaxWidth()) {
                AccountAction("退出登录", Modifier.fillMaxWidth(), plain = true, danger = true) { confirming = true }
            }
            if (confirming) ConfirmExit("退出当前账号？", { confirming = false }, onSignOut)
        }
    }
    when (playerOptions) {
        "视频解码方式" -> PreferenceOptions(playerOptions, VideoDecoderMode.entries, preferences.videoDecoder, { it.label }, { it.description }, closeOptions) {
            mode -> updatePreferences { it.copy(videoDecoder = mode) }
        }
        "音频解码方式" -> PreferenceOptions(playerOptions, AudioDecoderMode.entries, state.audioDecoderMode, { it.label }, { it.description },
            closeOptions, onAudioDecoderMode)
        "画面填充" -> PreferenceOptions(playerOptions, VideoFit.entries, preferences.videoFit, { it.label }, { it.description }, closeOptions) {
            fit -> updatePreferences { it.copy(videoFit = fit) }
        }
        "快进与快退时长" -> PreferenceOptions(playerOptions, playerSeekOptions, preferences.seekSeconds, { "${it} 秒" }, ::seekOptionDetail, closeOptions) {
            seconds -> updatePreferences { it.copy(seekSeconds = seconds) }
        }
        "默认播放速度" -> PreferenceOptions(playerOptions, playerSpeedOptions, preferences.speed, { "${it}×" }, ::speedOptionDetail, closeOptions) {
            speed -> updatePreferences { it.copy(speed = speed) }
        }
        "换台方向" -> PreferenceOptions(playerOptions, ChannelDirection.entries, preferences.channelDirection, { it.label }, { it.description }, closeOptions) {
            direction -> updatePreferences { it.copy(channelDirection = direction) }
        }
        "全屏时间提示" -> PreferenceOptions(playerOptions, PlayerClockMode.entries, state.playerClockMode, { it.label }, { it.description },
            closeOptions, onPlayerClockMode)
        "弹幕设置" -> StudioPopup(playerOptions, closeOptions) {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                DanmakuSettings(preferences.danmaku, { preset -> updatePreferences { it.copy(danmaku = preset) } }, showOffset = false)
            }
        }
    }
    if (clearCache) {
        StudioPopup("清理缓存？", { clearCache = false }) { dismiss ->
            var clearing by remember { mutableStateOf(false) }
            Text("清理首页、频道列表、卡片和图片缓存，保留收藏和观看记录。", color = Muted, fontSize = 14.sp)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                FocusButton("取消", enabled = !clearing, onClick = { dismiss {} })
                FocusButton(if (clearing) "正在清理…" else "确认清理", enabled = !clearing, onClick = {
                    dismiss {
                        clearing = true
                        try { onClearCache() } finally { clearing = false }
                    }
                })
            }
        }
    }
}

@Composable
private fun ApplicationSettingRow(title: String, value: String, divider: Boolean = true, onClick: () -> Unit) {
    StudioSettingRow(title, value, divider, roomy = LocalWideMode.current, onClick = onClick)
}

@Composable
internal fun PopupCloseButton(onClose: () -> Unit, modifier: Modifier = Modifier) {
    if (LocalTvMode.current) return
    var focused by remember { mutableStateOf(false) }
    Box(modifier.size(28.dp).onFocusChanged { focused = it.isFocused }.clip(CircleShape)
        .background(Color.White.copy(alpha = if (focused) .14f else .055f))
        .remoteHighlight(focused, CircleShape)
        .semantics { contentDescription = "关闭面板" }.clickable(role = Role.Button, onClick = onClose),
        contentAlignment = Alignment.Center) {
        NavIcon("close", Color.White, Modifier.size(14.dp))
    }
}

@Composable
internal fun PopupTitle(title: String, onClose: () -> Unit, closeModifier: Modifier = Modifier) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(title, Modifier.weight(1f).padding(end = 8.dp).semantics { heading() }, color = Color.White,
            fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        PopupCloseButton(onClose, closeModifier.offset(x = 6.dp, y = (-5).dp))
    }
}

@Composable
internal fun AnimatedStudioDialog(onClose: () -> Unit, visible: Boolean = true, maxWidth: androidx.compose.ui.unit.Dp = 500.dp,
    bottomSheet: Boolean = false, content: @Composable (dismiss: (suspend () -> Unit) -> Unit) -> Unit) {
    val effects = LocalInteractionEffects.current
    val visibility = remember { MutableTransitionState(!effects).apply { targetState = true } }
    val closed by rememberUpdatedState(onClose)
    val scope = rememberCoroutineScope()
    var runningAction by remember { mutableStateOf(false) }
    val dismiss: (suspend () -> Unit) -> Unit = { action ->
        if (visibility.targetState && !runningAction) {
            runningAction = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    action()
                    visibility.targetState = false
                } finally {
                    runningAction = false
                }
            }
        }
    }
    val cancel = { dismiss {} }
    LaunchedEffect(visibility) {
        snapshotFlow { visibility.isIdle && !visibility.currentState && !visibility.targetState }.first { it }
        closed()
    }
    LaunchedEffect(visible) { if (!visible) cancel() }
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        KeepDialogImmersive(window, LocalWideMode.current)
        SideEffect {
            window?.setWindowAnimations(0)
            window?.setDimAmount(0f)
        }
        val shade = remember { androidx.compose.animation.core.Animatable(if (effects) 0f else .57f) }
        LaunchedEffect(visibility.targetState) {
            val opening = visibility.targetState
            if (!effects) shade.snapTo(if (opening) .57f else 0f)
            else shade.animateTo(if (opening) .57f else 0f,
                tween(if (opening) SurfaceEnterMs else SurfaceExitMs, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        }
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().drawBehind { drawRect(Color.Black, alpha = shade.value) }
                .dismissOnBackdrop(cancel))
            BoxWithConstraints(Modifier.fillMaxSize().imePadding().clipToBounds()) {
                val viewportHeight = constraints.maxHeight
                // From the centered position, move the card's top edge just beyond the viewport.
                val belowViewport: (Int) -> Int = { cardHeight -> if (bottomSheet) cardHeight + viewportHeight / 8 else (viewportHeight + cardHeight + 1) / 2 }
                AnimatedVisibility(
                    visibility,
                    Modifier.align(if (bottomSheet) Alignment.BottomCenter else Alignment.Center)
                        .padding(horizontal = if (bottomSheet) 12.dp else 24.dp, vertical = 16.dp)
                        .widthIn(max = maxWidth).heightIn(max = maxHeight * .86f),
                    enter = if (effects) slideInVertically(tween(SurfaceEnterMs, easing = LinearOutSlowInEasing), belowViewport) else EnterTransition.None,
                    exit = if (effects) slideOutVertically(tween(SurfaceExitMs, easing = FastOutLinearInEasing), belowViewport) else ExitTransition.None,
                ) {
                    // Establish the card as a pointer target without consuming its controls' events.
                    Box(Modifier.pointerInput(Unit) {
                        awaitPointerEventScope { while (true) awaitPointerEvent() }
                    }) { content(dismiss) }
                }
            }
        }
    }
}

@Composable
internal fun StudioPopup(title: String, close: () -> Unit, showClose: Boolean = true, content: @Composable (dismiss: (suspend () -> Unit) -> Unit) -> Unit) {
    AnimatedStudioDialog(close) { dismiss ->
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val contentHeight = (maxHeight - 88.dp).coerceAtLeast(64.dp)
            Column(Modifier.fillMaxWidth().sheetSurface(RoundedCornerShape(26.dp), raised = true)
                .padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (showClose) PopupTitle(title, { dismiss {} })
                else Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Column(Modifier.heightIn(max = contentHeight), verticalArrangement = Arrangement.spacedBy(12.dp)) { content(dismiss) }
            }
        }
    }
}

@Composable
private fun <T> PreferenceOptions(title: String, values: List<T>, selected: T, label: (T) -> String,
    detail: (T) -> String, close: () -> Unit, onSelect: (T) -> Unit) {
    StudioPopup(title, close) { dismiss ->
        SettingsChoices(values, selected, label, detail, Modifier.fillMaxWidth().heightIn(max = 436.dp)) { value ->
            dismiss { onSelect(value) }
        }
    }
}

@Composable
internal fun <T> SettingsChoices(values: List<T>, selected: T, label: (T) -> String, detail: (T) -> String,
    modifier: Modifier = Modifier, active: Boolean = true, onSelect: (T) -> Unit) {
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val rowFocus = remember(values.size) { List(values.size) { FocusRequester() } }
    Column(modifier.verticalScroll(rememberScrollState()).selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEachIndexed { index, value ->
            SettingsChoiceRow(label(value), detail(value), selected == value,
                Modifier.focusRequester(rowFocus[index]).onPreviewKeyEvent { event ->
                    if (!remote || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val target = when (event.key) {
                        Key.DirectionDown -> index + 1
                        Key.DirectionUp -> index - 1
                        else -> return@onPreviewKeyEvent false
                    }
                    rowFocus.getOrNull(target)?.requestFocus() ?: false
                }) { onSelect(value) }
        }
    }
    LaunchedEffect(remote, active) {
        if (remote && active) {
            withFrameNanos { }
            rowFocus.getOrNull(values.indexOf(selected).coerceAtLeast(0))?.requestFocus()
        }
    }
}

@Composable
internal fun SettingsChoiceRow(label: String, detail: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.fillMaxWidth().heightIn(min = 58.dp)
        .then(if (remote) Modifier.focusProperties { canFocus = true } else Modifier)
        .onFocusChanged { focused = it.isFocused }.clip(shape)
        .background(if (selected) Mint.copy(alpha = .10f) else Color.White.copy(alpha = .045f))
        .border(.5.dp, if (selected) Mint.copy(alpha = .55f) else StudioColors.Hairline, shape)
        .remoteHighlight(focused, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, color = Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Mint, unselectedColor = Muted))
    }
}

internal fun seekOptionDetail(seconds: Int) = "每次快进或快退 $seconds 秒"

internal fun speedOptionDetail(rate: Float): String = when (rate) {
    1f -> "原速播放"
    .75f -> "减慢四分之一"
    1.25f -> "加快四分之一"
    1.5f -> "加快一半"
    2f -> "用一半时间看完"
    else -> "用三分之一的时间看完"
}

@Composable
private fun PreferenceSwitch(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val wide = LocalWideMode.current
    Row(Modifier.then(rememberPageFocus("switch:" + title)).fillMaxWidth().tvRowFocus().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = if (wide) 15.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = if (wide) 16.sp else 15.sp, fontWeight = FontWeight.Medium)
            if (hint.isNotBlank()) Text(hint, Modifier.padding(top = 3.dp), color = StudioColors.Tertiary, fontSize = if (wide) 13.sp else 12.sp)
        }
        val position by androidx.compose.animation.core.animateFloatAsState(
            if (checked) 1f else 0f, if (LocalInteractionEffects.current) androidx.compose.animation.core.tween(165)
            else androidx.compose.animation.core.snap(), label = "preference")
        Box(Modifier.size(48.dp, 30.dp).clip(RoundedCornerShape(15.dp))
            .background(androidx.compose.ui.graphics.lerp(StudioColors.Surface3, Mint, position))
            .border(1.dp, StudioColors.Hairline, RoundedCornerShape(15.dp)).padding(3.dp)) {
            Box(Modifier.offset(x = (18 * position).dp).size(24.dp).clip(RoundedCornerShape(12.dp)).background(Color.White))
        }
    }
    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(.5.dp).background(StudioColors.Hairline))
}

@Composable
internal fun KeepDialogImmersive(window: android.view.Window?, immersive: Boolean) {
    DisposableEffect(window, immersive) {
        if (window == null || !immersive) return@DisposableEffect onDispose { }
        val decor = window.decorView
        fun hideBars() {
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, decor)
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { if (it) hideBars() }
        decor.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        hideBars()
        onDispose {
            if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
        }
    }
}
