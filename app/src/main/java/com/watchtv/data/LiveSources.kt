package com.watchtv.data

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class LiveSubscription(val id: String, val name: String, val url: String, val enabled: Boolean = true)
data class EpgChannelIdentity(val tvgId: String, val tvgName: String, val urls: List<String>)
data class LiveChannel(val id: String, val name: String, val group: String, val logo: String, val urls: List<String>,
    val tvgId: String = "", val tvgName: String = "", val epgUrls: List<String> = emptyList(), val alternateLogos: List<String> = emptyList(),
    val epgIdentities: List<EpgChannelIdentity> = emptyList(), val siteKey: String = "") {
    val logoCandidates: List<String> get() = (listOf(logo) + alternateLogos).filter(String::isNotBlank).distinct()
    val guideIdentities: List<EpgChannelIdentity> get() = epgIdentities.ifEmpty { listOf(EpgChannelIdentity(tvgId, tvgName, epgUrls)) }
    fun playInfo(): PlayInfo {
        val movie = Movie("live:$id", name, picture = logo, category = group)
        val lines = urls.mapIndexed { index, url -> PlayLine("live-$index", "线路 ${index + 1}", listOf(Episode(name, url))) }
        return PlayInfo(movie, lines, lines.first().id, 0, urls.first())
    }
}

object LiveChannelNavigation {
    fun startup(channels: List<LiveChannel>, lastId: String?): LiveChannel? {
        fun playable(channel: LiveChannel) = channel.urls.firstOrNull()?.isNotBlank() == true
        return channels.firstOrNull { it.id == lastId && playable(it) } ?: channels.firstOrNull(::playable)
    }

    fun adjacent(channels: List<LiveChannel>, current: PlayInfo, delta: Int): LiveChannel? {
        val queue = channels.groupBy { it.group }.values.flatten()
        if (queue.size < 2) return null
        var index = queue.indexOfFirst { "live:${it.id}" == current.movie.id }
        if (index < 0) index = queue.indexOfFirst { current.url in it.urls }
        if (index < 0) index = queue.filter { it.name == current.movie.name }.singleOrNull()?.let(queue::indexOf) ?: -1
        return if (index < 0) queue[if (delta < 0) queue.lastIndex else 0] else queue[(index + delta).mod(queue.size)]
    }
}

