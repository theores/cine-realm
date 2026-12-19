package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.key.*
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.data.SiteAnnouncement
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

@Composable
internal fun SiteNoticeDialog(notice: SiteAnnouncement, onDismiss: () -> Unit, acknowledge: () -> Unit) {
    val text = remember(notice.markdown) {
        try {
        val parsed = Parser.builder().build().parse(notice.markdown)
        val html = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build().render(parsed)
        AnnotatedString.fromHtml(html, linkStyles = TextLinkStyles(style = SpanStyle(color = Mint)))
        } catch (_: LinkageError) { AnnotatedString(notice.markdown) }
    }
    StudioPopup(notice.title, onDismiss, showClose = false) { dismiss ->
        val action = remember { FocusRequester() }
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.key != Key.DirectionUp && event.key != Key.DirectionDown) false
            else {
                if (event.type == KeyEventType.KeyDown) scope.launch { scroll.scrollBy(if (event.key == Key.DirectionUp) -100f else 100f) }
                true
            }
        }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, Modifier.weight(1f, fill = false).heightIn(max = 340.dp).verticalScroll(scroll),
                fontSize = 14.sp, lineHeight = 22.sp)
            FocusButton("我知道了", Modifier.fillMaxWidth(), requester = action, primary = true) { dismiss { acknowledge() } }
        }
        if (LocalTvMode.current || LocalRemoteControls.current) LaunchedEffect(Unit) { action.requestFocus() }
    }
}
