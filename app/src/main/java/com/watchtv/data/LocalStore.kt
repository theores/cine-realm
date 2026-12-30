package com.watchtv.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object RecordCodec {
    fun encodeMovie(movie: Movie) = JSONObject().apply {
        put("id", movie.id); put("name", movie.name); put("picture", movie.picture)
        put("pictureSlide", movie.backdrop); put("remarks", movie.remarks); put("year", movie.year)
        put("cName", movie.category); put("area", movie.area); put("blurb", movie.description)
        put("actor", movie.actor); put("director", movie.director)
        put("score", movie.score); put("subTitle", movie.subTitle)
        movie.episodeCount?.let { put("episodeCount", it) }
        movie.completed?.let { put("completed", it) }
    }
    fun encodeRecord(record: WatchRecord) = JSONObject().apply {
        put("movie", encodeMovie(record.movie)); put("line", record.lineId); put("episode", record.episode)
        put("position", record.positionMs); put("duration", record.durationMs); put("updatedAt", record.updatedAt)
    }
    fun decodeRecord(json: JSONObject): WatchRecord? {
        val movie = json.optJSONObject("movie")?.let(EcoParser::movie) ?: return null
        if (movie.id.isBlank()) return null
        return WatchRecord(movie, json.optString("line"), json.optInt("episode").coerceAtLeast(0),
            json.optLong("position").coerceAtLeast(0), json.optLong("duration").coerceAtLeast(0), json.optLong("updatedAt"))
    }
    fun mergeHistory(records: List<WatchRecord>, next: WatchRecord): List<WatchRecord> =
        (listOf(next) + records.filter { it.movie.id != next.movie.id }).distinctBy { it.movie.id }.take(30)
    fun encodeHome(home: Home) = JSONObject().put("version", 1)
        .put("banners", JSONArray(home.banners.map(::encodeMovie)))
        .put("shelves", JSONArray(home.shelves.map { shelf -> JSONObject().put("title", shelf.title)
            .put("movies", JSONArray(shelf.movies.map(::encodeMovie))).put("categoryId", shelf.categoryId)
            .put("id", shelf.id).put("kind", shelf.kind).put("categoryName", shelf.categoryName) }))
        .put("navigation", JSONArray(home.navigation.map { JSONObject().put("id", it.id).put("name", it.name) }))
    fun decodeHome(json: JSONObject): Home {
        require(json.optInt("version") == 1)
        return Home(EcoParser.movies(json.optJSONArray("banners")), EcoParser.objects(json.optJSONArray("shelves")).map {
            Shelf(it.getString("title"), EcoParser.movies(it.optJSONArray("movies")), it.optString("categoryId"),
                it.optString("id"), it.optString("kind", "category"), it.optString("categoryName"))
        }, EcoParser.objects(json.optJSONArray("navigation")).map { Category(it.getString("id"), it.getString("name")) })
    }
}

class LocalStore(context: Context) {
    companion object {
        private const val HOME_CACHE_MAX_AGE = 7 * 24 * 3_600_000L
        private const val HOME_CACHE_MAX_BYTES = 2 * 1024 * 1024
        private const val HOME_CACHE_MAX_ENTRIES = 3
    }
    private val prefs = context.getSharedPreferences("watchtv", Context.MODE_PRIVATE)
    private data class HistoryEntry(val record: WatchRecord, val encoded: String)
    private data class HistoryCache(val key: String, val raw: String?, val entries: List<HistoryEntry>)
    private var historyCache: HistoryCache? = null
    val deviceId: String = prefs.getString("device", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("device", it).apply()
    }
    val config: ServerConfig? get() = prefs.getString("server", null)?.let { origin ->
        ServerConfig(origin, prefs.getString("key", "").orEmpty(), prefs.getInt("protocol", 3), prefs.getLong("activeViewer", 0))
    }
    var autoNext: Boolean
        get() = prefs.getBoolean("autoNext", true)
        set(value) { prefs.edit().putBoolean("autoNext", value).apply() }

