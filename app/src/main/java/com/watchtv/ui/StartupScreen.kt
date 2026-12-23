package com.watchtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.data.StartupStage

@Composable
fun StartupScreen(stage: StartupStage, error: String?, onRetry: () -> Unit, onSource: () -> Unit) {
    if (error == null) {
        Column(Modifier.fillMaxSize().background(StudioColors.Television).windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(20.dp).testTag("startup-skeleton"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandSignature(32.dp)
                Spacer(Modifier.weight(1f))
                if (stage == StartupStage.RETRYING) Text("正在重连", color = Muted, fontSize = 13.sp)
                ActivitySpinner(Modifier.padding(start = 10.dp).size(18.dp), color = StudioColors.Secondary)
            }
            val fill = Color.White.copy(.055f)
            Box(Modifier.fillMaxWidth().weight(1.4f).background(fill, RoundedCornerShape(20.dp)))
            Box(Modifier.width(112.dp).height(18.dp).background(fill, RoundedCornerShape(9.dp)))
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(if (LocalWideMode.current) 5 else 3) {
                    Box(Modifier.fillMaxHeight().weight(1f).background(fill, RoundedCornerShape(14.dp)))
                }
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
