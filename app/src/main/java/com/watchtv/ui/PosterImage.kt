package com.watchtv.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.network.HttpException
import com.watchtv.data.PosterRepository
import com.watchtv.data.PosterSize

internal const val ArtworkFadeMillis = 180

internal fun usablePosterUrl(value: String): String = value.trim().takeUnless { it.lowercase() in setOf("", "null", "undefined") }.orEmpty()

@Composable
fun DefaultPoster(modifier: Modifier = Modifier) {
    Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF27364F), Color(0xFF28233D), Color(0xFF141622)))), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            NavIcon("film", StudioColors.Secondary.copy(.6f), Modifier.size(23.dp))
            Text("暂无封面", color = StudioColors.Secondary, fontSize = 10.sp)
        }
    }
}

@Composable
fun PosterImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    onResult: ((Boolean) -> Unit)? = null,
    size: PosterSize = PosterSize.CARD,
) {
    val active = LocalPageActive.current
    val latestResult by rememberUpdatedState(onResult)
    val posterUrl = usablePosterUrl(url)
    if (posterUrl.isEmpty()) {
        if (active) LaunchedEffect(posterUrl) { latestResult?.invoke(false) }
        DefaultPoster(modifier)
        return
    }

    var status by remember(posterUrl, size) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    // Retain successful painters while the tab is hidden; defer new network requests until it is visible.
    if (!active && status !is AsyncImagePainter.State.Success) {
        if (status is AsyncImagePainter.State.Error) DefaultPoster(modifier) else Box(modifier.background(Panel))
        return
    }
    val context = LocalContext.current
    val request = remember(context, posterUrl, size) {
        PosterRepository.request(context, posterUrl, size, crossfadeMillis = ArtworkFadeMillis)
    }
    val started = remember(request) { SystemClock.elapsedRealtime() }
    var reported by remember(request) { mutableStateOf(false) }
    Box(modifier.background(Panel)) {
        AsyncImage(model = request, imageLoader = PosterRepository.get(context), contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(), contentScale = contentScale, onState = {
                status = it
                if (!reported && (it is AsyncImagePainter.State.Success || it is AsyncImagePainter.State.Error)) {
                    reported = true
                    latestResult?.invoke(it is AsyncImagePainter.State.Success)
                    val outcome = when (it) {
                        is AsyncImagePainter.State.Success -> "ok:${it.result.dataSource}"
                        is AsyncImagePainter.State.Error -> "error:${(it.result.throwable as? HttpException)?.response?.code ?: it.result.throwable.javaClass.simpleName}"
                        else -> ""
                    }
                    // 仅调试构建记录域名、结果及耗时，不记录图片路径、查询参数和订阅密钥。
                    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                        Log.d("WatchTvPoster", "host=${url.toHttpUrlOrNull()?.host.orEmpty()} result=$outcome elapsedMs=${SystemClock.elapsedRealtime() - started}")
                    }
                }
            })
        val failure = status as? AsyncImagePainter.State.Error
        if (failure != null) DefaultPoster(Modifier.fillMaxSize())
    }
}
