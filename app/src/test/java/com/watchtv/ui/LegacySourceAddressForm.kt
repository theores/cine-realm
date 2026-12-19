package com.watchtv.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.R
import com.watchtv.Screen
import com.watchtv.data.SubscriptionQr
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private enum class SubscriptionPage { OVERVIEW, ADDRESS, IMPORT }
private enum class SubscriptionKind(val label: String) { VOD("点播"), LIVE("直播") }
private data class SubscriptionSave(val live: Boolean, val previousRevision: Int)

@Composable
fun SetupScreen(state: AppState, model: AppViewModel, first: FocusRequester, active: Boolean = true, initialLive: Boolean = false) {
    val savedAddress = remember(state.sourceSavedRevision, state.server) { model.editableServer() }
    val onboarding = rememberSaveable { !initialLive && savedAddress.isBlank() && !model.hasSetupBackTarget() }
    var page by rememberSaveable { mutableStateOf(if (initialLive) SubscriptionPage.ADDRESS else SubscriptionPage.OVERVIEW) }
    var kindHint by rememberSaveable { mutableStateOf(SubscriptionKind.LIVE.takeIf { initialLive }) }
    var address by remember { mutableStateOf("") }
    var review by remember { mutableStateOf<SubscriptionQr?>(null) }
    var choosingKind by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf<SubscriptionSave?>(null) }
    var liveSaved by rememberSaveable { mutableStateOf(false) }
    var returnFocus by remember { mutableStateOf(first) }
    val tv = LocalTvMode.current
    val wide = LocalWideMode.current
    val remote = tv || LocalRemoteControls.current
    val keyboard = LocalSoftwareKeyboardController.current
    val manualFocus = remember { FocusRequester() }
    val liveFocus = remember { FocusRequester() }
    val importFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val choiceFocus = remember { FocusRequester() }
    val liveModel: LiveSourceViewModel = liveSourceModel()
    val liveState by liveModel.state.collectAsStateWithLifecycle()
    val liveSource = liveState.sources.firstOrNull()
    val busy = state.busy || liveState.busy

    fun clearReview() {
        review = null
        choosingKind = false
        issue = null
        saving = null
    }

    fun openAddress(kind: SubscriptionKind?, opener: FocusRequester = first) {
        liveSaved = false
        kindHint = kind
        address = when (kind) {
            SubscriptionKind.VOD -> savedAddress
            SubscriptionKind.LIVE -> liveSource?.url.orEmpty()
            null -> ""
        }
        returnFocus = opener
        clearReview()
        page = SubscriptionPage.ADDRESS
    }

    fun acceptScan(subscription: SubscriptionQr) {
        val scannedKind = if (subscription.live) SubscriptionKind.LIVE else SubscriptionKind.VOD
        val expected = kindHint
        if (expected != null && expected != scannedKind) {
            clearReview()
            issue = "请扫描" + expected.label + "订阅二维码"
            return
        }
        clearReview()
        address = subscription.address
        review = subscription
    }

    fun back() {
        if (page == SubscriptionPage.OVERVIEW || initialLive && page == SubscriptionPage.ADDRESS) model.back()
        else if (!busy) {
            page = SubscriptionPage.OVERVIEW
            kindHint = null
            clearReview()
        }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@rememberLauncherForActivityResult
        val subscription = SubscriptionQr.parse(raw)
        if (subscription == null) {
            clearReview()
            issue = "请扫描 后台生成的订阅二维码"
        } else acceptScan(subscription)
    }
    val scan = {
        keyboard?.hide()
        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setOrientationLocked(true)
            .setCaptureActivity(SyncCaptureActivity::class.java).setBeepEnabled(false).setPrompt(""))
    }

    LaunchedEffect(active, state.screen) {
        if (active && state.screen == Screen.SETUP) model.takeScannedSubscription()?.let {
            openAddress(null)
            acceptScan(it)
        }
    }
    LaunchedEffect(initialLive, liveSource?.id) {
        if (initialLive && address.isBlank() && review == null) address = liveSource?.url.orEmpty()
    }
    LaunchedEffect(state.sourceSavedRevision, liveState.savedRevision) {
        val attempt = saving ?: return@LaunchedEffect
        val revision = if (attempt.live) liveState.savedRevision else state.sourceSavedRevision
        if (revision > attempt.previousRevision) {
            clearReview()
            liveSaved = attempt.live
            if (!initialLive) {
                kindHint = null
                address = ""
                page = SubscriptionPage.OVERVIEW
            }
        }
    }

    fun checkAddress(kind: SubscriptionKind? = kindHint) {
        val draft = address.trim()
        val url = (if ("://" in draft) draft else "https://$draft").toHttpUrlOrNull()
        if (url == null || draft.any(Char::isWhitespace) || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            issue = "请输入有效的订阅地址"
            return
        }
        issue = null
        val parsed = SubscriptionQr.parse(url.toString())
        val recognizedLive = parsed?.live == true || url.encodedPath.endsWith(".m3u", true) || url.encodedPath.endsWith(".txt", true)
        if (kindHint == SubscriptionKind.VOD && recognizedLive) {
            issue = "这个地址属于直播订阅，请在直播一栏配置"
            return
        }
        val live = when {
            recognizedLive -> true
            kind != null -> kind == SubscriptionKind.LIVE
            parsed != null -> false
            else -> {
                choosingKind = true
                return
            }
        }
        choosingKind = false
        val normalized = parsed?.takeIf { it.live == live }?.address ?: url.toString()
        review = SubscriptionQr(normalized, live)
    }

    fun submit() {
        keyboard?.hide()
        val candidate = review
        if (candidate == null) {
            checkAddress()
        } else {
            issue = null
            val revision = if (candidate.live) liveState.savedRevision else state.sourceSavedRevision
            saving = SubscriptionSave(candidate.live, revision)
            if (candidate.live) liveModel.saveAddress(candidate.address)
            else model.connect(candidate.address, stayInSetup = true)
        }
    }

    BackHandler(active && page != SubscriptionPage.OVERVIEW) { back() }
    LaunchedEffect(page, remote, active, busy, choosingKind, review, savedAddress) {
        if (!remote || !active || busy) return@LaunchedEffect
        withFrameNanos { }
        val requester = when {
            page == SubscriptionPage.IMPORT -> importFocus
            choosingKind -> choiceFocus
            review != null -> saveFocus
            page == SubscriptionPage.ADDRESS -> first
            onboarding && savedAddress.isNotBlank() -> first
            else -> returnFocus
        }
        requester.requestFocus()
    }

    val firstStep = onboarding && page == SubscriptionPage.OVERVIEW
    val title = when (page) {
        SubscriptionPage.OVERVIEW -> "订阅源"
        SubscriptionPage.ADDRESS -> kindHint?.let { it.label + "订阅" } ?: "添加订阅"
        SubscriptionPage.IMPORT -> "接收设置"
    }
    Column(Modifier.fillMaxSize().background(StudioColors.Television).then(if (!tv) Modifier.imePadding() else Modifier)) {
        val canGoBack = page != SubscriptionPage.OVERVIEW || model.hasSetupBackTarget()
        if (wide) TvTopBar(state, if (canGoBack && !firstStep) ::back else null, if (firstStep) "" else title)
        else if (canGoBack && !firstStep) SecondaryPageHeader(title, ::back)
        when {
            page == SubscriptionPage.IMPORT -> Box(Modifier.weight(1f).fillMaxWidth().focusRequester(importFocus).focusGroup()) {
                SyncReceiveContent(active, model::importSettings, ::back)
            }
            firstStep && tv -> Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 36.dp), contentAlignment = Alignment.Center) {
                Row(Modifier.widthIn(max = 800.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(54.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SubscriptionBrand()
                        Text(if (savedAddress.isBlank()) "连接你的影视站" else "订阅已就绪", fontSize = 32.sp, fontWeight = FontWeight.Bold)
                        if (savedAddress.isBlank()) Text("用账号同步观看记录和收藏。\n也可以用同一网络的手机扫码配对。",
                            color = Muted, fontSize = 15.sp, lineHeight = 22.sp)
                        if (liveSaved) Text("直播订阅已保存", color = Muted, fontSize = 13.sp)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FocusButton(if (savedAddress.isBlank()) "显示配对码" else "进入首页",
                            Modifier.fillMaxWidth().heightIn(min = 50.dp), requester = first, primary = true, radius = 13.dp, fontSize = 16.sp) {
                            if (savedAddress.isBlank()) {
                                returnFocus = first
                                page = SubscriptionPage.IMPORT
                            } else model.navigate(Screen.HOME)
                        }
                        SubscriptionRow("用遥控器输入地址", "输入订阅链接", "library", Modifier.focusRequester(manualFocus)) {
                            openAddress(null, manualFocus)
                        }
                        if (savedAddress.isBlank()) FocusButton("连接 账号", Modifier.fillMaxWidth().heightIn(min = 48.dp)) { model.showAccount("") }
                    }
                }
            }
            else -> Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 490.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(top = if (firstStep) 28.dp else 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (firstStep) {
                        SubscriptionBrand()
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(if (savedAddress.isBlank()) "添加订阅" else "订阅已就绪", fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            if (savedAddress.isBlank()) Text("登录后跨设备续播，或添加点播与直播订阅", color = Muted, fontSize = 13.sp)
                        }
                        if (savedAddress.isNotBlank()) FocusButton("进入首页", Modifier.fillMaxWidth().heightIn(min = 50.dp),
                            primary = true, requester = first, radius = 13.dp, fontSize = 16.sp, onClick = { model.navigate(Screen.HOME) })
                    }
                    if (page == SubscriptionPage.OVERVIEW && state.viewer == null) {
                        FocusButton("连接 账号", Modifier.fillMaxWidth().heightIn(min = 48.dp), primary = true, enabled = !busy) { model.showAccount() }
                    }
                    if (page == SubscriptionPage.ADDRESS || firstStep && savedAddress.isBlank()) {
                        val liveError = saving?.live == true || kindHint == SubscriptionKind.LIVE
                        SourceAddressForm(address, { address = it; liveSaved = false; clearReview() }, busy, ::submit, requester = first,
                            action = if (review == null) "检查订阅" else "测试并保存", actionRequester = saveFocus,
                            onScan = if (tv) null else scan, enabled = !choosingKind,
                            error = issue ?: if (liveError) liveState.error else state.error,
                            disclosure = {
                                if (choosingKind) {
                                    Text("选择订阅类型", color = Muted, fontSize = 13.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FocusButton("点播", Modifier.weight(1f), requester = choiceFocus) { checkAddress(SubscriptionKind.VOD) }
                                        FocusButton("直播列表", Modifier.weight(1f)) { checkAddress(SubscriptionKind.LIVE) }
                                    }
                                }
                                review?.let {
                                    Column(Modifier.fillMaxWidth().background(StudioColors.Surface, RoundedCornerShape(12.dp)).padding(13.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(if (it.live) "直播订阅" else "点播订阅", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                        Text(subscriptionHost(it.address), color = Muted, fontSize = 13.sp)
                                        if (!it.live) Text("同一站点有可用直播源时会自动配置", color = Muted, fontSize = 12.sp)
                                    }
                                }
                            })
                        if (initialLive && liveSource != null && review == null) FocusButton("刷新直播频道",
                            Modifier.fillMaxWidth().heightIn(min = 44.dp), enabled = !busy, radius = 12.dp,
                            onClick = { liveModel.refresh(liveSource.id) })
                    } else if (!firstStep) {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(StudioColors.Surface)) {
                            SubscriptionRow("点播", savedAddress.takeIf { it.isNotBlank() }?.let(::subscriptionHost) ?: "未配置",
                                "library", Modifier.focusRequester(first), !busy, action = if (savedAddress.isBlank()) "添加" else "更换") {
                                openAddress(SubscriptionKind.VOD)
                            }
                            HorizontalDivider(Modifier.padding(start = 46.dp), color = StudioColors.Subtle)
                            SubscriptionRow("直播", liveSource?.url?.let(::subscriptionHost) ?: "未配置",
                                "live", Modifier.focusRequester(liveFocus), !busy, action = if (liveSource == null) "添加" else "更换") {
                                openAddress(SubscriptionKind.LIVE, liveFocus)
                            }
                        }
                    }
                    if (liveSaved) Text("直播订阅已保存", color = Muted, fontSize = 13.sp)
                    if (page == SubscriptionPage.OVERVIEW) {
                        HorizontalDivider(color = StudioColors.Subtle)
                        SubscriptionRow("从另一台映界导入", "在已有设备上扫描本机配对码", "sync",
                            Modifier.focusRequester(importFocus), !busy) {
                            returnFocus = importFocus
                            page = SubscriptionPage.IMPORT
                        }
                    }
                }
            }
        }
    }
}

