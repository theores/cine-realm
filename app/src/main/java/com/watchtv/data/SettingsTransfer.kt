package com.watchtv.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader

data class TransferSummary(val servers: Int, val liveSources: Int, val favorites: Int, val history: Int,
    val searches: Int, val preferences: Int)

enum class SyncSection(val label: String) {
    FILM("影视订阅"), LIVE("直播订阅"), FAVORITES("收藏"), HISTORY("观看记录"), SEARCH("搜索历史"), PREFERENCES("播放与应用偏好")
}

private val filmSyncKeys = setOf("server", "servers", "key", "protocol")

private fun singleLiveSource(entries: JSONArray): JSONArray {
    val sources = EcoParser.objects(entries)
    val primary = sources.firstOrNull { it.optBoolean("enabled", true) } ?: sources.firstOrNull()
    return JSONArray().apply { primary?.let { put(it) } }
}

private fun syncSection(key: String) = when {
    key in filmSyncKeys -> SyncSection.FILM
    key.startsWith("favorites@") -> SyncSection.FAVORITES
    key.startsWith("history@") -> SyncSection.HISTORY
    key.startsWith("searches@") -> SyncSection.SEARCH
    else -> SyncSection.PREFERENCES
}

class SettingsTransfer(context: Context) {
    companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
        private val types = mapOf("server" to "string", "key" to "string", "protocol" to "int", "servers" to "string",
            "autoNext" to "boolean", "detailAutoPlay" to "boolean", "autoPreferLine" to "boolean", "autoLoad" to "boolean",
            "audioDecoderMode" to "string", "liveAutoSwitch" to "boolean", "startInLive" to "boolean", "playerClockMode" to "string", "showPlayerClock" to "boolean",
            "videoDecoderMode" to "string", "videoFit" to "string", "seekSeconds" to "int",
            "playbackSpeed" to "float", "channelDirection" to "string", "seekPreviewEnabled" to "boolean",
            "danmakuEnabled" to "boolean", "danmakuOpacity" to "float", "danmakuArea" to "float", "danmakuOffsetMs" to "long",
            "danmakuFontScale" to "float", "danmakuSpeed" to "float", "danmakuDensity" to "float")
        private fun type(key: String): String? = types[key] ?: "string".takeIf {
            !key.contains("#viewer=") && listOf("favorites@", "history@", "searches@").any { prefix -> key.startsWith(prefix) && key.length > prefix.length }
        }
        private fun pack(value: Any) = JSONObject().put("type", when (value) {
            is Boolean -> "boolean"; is Int -> "int"; is Long -> "long"; is Float -> "float"; is String -> "string"
            else -> error("不支持的设置类型")
        }).put("value", value)
        private fun checkedJson(text: String): String {
            JsonReader(StringReader(text)).use { reader ->
                var depth = 0
                var tokens = 0
                while (reader.peek() != JsonToken.END_DOCUMENT) {
                    require(++tokens <= 200_000) { "同步数据结构过大" }
                    when (reader.peek()) {
                        JsonToken.BEGIN_ARRAY -> { require(++depth <= 32) { "同步数据嵌套过深" }; reader.beginArray() }
                        JsonToken.BEGIN_OBJECT -> { require(++depth <= 32) { "同步数据嵌套过深" }; reader.beginObject() }
                        JsonToken.END_ARRAY -> { reader.endArray(); depth-- }
                        JsonToken.END_OBJECT -> { reader.endObject(); depth-- }
                        JsonToken.NAME -> require(reader.nextName().length <= 2048)
                        JsonToken.STRING -> require(reader.nextString().length <= 1024 * 1024)
                        else -> reader.skipValue()
                    }
                }
                require(depth == 0)
            }
            return text
        }
        fun validate(bytes: ByteArray): JSONObject {
            require(bytes.size in 1..MAX_BYTES) { "同步数据为空或超过 4 MB" }
            val root = JSONObject(checkedJson(bytes.toString(Charsets.UTF_8)))
            require(root.getString("app") == "com.watchtv" && root.getInt("version") == 1) { "不支持的同步数据版本" }
            val app = root.getJSONObject("settings")
            require(app.length() <= 500) { "设置项过多" }
            app.keys().forEach { key ->
                require(key.length <= 2048 && type(key) != null) { "同步数据包含不允许的设置项" }
                val entry = app.getJSONObject(key)
                require(entry.getString("type") == type(key)) { "设置类型不匹配" }
                val value = entry.get("value")
                when (type(key)) {
                    "string" -> require(value is String && value.length <= 1024 * 1024)
                    "boolean" -> require(value is Boolean)
                    "int" -> require(value is Number && value.toLong() in Int.MIN_VALUE..Int.MAX_VALUE && value.toDouble() == value.toLong().toDouble())
                    "long" -> require(value is Number && value.toDouble().isFinite() && value.toDouble() == value.toLong().toDouble())
                    "float" -> require(value is Number && value.toDouble().isFinite() && value.toDouble() in 0.0..3.0)
                }
                if (key.startsWith("favorites@")) {
                    val items = JSONArray(checkedJson(value as String))
                    require(items.length() <= 300 && EcoParser.movies(items).size == items.length()) { "收藏数据无效" }
                }
                if (key.startsWith("history@")) {
                    val items = JSONArray(checkedJson(value as String))
                    require(items.length() <= 30 && EcoParser.objects(items).size == items.length() &&
                        EcoParser.objects(items).all { RecordCodec.decodeRecord(it) != null }) { "观看记录无效" }
                }
                if (key.startsWith("searches@")) {
                    val items = JSONArray(checkedJson(value as String))
                    require(items.length() <= 20 && (0 until items.length()).all { items.get(it) is String }) { "搜索历史无效" }
                }
            }
            fun string(key: String) = app.optJSONObject(key)?.getString("value").orEmpty()
            if (string("server").isNotBlank()) require(ServerConfig.parse(string("server")).origin == string("server")) { "软件源地址无效" }
            app.optJSONObject("protocol")?.let { require(it.getInt("value") in 2..3) }
            if (string("servers").isNotBlank()) {
                val servers = JSONArray(checkedJson(string("servers")))
                require(servers.length() <= 10)
                EcoParser.objects(servers).forEach { ServerConfig.parse(it.getString("origin"), it.optString("key")) }
                require(EcoParser.objects(servers).size == servers.length())
            }
            if (string("audioDecoderMode").isNotBlank()) require(AudioDecoderMode.entries.any { it.name == string("audioDecoderMode") })
            if (string("videoDecoderMode").isNotBlank()) require(VideoDecoderMode.entries.any { it.name == string("videoDecoderMode") })
            if (string("videoFit").isNotBlank()) require(VideoFit.entries.any { it.name == string("videoFit") })
            if (string("channelDirection").isNotBlank()) require(ChannelDirection.entries.any { it.name == string("channelDirection") })
            app.optJSONObject("seekSeconds")?.let { require(it.getInt("value") in playerSeekOptions) }
            app.optJSONObject("playbackSpeed")?.let { require(it.getDouble("value").toFloat() in playerSpeedOptions) }
            if (string("playerClockMode").isNotBlank()) require(PlayerClockMode.entries.any { it.name == string("playerClockMode") })
            val live = root.getJSONArray("liveSources")
            require(live.length() <= 100 && EcoParser.objects(live).size == live.length()) { "直播订阅数据无效" }
            EcoParser.objects(live).forEach {
                require(it.getString("id").length in 1..256 && it.getString("name").length <= 256)
                require(it.getString("url").toHttpUrlOrNull() != null) { "直播订阅地址无效" }
                require(it.get("enabled") is Boolean)
            }
            return root
        }
        fun summary(bytes: ByteArray): TransferSummary {
            val root = validate(bytes)
            val app = root.getJSONObject("settings")
            fun count(prefix: String) = app.keys().asSequence().filter { it.startsWith(prefix) }
                .sumOf { JSONArray(app.getJSONObject(it).getString("value")).length() }
            val servers = app.optJSONObject("servers")?.let { EcoParser.objects(JSONArray(it.getString("value"))).map { source -> source.getString("origin") } }.orEmpty()
            val current = app.optJSONObject("server")?.getString("value").orEmpty()
            return TransferSummary((servers + listOf(current).filter(String::isNotBlank)).distinct().size, root.getJSONArray("liveSources").length(), count("favorites@"), count("history@"),
                count("searches@"), app.keys().asSequence().count { types.containsKey(it) })
        }
    }
    private val app = context.getSharedPreferences("watchtv", Context.MODE_PRIVATE)
    private val live = context.getSharedPreferences("watchtv-live", Context.MODE_PRIVATE)
    private val local = LocalStore(context)
    fun export(): ByteArray {
        val settings = JSONObject()
        app.all.filterKeys { type(it) != null }.forEach { (key, value) -> if (value != null) settings.put(key, pack(value)) }
        val playback = local.playerPreferences
        val preset = playback.danmaku
        mapOf("autoNext" to local.autoNext, "detailAutoPlay" to local.detailAutoPlay, "autoPreferLine" to local.autoPreferLine,
            "autoLoad" to local.autoLoad, "audioDecoderMode" to local.audioDecoderMode.name, "liveAutoSwitch" to local.liveAutoSwitch, "startInLive" to local.startInLive,
            "videoDecoderMode" to playback.videoDecoder.name, "videoFit" to playback.videoFit.name, "seekSeconds" to playback.seekSeconds,
            "playbackSpeed" to playback.speed, "channelDirection" to playback.channelDirection.name, "seekPreviewEnabled" to playback.seekPreviewEnabled,
            "playerClockMode" to local.playerClockMode.name, "danmakuEnabled" to preset.enabled, "danmakuOpacity" to preset.opacity,
            "danmakuArea" to preset.area, "danmakuOffsetMs" to preset.offsetMs, "danmakuFontScale" to preset.fontScale,
            "danmakuSpeed" to preset.speed, "danmakuDensity" to preset.density).forEach { (key, value) -> settings.put(key, pack(value)) }
        return JSONObject().put("app", "com.watchtv").put("version", 1).put("settings", settings)
            .put("liveSources", singleLiveSource(JSONArray(live.getString("sources", "[]")))).toString().toByteArray(Charsets.UTF_8)
            .also { validate(it) }
    }
    @Synchronized fun import(bytes: ByteArray, sections: Set<SyncSection> = SyncSection.entries.toSet()) {
        require(sections.isNotEmpty())
        val root = validate(bytes)
        val beforeApp = app.all.toMap()
        val beforeLive = live.all.toMap()
        val editor = app.edit()
        if (SyncSection.FILM in sections) editor.remove("activeViewer")
        beforeApp.keys.filter { type(it) != null && syncSection(it) in sections }.forEach(editor::remove)
        val settings = root.getJSONObject("settings")
        settings.keys().asSequence().filter { syncSection(it) in sections }.forEach { key ->
            val entry = settings.getJSONObject(key)
            when (entry.getString("type")) {
                "string" -> editor.putString(key, entry.getString("value"))
                "boolean" -> editor.putBoolean(key, entry.getBoolean("value"))
                "int" -> editor.putInt(key, entry.getInt("value"))
                "long" -> editor.putLong(key, entry.getLong("value"))
                "float" -> editor.putFloat(key, entry.getDouble("value").toFloat())
            }
        }
        val importedLive = singleLiveSource(root.getJSONArray("liveSources"))
        if (!editor.commit() || (SyncSection.LIVE in sections && !live.edit().clear().putString("sources", importedLive.toString()).commit())) {
            restore(app, beforeApp); restore(live, beforeLive)
            error("保存同步数据失败，原设置已尝试恢复")
        }
    }
    private fun restore(prefs: SharedPreferences, values: Map<String, *>) {
        val editor = prefs.edit().clear()
        values.forEach { (key, value) -> when (value) {
            is String -> editor.putString(key, value); is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value); is Long -> editor.putLong(key, value); is Float -> editor.putFloat(key, value)
        } }
        editor.commit()
    }
}