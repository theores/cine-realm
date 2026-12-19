package com.watchtv.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Scale
import com.watchtv.data.Viewer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal fun avatarJpeg(source: Bitmap): ByteArray {
    val side = minOf(source.width, source.height)
    val x = (source.width - side) / 2
    val y = (source.height - side) / 2
    val size = minOf(192, side)
    val square = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    return try {
        Canvas(square).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(source, Rect(x,y,x+side,y+side), Rect(0,0,size,size), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val out = ByteArrayOutputStream()
        for (quality in listOf(90, 80, 65)) {
            out.reset()
            if (square.compress(Bitmap.CompressFormat.JPEG, quality, out) && out.size() <= 65536) return out.toByteArray()
        }
        error("图片处理失败，请换一张图片")
    } finally { square.recycle() }
}

@Composable
internal fun AvatarEditor(viewer: Viewer?, preview: ByteArray?, enabled: Boolean,
    process: (suspend () -> Unit) -> Unit, onChange: (ByteArray) -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && enabled) process {
            require(uri.scheme == "content") { "请选择本地图片" }
            val request = ImageRequest.Builder(context).data(uri).size(512).scale(Scale.FIT)
                .allowHardware(false).allowRgb565(false).memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED).build()
            val image = context.imageLoader.execute(request).drawable as? BitmapDrawable
                ?: error("无法读取图片，请换一张静态照片")
            onChange(withContext(Dispatchers.Default) { avatarJpeg(image.bitmap) })
        }
    }
    Column(Modifier.tvRowFocus(ControlShape).clip(ControlShape)
        .clickable(enabled = enabled, role = Role.Button) {
            try { picker.launch("image/*") }
            catch (_: android.content.ActivityNotFoundException) { onError("此设备没有可用的图片选择器") }
        }.padding(horizontal = 12.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ProfileAvatar(viewer?.display.orEmpty(), true, preview ?: viewer?.avatarBytes)
        Text(if (preview == null) "更换头像" else "重新选择", Modifier.padding(top = 6.dp), color = StudioColors.Blue, fontSize = 14.sp)
    }
}
