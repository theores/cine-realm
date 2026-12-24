package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.data.StartupStage

@Composable
fun StartupScreen(stage: StartupStage, error: String?, onRetry: () -> Unit, onSource: () -> Unit, showBackdrop: Boolean = true) {
    if (error == null) {
        var slow by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(900); slow = true }
        val config = androidx.compose.ui.platform.LocalConfiguration.current
        val wide = config.screenWidthDp > config.screenHeightDp
        Box(Modifier.fillMaxSize().then(if (showBackdrop) Modifier.brandBackdrop(wide, false) else Modifier).testTag("startup-connection"),
            contentAlignment = Alignment.Center) {
            if (slow) Column(Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LinearProgressIndicator(Modifier.width(112.dp).height(3.dp), color = StudioColors.Blue)
                Text(when (stage) {
                    StartupStage.CATALOG, StartupStage.WARMING -> "正在加载首页"
                    StartupStage.RETRYING -> "正在重新连接"
                    else -> "连接站点所需时间较长"
                }, color = Muted, fontSize = 14.sp)
                FocusButton("重试", onClick = onRetry)
            }
        }
        return
    }
    Box(Modifier.fillMaxSize().brandBackdrop().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            BrandSignature(60.dp, stacked = true)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("暂时无法连接", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(error, color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FocusButton("重新加载", primary = true, onClick = onRetry)
                    FocusButton("重新连接", onClick = onSource)
                }
            }
        }
    }
}
