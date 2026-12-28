package com.watchtv.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class EpgProgramme(val startMs: Long, val endMs: Long, val title: String)
data class ChannelSchedule(val names: List<String>, val icon: String, val programmes: List<EpgProgramme>, val stale: Boolean = false) {
    fun current(nowMs: Long) = programmes.lastOrNull { it.startMs <= nowMs && it.endMs > nowMs }
    fun next(nowMs: Long) = programmes.firstOrNull { it.startMs > nowMs }
    fun today(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): List<EpgProgramme> {
        val day = Calendar.getInstance(zone).apply { timeInMillis = nowMs; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val start = day.timeInMillis
        day.add(Calendar.DAY_OF_MONTH, 1)
        return programmes.filter { it.startMs < day.timeInMillis && (it.endMs > start || it.startMs >= start) }
    }
}

data class EpgGuide(val channels: Map<String, ChannelSchedule>, val stale: Boolean = false) {
    private val aliases by lazy {
        channels.flatMap { (id, value) -> (listOf(id) + value.names).map { normalizeChannel(it) to id } }
            .filter { it.first.isNotBlank() }.groupBy({ it.first }, { it.second }).mapNotNull { (key, ids) ->
                ids.distinct().singleOrNull()?.let { key to it }
            }.toMap()
    }
    fun resolvedIcons(baseUrl: String): EpgGuide {
        val base = baseUrl.toHttpUrlOrNull()
        return copy(channels = channels.mapValues { (_, schedule) ->
            schedule.copy(icon = schedule.icon.takeIf(String::isNotBlank)?.let { base?.resolve(it)?.toString() }.orEmpty())
        })
    }
    fun resolve(channel: LiveChannel, sourceUrl: String? = null): ChannelSchedule? {
        val identities = channel.guideIdentities.filter { sourceUrl == null || sourceUrl in it.urls }
        identities.firstNotNullOfOrNull { channels[it.tvgId] }?.let { return if (stale) it.copy(stale = true) else it }
        return (identities.flatMap { listOf(it.tvgId, it.tvgName) } + channel.name).firstNotNullOfOrNull { alias ->
            aliases[normalizeChannel(alias)]?.let(channels::get)?.let { if (stale) it.copy(stale = true) else it }
        }
    }
}

private val channelSeparators = Regex("[\\s_\\-·]")
private val qualitySuffix = Regex("(?:[\\[(]?(?:超高清|高清|超清|标清|蓝光|UHD|FHD|HD|4K|8K)[\\])]?)+$")
private val cctvAlias = Regex("^CCTV0*(\\d{1,2})(\\+|PLUS)?(?:[\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF]+)?$")
private val xmltvTime = Regex("^(\\d{8}|\\d{10}|\\d{12}|\\d{14})(?:\\s*([+-]\\d{4}|Z))?$")

internal fun normalizeChannel(value: String): String {
    val cleaned = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC).uppercase(Locale.ROOT)
        .replace(channelSeparators, "")
        .replace(qualitySuffix, "")
    val cctv = cctvAlias.matchEntire(cleaned)
    return if (cctv != null) "CCTV${cctv.groupValues[1].toInt()}${if (cctv.groupValues[2].isNotEmpty()) "+" else ""}" else cleaned
}

