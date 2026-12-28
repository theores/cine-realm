package com.watchtv.data

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import com.watchtv.hasTelevisionFeature
import com.watchtv.usesTelevisionControls
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.Dispatcher
import java.util.concurrent.TimeUnit

enum class PosterSize(val width: Int, val height: Int) {
    CARD(360, 540), WIDE_CARD(360, 203), BACKDROP(1280, 720), LOGO(144, 144),
}

object PosterRepository {
    private val tvDecoder by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { job ->
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                job.run()
            }, "TvArtwork")
        }.asCoroutineDispatcher()
    }
    suspend fun prepareCachedHero(context: Context, home: Home) {
        val hero = home.banners.firstOrNull() ?: home.shelves.firstOrNull()?.movies?.firstOrNull() ?: return
        val url = hero.backdrop.ifBlank { hero.picture }
        if (url.isBlank()) return
        val local = request(context, url, PosterSize.BACKDROP).newBuilder()
            .networkCachePolicy(CachePolicy.DISABLED).build()
        get(context).execute(local)
    }

    @Volatile private var loader: ImageLoader? = null
    fun get(context: Context): ImageLoader = loader ?: synchronized(this) {
        loader ?: ImageLoader.Builder(context.applicationContext)
            .okHttpClient {
                SourceTls.client.newBuilder()
                    .dispatcher(Dispatcher().apply { maxRequests = 6; maxRequestsPerHost = 3 })
                    .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
                    .callTimeout(25, TimeUnit.SECONDS).followRedirects(true).followSslRedirects(true).build()
            }
            .decoderDispatcher(if (usesTelevisionControls(context.resources.configuration, context.packageManager.hasTelevisionFeature())
                && Runtime.getRuntime().availableProcessors() <= 4) tvDecoder else Dispatchers.Default.limitedParallelism(2))
            .memoryCache { MemoryCache.Builder(context.applicationContext).maxSizePercent(.12).build() }
            .diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("posters")).maxSizeBytes(100L * 1024 * 1024).build() }
            .respectCacheHeaders(false)
            .build().also { loader = it }
    }

    fun request(context: Context, url: String, size: PosterSize, retry: Boolean = false, crossfadeMillis: Int = 0, cacheUrl: String = url): ImageRequest =
        ImageRequest.Builder(context.applicationContext).data(url.ifBlank { null })
            .size(size.width, size.height).diskCacheKey(cacheUrl).memoryCacheKey("$cacheUrl@${size.name}")
            .crossfade(crossfadeMillis)
            .apply {
                ImagePolicy.headers(url).forEach { (name, value) -> addHeader(name, value) }
                if (retry) networkCachePolicy(CachePolicy.WRITE_ONLY)
            }.build()

    suspend fun warm(context: Context, home: Home) = coroutineScope {
        val hero = home.banners.firstOrNull() ?: home.shelves.firstOrNull()?.movies?.firstOrNull()
        val requests = buildList {
            hero?.let { add(it.backdrop.ifBlank { it.picture } to PosterSize.BACKDROP) }
            home.shelves.firstOrNull()?.movies?.take(3)?.forEach { add(it.picture to PosterSize.CARD) }
        }.filter { it.first.isNotBlank() }.distinct()
        requests.map { (url, size) -> async(Dispatchers.IO) { get(context).execute(request(context, url, size)) } }.awaitAll()
        Unit
    }
}