    var detailAutoPlay: Boolean
        get() = prefs.getBoolean("detailAutoPlay", true)
        set(value) { prefs.edit().putBoolean("detailAutoPlay", value).apply() }
    var autoPreferLine: Boolean
        get() = prefs.getBoolean("autoPreferLine", true)
        set(value) { prefs.edit().putBoolean("autoPreferLine", value).apply() }
    var autoLoad: Boolean
        get() = prefs.getBoolean("autoLoad", true)
        set(value) { prefs.edit().putBoolean("autoLoad", value).apply() }
    var audioDecoderMode: AudioDecoderMode
        get() = AudioDecoderMode.fromStored(prefs.getString("audioDecoderMode", null))
        set(value) { prefs.edit().putString("audioDecoderMode", value.name).apply() }
    var interactionEffects: Boolean
        get() = prefs.getBoolean("interactionEffects", true)
        set(value) { prefs.edit().putBoolean("interactionEffects", value).apply() }

    var vodAutoSwitch: Boolean
        get() = prefs.getBoolean("vodAutoSwitch", false)
        set(value) { prefs.edit().putBoolean("vodAutoSwitch", value).apply() }
    var startInLive: Boolean
        get() = prefs.getBoolean("startInLive", false)
        set(value) { prefs.edit { putBoolean("startInLive", value) } }

    // Keep only the public channel identifier. URLs may contain expiring viewer tokens.
    fun lastLiveChannel(scope: String) = prefs.getString(key(scope, "lastLive"), null)
    fun rememberLiveChannel(scope: String, id: String) {
        if (id.isNotBlank() && id != lastLiveChannel(scope)) prefs.edit { putString(key(scope, "lastLive"), id) }
    }

    var liveAutoSwitch: Boolean
        get() = prefs.getBoolean("liveAutoSwitch", true)
        set(value) { prefs.edit().putBoolean("liveAutoSwitch", value).apply() }
    var playerClockMode: PlayerClockMode
        get() = prefs.getString("playerClockMode", null)?.let { value -> PlayerClockMode.entries.firstOrNull { it.name == value } }
            ?: when {
                !prefs.contains("showPlayerClock") -> PlayerClockMode.HOURLY
                prefs.getBoolean("showPlayerClock", false) -> PlayerClockMode.ALWAYS
                else -> PlayerClockMode.CONTROLS
            }
        set(value) { prefs.edit().putString("playerClockMode", value.name).apply() }

    var playerPreferences: PlayerPreferences
        get() = PlayerPreferences(
            VideoDecoderMode.fromStored(prefs.getString("videoDecoderMode", "AUTO")),
            VideoFit.entries.firstOrNull { it.name == prefs.getString("videoFit", null) } ?: VideoFit.FIT,
            prefs.getInt("seekSeconds", 10).takeIf { it in playerSeekOptions } ?: 10,
            prefs.getFloat("playbackSpeed", 1f).takeIf { it in playerSpeedOptions } ?: 1f,
            ChannelDirection.entries.firstOrNull { it.name == prefs.getString("channelDirection", null) } ?: ChannelDirection.DEFAULT,
            danmakuPreset,
            prefs.getBoolean("seekPreviewEnabled", false),
        )
        set(value) {
            prefs.edit().putString("videoDecoderMode", value.videoDecoder.name).putString("videoFit", value.videoFit.name)
                .putInt("seekSeconds", value.seekSeconds).putFloat("playbackSpeed", value.speed)
                .putString("channelDirection", value.channelDirection.name).putBoolean("seekPreviewEnabled", value.seekPreviewEnabled)
                .putDanmaku(value.danmaku).apply()
        }

    var danmakuPreset: DanmakuPreset
        get() = DanmakuPreset(prefs.getBoolean("danmakuEnabled", true), prefs.getFloat("danmakuOpacity", .8f),
            prefs.getFloat("danmakuArea", .5f), prefs.getLong("danmakuOffsetMs", 0), prefs.getFloat("danmakuFontScale", 1f),
            prefs.getFloat("danmakuSpeed", 1f), prefs.getFloat("danmakuDensity", .35f))
        set(value) { prefs.edit().putDanmaku(value).apply() }