object EpgXml {
    fun time(value: String): Long? {
        val parts = xmltvTime.matchEntire(value.trim()) ?: return null
        val digits = parts.groupValues[1]
        val pattern = when (digits.length) { 8 -> "yyyyMMdd"; 10 -> "yyyyMMddHH"; 12 -> "yyyyMMddHHmm"; else -> "yyyyMMddHHmmss" }
        val zone = parts.groupValues[2].ifBlank { "+0000" }.replace("Z", "+0000")
        return runCatching { SimpleDateFormat("$pattern Z", Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }.parse("$digits $zone")?.time }.getOrNull()
    }
    fun parse(input: InputStream, nowMs: Long = System.currentTimeMillis(), maxXmlBytes: Long = 32L * 1024 * 1024): EpgGuide {
        val buffered = input.buffered()
        buffered.mark(2)
        val gzip = buffered.read() == 0x1f && buffered.read() == 0x8b
        buffered.reset()
        val xml = LimitedInputStream(if (gzip) GZIPInputStream(buffered) else buffered, maxXmlBytes)
        xml.use {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setFeature("http://xmlpull.org/v1/doc/features.html#process-docdecl", false)
            parser.setInput(xml, null)
            val names = linkedMapOf<String, MutableList<String>>()
            val icons = mutableMapOf<String, String>()
            val programmes = linkedMapOf<String, MutableList<EpgProgramme>>()
            var channel = ""
            var programmeChannel = ""
            var start: Long? = null
            var end: Long? = null
            var title = ""
            var seenTv = false
            var count = 0
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                require(event != XmlPullParser.DOCDECL) { "节目单不支持 DTD 声明" }
                if (event == XmlPullParser.START_TAG) when (parser.name) {
                    "tv" -> seenTv = true
                    "channel" -> {
                        channel = parser.getAttributeValue(null, "id").orEmpty().take(256)
                        if (channel.isNotBlank()) names.getOrPut(channel) { mutableListOf() }
                        require(names.size <= 5_000) { "节目单频道过多" }
                    }
                    "display-name" -> if (channel.isNotBlank()) names.getValue(channel).add(parser.nextText().take(256))
                    "icon" -> if (channel.isNotBlank()) icons[channel] = parser.getAttributeValue(null, "src").orEmpty()
                    "programme" -> {
                        require(++count <= 100_000) { "节目单条目过多" }
                        programmeChannel = parser.getAttributeValue(null, "channel").orEmpty().take(256)
                        start = time(parser.getAttributeValue(null, "start").orEmpty())
                        end = time(parser.getAttributeValue(null, "stop").orEmpty())
                        title = ""
                    }
                    "title" -> if (programmeChannel.isNotBlank()) { val text = parser.nextText().trim().take(512); if (title.isBlank()) title = text }
                }
                if (event == XmlPullParser.END_TAG) when (parser.name) {
                    "channel" -> channel = ""
                    "programme" -> {
                        val from = start
                        if (programmeChannel.isNotBlank() && from != null && title.isNotBlank() &&
                            from >= nowMs - 48 * 3_600_000L && from <= nowMs + 48 * 3_600_000L && (end == null || end!! > from)) {
                            programmes.getOrPut(programmeChannel) { mutableListOf() }.add(EpgProgramme(from, end ?: from, title))
                        }
                        programmeChannel = ""
                    }
                }
                event = parser.nextToken()
            }
            require(seenTv) { "不是有效的 XMLTV 节目单" }
            return EpgGuide((names.keys + programmes.keys).associateWith { id ->
                val sorted = programmes[id].orEmpty().distinct().sortedWith(compareBy({ it.startMs }, { it.endMs }))
                val resolved = sorted.mapIndexed { index, item -> if (item.endMs > item.startMs) item else item.copy(endMs = sorted.getOrNull(index + 1)?.startMs ?: item.startMs) }
                ChannelSchedule(names[id].orEmpty(), icons[id].orEmpty(), resolved)
            })
        }
    }
}

internal fun mergeChannelSchedule(cached: ChannelSchedule?, fresh: ChannelSchedule, now: Long): ChannelSchedule {
    if (cached == null) return fresh
    val previous = cached.today(now).filter { old ->
        fresh.programmes.none { new -> new.startMs == old.startMs || (new.startMs < old.endMs && old.startMs < new.endMs) }
    }
    return fresh.copy(names = fresh.names.ifEmpty { cached.names }, icon = fresh.icon.ifBlank { cached.icon },
        programmes = (fresh.programmes + previous).sortedBy { it.startMs })
}

