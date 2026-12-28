package com.watchtv.data

import org.json.JSONArray
import org.json.JSONObject

object EcoParser {
    private val htmlTag = Regex("<[^>]+>")
    fun text(o: JSONObject, key: String, fallback: String = ""): String =
        if (o.isNull(key)) fallback else o.optString(key).trim().ifEmpty { fallback }

    fun boolean(o: JSONObject, key: String, fallback: Boolean = true): Boolean = when (val value = o.opt(key)) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> when (value.lowercase()) { "true", "1" -> true; "false", "0" -> false; else -> fallback }
        else -> fallback
    }

    fun objects(array: JSONArray?): List<JSONObject> =
        (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it) }

    fun movie(o: JSONObject): Movie {
        val d = o.optJSONObject("descriptor") ?: JSONObject()
        fun value(key: String) = text(d, key, text(o, key))
        return Movie(
            id = text(o, "id"), name = text(o, "name", "未命名影片"),
            picture = text(o, "picture", text(o, "poster", text(o, "pictureSlide"))),
            backdrop = text(o, "pictureSlide", text(o, "picture", text(o, "poster"))),
            remarks = value("remarks").ifEmpty { value("remark") }, year = value("year"),
            category = value("cName"), area = value("area"),
            description = value("content").ifEmpty { value("blurb") }
                .replace(htmlTag, "").replace("&nbsp;", " "),
            actor = value("actor"), director = value("director"), subTitle = value("subTitle"),
            completed = sequenceOf("completed", "isCompleted", "isEnd", "vod_isend").mapNotNull { key ->
                when (value(key).lowercase()) { "true", "1" -> true; "false", "0" -> false; else -> null }
            }.firstOrNull() ?: completionFromRemark(value("state")),
            episodeCount = sequenceOf("episodeCount", "episodeTotal", "totalEpisodes", "vod_total")
                .mapNotNull { value(it).toIntOrNull()?.takeIf { count -> count > 0 } }.firstOrNull()
                ?: objects(o.optJSONArray("list")).map { line -> objects(line.optJSONArray("linkList")).count { text(it, "link").isNotBlank() } }
                    .maxOrNull()?.takeIf { it > 0 },
            score = sequenceOf(d, o).flatMap { source -> sequenceOf("dbScore", "score", "doubanScore", "douban_score", "vod_douban_score", "vod_score").map { text(source, it) } }
                .firstOrNull { score -> score.toDoubleOrNull()?.let { it > 0 && it <= 10 } == true }.orEmpty(),
        )
    }

    fun movies(array: JSONArray?) = objects(array).map(::movie).filter { it.id.isNotBlank() && it.id != "0" }

    fun home(o: JSONObject): Home {
        val sections = mutableListOf<Pair<Shelf, Boolean>>()
        var managedCategories = false
        objects(o.optJSONArray("recommends")).forEachIndexed { index, section ->
            val nav = section.optJSONObject("nav") ?: JSONObject()
            val category = text(nav, "id").takeUnless { it == "0" }.orEmpty()
            val kind = text(section, "kind").ifBlank { if (category.isNotBlank()) "category" else "recommend" }
            if (kind == "category") managedCategories = true
            val items = movies(section.optJSONArray("items")).ifEmpty { movies(section.optJSONArray("hot")) }.distinctBy(Movie::id)
            sections += Shelf(text(section, "title", text(nav, "name", "精选推荐")), items,
                categoryId = if (kind == "category") category else "", id = text(section, "id", "$kind:$index"), kind = kind, categoryName = text(nav, "name")) to
                (kind != "category" || boolean(nav, "show"))
        }
        if (!managedCategories) objects(o.optJSONArray("content")).forEachIndexed { index, section ->
            val nav = section.optJSONObject("nav") ?: JSONObject()
            sections += Shelf(text(nav, "name", "精选推荐"),
                movies(section.optJSONArray("movies")).ifEmpty { movies(section.optJSONArray("hot")) }.distinctBy(Movie::id),
                categoryId = text(nav, "id").takeUnless { it == "0" }.orEmpty(), id = "legacy:$index") to boolean(nav, "show")
        }
        val visible = sections.filter { it.second }.map { it.first }
        return Home(
            banners = objects(o.optJSONArray("banners")).mapNotNull {
                text(it, "mid").takeUnless { id -> id == "0" || id.isEmpty() }?.let { id -> movie(it).copy(id = id) }
            },
            shelves = visible.filter { it.movies.isNotEmpty() }.distinctBy { it.key },
            navigation = visible.filter { it.isCategory }.map { Category(it.categoryId, it.categoryName.ifBlank { it.title }) }.distinctBy { it.id },
        )
    }

    fun categories(array: JSONArray?): List<Category> = objects(array).filter { boolean(it, "show") }
        .map { Category(text(it, "id"), text(it, "name")) }.filter { it.id.isNotEmpty() }

    fun page(o: JSONObject): MoviePage {
        val page = o.optJSONObject("page") ?: JSONObject()
        val tags = o.optJSONObject("search")?.optJSONObject("tags")
        val filters = linkedMapOf<String, List<FilterOption>>()
        tags?.keys()?.forEach { key ->
            filters[key] = objects(tags.optJSONArray(key)).map {
                FilterOption(text(it, "Name", text(it, "name", text(it, "n"))),
                    text(it, "Value", text(it, "value", text(it, "v"))))
            }
        }
        return MoviePage(
            movies = movies(o.optJSONArray("list")), current = page.optInt("current", 1),
            pageCount = page.optInt("pageCount", 1),
            sources = objects(o.optJSONArray("sources")).map {
                SearchSource(text(it, "id", text(it, "source")), text(it, "name"))
            }, filters = filters, total = page.optInt("total", 0),
        )
    }

    fun danmaku(data: JSONArray): List<DanmakuComment> = objects(data).take(20_000).mapNotNull { row ->
        val content = text(row, "text").trim().take(200)
        val seconds = row.optString("time").toDoubleOrNull()
        if (content.isEmpty() || seconds == null || !seconds.isFinite() || seconds < 0 || seconds > 86_400) return@mapNotNull null
        val raw = row.optString("color", "#FFFFFF")
        val rgb = runCatching { if (raw.startsWith('#')) raw.drop(1).toLong(16) else raw.toLong() }.getOrDefault(0xFFFFFF)
        val mode = when (row.optInt("mode")) { 1, 5 -> 1; 2, 4 -> 2; else -> 0 }
        DanmakuComment((seconds * 1000).toLong(), content, 0xFF000000 or (rgb and 0xFFFFFF), mode, boolean(row, "border") || boolean(row, "highlight"))
    }.sortedBy { it.timeMs }

    fun play(o: JSONObject, requestedLine: String = "", requestedEpisode: Int = 0): PlayInfo {
        val detail = o.optJSONObject("detail") ?: error("播放响应缺少影片详情")
        val lines = objects(detail.optJSONArray("list")).map {
            PlayLine(text(it, "id"), text(it, "name", "默认线路"),
                objects(it.optJSONArray("linkList")).map { link ->
                    Episode(text(link, "episode", "正片"), text(link, "link"))
                }.filter { ep -> ep.url.isNotBlank() })
        }.filter { it.episodes.isNotEmpty() }
        val line = text(o, "currentPlayFrom", requestedLine.takeIf { id -> lines.any { it.id == id } } ?: lines.firstOrNull()?.id.orEmpty())
        val episodes = lines.find { it.id == line }?.episodes.orEmpty()
        val current = o.optJSONObject("current") ?: JSONObject()
        val currentUrl = text(current, "link")
        val matched = episodes.indices.singleOrNull { currentUrl.isNotBlank() && episodes[it].url == currentUrl }
        val episode = matched ?: (o.optInt("currentEpisode", requestedEpisode).takeIf { it in episodes.indices }
            ?: requestedEpisode.takeIf { it in episodes.indices } ?: 0)
        val url = currentUrl.ifEmpty { episodes.getOrNull(episode)?.url.orEmpty() }
        return PlayInfo(movie(detail), lines, line, episode, url)
    }
}
