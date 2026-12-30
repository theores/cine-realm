package com.watchtv.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppViewModel
import com.watchtv.data.ViewerApi

private val SplitLogin = staticCompositionLocalOf { false }
private val LoginAccent = Color(0xff71caff)

@Composable
private fun LandscapeLogin(back: (() -> Unit)?, resolving: Boolean, code: @Composable () -> Unit, fields: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().brandBackdrop(true).windowInsetsPadding(WindowInsets.safeDrawing)) {
        // Scale both halves together, independently of the soft keyboard.
        val density = LocalDensity.current
        val scale = minOf(maxWidth.value / 1040f, maxHeight.value / 548f).coerceAtLeast(.68f)
        CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale), SplitLogin provides true) {
            Box(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).heightIn(min = maxHeight / scale), contentAlignment = Alignment.Center) {
                val heading = @Composable { title: String ->
                    Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 34.sp)
                    Spacer(Modifier.height(24.dp))
                }
                Row(Modifier.widthIn(max = 940.dp).fillMaxWidth().padding(vertical = 52.dp),
                    horizontalArrangement = Arrangement.Center) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        heading("扫码登录")
                        if (resolving) Box(Modifier.size(292.dp), contentAlignment = Alignment.Center) { ActivitySpinner() }
                        else code()
                    }
                    Spacer(Modifier.width(1.dp).height(400.dp).background(Brush.verticalGradient(listOf(
                        Color.Transparent, Color.White.copy(.16f), Color.White.copy(.16f), Color.Transparent))))
                    Column(Modifier.weight(1f).padding(horizontal = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        heading("账号登录")
                        if (!resolving) fields()
                    }
                }
            }
            if (back != null) Box(Modifier.padding(start = 24.dp, top = 16.dp)) { RoundControl("返回", "back", back) }
        }
    }
}

@Composable
private fun WidePairLogin(state: PairLoginState, focus: FocusRequester, account: FocusRequester, ready: Boolean, available: Boolean) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    val remote = LocalTvMode.current || LocalRemoteControls.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(292.dp).focusRequester(focus).focusProperties { right = account }
            .onFocusChanged { focused = it.isFocused }
            .border(3.dp, if (focused) LoginAccent else Color.Transparent, shape)
            .padding(7.dp).clip(RoundedCornerShape(17.dp)).background(Color.White)
            .clickable(enabled = ready, role = Role.Button, onClickLabel = "刷新二维码") { state.refresh++ }
            .padding(4.dp), contentAlignment = Alignment.Center) {
            PairPicture(state, available)
        }
        Spacer(Modifier.height(14.dp))
        Text(state.caption(available), color = Color.White, fontSize = 17.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (available) Text(if (!ready || state.finalizing) "" else if (remote) "按确定键刷新  ·  按右键输入账号"
            else if (state.scanned) "点击刷新二维码" else "在手机上确认登录  ·  点击二维码刷新",
            Modifier.padding(top = 6.dp), color = if (focused) LoginAccent else StudioColors.Secondary, fontSize = 14.sp)
    }
}

