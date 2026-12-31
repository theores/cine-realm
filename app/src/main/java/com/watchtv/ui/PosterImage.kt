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

// One bounded buffer for the whole site. Keep bitmaps only, never Views or requests.
internal class RecentPosters : android.util.LruCache<Pair<String, PosterSize>, android.graphics.Bitmap>(
    (Runtime.getRuntime().maxMemory() / 16).coerceAtMost(12L * 1024 * 1024).toInt()
) {
    override fun sizeOf(key: Pair<String, PosterSize>, value: android.graphics.Bitmap) = value.allocationByteCount
    fun retain(key: Pair<String, PosterSize>, image: android.graphics.drawable.Drawable?) {
        val bitmap = (image as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return
        if (!bitmap.isRecycled && bitmap.allocationByteCount <= maxSize() / 2) put(key, bitmap)
    }
}

internal val LocalRecentPosters = staticCompositionLocalOf<RecentPosters?> { null }

internal const val ArtworkFadeMillis = 180
internal val LocalPosterSite = staticCompositionLocalOf { "" }

// Limit failover to public, unsigned Jetpack artwork. Never forward tokens or arbitrary URLs.
private val publicArtwork = Regex("""https://(i[012]\.wp\.com/(?:image\.tmdb\.org/t/p/(?:original|w[0-9]{2,4})|(?:hongniuzyimage\.com|pic\.(?:yayazy|niuniuzy)\.info)/(?:cover|upload/vod/[0-9-]{6,16}))/[A-Za-z0-9_-]{4,100}\.(?:jpg|jpeg|png|webp))""")
internal fun siteArtwork(site: String, picture: String): String? {
    val path = publicArtwork.matchEntire(picture)?.groupValues?.get(1) ?: return null
    val origin = site.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() } ?: return null
    return origin.newBuilder().encodedPath("/api/cine-realm/poster").query(null).fragment(null)
        .addQueryParameter("path", path).build().toString()
}

internal fun usablePosterUrl(value: String): String =
    value.trim().takeUnless { it.equals("null", true) || it.equals("undefined", true) }.orEmpty()

@Composable
fun DefaultPoster(modifier: Modifier = Modifier, scenic: Boolean = false) {
    if (scenic) {
        Box(modifier.background(Brush.linearGradient(listOf(Color(0xff1b3046), Color(0xff1d1e32), Color(0xff0d1320)))))
        return
    }
    Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF202D42), Color(0xFF171E30), Color(0xFF101522)))), contentAlignment = Alignment.Center) {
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
    placeholderCard: String = "",
) {
    val active = LocalPageActive.current
    val latestResult by rememberUpdatedState(onResult)
    val posterUrl = usablePosterUrl(url)
    if (posterUrl.isEmpty()) {
        if (active) LaunchedEffect(posterUrl) { latestResult?.invoke(false) }
        DefaultPoster(modifier, size == PosterSize.BACKDROP || size == PosterSize.WIDE_CARD)
        return
    }

    val site = LocalPosterSite.current
    var alternate by remember(site, posterUrl, size) { mutableStateOf<String?>(null) }
    val source = alternate ?: posterUrl
    var status by remember(source, size) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    // Retain successful painters while the tab is hidden; defer new network requests until it is visible.
    if (!active && status !is AsyncImagePainter.State.Success) {
        if (status is AsyncImagePainter.State.Error) DefaultPoster(modifier, size == PosterSize.BACKDROP || size == PosterSize.WIDE_CARD) else Box(modifier.background(Panel))
        return
    }
    val context = LocalContext.current
    val tv = LocalTvMode.current || LocalRemoteControls.current
    val recent = LocalRecentPosters.current
    val request = remember(context, source, size, tv, placeholderCard, recent) {
        val memory = PosterRepository.get(context).memoryCache
        val key = coil.memory.MemoryCache.Key("$posterUrl@${size.name}")
        if (memory != null && memory[key] == null) {
            recent?.get(posterUrl to size)?.takeUnless { it.isRecycled }?.let {
                memory[key] = coil.memory.MemoryCache.Value(it)
            }
        }
        PosterRepository.request(context, source, size, crossfadeMillis = if (tv) 0 else ArtworkFadeMillis, cacheUrl = posterUrl).let {
            if (placeholderCard.isBlank()) it else it.newBuilder()
                .placeholderMemoryCacheKey("$placeholderCard@${PosterSize.CARD.name}").build()
        }
    }
    val started = remember(request) { SystemClock.elapsedRealtime() }
    var reported by remember(request) { mutableStateOf(false) }
    Box(if (status is AsyncImagePainter.State.Success && (tv || contentScale == ContentScale.Crop)) modifier else modifier.background(Panel)) {
        AsyncImage(model = request, imageLoader = PosterRepository.get(context), contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(), contentScale = contentScale, onState = {
                if (it is AsyncImagePainter.State.Loading || it is AsyncImagePainter.State.Empty) return@AsyncImage
                status = it
                if (it is AsyncImagePainter.State.Success) recent?.retain(posterUrl to size, it.result.drawable)
                if (!reported && (it is AsyncImagePainter.State.Success || it is AsyncImagePainter.State.Error)) {
                    reported = true
                    val error = (it as? AsyncImagePainter.State.Error)?.result?.throwable
                    val fallback = if (error is java.io.IOException && alternate == null) siteArtwork(site, posterUrl) else null
                    if (fallback != null) {
                        alternate = fallback
                    } else latestResult?.invoke(it is AsyncImagePainter.State.Success)
                    val outcome = when (it) {
                        is AsyncImagePainter.State.Success -> "ok:${it.result.dataSource}"
                        is AsyncImagePainter.State.Error -> "error:${(it.result.throwable as? HttpException)?.response?.code ?: it.result.throwable.javaClass.simpleName}"
                        else -> ""
                    }
                    // 仅调试构建记录域名、结果及耗时，不记录图片路径、查询参数和订阅密钥。
                    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                        Log.d("WatchTvPoster", "host=${source.toHttpUrlOrNull()?.host.orEmpty()} result=$outcome elapsedMs=${SystemClock.elapsedRealtime() - started}")
                    }
                }
            })
        val failure = status as? AsyncImagePainter.State.Error
        if (failure != null && !(alternate != null && source == posterUrl)) DefaultPoster(Modifier.fillMaxSize(), size == PosterSize.BACKDROP || size == PosterSize.WIDE_CARD)
    }
}