object LiveSourceParser {
    fun id(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    fun parse(text: String, baseUrl: String): List<LiveChannel> {
        require(!text.contains("#EXT-X-TARGETDURATION") && !text.contains("#EXT-X-STREAM-INF")) { "请输入 M3U/TXT 频道列表，而不是单个 HLS 播放清单" }
        val base = baseUrl.toHttpUrlOrNull() ?: error("直播订阅地址只支持 HTTP/HTTPS")
        var group = "未分组"
        var name = ""
        var logo = ""
        var tvgId = ""
        var tvgName = ""
        var epgUrls = emptyList<String>()
        val attributes = Regex("""([\w-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        fun fields(line: String) = attributes.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] } }
        val entries = mutableListOf<LiveChannel>()
        fun resolved(raw: String) = base.resolve(raw.trim())?.takeIf { it.scheme in listOf("http", "https") }?.toString()
        fun add(channelName: String, values: List<String>) {
            val urls = values.filter(String::isNotBlank).mapNotNull(::resolved).distinct()
            if (channelName.isNotBlank() && urls.isNotEmpty()) entries += LiveChannel(id("$group|$channelName"), channelName, group, logo, urls, tvgId, tvgName, epgUrls)
        }
        text.removePrefix("\uFEFF").lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
            when {
                line.startsWith("#EXTM3U", true) -> {
                    val header = fields(line)
                    epgUrls = listOf("x-tvg-url", "url-tvg", "tvg-url", "epg-url").flatMap { header[it].orEmpty().split(Regex("[,\\s]+")) }
                        .filter(String::isNotBlank).mapNotNull(::resolved).distinct().take(8)
                }
                line.startsWith("#EXTINF", true) -> {
                    var quote: Char? = null
                    val comma = line.indices.firstOrNull { i ->
                        val char = line[i]
                        if (char == '"' || char == '\'') quote = if (quote == char) null else if (quote == null) char else quote
                        char == ',' && quote == null
                    }
                    name = comma?.let { line.substring(it + 1).trim() }.orEmpty()
                    val values = fields(line)
                    group = values["group-title"].orEmpty().ifBlank { "未分组" }
                    logo = values["tvg-logo"].orEmpty().let { if (it.isBlank()) "" else resolved(it).orEmpty() }
                    tvgId = values["tvg-id"].orEmpty()
                    tvgName = values["tvg-name"].orEmpty()
                    if (name.isBlank()) name = tvgName
                }
                line.startsWith("#EXTGRP:", true) -> group = line.substringAfter(':').ifBlank { "未分组" }
                line.startsWith('#') -> Unit
                line.contains(',') && name.isEmpty() -> {
                    val title = line.substringBefore(',').trim()
                    val value = line.substringAfter(',').trim()
                    if (value.equals("#genre#", true)) group = title.ifBlank { "未分组" }
                    else { logo = ""; tvgId = ""; tvgName = ""; add(title, value.split(Regex("#(?=https?://)"))) }
                }
                name.isNotBlank() -> { add(name, listOf(line)); name = ""; logo = "" }
            }
        }
        return merge(entries).also { require(it.isNotEmpty()) { "订阅中没有可用的 HTTP/HTTPS 直播频道" } }
    }
    fun merge(channels: List<LiveChannel>): List<LiveChannel> = channels.groupBy { it.id }.values.map { group ->
        val logos = group.flatMap { it.logoCandidates }.distinct()
        group.first().copy(logo = logos.firstOrNull().orEmpty(), alternateLogos = logos.drop(1),
            tvgId = group.firstOrNull { it.tvgId.isNotBlank() }?.tvgId.orEmpty(),
            tvgName = group.firstOrNull { it.tvgName.isNotBlank() }?.tvgName.orEmpty(),
            epgIdentities = group.flatMap { it.guideIdentities }.distinct(),
            epgUrls = group.flatMap { it.epgUrls }.distinct(), urls = group.flatMap { it.urls }.distinct())
    }
}

class LiveSourceRepository(private val client: OkHttpClient = SourceTls.client.newBuilder().connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
    .followRedirects(true).followSslRedirects(true).build(), private val maxBytes: Int = 4 * 1024 * 1024) {
    suspend fun fetch(url: String): List<LiveChannel> = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url).header("User-Agent", "CineRealm-Live/${com.watchtv.BuildConfig.VERSION_NAME}").build()
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("直播订阅连接失败：${connectionFailure(e).message}", e))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val channels = response.use {
                        require(it.isSuccessful) { "直播订阅请求失败（${it.code}）" }
                        val body = it.body ?: error("直播订阅内容为空")
                        require(body.contentLength() <= maxBytes) { "直播订阅超过大小限制" }
                        val output = ByteArrayOutputStream()
                        body.byteStream().use { input ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                require(output.size() + count <= maxBytes) { "直播订阅超过大小限制" }
                                output.write(buffer, 0, count)
                            }
                        }
                        LiveSourceParser.parse(output.toString("UTF-8"), it.request.url.toString())
                    }
                    if (continuation.isActive) continuation.resume(channels)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(IOException(when (e) {
                        is IllegalArgumentException -> e.message ?: "直播订阅格式无效"
                        else -> "直播订阅读取失败，请稍后重试"
                    }))
                }
            }
        })
    }
}

class LiveSourceStore(context: Context) {
    private val prefs = context.getSharedPreferences("watchtv-live", Context.MODE_PRIVATE)
    private fun array(key: String) = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrElse { JSONArray() }
    fun sources(): List<LiveSubscription> = EcoParser.objects(array("sources")).mapNotNull { json -> runCatching {
        LiveSubscription(json.getString("id"), json.getString("name"), json.getString("url"), json.optBoolean("enabled", true))
    }.getOrNull() }.let { list -> listOfNotNull(list.firstOrNull { it.enabled } ?: list.firstOrNull()) }
    fun save(sources: List<LiveSubscription>) { prefs.edit().putString("sources", JSONArray(sources.take(1).map {
        JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("enabled", it.enabled)
    }).toString()).apply() }
    fun upsert(source: LiveSubscription) = save(listOf(source))
    fun remove(id: String) { save(sources().filter { it.id != id }); prefs.edit().remove("channels:$id").apply() }
    fun cache(id: String, channels: List<LiveChannel>) { prefs.edit().putString("channels:$id", ChannelCodec.encode(channels).toString()).apply() }
    fun channels(id: String) = ChannelCodec.decode(array("channels:$id"))
    fun enabledChannels(): List<LiveChannel> = LiveSourceParser.merge(sources().filter { it.enabled }.flatMap { channels(it.id) })
}

internal object ChannelCodec {
    fun encode(channels: List<LiveChannel>) = JSONArray(channels.map {
        JSONObject().put("id", it.id).put("name", it.name).put("group", it.group).put("logo", it.logo).put("urls", JSONArray(it.urls))
            .put("tvgId", it.tvgId).put("tvgName", it.tvgName).put("epgUrls", JSONArray(it.epgUrls)).put("alternateLogos", JSONArray(it.alternateLogos))
            .put("siteKey", it.siteKey).put("epgIdentities", JSONArray(it.epgIdentities.map { identity -> JSONObject().put("tvgId", identity.tvgId)
                .put("tvgName", identity.tvgName).put("urls", JSONArray(identity.urls)) }))
    })
    fun decode(rows: JSONArray): List<LiveChannel> = EcoParser.objects(rows).mapNotNull { json -> runCatching {
        fun strings(key: String): List<String> = json.optJSONArray(key)?.let { values -> (0 until values.length()).map { values.optString(it) } }.orEmpty()
        LiveChannel(json.getString("id"), json.getString("name"), json.getString("group"), json.optString("logo"),
            strings("urls").filter { it.toHttpUrlOrNull() != null }, json.optString("tvgId"), json.optString("tvgName"),
            strings("epgUrls").filter { it.toHttpUrlOrNull() != null }, strings("alternateLogos").filter { it.toHttpUrlOrNull() != null },
            EcoParser.objects(json.optJSONArray("epgIdentities")).map { identity ->
                val values = identity.optJSONArray("urls")
                EpgChannelIdentity(identity.optString("tvgId"), identity.optString("tvgName"),
                    (0 until (values?.length() ?: 0)).map { values!!.optString(it) }.filter { it.toHttpUrlOrNull() != null })
            }, json.optString("siteKey"))
            .takeIf { it.urls.isNotEmpty() }
    }.getOrNull() }
}