private fun subscriptionHost(address: String): String = address.toHttpUrlOrNull()?.let { url ->
    if ((url.port == 80 && url.scheme == "http") || (url.port == 443 && url.scheme == "https")) url.host
    else url.host + ":" + url.port
}.orEmpty()

@Composable
private fun SubscriptionBrand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(painterResource(R.drawable.brand_logo), null, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
        Text("映界", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SubscriptionRow(
    title: String, subtitle: String, icon: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, action: String? = null, onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.fillMaxWidth().heightIn(min = 60.dp).clip(shape).tvRowFocus(shape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        NavIcon(icon, StudioColors.Secondary, Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (action != null) Text(action, color = Mint, fontSize = 14.sp)
        else NavIcon("chevron", StudioColors.Tertiary, Modifier.size(14.dp))
    }
}

@Composable
internal fun SourceAddressForm(
    address: String, onAddress: (String) -> Unit, busy: Boolean, onContinue: () -> Unit,
    requester: FocusRequester? = null, action: String = "检查订阅", actionRequester: FocusRequester? = null,
    onScan: (() -> Unit)? = null, enabled: Boolean = true, error: String? = null,
    disclosure: @Composable ColumnScope.() -> Unit = {},
) {
    val canContinue = enabled && !busy && address.isNotBlank()
    val remote = LocalTvMode.current || LocalRemoteControls.current
    var focused by remember { mutableStateOf(false) }
    val fieldShape = RoundedCornerShape(13.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("订阅地址", fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(address, onAddress,
                Modifier.weight(1f).then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
                    .onFocusChanged { focused = it.isFocused }.remoteInputNavigation()
                    .border(if (focused) 1.5.dp else .5.dp, if (focused && remote) Color.White else if (focused) Mint else StudioColors.Hairline, fieldShape),
                placeholder = { Text("粘贴或输入链接", color = Muted, fontSize = 14.sp) }, singleLine = true,
                enabled = !busy, shape = fieldShape,
                trailingIcon = if (address.isNotEmpty() && !busy && !remote) ({
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                        .semantics { contentDescription = "清空源地址" }.clickable { onAddress("") }, contentAlignment = Alignment.Center) {
                        Text("×", fontSize = 19.sp, color = Muted)
                    }
                }) else null,
                colors = TextFieldDefaults.colors(focusedContainerColor = StudioColors.Surface, unfocusedContainerColor = StudioColors.Surface,
                    disabledContainerColor = StudioColors.Surface, focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, keyboardType = KeyboardType.Uri),
                keyboardActions = KeyboardActions(onDone = { if (canContinue) onContinue() }))
            if (onScan != null) FocusButton("扫码", Modifier.height(55.dp).widthIn(min = 60.dp), enabled = !busy,
                radius = 13.dp, fontSize = 14.sp, onClick = onScan)
        }
        disclosure()
        error?.let { Text(it, color = StudioColors.Red, fontSize = 13.sp) }
        FocusButton(if (busy) "正在验证…" else action, Modifier.fillMaxWidth().heightIn(min = 48.dp),
            primary = true, radius = 13.dp, fontSize = 15.sp, enabled = canContinue, requester = actionRequester,
            backgroundColor = if (canContinue) null else StudioColors.Surface, onClick = onContinue)
    }
}
