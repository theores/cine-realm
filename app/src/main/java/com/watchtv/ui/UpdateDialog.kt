package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.BuildConfig
import com.watchtv.data.*
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

internal val LocalUpdates = staticCompositionLocalOf<AppUpdates?> { null }

@Composable
internal fun UpdateDialog(updater: AppUpdates, allowDialog: Boolean = true) {
    val value by updater.state.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val state = value ?: return
    if (state.hidden || state.step == Step.Checking) return
    if (state.step == Step.Current || state.step == Step.Syncing) {
        FeedbackPill(if (state.step == Step.Current) "已是最新版本" else state.message) {
            if (updater.state.value === state) updater.close()
        }
        return
    }
    if (!allowDialog) return
    val release = state.release
    val context = LocalContext.current
    val autoInstall by updater.autoInstall.collectAsState()
    LaunchedEffect(state.step, autoInstall) {
        if (autoInstall && state.step == Step.Ready && state.justDownloaded) updater.install(context, requireNotNull(release), automatic = true)
    }
    val title = when (state.step) {
        Step.Checking, Step.Current, Step.Syncing -> return
        Step.Failed -> if (release == null) "无法检查更新" else "更新未完成"
        Step.Available -> "发现新版本"
        Step.Downloading -> "正在下载"
        Step.Paused -> "下载已暂停"
        Step.Ready -> "新版本已就绪"
        Step.Permission -> "允许安装应用"
    }
    key(state.step) {
    StudioPopup(title, { updater.dismiss(state.step) }, showClose = state.step != Step.Ready) { dismiss ->
        val action = remember { FocusRequester() }
        val remote = LocalTvMode.current || LocalRemoteControls.current
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val info = if (release == null) BuildConfig.VERSION_NAME
                else release.version + "  ·  %.1f MB".format(release.size / 1048576.0)
            val details = when (state.step) {
                Step.Downloading, Step.Paused -> "${state.progress}% ${state.message}".trimEnd()
                Step.Permission -> "请允许来自此应用的安装请求，然后返回继续安装。"
                Step.Ready -> state.message.ifBlank { "已验证安装包和签名。" }
                else -> state.message
            }
            val notes = remember(release) {
                val md = release?.notes.orEmpty()
                try {
                    val html = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build()
                        .render(Parser.builder().build().parse(md))
                    AnnotatedString.fromHtml(html)
                } catch (_: LinkageError) { AnnotatedString(md) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).focusable(remote && notes.isNotEmpty()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(BuildConfig.NAME + "  " + info, color = StudioColors.Secondary, fontSize = 14.sp)
                if (details.isNotEmpty()) Text(details, fontSize = 15.sp)
                if (state.step == Step.Available) Text(notes, fontSize = 15.sp, lineHeight = 23.sp)
            }
            if (state.step == Step.Downloading) androidx.compose.material3.LinearProgressIndicator(
                progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth(), color = Mint)
            val label = when (state.step) {
                Step.Available, Step.Downloading -> "后台下载"
                Step.Paused -> "继续下载"
                Step.Ready -> "立即安装"
                Step.Permission -> "继续安装"
                Step.Failed -> "重试"
                else -> "取消"
            }
            FocusButton(label, Modifier.fillMaxWidth(), requester = action, primary = true) {
                when (state.step) {
                    Step.Available, Step.Paused -> updater.download(requireNotNull(release))
                    Step.Failed -> updater.checkForUpdates(true)
                    Step.Ready, Step.Permission -> updater.install(context, requireNotNull(release))
                    else -> dismiss {}
                }
            }
            if (state.step == Step.Downloading) FocusButton("暂停下载", Modifier.fillMaxWidth()) { updater.pause() }
            if (state.step == Step.Downloading || state.step == Step.Paused)
                FocusButton("取消下载", Modifier.fillMaxWidth()) { updater.cancelTransfer() }
            if (state.step == Step.Ready) {
                FocusButton("稍后安装", Modifier.fillMaxWidth()) { dismiss {} }
            }
        }
        if (remote) LaunchedEffect(state.step) { action.requestFocus() }
    }
    }
}
