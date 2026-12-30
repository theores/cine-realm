package com.watchtv.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppState

@Composable
internal fun ProfileAvatar(display: String, large: Boolean = false, avatar: ByteArray? = null) {
    Box(Modifier.size(if (large) 84.dp else 68.dp).background(Brush.linearGradient(
        listOf(Color(0xff85baff), Color(0xff5661cc))), CircleShape)
        .border(1.dp, Color.White.copy(.18f), CircleShape), contentAlignment = Alignment.Center) {
        val initial = display.trim().ifBlank { "映" }
        Text(initial.substring(0, initial.offsetByCodePoints(0, 1)).uppercase(), color = Color.White,
            fontWeight = FontWeight.SemiBold, fontSize = if (large) 35.sp else 28.sp)
        if (avatar != null) coil.compose.AsyncImage(
            model = avatar, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(CircleShape))
    }
}

@Composable
internal fun IdentityCard(state: AppState, open: () -> Unit, scan: () -> Unit) {
    val user = state.viewer ?: return
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.weight(1f).then(rememberPageFocus("profile-editor")).tvRowFocus()
            .clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = open).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            ProfileAvatar(user.display, avatar = user.avatarBytes)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(user.display, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold,
                    color = Color.White, fontSize = 24.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("编辑资料", color = StudioColors.Secondary, fontSize = 14.sp)
                    NavIcon("chevron", StudioColors.Secondary, Modifier.size(14.dp))
                }
            }
        }
        if (!LocalTvMode.current) Box(Modifier.size(46.dp).clip(CircleShape).background(StudioColors.Surface3)
            .semantics { contentDescription = "扫码登录电视" }.clickable(role = Role.Button, onClick = scan),
            contentAlignment = Alignment.Center) { NavIcon("scan", Color.White, Modifier.size(23.dp)) }
    }
}

@Composable
internal fun GuestIdentity(modifier: Modifier, login: () -> Unit) {
    Row(modifier.fillMaxWidth().tvRowFocus().clip(RoundedCornerShape(16.dp))
        .clickable(role = Role.Button, onClick = login).padding(horizontal = 4.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(68.dp).clip(CircleShape)) {
            drawCircle(Brush.linearGradient(listOf(Color(0xff91b8ea), Color(0xff4d5f95))))
            val w = size.width
            drawCircle(Color(0xfff4f7ff), .16f * w, center.copy(y = w * .37f))
            drawCircle(Color(0xffdceaff), .36f * w, center.copy(y = w * .94f))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("登录", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                NavIcon("chevron", Color.White, Modifier.padding(start = 6.dp).size(18.dp))
            }
            Text("跨设备同步收藏和播放进度", color = StudioColors.Secondary, fontSize = 14.sp)
        }
    }
}

@Composable
internal fun EmptyCollection(modifier: Modifier, browse: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.fillMaxWidth().heightIn(min = 106.dp).tvRowFocus(shape).clip(shape)
        .background(Brush.horizontalGradient(listOf(Color(0xff202b40), Color(0xff172033))))
        .clickable(role = Role.Button, onClick = browse).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("还没有收藏影片", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Color.White)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("去片库逛逛", fontSize = 14.sp, color = Color(0xff9fcaff))
                NavIcon("chevron", Color(0xff9fcaff), Modifier.size(15.dp))
            }
        }
        androidx.compose.foundation.Canvas(Modifier.size(1.dp, 68.dp)) {
            repeat(9) { drawCircle(Color.White.copy(.24f), 1.dp.toPx(), center.copy(y = (2 + it * 8).dp.toPx())) }
        }
        NavIcon("favorite", Color(0xffabcaff), Modifier.padding(start = 22.dp, end = 5.dp).size(32.dp))
    }
}

@Composable
internal fun ProfileRow(title: String, icon: String, tint: Color, divider: Boolean = true,
                        value: String = "", titleColor: Color = StudioColors.Primary, click: () -> Unit) {
    Row(Modifier.then(rememberPageFocus("row:$title")).fillMaxWidth().tvRowFocus()
        .clickable(role = Role.Button, onClick = click).padding(horizontal = 16.dp)
        .heightIn(min = if (LocalTvMode.current) 60.dp else 54.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).background(tint, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            NavIcon(icon, Color.White, Modifier.size(19.dp))
        }
        Text(title, Modifier.weight(1f).padding(start = 12.dp), color = titleColor, fontSize = 16.sp)
        if (value.isNotEmpty()) Text(value, Modifier.padding(end = 6.dp), color = StudioColors.Secondary, fontSize = 14.sp)
        NavIcon("chevron", StudioColors.Tertiary, Modifier.size(16.dp))
    }
    if (divider) Box(Modifier.padding(start = 58.dp).fillMaxWidth().height(.5.dp).background(StudioColors.Hairline))
}

@Composable
internal fun AccountAction(label: String, modifier: Modifier = Modifier, enabled: Boolean = true,
                           plain: Boolean = false, danger: Boolean = false, loading: Boolean = false, click: () -> Unit) {
    val color = if (danger) StudioColors.Red else StudioColors.Blue
    val shape = ControlShape
    Box(modifier.pressMotion(enabled || loading).heightIn(min = if (plain) 44.dp else 50.dp).tvRowFocus(shape).clip(shape)
        .then(if (plain) Modifier else if (enabled || loading) Modifier.background(ActionGradient) else Modifier.background(StudioColors.Surface3))
        .clickable(enabled = enabled, role = Role.Button, onClick = click)
        .padding(horizontal = 12.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (loading) ActivitySpinner(Modifier.size(18.dp))
            Text(label, color = if (!enabled && !loading) StudioColors.Tertiary else if (plain) color else Color.White,
                fontWeight = if (plain) FontWeight.Medium else FontWeight.SemiBold, fontSize = 16.sp)
        }
    }
}
