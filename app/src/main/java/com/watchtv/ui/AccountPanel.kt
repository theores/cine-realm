package com.watchtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import com.watchtv.Screen
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

// Start I/O immediately. Keep the button stable through fast responses, including errors.
private suspend fun <T> submitForm(request: suspend () -> T): T {
    val start = android.os.SystemClock.elapsedRealtime()
    try { return request() }
    finally { kotlinx.coroutines.delay(350L - (android.os.SystemClock.elapsedRealtime() - start)) }
}

private enum class ViewerPage(val title: String) {
    SITE("欢迎使用映界"), LOGIN("登录映界"), REGISTER("注册账号"),
    EDIT("编辑资料"), PASSWORD("修改密码"), DEVICES("登录设备"), LIMIT("选择要退出的设备")
}

@Composable
internal fun AccountInput(label: String, text: String, secret: Boolean = false, modifier: Modifier = Modifier,
                         keyboard: KeyboardType = KeyboardType.Text, hint: String = "请输入$label", change: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = ControlShape
    BasicTextField(text, { change(it.take(512)) },
        modifier.fillMaxWidth().remoteInputNavigation().onFocusChanged { focused = it.isFocused }
            .sheetSurface(shape, raised = true)
            .then(if (focused) Modifier.border(1.dp, StudioColors.Blue, shape) else Modifier),
        singleLine = true, cursorBrush = SolidColor(StudioColors.Blue),
        textStyle = LocalTextStyle.current.copy(fontSize = 16.sp, color = Color.White),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboard,
            imeAction = ImeAction.Next), decorationBox = { input ->
            Row(Modifier.heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.widthIn(min = 54.dp).padding(end = 16.dp),
                    color = StudioColors.Primary, fontSize = 16.sp)
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Text(if (keyboard == KeyboardType.Uri) "https://example.com" else hint,
                        color = StudioColors.Secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    input()
                }
            }
        })
}

