package com.watchtv.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DataTest {
    @Test fun subscriptionAddressSeparatesKeyAndPreservesReverseProxyPath() {
        val config = ServerConfig.parse("https://media.example/site/api/provide/app?key=a%2Bb#fragment")
        assertEquals("https://media.example/site", config.origin)
        assertEquals("a+b", config.key)
        assertEquals("https://media.example/site/api/films/search?keyword=%E4%B8%AD%E6%96%87%20%26%20test",
            config.endpoint("films/search", mapOf("keyword" to "中文 & test")).toString())
        assertFalse(config.scope.contains(config.key))
    }
    @Test fun rootAndApiSuffixNormalizeToSameScope() {
        assertEquals(ServerConfig.parse("media.example/").scope, ServerConfig.parse("https://media.example/api/").scope)
        assertEquals("override", ServerConfig.parse("http://localhost:8080/api?key=old", "override").key)
        assertNotEquals(ServerConfig.parse("https://media.example/a").scope, ServerConfig.parse("https://media.example/b").scope)
    }
    @Test fun invalidAndCredentialAddressesAreRejected() {
        listOf("", "ftp://media.example", "https://user:password@media.example").forEach {
            assertThrows(IllegalArgumentException::class.java) { ServerConfig.parse(it) }
        }
    }
    @Test fun homeUsesFilmMidRatherThanBannerIdAndIgnoresInvalidCards() {
        val home = EcoParser.home(JSONObject("""{"banners":[{"id":91,"mid":"42","name":"推荐"},{"id":92,"mid":0}],"content":[{"nav":{"name":"电影"},"movies":[{"id":"42","name":"推荐","year":2026},{"name":"缺少ID"}],"hot":[{"id":42,"name":"推荐"}]}]}"""))
        assertEquals("42", home.banners.single().id)
        assertEquals("2026", home.shelves.single().movies.single().year)
    }
    @Test fun managedHomePreservesMixedOrderAndDoesNotAppendLegacyCategoriesAgain() {
        val home = EcoParser.home(JSONObject("""{
            "recommends":[
                {"id":"r1","kind":"recommend","title":"编辑精选","items":[{"id":1,"name":"一"}]},
                {"id":"c2","kind":"category","title":"电影推荐楼层","nav":{"id":2,"name":"电影","show":true},"items":[{"id":2,"name":"二"}]},
                {"id":"hidden","kind":"category","title":"隐藏分类","nav":{"id":3,"name":"隐藏","show":false},"items":[{"id":3,"name":"三"}]},
                {"id":"r2","kind":"recommend","title":"编辑精选","items":[{"id":4,"name":"四"}]}],
            "content":[{"nav":{"id":2,"name":"不应重复"},"movies":[{"id":5,"name":"五"}]}]}
        """))
        assertEquals(listOf("编辑精选", "电影推荐楼层", "编辑精选"), home.shelves.map { it.title })
        assertEquals(3, home.shelves.map { it.key }.distinct().size)
        assertEquals(listOf(Category("2", "电影")), home.navigation)
        assertFalse(home.shelves.first().isCategory)
        assertTrue(home.shelves[1].isCategory)
    }
    @Test fun oldRecommendsWithoutCategoriesAppendLegacyContentAndUseHotOnlyAsFallback() {
        val home = EcoParser.home(JSONObject("""{"recommends":[{"id":"r","title":"精选","items":[{"id":1,"name":"一"}],"hot":[{"id":9,"name":"不应混入"}]}],
            "content":[{"nav":{"id":2,"name":"电影"},"movies":[],"hot":[{"id":3,"name":"热门"}]}]}"""))
        assertEquals(listOf("1", "3"), home.shelves.flatMap { it.movies }.map { it.id })
        assertEquals(listOf(Category("2", "电影")), home.navigation)
    }
    @Test fun emptyManagedCategoryRemainsNavigableWithoutInventingPreviewMovies() {
        val home = EcoParser.home(JSONObject("""{"recommends":[{"id":"c","kind":"category","title":"动漫楼层","nav":{"id":4,"name":"动漫"},"items":[]}]}"""))
        assertTrue(home.shelves.isEmpty())
        assertEquals(listOf(Category("4", "动漫")), home.navigation)
    }
    @Test fun playParsesDescriptorAndFallsBackToSelectedEpisodeLink() {
        val info = EcoParser.play(JSONObject("""{"detail":{"id":42,"name":"影片","descriptor":{"content":"<p>故事&nbsp;内容</p>","year":2026},"list":[{"id":"a","name":"线路A","linkList":[{"episode":"第一集","link":"/one.m3u8"},{"episode":"空集","link":""}]}]},"currentPlayFrom":"a","currentEpisode":"0"}"""))
        assertEquals("/one.m3u8", info.url)
        assertEquals("故事 内容", info.movie.description)
        assertEquals(1, info.lines.single().episodes.size)
    }
    @Test fun missingPlayDetailDoesNotCreateFakeMedia() {
        assertThrows(IllegalStateException::class.java) { EcoParser.play(JSONObject()) }
    }
    @Test fun cardCountsUseCatalogDataRatherThanEpisodeNames() {
        val variety = EcoParser.movie(JSONObject("""{"id":1,"descriptor":{"cName":"综艺","episodeCount":"18","remarks":"20261031期"}}"""))
        assertEquals("共18集", variety.cardBadge)
        assertEquals("", variety.copy(episodeCount = null).cardBadge)
        assertEquals("1080P", variety.copy(category = "电影", remarks = "1080P").cardBadge)
        assertEquals(variety, RecordCodec.decodeRecord(RecordCodec.encodeRecord(WatchRecord(variety, "a", 0, 0, 0)))?.movie)
        assertEquals("更新至20集", Movie("2", "两京十五日", category = "国产剧", remarks = "更新至20集").cardBadge)
        assertEquals("共12集", variety.copy(episodeCount = null, remarks = "全12期").cardBadge)
        assertEquals("", variety.copy(episodeCount = null, remarks = "20261031期").cardBadge)
        val finished = EcoParser.movie(JSONObject("""{"id":2,"descriptor":{"cName":"国产剧","episodeCount":40,"remarks":"更新至20集","vod_isend":1}}"""))
        assertEquals("共40集", finished.cardBadge)
        assertEquals("更新至20集", finished.copy(completed = false).cardBadge)
        assertEquals("共12集", finished.copy(completed = null, episodeCount = null, remarks = "12集全").cardBadge)
        assertEquals("已完结", finished.copy(completed = null, episodeCount = null, remarks = "已完结").cardBadge)
        assertEquals("共30集", finished.copy(completed = null, episodeCount = null, remarks = "更新至30集 (完结)").cardBadge)
        assertEquals(finished, EcoParser.movie(RecordCodec.encodeMovie(finished)))
        assertNull(EcoParser.movie(JSONObject("""{"id":3,"state":"正片"}""")).completed)
    }
    @Test fun parsePageSupportsNumericStringsAndMixedFilterNames() {
        val page = EcoParser.page(JSONObject("""{"list":[{"id":1,"name":"影片"}],"page":{"current":"2","pageCount":"3"},"search":{"tags":{"Year":[{"Name":"2026","Value":"2026"}],"area":[{"n":"中国","v":"中国"}]}}}"""))
        assertEquals(2, page.current)
        assertEquals(3, page.pageCount)
        assertEquals("中国", page.filters["area"]!!.single().value)
    }
    @Test fun resumeRestartsNearEndAndIgnoresNegativeProgress() {
        val record = WatchRecord(Movie("1", "影片"), "a", 2, 20_000, 100_000)
        assertEquals(20_000L, PlaybackPolicy.resumePosition(record))
        assertEquals(0L, PlaybackPolicy.resumePosition(record.copy(positionMs = 86_000)))
        assertEquals(0L, PlaybackPolicy.resumePosition(record.copy(positionMs = -1)))
        assertEquals(0L, PlaybackPolicy.resumePosition(null))
    }
    @Test fun historyRoundTripPreservesLineEpisodeAndMovieMetadata() {
        val record = WatchRecord(Movie("42", "影片", year = "2026", description = "剧情"), "line-a", 4, 30_000, 90_000, 1)
        assertEquals(record, RecordCodec.decodeRecord(RecordCodec.encodeRecord(record)))
        val history = (1..205).map { record.copy(movie = Movie("$it", "影片$it")) }
        val merged = RecordCodec.mergeHistory(history, record)
        assertEquals(30, merged.size)
        assertEquals(record, merged.first())
        assertEquals(1, merged.count { it.movie.id == "42" })
    }
    @Test fun homeCacheRoundTripKeepsCarouselAndShelfOrderAndEpisodeMetadata() {
        val movie = Movie("cached", "综艺", category = "综艺", episodeCount = 12, completed = false)
        val home = Home(listOf(movie), listOf(Shelf("推荐", listOf(movie), id = "r", kind = "recommend"),
            Shelf("综艺", listOf(movie), "3", "c", "category", "综艺")), listOf(Category("3", "综艺")))
        assertEquals(home, RecordCodec.decodeHome(RecordCodec.encodeHome(home)))
        assertTrue(runCatching { RecordCodec.decodeHome(JSONObject("""{"version":99}""")) }.isFailure)
    }
}
