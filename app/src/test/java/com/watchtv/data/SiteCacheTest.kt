package com.watchtv.data

import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SiteCacheTest {
    @get:Rule val dir = TemporaryFolder()
    private fun site(host: String) = ViewerApi(ServerConfig("https://$host"), base = OkHttpClient())

    @Test fun channelCacheSurvivesRestartButNotExpirationOrSiteSwitch() {
        val site = site("a.example")
        val rows = listOf(LiveChannel("station", "新闻", "电视", "", listOf("https://a.example/stream"),
            epgUrls = listOf("https://a.example/epg")))
        SiteCache(dir.root).saveChannels(site, rows)
        val cache = SiteCache(dir.root)
        val now = System.currentTimeMillis()
        assertEquals(rows, cache.channels(site("a.example"), now)?.second)
        assertNull(cache.channels(site("b.example"), now))
        assertNull(cache.channels(site, now + 86_400_000L))
        cache.saveChannels(site, emptyList())
        assertEquals(emptyList<LiveChannel>(), cache.channels(site, System.currentTimeMillis())?.second)
        cache.clear()
        assertEquals(0L, cache.size)
    }

    @Test fun aSparseResponseKeepsLocalCardDetailsWithoutOverridingServerChanges() {
        val movie = Movie("1", "原名", "old", "wide", year = "2026", category = "剧集", score = "9.0", episodeCount = 10)
        val cache = SiteCache(dir.root)
        val site = site("a.example")
        cache.saveCards(site, listOf(movie))
        val stored = cache.cards(site).single()
        val incoming = Movie("1", "新名", "new")
        assertEquals(movie.copy(name = "新名", picture = "new"), incoming.withCardDetails(stored))
        val missing = Movie("1", "影片已下架")
        assertEquals(missing, missing.withCardDetails(stored))
        assertTrue(cache.cards(site("b.example")).isEmpty())
    }
}