class EpgRepository(context: Context? = null, private val client: OkHttpClient = SourceTls.client.newBuilder()
    .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
    .followRedirects(true).followSslRedirects(true).build()) {
    private val cacheDir = context?.cacheDir?.resolve("live-epg")
    private val dailyFile = cacheDir?.resolve("daily-schedules.json")?.let(::AtomicFile)

    fun readDailySchedules(ids: Set<String>, now: Long): Map<String, ChannelSchedule> {
        val file = dailyFile ?: return emptyMap()
        return runCatching {
            val bytes = file.openRead().use { input -> LimitedInputStream(input, 8L * 1024 * 1024).readBytes() }
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            ids.mapNotNull { id ->
                val entry = root.optJSONObject(id) ?: return@mapNotNull null
                val names = entry.getJSONArray("names")
                val entries = entry.getJSONArray("programmes")
                val schedule = ChannelSchedule(List(names.length()) { index -> names.getString(index) },
                    entry.optString("icon"), List(entries.length()) { index ->
                        val item = entries.getJSONArray(index)
                        EpgProgramme(item.getLong(0), item.getLong(1), item.getString(2))
                    }, stale = true)
                schedule.today(now).takeIf { it.isNotEmpty() }?.let { id to schedule.copy(programmes = it) }
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    fun writeDailySchedules(schedules: Map<String, ChannelSchedule>, now: Long) {
        val file = dailyFile ?: return
        runCatching {
            val root = JSONObject()
            schedules.forEach { (id, schedule) ->
                val today = schedule.today(now)
                if (today.isNotEmpty()) root.put(id, JSONObject().put("names", JSONArray(schedule.names))
                    .put("icon", schedule.icon).put("programmes", JSONArray(today.map { item ->
                        JSONArray().put(item.startMs).put(item.endMs).put(item.title)
                    })))
            }
            val bytes = root.toString().toByteArray(Charsets.UTF_8)
            if (bytes.size > 8 * 1024 * 1024) return
            val output = file.startWrite()
            try {
                output.write(bytes)
                file.finishWrite(output)
            } catch (failure: Exception) {
                file.failWrite(output)
                throw failure
            }
        }
    }

    suspend fun load(url: String, force: Boolean = false, nowMs: Long = System.currentTimeMillis(),
        onCached: (suspend (EpgGuide) -> Unit)? = null): EpgGuide = withContext(Dispatchers.IO) {
        require(url.toHttpUrlOrNull() != null) { "节目单地址只支持 HTTP/HTTPS" }
        val file = cacheDir?.resolve("${LiveSourceParser.id(url)}.epg")
        val cached = file?.takeIf { it.isFile && it.length() <= 8 * 1024 * 1024 }?.let { local ->
            runCatching { local.inputStream().use { EpgXml.parse(it, nowMs).resolvedIcons(url) } }.getOrNull()
        }
        if (cached != null) {
            if (!force && nowMs - (file?.lastModified() ?: 0L) in 0 until 4 * 3_600_000L) return@withContext cached
            onCached?.invoke(cached.copy(stale = true))
        }
        try {
            val bytes = download(url)
            val guide = EpgXml.parse(bytes.inputStream(), nowMs).resolvedIcons(url)
            if (file != null) runCatching { file.parentFile?.mkdirs(); file.writeBytes(bytes); file.setLastModified(nowMs) }
            guide
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            cached?.copy(stale = true)
                ?: throw IOException("节目单读取失败，请稍后刷新", error)
        }
    }
    private suspend fun download(url: String): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).header("User-Agent", "CineRealm-Live/${com.watchtv.BuildConfig.VERSION_NAME}").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val bytes = response.use {
                        require(it.isSuccessful) { "节目单请求失败" }
                        val body = it.body ?: error("节目单为空")
                        require(body.contentLength() <= 8 * 1024 * 1024) { "节目单过大" }
                        LimitedInputStream(body.byteStream(), 8L * 1024 * 1024).use { stream -> stream.readBytes() }
                    }
                    if (continuation.isActive) continuation.resume(bytes)
                } catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
            }
        })
    }
}
