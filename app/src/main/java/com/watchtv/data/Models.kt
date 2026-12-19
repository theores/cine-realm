package com.watchtv.data

import androidx.compose.runtime.Immutable

@Immutable
data class Movie(
    val id: String,
    val name: String,
    val picture: String = "",
    val backdrop: String = "",
    val remarks: String = "",
    val year: String = "",
    val category: String = "",
    val area: String = "",
    val description: String = "",
    val actor: String = "",
    val director: String = "",
    val score: String = "",
    val subTitle: String = "",
    val episodeCount: Int? = null,
    val completed: Boolean? = null,
) {
    val updateLabel: String get() = episodeUpdateLabel(remarks)
    val cardBadge: String get() {
        if (category.contains("电影")) return updateLabel
        val episodic = listOf("剧", "综艺", "动漫", "动画", "纪录片").any(category::contains)
        val finished = completed ?: completionFromRemark(remarks)
        val available = episodeCountFromRemark(remarks)
        val count = if (finished == false) available ?: episodeCount else episodeCount ?: available
        if (count != null && (count > 1 || episodic)) return if (finished == false) "更新至${count}集" else "共${count}集"
        if (finished == true) return "已完结"
        return if (episodic || (count == null && updateLabel.startsWith("更新至"))) "" else updateLabel
    }
}

@Immutable
data class Category(val id: String, val name: String)
@Immutable
data class Shelf(val title: String, val movies: List<Movie>, val categoryId: String = "", val id: String = "", val kind: String = "category", val categoryName: String = "") {
    val isCategory: Boolean get() = kind == "category" && categoryId.isNotBlank() && categoryId != "0"
    val key: String get() = if (id.isNotBlank()) "$kind:$id" else "$kind:$categoryId:$title"
}
@Immutable
data class Home(val banners: List<Movie> = emptyList(), val shelves: List<Shelf> = emptyList(), val navigation: List<Category> = emptyList())
data class SearchSource(val id: String, val name: String)
data class MoviePage(
    val movies: List<Movie> = emptyList(),
    val current: Int = 1,
    val pageCount: Int = 1,
    val sources: List<SearchSource> = emptyList(),
    val filters: Map<String, List<FilterOption>> = emptyMap(),
    val total: Int = 0,
)
data class FilterOption(val name: String, val value: String)
data class Episode(val name: String, val url: String)
data class PlayLine(val id: String, val name: String, val episodes: List<Episode>)
data class PlayInfo(
    val movie: Movie,
    val lines: List<PlayLine>,
    val lineId: String,
    val episode: Int,
    val url: String,
) {
    val isLive: Boolean get() = movie.id.startsWith("live:")
}
enum class PlayerClockMode(val label: String, val description: String) {
    CONTROLS("仅随控件显示", "隐藏控件时一并隐藏"),
    HOURLY("整点提醒 10 秒", "隐藏控件时仅在整点短暂显示"),
    ALWAYS("始终显示", "隐藏控件后仍在右上角显示")
}

fun playerClockVisible(mode: PlayerClockMode, controlsVisible: Boolean, nowMs: Long): Boolean {
    if (controlsVisible || mode == PlayerClockMode.ALWAYS) return true
    if (mode != PlayerClockMode.HOURLY) return false
    val local = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
    return local.get(java.util.Calendar.MINUTE) == 0 && local.get(java.util.Calendar.SECOND) < 10
}

data class WatchRecord(
    val movie: Movie,
    val lineId: String,
    val episode: Int,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class PlaybackSnapshot(val positionMs: Long, val playWhenReady: Boolean, val speed: Float = 1f,
    val ratio: Int = 0, val volume: Float = 1f, val muted: Boolean = false,
    val danmakuEnabled: Boolean = true, val danmakuOpacity: Float = .8f, val danmakuArea: Float = .5f, val danmakuOffsetMs: Long = 0,
    val danmakuFontScale: Float = 1f, val danmakuSpeed: Float = 1f, val danmakuDensity: Float = .35f)
data class DanmakuPreset(val enabled: Boolean = true, val opacity: Float = .8f, val area: Float = .5f, val offsetMs: Long = 0,
    val fontScale: Float = 1f, val speed: Float = 1f, val density: Float = .35f)
data class DanmakuComment(val timeMs: Long, val text: String, val color: Long = 0xFFFFFFFF, val mode: Int = 0, val highlighted: Boolean = false)

fun stablePlayLines(previous: List<PlayLine>, incoming: List<PlayLine>): List<PlayLine> {
    val byId = incoming.associateBy { it.id }
    return previous.mapNotNull { byId[it.id] } + incoming.filter { next -> previous.none { it.id == next.id } }
}

object PlaybackPolicy {
    fun selectionPosition(previousEpisode: Int, nextEpisode: Int, currentPositionMs: Long, record: WatchRecord?): Long =
        if (previousEpisode == nextEpisode) currentPositionMs.coerceAtLeast(0) else resumePosition(record)
    fun gestureSeek(positionMs: Long, durationMs: Long, fraction: Float): Long {
        if (durationMs <= 0) return positionMs.coerceAtLeast(0)
        val range = (durationMs * .35).coerceAtLeast(180_000.0).coerceAtMost(minOf(durationMs, 720_000).toDouble())
        return (positionMs + fraction * range).toLong().coerceIn(0, durationMs)
    }
    fun resumePosition(record: WatchRecord?): Long {
        if (record == null || record.positionMs < 0) return 0
        return if (record.durationMs > 0 && record.durationMs - record.positionMs <= 15_000) 0 else record.positionMs
    }
}