@Composable
private fun LoginAction(label: String, enabled: Boolean, loading: Boolean, plain: Boolean = false, click: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(if (plain) 12.dp else 16.dp)
    val fill = when {
        focused -> Color.White
        plain -> Color.Transparent
        enabled || loading -> Color(0xff1689ef)
        else -> Color(0xff243c59)
    }
    val ink = when {
        focused -> Color(0xff0a203b)
        !enabled && !loading -> Color(0xff9fb4cb)
        plain -> LoginAccent
        else -> Color.White
    }
    Box((if (plain) Modifier else Modifier.fillMaxWidth()).heightIn(min = if (plain) 44.dp else 58.dp)
        .onFocusChanged { focused = it.isFocused }.clip(shape).background(fill)
        .clickable(enabled = enabled, role = Role.Button, onClick = click).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center) {
        if (loading) ActivitySpinner(Modifier.size(22.dp))
        else Text(label, color = ink, fontSize = if (plain) 16.sp else 19.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun PasswordEye(visible: Boolean, enabled: Boolean = true, toggle: () -> Unit) {
    val ink = if (visible) LoginAccent else StudioColors.Secondary
    val label = if (visible) "隐藏密码" else "显示密码"
    Box(Modifier.size(44.dp).tvRowFocus(RoundedCornerShape(12.dp))
        .semantics { contentDescription = label }
        .clickable(enabled = enabled, role = Role.Button, onClick = toggle), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(22.dp)) {
            val w = size.width
            val stroke = Stroke(w * .075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val outline = Path().apply {
                moveTo(.04f * w, .5f * w)
                cubicTo(.27f*w, .075f*w, .73f*w, .075f*w, .96f*w, .5f*w)
                cubicTo(.73f*w, .925f*w, .27f*w, .925f*w, .04f*w, .5f*w)
                close()
            }
            drawPath(outline, ink, style = stroke)
            drawCircle(ink, .14f * w, style = stroke)
            if (!visible) drawLine(ink, Offset(.13f*w, .1f*w), Offset(.87f*w, .9f*w), stroke.width, StrokeCap.Round)
        }
    }
}

@Composable
internal fun LoginField(label: String, hint: String, value: String, secret: Boolean, enabled: Boolean,
                       focus: FocusRequester?, change: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text,
                       done: Boolean = secret, enter: (() -> Unit)? = null) {
    var show by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val split = SplitLogin.current
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(value, { change(it.take(512)) }, enabled = enabled, singleLine = true,
        modifier = Modifier.fillMaxWidth().then(if (focus == null) Modifier else Modifier.focusRequester(focus)).remoteInputNavigation()
            .onFocusChanged { focused = it.isFocused }.clip(shape)
            .background(if (split && focused) LoginAccent.copy(.14f) else Color.White.copy(.065f))
            .border(if (split && focused) 2.dp else 1.dp, if (focused) LoginAccent else Color.White.copy(.09f), shape),
        textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
        cursorBrush = SolidColor(StudioColors.Blue),
        visualTransformation = if (secret && !show) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboard,
            imeAction = if (done) ImeAction.Done else ImeAction.Next),
        keyboardActions = if (enter == null) KeyboardActions.Default else KeyboardActions(onNext = { enter() }, onDone = { enter() }),
        decorationBox = { input ->
            Row(Modifier.heightIn(min = if (split) 62.dp else if (LocalWideMode.current) 46.dp else 54.dp).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                if (split) {
                    NavIcon(if (secret) "lock" else "profile", if (focused) LoginAccent else StudioColors.Secondary,
                        Modifier.size(22.dp).semantics { contentDescription = label })
                    Spacer(Modifier.width(14.dp))
                } else Text(label, color = Color.White, fontSize = 15.sp, modifier = Modifier.width(if (label.length == 5) 90.dp else 74.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(hint, color = Color(0xff989eaa), fontSize = 15.sp, maxLines = 1)
                    input()
                }
                if (secret) PasswordEye(show, enabled) { show = !show }
            }
        })
}

@Composable
internal fun SignIn(model: AppViewModel, site: ViewerApi?, exit: Boolean, resolving: Boolean, busy: Boolean, guestBusy: Boolean, pairBusy: Boolean,
                    notice: String?, user: String, password: String, retryRegistration: Boolean, setUser: (String) -> Unit, setPassword: (String) -> Unit,
                    back: () -> Unit, switchSite: () -> Unit, retry: () -> Unit, submit: () -> Unit,
                    register: (() -> Unit)?, guest: (() -> Unit)?, paired: suspend (ViewerApi) -> Unit) {
    val wide = LocalWideMode.current
    val bound = model.boundOrigin != null
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val keyboard = LocalSoftwareKeyboardController.current
    var scan by rememberSaveable { mutableStateOf(false) }
    val qrFocus = remember { FocusRequester() }
    val account = remember { FocusRequester() }
    val pass = remember { FocusRequester() }
    val ready = site != null && !busy && !resolving
    val canSubmit = ready && user.isNotBlank() && password.isNotBlank()
    val login = { keyboard?.hide(); if (canSubmit) submit() }
    LaunchedEffect(remote, wide, scan, ready) {
        if (remote && ready && wide && bound) {
            withFrameNanos { }
            keyboard?.hide()
            runCatching { qrFocus.requestFocus() }
        }
    }
    val pair = rememberPairLogin(model, site?.config?.takeIf { bound && !resolving && (pairBusy || wide || scan) },
        polling = ready || pairBusy, signedIn = paired)
    if (wide && bound) {
        LandscapeLogin(if (exit) null else back, resolving, code = {
            WidePairLogin(pair, qrFocus, account, ready, site != null)
        }) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp).focusProperties { if (ready) left = qrFocus },
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                LoginField("账号", "用户名或邮箱", user, false, ready, account, setUser) { pass.requestFocus() }
                LoginField("密码", "请输入密码", password, true, ready, pass, setPassword, enter = login)
                if (!notice.isNullOrBlank()) Text(notice, color = StudioColors.Orange, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                if (site == null && !busy) LoginAction("重新连接", true, false, click = retry)
                else LoginAction("登录", canSubmit, busy && !guestBusy && !pairBusy, click = login)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (register != null) LoginAction(if (retryRegistration) "重试获取注册状态" else "注册新账号", ready, false, true, register)
                    if (guest != null) LoginAction("游客访问", ready, guestBusy, true, guest)
                }
            }
        }
        return
    }
    val code: @Composable () -> Unit = {
        if (ready || pairBusy) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PairLogin(pair)
            }
        } else if (!wide) {
            Text(notice ?: "暂时无法连接", color = StudioColors.Secondary)
            AccountAction("重新连接", click = retry)
        }
    }
    val fields: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 12.dp)) {
            LoginField("账号", "用户名或邮箱", user, false, !busy, account, setUser) { pass.requestFocus() }
            LoginField("密码", "请输入密码", password, true, !busy, pass, setPassword, enter = login)
            if (!notice.isNullOrBlank()) Text(notice, color = StudioColors.Orange, fontSize = 14.sp)
            if (site == null && !busy) AccountAction("重新连接", Modifier.fillMaxWidth(), click = retry)
            else AccountAction("登录",
                Modifier.fillMaxWidth().padding(top = 6.dp), enabled = canSubmit, loading = busy && !guestBusy && !pairBusy, click = login)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (register != null) AccountAction(if (retryRegistration) "重试获取注册状态" else "注册新账号", plain = true, enabled = !busy, click = register)
                if (guest != null) AccountAction("游客访问", plain = true, enabled = !busy, loading = guestBusy, click = guest)
            }
        }
    }
    AccessSurface(
        title = if (wide) "账号登录" else "登录" + com.watchtv.BuildConfig.NAME,
        back = if (exit) null else back, switchSite = if (bound) null else switchSite,
        busy = busy, resolving = resolving, side = if (bound) code else null,
    ) {
        if (bound && !wide) {
            val round = RoundedCornerShape(12.dp)
            Row(Modifier.fillMaxWidth().clip(round).background(Color.White.copy(.08f)).padding(4.dp)) {
                listOf("账号登录", "扫码登录").forEachIndexed { index, label ->
                    val active = scan == (index == 1)
                    Box(Modifier.weight(1f).height(42.dp).clip(round)
                        .background(if (active) Color(0xff393f4b) else Color.Transparent)
                        .semantics { selected = active }.clickable(enabled = !busy, role = Role.Tab) {
                            keyboard?.hide()
                            scan = index == 1
                        }, contentAlignment = Alignment.Center) {
                        Text(label, color = if (active) Color.White else StudioColors.Secondary,
                            fontWeight = FontWeight.Medium, fontSize = 15.sp)
                    }
                }
            }
        }
        if (!wide && bound && scan) Column(Modifier.fillMaxWidth().heightIn(min = 310.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (ready && !notice.isNullOrBlank()) Text(notice, color = StudioColors.Orange)
            Box(Modifier.fillMaxWidth().height(310.dp), contentAlignment = Alignment.Center) { code() }
        }
        else fields()
    }
}
