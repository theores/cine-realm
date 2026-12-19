package com.watchtv.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.watchtv.data.*
import kotlinx.coroutines.*

@Composable
internal fun SyncReceiveContent(active: Boolean, onApply: suspend (ByteArray, Set<SyncSection>) -> Unit, onCancel: () -> Unit,
    hosts: List<String>? = null, createReceiver: (String) -> SyncReceiver = { SyncReceiver(it) }) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var addresses by remember { mutableStateOf(hosts.orEmpty()) }
    var selected by remember { mutableStateOf<String?>(hosts?.firstOrNull()) }
    var generation by remember { mutableIntStateOf(0) }
    var pair by remember { mutableStateOf<SyncPairing?>(null) }
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var applying by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val factory by rememberUpdatedState(createReceiver)
    val apply by rememberUpdatedState(onApply)
    LaunchedEffect(generation, hosts) {
        addresses = hosts ?: withContext(Dispatchers.IO) { runCatching { syncAddresses(context) }.getOrDefault(emptyList()) }
        if (selected !in addresses) selected = addresses.firstOrNull()
    }
    LaunchedEffect(active, selected, generation, lifecycle) {
        val host = selected
        if (!active || host == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            pending = null; pair = null; error = null
            val receiver = factory(host)
            try {
                withContext(Dispatchers.IO) { receiver.start(5000, true) }
                pair = receiver.pairing
                val collecting = launch { receiver.pending.collect { if (it != null) pending = it } }
                try { withContext(Dispatchers.IO) { delay(SyncReceiver.LIFETIME_MS) } } finally { collecting.cancel() }
                if (pending == null) error = "二维码已过期"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = "无法开启局域网同步，请检查网络后重试" }
            finally {
                pair?.secret?.fill(0); pair = null
                withContext(NonCancellable + Dispatchers.IO) { receiver.close() }
            }
        }
    }
    val summary = remember(pending) { pending?.let { SettingsTransfer.summary(it) } }
    var selectedSections by remember(pending) { mutableStateOf(emptySet<SyncSection>()) }
    val bitmap = remember(pair) { pair?.let { BarcodeEncoder().encodeBitmap(it.link, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 4)).asImageBitmap() } }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("sync-receive")) {
        val wide = LocalWideMode.current
        val detailsHeight = (maxHeight - 32.dp).coerceAtLeast(1.dp)
        val qrSize = if (wide) minOf(maxWidth * .4f, maxHeight * .72f, 320.dp) else minOf(maxWidth - 32.dp, 300.dp)
        val code: @Composable () -> Unit = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(qrSize).testTag("sync-qr-frame").clip(RoundedCornerShape(20.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                when {
                    pending != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NavIcon("sync", Color(0xFF13856C), Modifier.size(64.dp))
                        Text("已收到设置", color = Color(0xFF152C28), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    }
                    bitmap != null -> Image(bitmap!!, "接收设置二维码", Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
                    else -> NavIcon("scan", Color(0xFF899B97), Modifier.size(64.dp))
                }
            }
            Text("映界设备配对", color = Muted, fontSize = 12.sp)
            }
        }
        val details: @Composable () -> Unit = {
            Text(if (pending != null) "选择同步项目" else "同步到这台设备", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(if (pending != null) "只替换你勾选的本机数据。" else "用另一台设备扫描此二维码，发送订阅与设置。",
                Modifier.padding(top = 8.dp, bottom = 20.dp), color = Muted, fontSize = 13.sp)
            if (summary != null) {
                SyncCards(summary, selectedSections) { section ->
                    if (!applying) selectedSections = if (section in selectedSections) selectedSections - section else selectedSections + section
                }
                FocusButton(if (applying) "正在保存…" else "导入所选项目",
                    Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp),
                    primary = true, radius = 14.dp, enabled = !applying && selectedSections.isNotEmpty()) {
                    val bytes = pending ?: return@FocusButton
                    scope.launch {
                        applying = true
                        try { apply(bytes, selectedSections) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { error = "保存失败，未完成同步，请重试" }
                        finally { applying = false }
                    }
                }
                FocusButton("取消同步", Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 44.dp), radius = 8.dp, enabled = !applying, onClick = onCancel)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(if (pair != null) Mint else Muted))
                    Text(if (pair != null) "等待发送设备" else if (addresses.isEmpty()) "未找到局域网连接" else error ?: "正在准备二维码…",
                        color = if (error == null) Mint else StudioColors.Orange, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Text("局域网加密传输 · 5 分钟有效", Modifier.padding(top = 8.dp, bottom = 12.dp), color = Muted, fontSize = 12.sp)
                HorizontalDivider(color = StudioColors.Hairline)
                Box {
                    TextButton(onClick = { menu = true }, enabled = addresses.isNotEmpty()) {
                        Text(selected?.let { "网络地址  $it  ▾" } ?: "未连接局域网", color = Muted, fontSize = 12.sp)
                    }
                    DropdownMenu(menu, { menu = false }) { addresses.forEach { host ->
                        DropdownMenuItem(text = { Text(host) }, onClick = { selected = host; menu = false })
                    } }
                }
                FocusButton("刷新二维码", Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp), primary = true, radius = 14.dp, onClick = { generation++ })
                FocusButton("返回订阅源", Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 44.dp), radius = 8.dp, onClick = onCancel)
            }
            if (error != null && pending != null) Text(error!!, Modifier.padding(top = 12.dp), color = StudioColors.Red, fontSize = 12.sp)
        }
        if (summary != null) Box(Modifier.fillMaxSize().padding(horizontal = 20.dp), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 20.dp)) { details() }
        } else if (wide) Box(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
            Row(Modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            code()
            Column(Modifier.weight(1f).heightIn(max = detailsHeight).verticalScroll(rememberScrollState())) { details() }
            }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
            code()
            Column(Modifier.widthIn(max = 400.dp).fillMaxWidth()) { details() }
        }
    }
}

