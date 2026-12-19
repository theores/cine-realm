package com.watchtv.ui

import androidx.compose.foundation.layout.*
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
    Box(Modifier.fillMaxSize().brandBackdrop().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            BrandSignature(if (error == null) 96.dp else 60.dp, Modifier.testTag("startup-brand"), stacked = true)
            if (error == null) {
                ActivitySpinner(Modifier.padding(top = 18.dp).size(22.dp), color = StudioColors.Secondary)
            } else {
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