    private fun android.content.SharedPreferences.Editor.putDanmaku(value: DanmakuPreset) =
        putBoolean("danmakuEnabled", value.enabled).putFloat("danmakuOpacity", value.opacity)
            .putFloat("danmakuArea", value.area).putLong("danmakuOffsetMs", value.offsetMs).putFloat("danmakuFontScale", value.fontScale)
            .putFloat("danmakuSpeed", value.speed).putFloat("danmakuDensity", value.density)

    val loginOrigin get() = prefs.getString("loginOrigin", null).orEmpty()
    fun rememberOrigin(origin: String) { prefs.edit().putString("loginOrigin", origin).apply() }
    fun saveAccount(config: ServerConfig) {
        prefs.edit().putString("loginOrigin", config.origin).putString("server", config.origin)
            .remove("key").putInt("protocol", config.protocol).putLong("activeViewer", config.viewerId).apply()
    }
    fun disconnect() { prefs.edit().remove("server").remove("key").remove("activeViewer").apply() }
    fun saveConfig(config: ServerConfig) {
        val history = (listOf(config) + servers().filter { it.origin != config.origin }).take(10)
        prefs.edit().putString("server", config.origin).putString("key", config.key).putInt("protocol", config.protocol).putLong("activeViewer", config.viewerId)
            .putString("servers", JSONArray(history.map { JSONObject().put("origin", it.origin).put("key", it.key).put("protocol", it.protocol) }).toString()).apply()
    }
    fun servers(): List<ServerConfig> = if (!prefs.contains("servers")) listOfNotNull(config) else EcoParser.objects(array("servers")).mapNotNull { item ->
        runCatching { ServerConfig.parse(item.getString("origin"), item.optString("key")).copy(protocol = item.optInt("protocol", 3)) }.getOrNull()
    }
    fun clearServers() { prefs.edit().putString("servers", "[]").apply() }
    private fun array(key: String): JSONArray = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrElse { JSONArray() }
    private fun key(scope: String, type: String) = "$type@$scope"
    fun cachedHome(scope: String, nowMs: Long = System.currentTimeMillis()): Home? {
        // Eviction runs on writes. Only parse the active account's home on startup.
        val cacheKey = key(scope, "home")
        return runCatching {
            val raw = prefs.getString(cacheKey, null) ?: return null
            val json = validHome(raw, nowMs) ?: error("Invalid cached home")
            RecordCodec.decodeHome(json)
        }.getOrElse { prefs.edit().remove(cacheKey).apply(); null }
    }
    fun saveHome(scope: String, home: Home, nowMs: Long = System.currentTimeMillis()) {
        val cacheKey = key(scope, "home")
        val value = RecordCodec.encodeHome(home).put("savedAt", nowMs).toString()
        if (value.toByteArray(Charsets.UTF_8).size <= HOME_CACHE_MAX_BYTES) prefs.edit().putString(cacheKey, value).apply()
        else prefs.edit().remove(cacheKey).apply()
        pruneHomeCache(nowMs)
    }
    private fun validHome(raw: String, nowMs: Long): JSONObject? {
        if (raw.toByteArray(Charsets.UTF_8).size > HOME_CACHE_MAX_BYTES) return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val savedAt = json.optLong("savedAt", -1)
        return json.takeIf { it.optInt("version") == 1 && savedAt >= 0 && nowMs - savedAt in 0..HOME_CACHE_MAX_AGE }
    }
    private fun pruneHomeCache(nowMs: Long) {
        val editor = prefs.edit()
        val retained = prefs.all.filterKeys { it.startsWith("home@") }.mapNotNull { (cacheKey, raw) ->
            val json = (raw as? String)?.let { validHome(it, nowMs) }
            if (json == null) {
                editor.remove(cacheKey)
                null
            } else cacheKey to json.getLong("savedAt")
        }.sortedByDescending { it.second }
        retained.drop(HOME_CACHE_MAX_ENTRIES).forEach { editor.remove(it.first) }
        editor.apply()
    }
    fun homeCacheSizeBytes(): Long = prefs.all.entries.sumOf { (key, value) ->
        if (key.startsWith("home@") && value is String) value.toByteArray(Charsets.UTF_8).size.toLong() else 0L
    }

