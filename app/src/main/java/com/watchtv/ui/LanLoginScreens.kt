package com.watchtv.ui
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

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
import androidx.lifecycle.withStarted
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.ReaderException
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.detector.Detector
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
    var refresh by remember { mutableIntStateOf(0) }
    val scanner: @Composable () -> Unit = {
        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("扫码登录电视", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            TvLoginCode(active && panel == null, refresh, model::receiveLan)
            AccountAction("刷新二维码", plain = true) { refresh++ }
        }
    }
    AccessSurface("连接服务器", side = if (tv) scanner else null) {
        if (tv && !LocalWideMode.current) scanner()
        if (tv) Text("手机和电视连接同一网络后，用手机相机或映界扫码。二维码 3 分钟内有效。",
            color = StudioColors.Secondary, lineHeight = 22.sp, fontSize = 15.sp)
        state.syncMessage?.let { Text(it, color = StudioColors.Orange) }
        AccountAction(if (model.rememberedServer().isEmpty()) "输入服务器地址" else "账号密码登录",
            Modifier.fillMaxWidth().focusRequester(first)) { manual() }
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
    val link = ticket?.qr
    Box(Modifier.size(228.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(8.dp),
        contentAlignment = Alignment.Center) {
        if (link != null) LoginQr(link, "电视登录二维码")
        else Text(status, color = Color.DarkGray)
    }
}

internal class PairLoginState {
    var scanned by mutableStateOf(false)
    var finalizing by mutableStateOf(false)
    var link by mutableStateOf("")
    var error by mutableStateOf("")
    var refresh by mutableIntStateOf(0)
}

// Own the ticket above both layouts. A lifecycle pause must not replace the QR
// or cancel the response that consumes a one-use approval.
@Composable
internal fun rememberPairLogin(model: AppViewModel, config: ServerConfig?, polling: Boolean = true, signedIn: suspend (ViewerApi) -> Unit): PairLoginState {
    val state = remember(config) { PairLoginState() }
    val deliver by rememberUpdatedState(signedIn)
    val canPoll by rememberUpdatedState(polling)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(state, state.refresh) {
        if (config == null) return@LaunchedEffect
        state.link = ""
        state.scanned = false
        state.finalizing = false
        state.error = ""
        try {
            val client = model.viewerClient(config)
            val ticket = client.startPair()
            state.link = config.origin + "/cine-login.html#" + ticket.getString("id")
            var failures = 0
            val deadline = android.os.SystemClock.elapsedRealtime() + 120_000L
            while (true) {
                delay(1200)
                owner.lifecycle.withStarted { }
                if (android.os.SystemClock.elapsedRealtime() >= deadline) throw ViewerError(410, "二维码已过期，请刷新")
                if (!canPoll) continue
                val approved = try {
                    client.pollPair(ticket) { state.scanned = true }.also { failures = 0 }
                } catch (e: java.io.IOException) {
                    if ((e is ViewerError && e.status < 500) || ++failures >= 3) throw e
                    continue
                }
                if (approved) {
                    ensureActive()
                    if (!canPoll) throw ViewerError(409, "设备正在登录，请刷新二维码重试")
                    state.finalizing = true
                    state.link = ""
                    deliver(client)
                    break
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            state.link = ""
            state.scanned = false
            state.error = when {
                e is ViewerError -> e.message.orEmpty().ifBlank { "请刷新二维码" }
                state.finalizing -> "登录未完成，请刷新二维码"
                else -> "无法连接，请重试"
            }
            state.finalizing = false
        }
    }
    return state
}

// ZXing centers complete modules with a four-module quiet zone. Render at
// the final pixel size so neither density nor a fractional scale blurs edges.
internal fun loginMatrix(link: String, pixels: Int): BitMatrix {
    val writer = QRCodeWriter()
    fun encode(level: ErrorCorrectionLevel, utf8: Boolean = false): BitMatrix {
        val hints = mutableMapOf<EncodeHintType, Any>(EncodeHintType.MARGIN to 4, EncodeHintType.ERROR_CORRECTION to level)
        if (utf8) hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
        return writer.encode(link, BarcodeFormat.QR_CODE, pixels, pixels, hints)
    }
    // Some payloads form misleading finder/alignment patterns for the bundled camera reader.
    // Try another layout of the very same ticket. Never block login on the self-check.
    fun readable(matrix: BitMatrix) = try {
        Decoder().decode(Detector(matrix).detect().bits).text == link
    } catch (_: ReaderException) { false }
    val original = encode(ErrorCorrectionLevel.L)
    if (pixels < 100 || readable(original)) return original
    for (level in listOf(ErrorCorrectionLevel.M, ErrorCorrectionLevel.Q, ErrorCorrectionLevel.H, ErrorCorrectionLevel.L)) {
        val candidate = try { encode(level, utf8 = level == ErrorCorrectionLevel.L) } catch (_: WriterException) { continue }
        if (candidate.width == pixels && readable(candidate)) return candidate
    }
    return original
}

@Composable
internal fun LoginQr(link: String, label: String) {
    var side by remember { mutableIntStateOf(0) }
    var image by remember(link, side) { mutableStateOf<ImageBitmap?>(null) }
    val pixels = side
    LaunchedEffect(link, pixels) {
        if (pixels <= 0) return@LaunchedEffect
        image = withContext(Dispatchers.Default) {
            val matrix = loginMatrix(link, pixels)
            val colors = IntArray(matrix.width * matrix.height) { i ->
                if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
            android.graphics.Bitmap.createBitmap(colors, matrix.width, matrix.height,
                android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    Box(Modifier.fillMaxSize().onSizeChanged { side = minOf(it.width, it.height) }, contentAlignment = Alignment.Center) {
        val ready = image
        if (ready == null) ActivitySpinner(Modifier.size(32.dp), Color(0xff126ab4))
        else Canvas(Modifier.fillMaxSize().semantics { contentDescription = label }) {
            drawImage(ready, topLeft = androidx.compose.ui.geometry.Offset(
                ((size.width - ready.width) / 2).toInt().toFloat(), ((size.height - ready.height) / 2).toInt().toFloat()))
        }
    }
}

private enum class CodePhase { UNAVAILABLE, REQUESTING, READY, SCANNED, SIGNING_IN, FAILED }

internal fun PairLoginState.caption(available: Boolean = true): String = when {
    !available -> "请重新连接后扫码"
    finalizing -> "正在登录…"
    error.isNotEmpty() -> error
    scanned -> "请在手机上确认登录"
    link.isEmpty() -> "正在获取二维码"
    else -> "用手机相机或映界扫一扫"
}

@Composable
internal fun PairPicture(state: PairLoginState, available: Boolean = true) {
    val phase = when {
        !available -> CodePhase.UNAVAILABLE
        state.finalizing -> CodePhase.SIGNING_IN
        state.error.isNotEmpty() -> CodePhase.FAILED
        state.scanned -> CodePhase.SCANNED
        state.link.isNotEmpty() -> CodePhase.READY
        else -> CodePhase.REQUESTING
    }
    val ink = Color(0xff126ab4)
    val target = phase to state.link.takeIf { phase == CodePhase.READY }
    androidx.compose.animation.Crossfade(target, Modifier.fillMaxSize(),
        animationSpec = androidx.compose.animation.core.tween(180), label = "pairStatus") { (step, link) ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (link != null) LoginQr(link, "扫码登录")
            else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val completed = step == CodePhase.SCANNED || step == CodePhase.SIGNING_IN
                val accent = if (completed) Color(0xff087f60) else ink
                Box(Modifier.size(76.dp).background(accent.copy(.09f), RoundedCornerShape(50)),
                    contentAlignment = Alignment.Center) {
                    when (step) {
                        CodePhase.SCANNED -> NavIcon("phone", accent, Modifier.size(42.dp))
                        CodePhase.FAILED -> NavIcon("refresh", accent, Modifier.size(36.dp))
                        CodePhase.UNAVAILABLE -> NavIcon("scan", accent, Modifier.size(40.dp))
                        else -> ActivitySpinner(Modifier.size(32.dp), accent)
                    }
                }
                val text = when (step) {
                    CodePhase.SCANNED -> "已扫码"
                    CodePhase.SIGNING_IN -> "手机已确认"
                    CodePhase.FAILED -> "刷新二维码"
                    else -> null
                }
                if (text != null) Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = accent)
            }
        }
    }
}

@Composable
internal fun ColumnScope.PairLogin(state: PairLoginState) {
    Box(Modifier.weight(1f, fill = false).sizeIn(maxWidth = 220.dp, maxHeight = 220.dp).aspectRatio(1f).background(Color.White, RoundedCornerShape(16.dp))
        .clickable(enabled = !state.finalizing, onClickLabel = "刷新二维码") { state.refresh++ }.padding(5.dp)) {
        PairPicture(state)
    }
    Text(state.caption(), color = Color.White, fontSize = 15.sp)
    Text(if (state.finalizing) "" else "点击刷新二维码  ·  2 分钟内有效",
        color = StudioColors.Secondary, fontSize = 12.sp)
}

@Composable
internal fun ScanTv(state: AppState, active: Boolean, model: AppViewModel, back: () -> Unit) {
    val viewer = state.viewer ?: return
    var pair by remember { mutableStateOf<String?>(null) }
    val origin = model.boundOrigin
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
        if (origin != null) {
            val prefix = origin + "/cine-login.html#"
            pair = raw.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.takeIf { it.matches(Regex("[a-f0-9]{48}")) }
            if (pair == null) status = "请扫描本站的登录二维码"
            return@rememberLauncherForActivityResult
        }
        ticket = runCatching { LanTicket.parse(raw) }.getOrNull()
        if (ticket == null) status = "无法识别，请扫描${com.watchtv.BuildConfig.NAME}电视登录二维码"
    }
    fun scan() {
        pair = null
        ticket = null
        password = ""
        status = ""
        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setOrientationLocked(true)
            .setCaptureActivity(SyncCaptureActivity::class.java).setBeepEnabled(false).setPrompt(""))
    }
    LaunchedEffect(pair) {
        val id = pair ?: return@LaunchedEffect
        try { model.markPairScanned(id) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Older sites only support explicit approval. */ }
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
            pair?.let { id ->
                Text("仅在你本人正在操作的设备上登录。请勿扫描他人发送的二维码。", color = StudioColors.Secondary)
                AccountAction("确认登录", Modifier.fillMaxWidth(), enabled = !busy, loading = busy) {
                    busy = true
                    scope.launch {
                        try {
                            val issued = model.approvePair(id)
                            sent = issued != false
                            status = when (issued) {
                                true -> "设备已收到登录凭证，请在设备上查看登录结果。"
                                false -> "设备尚未响应，请检查设备网络，刷新二维码后重试。"
                                null -> "已确认，请在另一台设备上查看登录结果。"
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { status = if (e is ViewerError) e.message.orEmpty() else "确认失败，请重新扫码" }
                        finally { pair = null; busy = false }
                    }
                }
            }
            ticket?.let { target ->
                Text("确认是你身边的电视后，输入密码完成授权。", color = StudioColors.Secondary, lineHeight = 22.sp)
                AccountInput("密码", password, true) { if (!busy) password = it }
                AccountAction("确认登录电视", Modifier.fillMaxWidth(), enabled = !busy && password.isNotBlank(), loading = busy) {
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
            else AccountAction(if (pair != null || ticket != null) "重新扫码" else if (origin != null) "扫描登录二维码" else "扫描电视二维码", Modifier.fillMaxWidth(),
                enabled = !busy, plain = ticket != null || pair != null) { scan() }
        }
    }
}
