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
import com.watchtv.AppViewModel
import com.watchtv.data.ViewerApi

@Composable
internal fun LoginField(label: String, hint: String, value: String, secret: Boolean, enabled: Boolean,
                       focus: FocusRequester?, change: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text,
                       done: Boolean = secret, enter: (() -> Unit)? = null) {
    var show by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(value, { change(it.take(512)) }, enabled = enabled, singleLine = true,
        modifier = Modifier.fillMaxWidth().then(if (focus == null) Modifier else Modifier.focusRequester(focus)).remoteInputNavigation()
            .onFocusChanged { focused = it.isFocused }.clip(shape).background(Color.White.copy(.065f))
            .border(1.dp, if (focused) StudioColors.Blue else Color.White.copy(.09f), shape),
        textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
        cursorBrush = SolidColor(StudioColors.Blue),
        visualTransformation = if (secret && !show) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboard,
            imeAction = if (done) ImeAction.Done else ImeAction.Next),
        keyboardActions = if (enter == null) KeyboardActions.Default else KeyboardActions(onNext = { enter() }, onDone = { enter() }),
        decorationBox = { input ->
            Row(Modifier.heightIn(min = if (LocalWideMode.current) 46.dp else 54.dp).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = Color.White, fontSize = 15.sp, modifier = Modifier.width(if (label.length == 5) 90.dp else 74.dp))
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
    val pair = rememberPairLogin(model, site?.config?.takeIf { bound && ready && (wide || scan) }, paired)
    val code: @Composable () -> Unit = {
        if (busy) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ActivitySpinner()
                Text("正在登录…", color = StudioColors.Secondary)
            }
        } else if (ready) PairLogin(pair, qrFocus.takeIf { remote && wide }, account)
        else if (!wide) {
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
                Modifier.fillMaxWidth().padding(top = 6.dp), enabled = canSubmit, loading = busy && !guestBusy, click = login)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (register != null) AccountAction("注册新账号", plain = true, enabled = !busy, click = register)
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