    fun clearHomeCache() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith("home@") }.forEach { editor.remove(it) }
        editor.apply()
    }
    fun favorites(scope: String): List<Movie> = EcoParser.movies(array(key(scope, "favorites")))
    fun history(scope: String): List<WatchRecord> = synchronized(prefs) {
        historyEntries(key(scope, "history")).map { it.record }
    }

    private fun historyEntries(storageKey: String): List<HistoryEntry> {
        val raw = runCatching { prefs.getString(storageKey, null) }.getOrNull()
        historyCache?.let { if (it.key == storageKey && it.raw == raw) return it.entries }
        val records = EcoParser.objects(runCatching { JSONArray(raw ?: "[]") }.getOrElse { JSONArray() })
            .mapNotNull(RecordCodec::decodeRecord)
        val retained = records.distinctBy { it.movie.id }.take(30).map { record ->
            HistoryEntry(record, RecordCodec.encodeRecord(record).toString())
        }
        if (retained.size != records.size) writeHistory(storageKey, retained)
        else historyCache = HistoryCache(storageKey, raw, retained)
        return retained
    }

    private fun writeHistory(storageKey: String, entries: List<HistoryEntry>) {
        val raw = entries.joinToString(separator = ",", prefix = "[", postfix = "]") { it.encoded }
        prefs.edit().putString(storageKey, raw).apply()
        historyCache = HistoryCache(storageKey, raw, entries)
    }
    fun toggleFavorite(scope: String, movie: Movie) {
        val current = favorites(scope)
        val next = if (current.any { it.id == movie.id }) current.filter { it.id != movie.id } else (listOf(movie) + current).take(300)
        prefs.edit().putString(key(scope, "favorites"), JSONArray(next.map(RecordCodec::encodeMovie)).toString()).apply()
    }
    fun announcementAcknowledged(scope: String, announcement: SiteAnnouncement): Boolean =
        prefs.getBoolean(key(scope, "announcement_" + announcement.fingerprint), false)

    fun acknowledgeAnnouncement(scope: String, announcement: SiteAnnouncement) {
        prefs.edit().putBoolean(key(scope, "announcement_" + announcement.fingerprint), true).apply()
    }

    fun removeFavorite(scope: String, movieId: String): List<Movie> = synchronized(prefs) {
        val next = favorites(scope).filterNot { it.id == movieId }
        prefs.edit().putString(key(scope, "favorites"), JSONArray(next.map(RecordCodec::encodeMovie)).toString()).apply()
        next
    }
    fun saveProgress(scope: String, record: WatchRecord): List<WatchRecord> = synchronized(prefs) {
        val storageKey = key(scope, "history")
        val previous = historyEntries(storageKey)
        if (record.durationMs <= 0 || record.positionMs < 0) return@synchronized previous.map { it.record }
        val entry = HistoryEntry(record, RecordCodec.encodeRecord(record).toString())
        val next = (listOf(entry) + previous.filter { it.record.movie.id != record.movie.id }).take(30)
        writeHistory(storageKey, next)
        next.map { it.record }
    }
    fun clearHistory(scope: String) = synchronized(prefs) {
        val storageKey = key(scope, "history")
        prefs.edit().remove(storageKey).apply()
        if (historyCache?.key == storageKey) historyCache = null
    }
    fun removeHistory(scope: String, movieId: String) = synchronized(prefs) {
        val storageKey = key(scope, "history")
        writeHistory(storageKey, historyEntries(storageKey).filter { it.record.movie.id != movieId })
    }
    fun searchHistory(scope: String): List<String> {
        val a = array(key(scope, "searches"))
        return (0 until a.length()).map { a.optString(it) }.filter(String::isNotBlank)
    }
    fun rememberSearch(scope: String, keyword: String) {
        val next = (listOf(keyword) + searchHistory(scope).filter { it != keyword }).take(20)
        prefs.edit().putString(key(scope, "searches"), JSONArray(next).toString()).apply()
    }
    fun clearSearches(scope: String) { prefs.edit().remove(key(scope, "searches")).apply() }
}
