package com.watchtv.ui
import androidx.compose.ui.focus.focusRequester

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import androidx.lifecycle.repeatOnLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.journeyapps.barcodescanner.*
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.data.*
import kotlinx.coroutines.*

@Composable
internal fun LoginLanding(state: AppState, model: AppViewModel, first: FocusRequester, active: Boolean) {
    val tv = LocalTvMode.current
    val panel by model.accountPanel.collectAsStateWithLifecycle()
    fun manual() = model.showAccount(model.rememberedServer())
    Box(Modifier.fillMaxSize().brandBackdrop(wide = tv).padding(24.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(44.dp)) {
            var refresh by remember { mutableIntStateOf(0) }
            if (tv) TvLoginCode(active && panel == null, refresh, model::receiveLan)
            Column(Modifier.widthIn(max = 342.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                BrandSignature(42.dp)
                Text(if (tv) "扫码登录电视" else "欢迎使用${com.watchtv.BuildConfig.NAME}", fontSize = 32.sp, color = Color.White, fontWeight = FontWeight.Bold)
                if (tv) Text("手机与电视连入同一可信网络，用相机或${com.watchtv.BuildConfig.NAME}扫码。二维码 3 分钟内有效。", color = StudioColors.Secondary, lineHeight = 23.sp)
                state.syncMessage?.let { Text(it, color = StudioColors.Orange) }
                AccountAction(if (model.rememberedServer().isEmpty()) "输入服务器地址" else "账号密码登录",
                    Modifier.fillMaxWidth().focusRequester(first)) { manual() }
                if (tv) AccountAction("刷新二维码", Modifier.fillMaxWidth(), plain = true) { refresh++ }
            }
        }
    }
    LaunchedEffect(tv, panel) {
        if (tv && panel == null) { withFrameNanos { }; runCatching { first.requestFocus() } }
    }
}

@Composable
private fun TvLoginCode(active: Boolean, refresh: Int, receive: (LanLogin) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val deliver by rememberUpdatedState(receive)
    var ticket by remember { mutableStateOf<LanTicket?>(null) }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(active, refresh, lifecycle) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var receiver: LanLoginReceiver? = null
            try {
                status = "正在准备二维码…"
                val server = withContext(Dispatchers.IO) {
                    val host = syncAddresses(context).firstOrNull() ?: error("No LAN")
                    fun asset(name: String) = context.assets.open("remote/$name").use { it.readBytes() }
                    LanLoginReceiver(host, asset("login.html"), asset("login.js")).also {
                        receiver = it
                        it.start(5000, true)
                    }
                }
                ticket = server.ticket
                val login = withTimeoutOrNull(LanLoginReceiver.TIMEOUT) { server.receive() }
                if (login == null) status = "二维码已过期，请刷新"
                else {
                    status = "已收到，正在登录…"
                    delay(500) // Allow the HTTP acknowledgement to flush before stopping NanoHTTPD.
                    deliver(login)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "请检查局域网连接后刷新" }
            finally {
                ticket?.key?.fill(0)
                ticket = null
                withContext(NonCancellable + Dispatchers.IO) { receiver?.close() }
            }
        }
    }
    val bitmap = remember(ticket) { ticket?.let {
        BarcodeEncoder().encodeBitmap(it.qr, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 4)).asImageBitmap()
    } }
    Box(Modifier.size(228.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(8.dp),
        contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap, "电视登录二维码", Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
        else Text(status, color = Color.DarkGray)
    }
}

@Composable
internal fun ScanTv(state: AppState, active: Boolean, back: () -> Unit) {
    val viewer = state.viewer ?: return
    var ticket by remember { mutableStateOf<LanTicket?>(null) }
    var password by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(ticket) {
        val current = ticket
        onDispose { current?.key?.fill(0) }
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@rememberLauncherForActivityResult
        ticket = runCatching { LanTicket.parse(raw) }.getOrNull()
        if (ticket == null) status = "无法识别，请扫描${com.watchtv.BuildConfig.NAME}电视登录二维码"
    }
    fun scan() {
        ticket = null
        password = ""
        status = ""
        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setOrientationLocked(true)
            .setCaptureActivity(SyncCaptureActivity::class.java).setBeepEnabled(false).setPrompt(""))
    }
    LaunchedEffect(active) { if (active && !started) { started = true; scan() } }
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 450.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                ProfileAvatar(viewer.display, true)
            }
            Text(viewer.display, Modifier.align(Alignment.CenterHorizontally), color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            if (status.isNotEmpty()) Text(status, color = if (sent) Mint else StudioColors.Orange)
            ticket?.let { target ->
                Text("确认是你身边的电视后，输入密码完成授权。", color = StudioColors.Secondary, lineHeight = 22.sp)
                AccountInput("密码", password, true) { if (!busy) password = it }
                AccountAction("确认登录电视", Modifier.fillMaxWidth(), enabled = !busy && password.isNotBlank()) {
                    busy = true
                    scope.launch {
                        try {
                            LanLoginSender.send(target, LanLogin(ServerConfig.parse(state.server), viewer.name, password))
                            sent = true
                            status = "电视已收到请求，请在电视上查看登录结果。"
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = "未收到确认，请检查电视和网络，刷新二维码后重试。" }
                        finally { password = ""; ticket = null; busy = false }
                    }
                }
            }
            if (sent) AccountAction("完成", Modifier.fillMaxWidth(), click = back)
            else AccountAction(if (ticket == null) "扫描电视二维码" else "重新扫码", Modifier.fillMaxWidth(),
                enabled = !busy, plain = ticket != null) { scan() }
        }
    }
}
