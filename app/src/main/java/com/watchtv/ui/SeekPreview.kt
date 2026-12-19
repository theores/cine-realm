package com.watchtv.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.watchtv.media.SeekFrameExtractor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.conflate
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class SeekFrameCache : LruCache<Long, Bitmap>(3 * 1024 * 1024) {
    override fun sizeOf(key: Long, value: Bitmap) = value.allocationByteCount
}

internal fun previewBucket(positionMs: Long, durationMs: Long = Long.MAX_VALUE): Long {
    val end = if (durationMs > 0) durationMs - 1 else Long.MAX_VALUE
    return positionMs.coerceIn(0, end) / 1_000 * 1_000
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal interface SeekPreviewFrames {
    suspend fun frame(positionMs: Long): Bitmap
    fun close()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class PreviewFrameSource(private val context: Context, private val url: String) : SeekPreviewFrames {
    private val thread = android.os.HandlerThread("seek-preview", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    private val handler = android.os.Handler(thread.looper)
    private val dispatcher = handler.asCoroutineDispatcher()
    private var extractor: SeekFrameExtractor? = null
    private var closed = false

    override suspend fun frame(positionMs: Long): Bitmap = withContext(dispatcher) {
        val reader = extractor ?: SeekFrameExtractor(context, SeekFrameExtractor.Configuration.Builder()
            .setSeekParameters(SeekParameters.EXACT)
            .setMediaCodecSelector { mime, secure, tunnel ->
                MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel).sortedBy { if (it.softwareOnly) 0 else 1 }
            }.build(), DefaultMediaSourceFactory(context).setDataSourceFactory(playbackDataSourceFactory(context))).also {
                extractor = it
                it.setMediaItem(MediaItem.fromUri(url),
                    listOf(Presentation.createForWidthAndHeight(256, 144, Presentation.LAYOUT_SCALE_TO_FIT)))
            }
        suspendCancellableCoroutine { continuation ->
            val future = reader.getFrame(positionMs)
            continuation.invokeOnCancellation { future.cancel(false) }
            future.addListener({
                if (continuation.isActive) {
                    try {
                        val frame = future.get()
                        android.util.Log.d("SeekPreview", "Decoded requested=$positionMs actual=" + frame.presentationTimeMs)
                        continuation.resume(frame.bitmap)
                    }
                    catch (error: Exception) { continuation.resumeWithException(error) }
                }
            }, Executor { it.run() })
        }
    }
    override fun close() {
        if (closed) return
        closed = true
        handler.post {
            try { runCatching { extractor?.release() } } finally { thread.quitSafely() }
        }
    }
}
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun SeekPreview(session: PlaybackSession, positionMs: Long?, durationMs: Long, embedded: Boolean,
    allowFrames: Boolean = false, modifier: Modifier = Modifier,
    createSource: (Context, String) -> SeekPreviewFrames = { context, url -> PreviewFrameSource(context, url) },
    captureCurrentFrame: () -> Bitmap? = session::capturePreviewFrame) {
    val context = LocalContext.current.applicationContext
    val target by rememberUpdatedState(positionMs)
    val duration by rememberUpdatedState(durationMs)
    val active by rememberUpdatedState(LocalPageActive.current)
    val frameAllowed by rememberUpdatedState(allowFrames)
    var bitmap by remember(session) { mutableStateOf<Bitmap?>(null) }
    var imageKey by remember(session) { mutableStateOf<Long?>(null) }
    val factory by rememberUpdatedState(createSource)
    var loading by remember(session) { mutableStateOf(false) }
    var placeholder by remember(session) { mutableStateOf<Bitmap?>(null) }
    val capture by rememberUpdatedState(captureCurrentFrame)
    LaunchedEffect(session, allowFrames, positionMs != null, active) {
        placeholder = if (allowFrames && positionMs != null && active) runCatching { capture() }.getOrNull() else null
    }
    val bufferGoal = minOf(5_000L, (durationMs - session.position).coerceAtLeast(0))
    val permitted = allowFrames && active && !session.buffering && session.error == null &&
        (!session.playing || session.bufferedPosition - session.position >= bufferGoal)
    LaunchedEffect(session, allowFrames) {
        if (!allowFrames) { session.previewFrames.evictAll(); bitmap = null; imageKey = null }
    }
    LaunchedEffect(session, permitted, positionMs != null) {
        if (!permitted || target == null) return@LaunchedEffect
        var source: SeekPreviewFrames? = null
        var failedAt = 0L
        var unavailable = false
        try {
            snapshotFlow {
                if (!active || !frameAllowed) null
                else target?.let { previewBucket(it, duration) }
            }.conflate().collect { bucket ->
                if (bucket == null) return@collect
                if (unavailable) {
                    delay((3_000 - (android.os.SystemClock.elapsedRealtime() - failedAt)).coerceAtLeast(0))
                    if (target == null || !active || !frameAllowed) return@collect
                }
                unavailable = false
                session.previewFrames.get(bucket)?.let { cached ->
                    imageKey = bucket; bitmap = cached
                    return@collect
                }
                delay(100)
                val extractionTarget = target?.let { previewBucket(it, duration) } ?: return@collect
                if (!active) return@collect
                try {
                    loading = true
                    val reader = source ?: factory(context, session.info.url).also { source = it }
                    val started = android.os.SystemClock.elapsedRealtime()
                    android.util.Log.d("SeekPreview", "Request bucket=$extractionTarget")
                    val frame = withTimeout(12_000) { reader.frame(extractionTarget) }
                    android.util.Log.d("SeekPreview", "Frame bucket=$extractionTarget elapsed=" + (android.os.SystemClock.elapsedRealtime() - started))
                    session.previewFrames.put(extractionTarget, frame)
                    if (active) { imageKey = extractionTarget; bitmap = frame }
                } catch (cancelled: CancellationException) {
                    if (cancelled !is TimeoutCancellationException) throw cancelled
                    android.util.Log.w("SeekPreview", "Frame timeout")
                    unavailable = true
                    failedAt = android.os.SystemClock.elapsedRealtime()
                    source?.close()
                    source = null
                } catch (error: Exception) {
                    android.util.Log.w("SeekPreview", "Frame failed", error)
                    unavailable = true
                    failedAt = android.os.SystemClock.elapsedRealtime()
                    source?.close()
                    source = null
                } catch (error: LinkageError) {
                    android.util.Log.w("SeekPreview", "Frame unsupported", error)
                    unavailable = true
                    failedAt = android.os.SystemClock.elapsedRealtime()
                    source?.close()
                    source = null
                } finally { loading = false }
            }
        } finally { loading = false; source?.close() }
    }
    val position = positionMs ?: return
    val preview = session.previewFrames.get(previewBucket(position, durationMs)) ?: bitmap.takeIf { imageKey == previewBucket(position, durationMs) }
    val displayedFrame = preview ?: placeholder
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (allowFrames && displayedFrame != null) {
            val shape = RoundedCornerShape(if (embedded) 8.dp else 12.dp)
            Box(Modifier.width(if (embedded) 120.dp else 196.dp).aspectRatio(16f / 9f).clip(shape)
                .background(Color(0xF51B202B)).border(1.dp, Color.White.copy(alpha = .9f), shape), contentAlignment = Alignment.Center) {
                Image(displayedFrame.asImageBitmap(), if (preview != null) "进度画面预览" else "当前画面占位", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                if (preview == null) Text("当前画面", Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha = .6f)).padding(horizontal = 5.dp, vertical = 2.dp),
                    color = Color.White.copy(alpha = .85f), fontSize = if (embedded) 9.sp else 11.sp)
                if (loading) ActivitySpinner(Modifier.align(Alignment.Center).size(18.dp))
            }
        }
        Text(timeLabel(position) + " / " + timeLabel(durationMs),
            Modifier.then(if (LocalTvMode.current && !embedded) Modifier.testTag("tv-seek-time") else Modifier).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = .72f)).padding(horizontal = 10.dp, vertical = 4.dp),
            color = Color.White, fontSize = if (embedded) 12.sp else 16.sp)
    }
}