@Composable
internal fun AccountPage(state: AppState, model: AppViewModel, initial: String? = null) {
    val signingIn = initial != null
    val viewer = state.viewer
    val scope = rememberCoroutineScope()
    val returning = remember { !initial.isNullOrBlank() &&
        (initial == model.rememberedServer() || (state.configured && initial == state.server)) }
    var page by remember { mutableStateOf(when (state.screen) {
        Screen.PROFILE -> ViewerPage.EDIT
        Screen.PASSWORD -> ViewerPage.PASSWORD
        Screen.DEVICES -> ViewerPage.DEVICES
        else -> if (returning) ViewerPage.LOGIN else ViewerPage.SITE
    }) }
    var address by remember { mutableStateOf(initial.orEmpty()) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var old by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf(viewer?.nickname.orEmpty()) }
    var email by remember { mutableStateOf(viewer?.email.orEmpty()) }
    var avatar by remember(viewer?.id) { mutableStateOf<ByteArray?>(null) }
    var mode by remember { mutableStateOf("closed") }
    var site by remember { mutableStateOf<ViewerApi?>(null) }
    var guestSite by remember { mutableStateOf<ServerConfig?>(null) }
    var enteringGuest by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf(emptyList<LoginDevice>()) }
    var chosen by remember { mutableStateOf<LoginDevice?>(null) }
    var message by remember { mutableStateOf(state.syncMessage.takeIf { signingIn }) }
    var busy by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    fun go(next: ViewerPage) {
        message = null
        if (next != ViewerPage.LIMIT) { password = ""; confirm = ""; old = "" }
        page = next
    }
    val entry = signingIn && !state.configured && !LocalTvMode.current
    val activity = androidx.activity.compose.LocalActivity.current
    val exitLogin = signingIn && model.boundOrigin != null && !state.configured && page == ViewerPage.LOGIN
    fun back() {
        if (exitLogin) { activity?.finish(); return }
        if (busy) return
        when (page) {
            ViewerPage.LOGIN -> if (entry && model.boundOrigin == null) go(ViewerPage.SITE) else model.closeAccount()
            ViewerPage.SITE -> model.closeAccount()
            ViewerPage.REGISTER, ViewerPage.LIMIT -> go(ViewerPage.LOGIN)
            else -> model.back()
        }
    }
    fun task(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                when {
                    e is ViewerError && e.devices.isNotEmpty() -> { devices = e.devices; go(ViewerPage.LIMIT) }
                    e is ViewerError && e.status == 401 && viewer != null -> model.signOut(true)
                    else -> {
                        if (page == ViewerPage.LOGIN) password = ""
                        message = e.message ?: "操作失败，请重试"
                    }
                }
            } finally { busy = false; enteringGuest = false }
        }
    }
    suspend fun authenticate(replace: String = "") {
        val client = requireNotNull(site)
        val registering = page == ViewerPage.REGISTER
        require(name.isNotBlank() && password.isNotBlank()) { "请填写账号和密码" }
        if (registering) {
            email = checkedEmail(email)
            require(confirm.isNotBlank() && password == confirm) { "请确认两次输入的密码一致" }
            require(mode != "invite" || invite.isNotBlank()) { "请填写邀请码" }
        }
        if (submitForm { client.authenticate(name, password, if (registering) email else null, invite, replace) }) {
            model.connectAccount(client)
        } else {
            go(ViewerPage.LOGIN)
            message = "已提交申请，管理员通过后即可登录"
        }
    }

    fun submit(replace: String = "") = task { authenticate(replace) }
    fun checkServer(input: LanLogin? = null) = task {
        val config = input?.site ?: ServerConfig.parse(address)
        address = config.origin
        require(config.key.isBlank()) { "请仅填写服务器地址" }
        val client = model.viewerClient(config)
        val restricted = client.privateSite()
        val transportError = try { client.requireLoginTransport(); null }
            catch (e: IllegalArgumentException) {
                if (restricted || input != null) throw e
                e.message
            }
        mode = if (transportError != null || input != null) "closed" else try {
            client.registration()
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { "closed" }
        site = client.takeIf { transportError == null }
        guestSite = config.takeUnless { restricted }
        if (input == null) model.rememberServer(config)
        if (page != ViewerPage.LOGIN) go(ViewerPage.LOGIN)
        message = transportError
        if (input != null) {
            name = input.user
            password = input.password
            authenticate()
        }
    }
    fun loadDevices() = task { devices = model.devices() }
    LaunchedEffect(Unit) {
        if (signingIn) {
            val input = model.takeLanLogin()
            if (returning || input != null) checkServer(input)
        } else if (page == ViewerPage.DEVICES) loadDevices()
    }
    BackHandler(enabled = busy || (signingIn && !(entry && page == ViewerPage.SITE))) { back() }
    val form: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().then(if (signingIn && LocalWideMode.current) Modifier else Modifier.fillMaxHeight())) {
            if (signingIn) Row(Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (exitLogin) AccountAction("退出应用", plain = true) { back() }
                else if (page != ViewerPage.SITE || state.configured || LocalTvMode.current)
                    RoundControl("返回", "back", ::back)
                Spacer(Modifier.weight(1f))
                if (model.boundOrigin == null && (page == ViewerPage.LOGIN || page == ViewerPage.REGISTER))
                    AccountAction("服务器地址", plain = true, enabled = !busy) {
                        name = ""; email = ""; invite = ""
                        go(ViewerPage.SITE)
                    }
            }
            if (busy && page in listOf(ViewerPage.DEVICES, ViewerPage.LIMIT)) ActivitySpinner()
            key(page) {
                val remote = LocalRemoteControls.current || LocalTvMode.current
                LaunchedEffect(page) {
                    if (remote) { withFrameNanos { }; runCatching { first.requestFocus() } }
                }
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(top = if (signingIn && !LocalWideMode.current) 36.dp else 14.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val full = Modifier.fillMaxWidth()
                    if (signingIn) {
                        if (!LocalWideMode.current) BrandMark(76.dp, Modifier.padding(bottom = 12.dp), com.watchtv.BuildConfig.NAME)
                        Text(page.title.replace("映界", com.watchtv.BuildConfig.NAME), color = Color.White, fontSize = if (LocalWideMode.current) 26.sp else 32.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp)
                        if (page == ViewerPage.SITE) Text("填写服务器地址，连接你的片库。", color = Muted,
                            fontSize = 15.sp, lineHeight = 21.sp)
                    }
                    if (page == ViewerPage.DEVICES || page == ViewerPage.LIMIT) {
                        message?.let { Text(it, color = StudioColors.Orange, fontSize = 14.sp) }
                    } else Box(Modifier.fillMaxWidth().heightIn(min = 22.dp), contentAlignment = Alignment.CenterStart) {
                        message?.let { Text(it, color = StudioColors.Orange, fontSize = 14.sp, lineHeight = 20.sp) }
                    }
                    when (page) {
                        ViewerPage.SITE -> {
                            AccountInput("服务器地址", address, modifier = Modifier.focusRequester(first), keyboard = KeyboardType.Uri) { address = it }
                            AccountAction("下一步", full.padding(top = 12.dp), enabled = !busy, loading = busy) { checkServer() }
                        }
                        ViewerPage.LOGIN, ViewerPage.REGISTER -> {
                            val register = page == ViewerPage.REGISTER
                            AccountInput("账号", name, modifier = Modifier.focusRequester(first), hint = if (register) "设置用户名" else "用户名或邮箱") { name = it }
                            if (register) AccountInput("邮箱", email, keyboard = KeyboardType.Email) { email = it }
                            AccountInput("密码", password, true) { password = it }
                            if (register) {
                                AccountInput("确认密码", confirm, true) { confirm = it }
                                if (mode == "invite") AccountInput("邀请码", invite) { invite = it }
                            }
                            AccountAction(if (!register) "登录" else if (mode == "approval") "提交注册申请" else "注册并登录",
                                full.padding(top = 12.dp), enabled = !busy && site != null, loading = busy && !enteringGuest) { submit() }
                            if (!register && site == null && !busy) AccountAction("重新连接", full) { checkServer() }
                            if (!register && (mode != "closed" || guestSite != null)) {
                                Row(full, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (mode != "closed") AccountAction("注册新账号", Modifier.weight(1f), enabled = !busy, plain = true) {
                                        go(ViewerPage.REGISTER)
                                    }
                                    guestSite?.let { config ->
                                        AccountAction("游客访问", Modifier.weight(1f), enabled = !busy, plain = true, loading = enteringGuest) {
                                            task {
                                                enteringGuest = true
                                                val guest = model.viewerClient(config)
                                                if (guest.privateSite()) {
                                                    guestSite = null
                                                    error("服务器已开启私有化访问，请登录")
                                                }
                                                if (state.configured && viewer == null && state.server == config.origin) model.closeAccount()
                                                else model.connectAccount(guest)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        ViewerPage.EDIT, ViewerPage.PASSWORD -> {
                            val changePassword = page == ViewerPage.PASSWORD
                            val emailChanged = cleanEmail(email) != viewer?.email.orEmpty()
                            if (!changePassword) {
                                Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    AvatarEditor(viewer, avatar, !busy, { task(it) }, { avatar = it }, { message = it })
                                    Text(viewer?.name.orEmpty(), color = StudioColors.Secondary, fontSize = 15.sp)
                                }
                                AccountInput("昵称", nickname, modifier = Modifier.focusRequester(first)) { nickname = it }
                                AccountInput("邮箱", email, keyboard = KeyboardType.Email) { email = it }
                            }
                            if (changePassword || viewer?.builtin == true && emailChanged) {
                                AccountInput("当前密码", old, true, if (changePassword) Modifier.focusRequester(first) else Modifier) { old = it }
                            }
                            if (changePassword) {
                                AccountInput("新密码", password, true) { password = it }
                                AccountInput("确认密码", confirm, true) { confirm = it }
                            }
                            if (changePassword || viewer?.builtin == true && emailChanged)
                                Text("保存后需重新登录。", color = StudioColors.Secondary, fontSize = 14.sp)
                            AccountAction("保存", full.padding(top = 10.dp), enabled = !busy, loading = busy) { task {
                                val changes = JSONObject()
                                if (changePassword) {
                                    require(old.isNotEmpty() && password.isNotBlank() && password == confirm) { "请填写原密码并确认两次新密码一致" }
                                    changes.put("password", password)
                                } else {
                                    changes.put("nickName", nickname.trim())
                                    if (emailChanged) {
                                        email = checkedEmail(email)
                                        changes.put("email", email)
                                    }
                                }
                                if (old.isNotEmpty()) changes.put("oldPassword", old)
                                submitForm { model.profile(changes, if (changePassword) null else avatar) }
                                if (!changePassword && !(viewer?.builtin == true && emailChanged)) model.back()
                            } }
                        }
                        ViewerPage.DEVICES, ViewerPage.LIMIT -> {
                            if (page == ViewerPage.LIMIT) Text("已达到设备上限，退出一台设备后即可登录。", color = Muted)
                            if (page == ViewerPage.DEVICES && !busy && devices.isEmpty()) {
                                if (message == null) Text("暂无登录设备", color = Muted)
                                AccountAction("重新加载", full.focusRequester(first), plain = true) { loadDevices() }
                            }
                            devices.forEachIndexed { index, device ->
                                StudioGroup(full) {
                                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        val icon = when (device.type) {
                                            "phone", "desktop", "tablet" -> device.type
                                            "tv" -> "live"
                                            else -> "devices"
                                        }
                                        NavIcon(icon, StudioColors.Blue, Modifier.size(26.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(device.label.substringBefore(" · "), color = Color.White, fontSize = 16.sp)
                                            val details = device.label.substringAfter(" · ", "")
                                            if (details.isNotBlank()) Text(details, color = Muted, fontSize = 13.sp)
                                            Text(device.date, color = Muted, fontSize = 13.sp)
                                        }
                                        Box(Modifier.width(68.dp).heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                                            if (device.current && !signingIn) Text("本机", Modifier
                                                .background(StudioColors.Blue.copy(alpha = .16f), ControlShape)
                                                .padding(horizontal = 12.dp, vertical = 6.dp), color = StudioColors.Blue, fontSize = 14.sp)
                                            else AccountAction("退出", if (index == devices.indexOfFirst { signingIn || !it.current })
                                                Modifier.focusRequester(first) else Modifier, !busy, plain = true, danger = true) { chosen = device }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (signingIn) AccessLayout(side = if (model.boundOrigin != null && page == ViewerPage.LOGIN && site != null && !busy) {
        { PairLogin(model, requireNotNull(site).config) { client -> task { model.connectAccount(client) } } }
    } else null) { form() }
    else Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 520.dp).padding(horizontal = 20.dp)) { form() }
    }
    chosen?.let { target ->
        ConfirmExit("退出“" + target.label + "”？", { chosen = null }) {
            chosen = null
            if (signingIn) submit(target.id)
            else task {
                model.removeDevice(target.id)
                devices = model.devices()
            }
        }
    }
}

@Composable
internal fun ConfirmExit(title: String, cancel: () -> Unit, confirm: () -> Unit) {
    StudioPopup(title, cancel) { dismiss ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AccountAction("取消", Modifier.weight(1f), plain = true) { dismiss {} }
            AccountAction("确认退出", Modifier.weight(1f), plain = true, danger = true) { dismiss { confirm() } }
        }
    }
}
