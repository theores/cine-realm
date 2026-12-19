package com.watchtv.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class LiveSourceParserTest {
    @Test fun fullscreenChannelStepsCrossGroupsAndWrapEntireCatalog() {
        val channels = listOf(LiveChannel("a", "甲", "组一", "", listOf("file:///a")),
            LiveChannel("b", "乙", "组二", "", listOf("file:///b")), LiveChannel("c", "丙", "组一", "", listOf("file:///c")))
        assertEquals("c", LiveChannelNavigation.adjacent(channels, channels[0].playInfo(), 1)?.id)
        assertEquals("b", LiveChannelNavigation.adjacent(channels, channels[2].playInfo(), 1)?.id)
        assertEquals("b", LiveChannelNavigation.adjacent(channels, channels[0].playInfo(), -1)?.id)
        assertEquals("a", LiveChannelNavigation.adjacent(channels, channels[1].playInfo(), 1)?.id)
        assertNull(LiveChannelNavigation.adjacent(emptyList(), channels[0].playInfo(), 1))
    }
    @Test fun m3uPreservesGroupsRelativeUrlsAndMergesAlternateLines() {
        val channels = LiveSourceParser.parse("""
            #EXTM3U
            #EXTINF:-1 group-title="央视" tvg-logo="/logo.png",综合
            first/live.m3u8
            #EXTINF:-1 group-title="央视",综合
            https://media.example/backup.m3u8
            #EXTINF:-1 group-title="卫视",卫视一
            /other.m3u8
        """.trimIndent(), "https://source.example/catalog/list.m3u")
        assertEquals(2, channels.size)
        assertEquals(listOf("https://source.example/catalog/first/live.m3u8", "https://media.example/backup.m3u8"), channels.first().urls)
        assertEquals("https://source.example/logo.png", channels.first().logo)
        assertEquals("央视", channels.first().group)
        assertEquals(2, channels.first().playInfo().lines.size)
    }
    @Test fun metadataKeepsEpgIdsAndAllLogoAlternatives() {
        val result = LiveSourceParser.parse("""
            #EXTM3U x-tvg-url="/epg/guide.gz,backup.xml"
            #EXTINF:-1 tvg-id="CCTV-2" tvg-name="财经" tvg-logo="/broken.png" group-title="央视",CCTV2
            /a.m3u8
            #EXTINF:-1 tvg-id='CCTV-2' tvg-logo='/working.png' group-title='央视',CCTV2
            /b.m3u8
        """.trimIndent(), "https://source.example/path/list.m3u").single()
        assertEquals("CCTV-2", result.tvgId)
        assertEquals("财经", result.tvgName)
        assertEquals(listOf("https://source.example/epg/guide.gz", "https://source.example/path/backup.xml"), result.epgUrls)
        assertEquals(listOf("https://source.example/broken.png", "https://source.example/working.png"), result.logoCandidates)
    }
    @Test fun refreshedCatalogStillAllowsSteppingFromOldChannelIdentity() {
        val first = LiveChannel("new-a", "频道甲", "新分组", "", listOf("https://example.test/a"))
        val second = LiveChannel("b", "频道乙", "新分组", "", listOf("https://example.test/b"))
        val old = first.copy(id = "old-a", group = "旧分组").playInfo()
        assertEquals("b", LiveChannelNavigation.adjacent(listOf(first, second), old, 1)?.id)
        val removed = old.copy(movie = Movie("live:removed", "已删除频道"), url = "https://example.test/removed")
        assertEquals("new-a", LiveChannelNavigation.adjacent(listOf(first, second), removed, 1)?.id)
    }
    @Test fun txtGroupsSupportMultipleUrlsWithoutTreatingFragmentAsSeparator() {
        val channels = LiveSourceParser.parse("央视,#genre#\n综合,http://media.example/a#https://media.example/b\n新闻,http://media.example/news#token", "https://source.example/list.txt")
        assertEquals(2, channels.size)
        assertEquals(2, channels[0].urls.size)
        assertEquals("http://media.example/news#token", channels[1].urls.single())
    }
    @Test fun invalidSchemesAndMediaManifestsAreNotImportedAsChannels() {
        assertTrue(runCatching { LiveSourceParser.parse("恶意,javascript:alert(1)", "https://source.example/list") }.isFailure)
        assertTrue(runCatching { LiveSourceParser.parse("#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\na.ts", "https://source.example/live.m3u8") }.isFailure)
    }
    @Test fun subscriptionRequestHasNoMovieCredentialsAndEnforcesSizeLimit() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("分组,#genre#\n频道,http://media.example/live"))
            server.start()
            assertEquals(1, LiveSourceRepository().fetch(server.url("/live.txt").toString()).size)
            val request = server.takeRequest()
            assertNull(request.getHeader("X-Provide-Key"))
            assertNull(request.getHeader("Authorization"))
            server.enqueue(MockResponse().setBody("x".repeat(128)))
            assertTrue(runCatching { LiveSourceRepository(maxBytes = 64).fetch(server.url("/large").toString()) }.isFailure)
        }
    }
    @Test fun switchingLinesKeepsOriginalOrderAndUpdatedEpisodes() {
        val old = listOf(PlayLine("a", "线路一", listOf(Episode("01", "old"))), PlayLine("b", "线路二", emptyList()))
        val incoming = listOf(PlayLine("b", "线路二", listOf(Episode("01", "new"))), old[0], PlayLine("c", "新增", emptyList()))
        val merged = stablePlayLines(old, incoming)
        assertEquals(listOf("a", "b", "c"), merged.map { it.id })
        assertEquals("new", merged[1].episodes.single().url)
        assertEquals(listOf("b", "c"), stablePlayLines(old, listOf(incoming[0], incoming[2])).map { it.id })
    }
}
