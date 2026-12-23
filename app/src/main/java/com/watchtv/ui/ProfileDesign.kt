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
    Box(Modifier.size(if (large) 84.dp else 66.dp).background(Brush.linearGradient(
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
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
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
internal fun ProfileGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xff1c1c1e)), content = content)
}

@Composable
internal fun ProfileCaption(label: String) {
    Text(label, Modifier.padding(start = 16.dp, bottom = 8.dp), fontSize = 14.sp, color = Color(0xff98989f))
}

@Composable
internal fun GuestIdentity(modifier: Modifier, login: () -> Unit) {
    ProfileGroup(modifier) {
        Row(Modifier.fillMaxWidth().tvRowFocus().clickable(role = Role.Button, onClick = login)
            .padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            androidx.compose.foundation.Canvas(Modifier.size(60.dp).clip(CircleShape)) {
                drawCircle(Color(0xff8e8e93))
                drawCircle(Color.White, size.width * .165f, center.copy(y = size.height * .35f))
                drawCircle(Color.White, size.width * .355f, center.copy(y = size.height * .94f))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("登录", color = Color(0xff409cff), fontSize = 21.sp, fontWeight = FontWeight.Medium)
                Text("同步收藏和播放进度", color = Color(0xffaeaeb2), fontSize = 14.sp)
            }
            NavIcon("chevron", Color(0xff636366), Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun EmptyCollection(modifier: Modifier, browse: () -> Unit) {
    ProfileGroup(modifier) {
        Row(Modifier.fillMaxWidth().tvRowFocus().clickable(role = Role.Button, onClick = browse)
            .padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            ProfileGlyph("favorite")
            Text("暂无收藏", Modifier.weight(1f).padding(start = 12.dp), color = Color.White, fontSize = 17.sp)
            Text("去片库", Modifier.padding(end = 6.dp), color = Color(0xff409cff), fontSize = 16.sp)
            NavIcon("chevron", Color(0xff636366), Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ProfileGlyph(icon: String) {
    val tint = when (icon) {
        "favorite" -> Color(0xffff375f)
        "refresh" -> Color(0xff0a84ff)
        "devices" -> Color(0xff5e5ce6)
        "lock" -> Color(0xff30b05a)
        else -> Color(0xff787880)
    }
    Box(Modifier.size(29.dp).background(tint, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
        NavIcon(icon, Color.White, Modifier.size(20.dp))
    }
}

@Composable
internal fun ProfileRow(title: String, icon: String, divider: Boolean = true,
                        value: String = "", click: () -> Unit) {
    Row(Modifier.then(rememberPageFocus("row:$title")).fillMaxWidth().tvRowFocus()
        .clickable(role = Role.Button, onClick = click).padding(horizontal = 16.dp)
        .heightIn(min = if (LocalTvMode.current) 60.dp else 50.dp), verticalAlignment = Alignment.CenterVertically) {
        ProfileGlyph(icon)
        Text(title, Modifier.weight(1f).padding(start = 12.dp), color = Color.White, fontSize = 17.sp)
        if (value.isNotEmpty()) Text(value, Modifier.padding(end = 6.dp), color = Color(0xff98989f), fontSize = 16.sp)
        NavIcon("chevron", Color(0xff636366), Modifier.size(16.dp))
    }
    if (divider) Box(Modifier.padding(start = 57.dp).fillMaxWidth().height(.5.dp).background(Color(0xff38383a)))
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
