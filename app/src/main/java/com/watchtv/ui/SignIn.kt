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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.watchtv.AppViewModel
import com.watchtv.data.ViewerApi

@Composable
private fun LoginField(label: String, hint: String, value: String, secret: Boolean, enabled: Boolean,
                       focus: FocusRequester, change: (String) -> Unit, enter: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(value, { change(it.take(512)) }, enabled = enabled, singleLine = true,
        modifier = Modifier.fillMaxWidth().focusRequester(focus).remoteInputNavigation()
            .onFocusChanged { focused = it.isFocused }.clip(shape).background(Color.White.copy(.065f))
            .border(1.dp, if (focused) StudioColors.Blue else Color.White.copy(.09f), shape),
        textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
        cursorBrush = SolidColor(StudioColors.Blue),
        visualTransformation = if (secret && !show) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
            imeAction = if (secret) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { enter() }, onDone = { enter() }),
        decorationBox = { input ->
            Row(Modifier.heightIn(min = 54.dp).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = Color.White, fontSize = 15.sp, modifier = Modifier.width(54.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(hint, color = Color(0xff989eaa), fontSize = 15.sp, maxLines = 1)
                    input()
                }
                if (secret) Text(if (show) "隐藏" else "显示", color = Color(0xff8fc4ff), fontSize = 14.sp,
                    modifier = Modifier.tvRowFocus().clickable(role = Role.Button) { show = !show }.padding(10.dp))
            }
        })
}

@Composable
internal fun SignIn(model: AppViewModel, site: ViewerApi?, exit: Boolean, resolving: Boolean, busy: Boolean, guestBusy: Boolean,
                    notice: String?, user: String, password: String, setUser: (String) -> Unit, setPassword: (String) -> Unit,
                    back: () -> Unit, switchSite: () -> Unit, retry: () -> Unit, submit: () -> Unit,
                    register: (() -> Unit)?, guest: (() -> Unit)?, paired: (ViewerApi) -> Unit) {
    val wide = LocalWideMode.current
    val bound = model.boundOrigin != null
    val remote = LocalTvMode.current || LocalRemoteControls.current
    val keyboard = LocalSoftwareKeyboardController.current
    var scan by rememberSaveable { mutableStateOf(false) }
    val account = remember { FocusRequester() }
    val pass = remember { FocusRequester() }
    val ready = site != null && !busy && !resolving
    val effects = LocalInteractionEffects.current
    val rise = remember { androidx.compose.animation.core.Animatable(if (resolving) 0f else 1f) }
    val reveal = remember { androidx.compose.animation.core.Animatable(rise.value) }
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(resolving, effects) {
        if (resolving) {
            kotlinx.coroutines.delay(450)
            slow = true
        } else if (effects && rise.value < 1f) {
            kotlinx.coroutines.coroutineScope {
                launch { rise.animateTo(1f, androidx.compose.animation.core.tween(440,
                    easing = androidx.compose.animation.core.CubicBezierEasing(.22f, .72f, .16f, 1f))) }
                launch { reveal.animateTo(1f, androidx.compose.animation.core.tween(330, delayMillis = 100)) }
            }
        } else {
            rise.snapTo(1f)
            reveal.snapTo(1f)
        }
    }
    val formMotion = Modifier.graphicsLayer {
        alpha = reveal.value
        translationY = 18.dp.toPx() * (1f - reveal.value)
    }
    val canSubmit = ready && user.isNotBlank() && password.isNotBlank()
    val login = { keyboard?.hide(); if (canSubmit) submit() }
    LaunchedEffect(remote, wide, scan, ready) {
        if (remote && ready && (wide || !scan)) {
            withFrameNanos { }
            runCatching { account.requestFocus() }
        }
    }
    val code: @Composable () -> Unit = {
        if (ready) PairLogin(model, requireNotNull(site).config, paired)
        else if (busy) ActivitySpinner()
        else if (!wide) {
            Text(notice ?: "暂时无法连接", color = StudioColors.Secondary)
            AccountAction("重新连接", click = retry)
        }
    }
    val fields: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (wide || !bound) Text("账号登录", fontWeight = FontWeight.SemiBold, fontSize = 24.sp,
                color = Color.White, modifier = Modifier.padding(bottom = 8.dp))
            LoginField("账号", "用户名或邮箱", user, false, !busy, account, setUser) { pass.requestFocus() }
            LoginField("密码", "请输入密码", password, true, !busy, pass, setPassword, login)
            if (!notice.isNullOrBlank()) Text(notice, color = StudioColors.Orange, fontSize = 14.sp)
            if (site == null && !busy) AccountAction("重新连接", Modifier.fillMaxWidth(), click = retry)
            else AccountAction("登录",
                Modifier.fillMaxWidth().padding(top = 6.dp), enabled = canSubmit, loading = busy && !guestBusy, click = login)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (register != null) AccountAction("注册新账号", plain = true, enabled = !busy, click = register)
                if (guest != null) AccountAction("游客访问", plain = true, enabled = !busy, loading = guestBusy, click = guest)
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Color(0xff0c1017)).windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        if (!exit || wide) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!exit) RoundControl("返回", "back", back)
            if (wide) BrandSignature(32.dp)
            Spacer(Modifier.weight(1f))
            if (!bound) AccountAction("服务器地址", plain = true, enabled = !busy && !resolving, click = switchSite)
        }
        if (wide && resolving) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (slow) ActivitySpinner()
            }
        } else if (wide && bound) {
            Box(formMotion.fillMaxWidth().weight(1f).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                Row(Modifier.widthIn(max = 924.dp).fillMaxWidth().padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { code() }
                    Box(Modifier.width(1.dp).heightIn(max = 298.dp).fillMaxHeight().background(Color.White.copy(.12f)))
                    Box(Modifier.weight(1.18f).padding(horizontal = 20.dp).verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center) { Box(Modifier.widthIn(max = 368.dp)) { fields() } }
                }
            }
        } else {
            BoxWithConstraints(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 450.dp)
                .fillMaxWidth().weight(1f)) {
                val travel = (maxHeight / 2 - 63.dp).coerceAtLeast(0.dp)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) form@{
                    if (!wide) BrandMark(78.dp, Modifier.graphicsLayer {
                        translationY = travel.toPx() * (1f - rise.value)
                    })
                    if (resolving) {
                        if (slow) ActivitySpinner(Modifier.offset(y = travel + 20.dp).size(22.dp))
                        return@form
                    }
                    Column(formMotion.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!wide) Text("登录" + com.watchtv.BuildConfig.NAME, color = Color.White, fontSize = 28.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 30.dp))
                        if (bound) {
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
                            Spacer(Modifier.height(24.dp))
                        }
                        if (bound && scan) Box(Modifier.fillMaxWidth().height(310.dp), contentAlignment = Alignment.Center) { code() }
                        else fields()
                    }
                }
            }
        }
    }
}
