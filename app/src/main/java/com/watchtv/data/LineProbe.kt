package com.watchtv.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer

// 耗时包含播放地址解析与有效媒体响应，不代表解码首帧或整段带宽。
data class ProbedLine(val lineId: String, val elapsedMs: Long? = null, val error: String? = null, val info: PlayInfo? = null)

private val probeClient = SourceTls.client.newBuilder().connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(3, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).followRedirects(true).followSslRedirects(true).build()

class LineProber(private val timeoutMs: Long = 6_000, private val client: OkHttpClient = probeClient) {
    suspend fun probe(api: EcoHubApi, info: PlayInfo, onResult: suspend (ProbedLine) -> Unit = {}): List<ProbedLine> = coroutineScope {
        val limit = Semaphore(3)
        val completed = ConcurrentHashMap<String, ProbedLine>()
        withTimeoutOrNull(12_000) {
        info.lines.sortedBy { it.id != info.lineId }.take(24).map { line -> async {
            limit.withPermit {
                if (info.episode !in line.episodes.indices) return@withPermit ProbedLine(line.id, error = "无此集")
                val started = System.nanoTime()
                try {
                    withTimeout(timeoutMs) {
                        val resolved = api.play(info.movie.id, line.id, info.episode)
                        if (resolved.lineId != line.id || resolved.episode != info.episode) throw IOException("播放响应与当前集不一致")
                        val address = resolved.url.toHttpUrlOrNull() ?: throw IOException("播放地址无效")
                        inspect(address, 0)
                        ProbedLine(line.id, ((System.nanoTime() - started) / 1_000_000).coerceAtLeast(1), info = resolved)
                    }
                } catch (_: TimeoutCancellationException) { currentCoroutineContext().ensureActive(); ProbedLine(line.id, error = "超时") }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { ProbedLine(line.id, error = "不可用") }
            }.also { completed[line.id] = it; onResult(it) }
        } }.awaitAll()
        }
        info.lines.map { line -> completed[line.id] ?: ProbedLine(line.id, error = "未测速",
            info = info.takeIf { it.lineId == line.id && it.url.isNotBlank() }) }
            .sortedWith(compareBy<ProbedLine> { it.elapsedMs == null }.thenBy { it.elapsedMs ?: Long.MAX_VALUE })
    }

    private suspend fun inspect(url: HttpUrl, depth: Int) {
        if (depth > 2) throw IOException("播放清单层级过深")
        val sample = fetch(url)
        val text = sample.bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        if (text.startsWith("#EXTM3U")) {
            val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            val master = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF:") }
            val media = lines.indexOfFirst { it.startsWith("#EXTINF:") }
            val marker = if (master >= 0) master else media
            if (marker < 0) throw IOException("无有效媒体片段")
            val next = lines.drop(marker + 1).firstOrNull { !it.startsWith('#') }
                ?.let { sample.url.resolve(it) } ?: throw IOException("清单地址无效")
            if (master >= 0) inspect(next, depth + 1)
            else {
                val segment = fetch(next)
                if (!isMedia(segment.bytes, segment.type, segment = true)) throw IOException("无效媒体片段")
            }
        } else if (!isMedia(sample.bytes, sample.type, segment = false)) throw IOException("非有效媒体")
    }

    private data class Sample(val url: HttpUrl, val type: String, val bytes: ByteArray)
    private suspend fun fetch(url: HttpUrl): Sample = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url).header("User-Agent", ImagePolicy.USER_AGENT)
            .header("Range", "bytes=0-131071").build()
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("媒体请求失败"))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val sample = response.use {
                        if (!it.isSuccessful) throw IOException("媒体不可用")
                        val body = it.body ?: throw IOException("媒体为空")
                        val type = body.contentType()?.toString().orEmpty().lowercase()
                        val source = body.source()
                        source.request(512)
                        val buffer = Buffer()
                        val first = source.read(buffer, 4_096)
                        if (first <= 0) throw IOException("媒体为空")
                        val head = buffer.clone().readUtf8().removePrefix("\uFEFF").trimStart()
                        val manifest = head.startsWith("#EXTM3U") || type.contains("mpegurl") || it.request.url.encodedPath.endsWith(".m3u8", true)
                        if (manifest) {
                            while (buffer.size <= 131_072 && !source.exhausted()) {
                                val remaining = 131_073 - buffer.size
                                if (remaining <= 0 || source.read(buffer, minOf(8_192, remaining)) < 0) break
                            }
                            if (buffer.size > 131_072) throw IOException("清单过大")
                        }
                        Sample(it.request.url, type, buffer.readByteArray())
                    }
                    if (continuation.isActive) continuation.resume(sample)
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("无法读取有效媒体"))
                }
            }
        })
    }

    private fun isMedia(bytes: ByteArray, type: String, segment: Boolean): Boolean {
        if (bytes.size < 12) return false
        val prefix = bytes.take(80).toByteArray().toString(Charsets.US_ASCII).trimStart().lowercase()
        if (prefix.startsWith('<') || prefix.startsWith('{') || prefix.startsWith('[') || prefix.startsWith("#ext")) return false
        if (type.startsWith("text/") || type.startsWith("image/") || type.contains("json") || type.contains("html")) return false
        val tag = bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII)
        if (tag in setOf("ftyp", "styp", "moof", "moov")) return true
        if (prefix.startsWith("flv") || prefix.startsWith("oggs") || prefix.startsWith("id3")) return true
        if (prefix.startsWith("riff") && bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) in setOf("WAVE", "AVI ")) return true
        val first = bytes[0].toInt() and 255
        if (first == 0x47 && bytes.size >= 188) return true
        if (first == 0x1A && (bytes[1].toInt() and 255) == 0x45 && (bytes[2].toInt() and 255) == 0xDF) return true
        if (first == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0) return true
        // 加密 HLS 片段无明文容器头，只接受媒体/二进制类型及非纯文本数据。
        return segment && bytes.size >= 188 && (type.startsWith("video/") || type.startsWith("audio/") || type.contains("octet-stream")) &&
            bytes.any { (it.toInt() and 255) < 9 || (it.toInt() and 255) > 126 }
    }
}
