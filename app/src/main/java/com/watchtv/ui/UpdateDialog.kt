package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
internal fun UpdateDialog(updater: AppUpdates) {
    val value by updater.state.collectAsState()
    val state = value ?: return
    if (state.step == Step.Checking) return
    if (state.step == Step.Current) {
        var showing by remember { mutableStateOf(false) }
        LaunchedEffect(state) {
            showing = true
            kotlinx.coroutines.delay(1800)
            showing = false
            kotlinx.coroutines.delay(200)
            if (updater.state.value === state) updater.close()
        }
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 16.dp),
            contentAlignment = Alignment.TopCenter) {
            androidx.compose.animation.AnimatedVisibility(showing,
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it },
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180))) {
                Row(Modifier.background(Color(0xf52b2c31), CircleShape).padding(horizontal = 22.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("✓", color = Mint, fontSize = 18.sp)
                    Text("已是最新版本", color = Color.White, fontSize = 15.sp)
                }
            }
        }
        return
    }
    val release = state.release
    val context = LocalContext.current
    val autoInstall by updater.autoInstall.collectAsState()
    LaunchedEffect(state.step, autoInstall) {
        if (autoInstall && state.step == Step.Ready) updater.install(context, requireNotNull(release))
    }
    val title = when (state.step) {
        Step.Checking -> "正在检查更新"
        Step.Current -> "已是最新版本"
        Step.Failed -> if (release == null) "无法检查更新" else "更新未完成"
        Step.Available -> "发现新版本"
        Step.Downloading -> "正在下载"
        Step.Ready -> "下载完成"
        Step.Permission -> "允许安装应用"
    }
    StudioPopup(title, updater::close) { dismiss ->
        val action = remember { FocusRequester() }
        val remote = LocalTvMode.current || LocalRemoteControls.current
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val info = if (release == null) BuildConfig.VERSION_NAME
                else release.version + "  ·  %.1f MB".format(release.size / 1048576.0)
            val details = when (state.step) {
                Step.Downloading -> "${state.progress}%"
                Step.Permission -> "请允许来自此应用的安装请求，然后返回继续安装。"
                Step.Ready -> "已验证安装包和签名。"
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
            if (state.step == Step.Checking) androidx.compose.material3.LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(), color = Mint)
            if (state.step == Step.Downloading) androidx.compose.material3.LinearProgressIndicator(
                progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth(), color = Mint)
            val label = when (state.step) {
                Step.Available -> "下载更新"
                Step.Ready, Step.Permission -> "安装更新"
                Step.Failed -> "重试"
                Step.Current -> "完成"
                else -> "取消"
            }
            FocusButton(label, Modifier.fillMaxWidth(), requester = action, primary = true) {
                when (state.step) {
                    Step.Available -> updater.download(requireNotNull(release))
                    Step.Failed -> updater.checkForUpdates(true)
                    Step.Ready, Step.Permission -> updater.install(context, requireNotNull(release))
                    else -> dismiss {}
                }
            }
            if (state.step == Step.Available) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FocusButton("跳过此版", Modifier.weight(1f)) { dismiss { updater.skip() } }
                FocusButton("稍后", Modifier.weight(1f)) { dismiss {} }
            }
        }
        if (remote) LaunchedEffect(state.step) { action.requestFocus() }
    }
}