@Composable
private fun SyncCards(summary: TransferSummary, selected: Set<SyncSection> = emptySet(), onToggle: ((SyncSection) -> Unit)? = null) {
    val counts = listOf(summary.servers, summary.liveSources, summary.favorites, summary.history, summary.searches, summary.preferences)
    StudioGroup(Modifier.fillMaxWidth()) {
        val first = remember { FocusRequester() }
        val remote = LocalTvMode.current || LocalRemoteControls.current
        LaunchedEffect(remote, onToggle != null) {
            if (remote && onToggle != null) { withFrameNanos { }; first.requestFocus() }
        }
        SyncSection.entries.forEachIndexed { i, section ->
            val checked = section in selected
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .then(if (onToggle == null) Modifier else Modifier
                    .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                    .tvRowFocus().toggleable(checked, role = Role.Checkbox) { onToggle(section) })
                .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onToggle != null) Checkbox(checked, onCheckedChange = null)
                Text(section.label, Modifier.weight(1f), fontSize = 14.sp)
                Text("${counts[i]} 项", color = Muted, fontSize = 12.sp)
            }
            if (i < counts.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = StudioColors.Hairline)
        }
    }
}

@Composable
private fun SyncSendSummary(summary: TransferSummary) {
    val counts = listOf(summary.servers, summary.liveSources, summary.favorites, summary.history, summary.searches, summary.preferences)
    StudioGroup(Modifier.fillMaxWidth()) {
        SyncSection.entries.zip(counts).chunked(2).forEachIndexed { index, pair ->
            if (index > 0) HorizontalDivider(color = StudioColors.Hairline)
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                pair.forEach { (section, count) ->
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(count.toString(), color = Mint, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Text(section.label, color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SyncSendContent(incomingLink: String?, active: Boolean,
    send: suspend (SyncPairing, ByteArray) -> Unit = SyncSender::send,
    onSubscription: ((SubscriptionQr) -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pairing by remember { mutableStateOf<SyncPairing?>(null) }
    var data by remember { mutableStateOf<ByteArray?>(null) }
    var summary by remember { mutableStateOf<TransferSummary?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var cancelled by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf(false) }
    var sendingJob by remember { mutableStateOf<Job?>(null) }
    val sendAction by rememberUpdatedState(send)
    fun clearPair() {
        sendingJob?.cancel(); sending = false
        pairing?.secret?.fill(0); data?.fill(0)
        pairing = null; data = null; summary = null; sent = false; error = null; cancelled = false
    }
    suspend fun prepare(text: String) {
        clearPair()
        loading = true; error = null; sent = false
        try {
            val subscription = SubscriptionQr.parse(text)
            if (subscription != null && onSubscription != null) { onSubscription(subscription); return }
            val candidate = SyncPairing.parse(text)
            val snapshot = withContext(Dispatchers.IO) { SettingsTransfer(context).export() }
            pairing?.secret?.fill(0)
            pairing = candidate; data = snapshot; summary = SettingsTransfer.summary(snapshot)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = if (onSubscription != null) "未识别到有效的订阅或设备配对信息，请重新扫描" else "无法读取配对或设置，请刷新接收端二维码后重试" }
        finally { loading = false }
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { text -> scope.launch { prepare(text) } } ?: run { cancelled = true }
    }
    fun scan() { clearPair(); scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setOrientationLocked(true)
        .setCaptureActivity(SyncCaptureActivity::class.java).setBeepEnabled(false).setPrompt("")) }
    LaunchedEffect(active, incomingLink) {
        if (active && incomingLink != null) prepare(incomingLink)
        else if (active && !scanned) { scanned = true; scan() }
    }
    DisposableEffect(Unit) { onDispose { pairing?.secret?.fill(0); data?.fill(0) } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp).testTag("sync-send"),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 400.dp).fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(Mint.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
                NavIcon(if (sent) "sync" else "scan", Mint, Modifier.size(32.dp))
            }
            Text(when { sent -> "设置已发送"; cancelled -> "扫码已取消"; pairing != null -> "设备已配对"; onSubscription != null -> "扫描二维码"; else -> "发送到另一台设备" },
                fontSize = 25.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(when {
                sent -> "请在接收设备上确认导入"
                cancelled -> "可以重新扫描，或粘贴接收设备的配对链接。"
                pairing != null -> "确认后发送，接收端可以选择导入项目。"
                onSubscription != null -> "扫描 后台订阅二维码，或另一台映界设备的配对二维码。"
                else -> "两台设备需连接到同一局域网"
            }, color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
            if (loading) ActivitySpinner(color = Mint, modifier = Modifier.size(28.dp))
            if (summary != null && pairing != null) {
                Text("接收设备 · ${pairing!!.host}:${pairing!!.port}", color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                if (!sent) SyncSendSummary(summary!!)
                if (!sent) FocusButton(if (sending) "正在加密发送…" else "发送同步资料", Modifier.fillMaxWidth(), primary = true,
                    enabled = !sending && !loading) {
                    val target = pairing ?: return@FocusButton
                    val bytes = data ?: return@FocusButton
                    sendingJob = scope.launch {
                        sending = true; error = null
                        try { sendAction(target, bytes); sent = true }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { error = failure.message ?: "同步失败，请重新配对" }
                        finally { sending = false }
                    }
                }
                if (sending) FocusButton("取消发送", Modifier.fillMaxWidth(), onClick = { sendingJob?.cancel() })
            }
            if (error != null) Text(error!!, color = StudioColors.Red, fontSize = 13.sp, textAlign = TextAlign.Center)
            FocusButton("重新扫描", Modifier.fillMaxWidth().heightIn(min = 46.dp), primary = cancelled, enabled = !sending && !loading, onClick = { scan() })
            TextButton(onClick = { paste = true }, enabled = !sending && !loading, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(if (onSubscription != null) "粘贴订阅或配对链接" else "粘贴配对链接", color = Muted) }
        }
    }
    if (paste) StudioPopup(if (onSubscription != null) "订阅或配对链接" else "配对链接", { paste = false }) { dismiss ->
        OutlinedTextField(pasted, { pasted = it }, modifier = Modifier.fillMaxWidth().remoteInputNavigation(),
            label = { Text(if (onSubscription != null) "订阅地址或映界配对链接" else "接收设备的映界配对链接") }, singleLine = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            FocusButton("取消", onClick = { dismiss { pasted = "" } })
            FocusButton(if (loading) "正在读取…" else "确认", enabled = !loading,
                onClick = { dismiss { prepare(pasted); pasted = "" } })
        }
    }
}