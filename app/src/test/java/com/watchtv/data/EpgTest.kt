package com.watchtv.data

import android.content.Context
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.TimeZone
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class EpgTest {
    private val now = EpgXml.time("20261128123000 +0800")!!
    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv><channel id="CCTV-2"><display-name>财经频道</display-name><icon src="/logo.png"/></channel>
        <programme channel="CCTV-2" start="20261128040000 +0000" stop="20261128130000 +0800"><title>正在播出 &amp; 资讯</title></programme>
        <programme channel="CCTV-2" start="20261128130000 +0800" stop="20261128140000 +0800"><title>下一节目</title></programme>
        <programme channel="CCTV-2" start="20261129000000 +0800" stop="20261129010000 +0800"><title>明日节目</title></programme></tv>
    """.trimIndent()
    private fun gzip(value: String): ByteArray = ByteArrayOutputStream().use { bytes ->
        GZIPOutputStream(bytes).use { it.write(value.toByteArray()) }; bytes.toByteArray()
    }
    @Test fun dailyCacheKeepsUnchangedSlotsAcrossRepositoryInstancesAndDropsYesterday() {
        val context = RuntimeEnvironment.getApplication()
        val cached = EpgXml.parse(xml.byteInputStream(), now).channels.getValue("CCTV-2")
        val current = cached.current(now)!!
        val next = cached.next(now)!!
        val update = ChannelSchedule(cached.names, "", listOf(next.copy(title = "新节目")))
        val merged = mergeChannelSchedule(cached, update, now)
        EpgRepository(context).writeDailySchedules(mapOf("channel" to merged), now)
        val reopened = EpgRepository(context)
        val restored = reopened.readDailySchedules(setOf("channel"), now).getValue("channel")
        assertEquals(current, restored.current(now))
        assertEquals("新节目", restored.next(now)?.title)
        assertEquals(cached.icon, restored.icon)
        assertTrue(reopened.readDailySchedules(setOf("channel"), now + 86_400_000).isEmpty())
    }

    @Test fun gzipXmlMatchesTvgIdAndConvertsOffsetsBeforeFindingCurrentAndNext() {
        val guide = EpgXml.parse(gzip(xml).inputStream(), now)
        val schedule = guide.resolve(LiveChannel("a", "未知显示名", "央视", "", listOf("https://example.test/live"), tvgId = "CCTV-2"))!!
        assertEquals("正在播出 & 资讯", schedule.current(now)!!.title)
        assertEquals("下一节目", schedule.next(now)!!.title)
        assertEquals(listOf("正在播出 & 资讯", "下一节目"), schedule.today(now, TimeZone.getTimeZone("Asia/Shanghai")).map { it.title })
        assertEquals(EpgXml.time("20261128040000 +0000"), EpgXml.time("20261128120000 +0800"))
    }
    @Test fun nameNormalizationKeepsPlusChannelsSeparateAndRejectsAmbiguousNames() {
        val schedule = ChannelSchedule(listOf("CCTV-5+"), "", emptyList())
        val guide = EpgGuide(mapOf("sports" to schedule, "basic" to ChannelSchedule(listOf("CCTV-5"), "", emptyList()),
            "a" to ChannelSchedule(listOf("综合"), "", emptyList()), "b" to ChannelSchedule(listOf("综合"), "", emptyList())))
        assertSame(schedule, guide.resolve(LiveChannel("a", "CCTV5+ HD", "", "", emptyList())))
        assertNull(guide.resolve(LiveChannel("b", "综合", "", "", emptyList())))
    }
    @Test fun invalidXmlExternalEntitiesAndOversizedDecompressedInputAreRejected() {
        assertTrue(runCatching { EpgXml.parse("<html>错误</html>".byteInputStream(), now) }.isFailure)
        assertTrue(runCatching { EpgXml.parse("<!DOCTYPE tv [<!ENTITY x SYSTEM 'file:///private'>]><tv><channel id='a'><display-name>&x;</display-name></channel></tv>".byteInputStream(), now) }.isFailure)
        assertTrue(runCatching { EpgXml.parse(gzip(xml).inputStream(), now, maxXmlBytes = 64) }.isFailure)
        assertNull(EpgXml.time("20261328123000 +0800"))
    }
    @Test fun mergedChannelKeepsEachSourceIdentityAndCachesIt() {
        val sourceA = "https://a.example/epg.xml"
        val sourceB = "https://b.example/epg.xml"
        val first = LiveChannel("same", "新闻台", "新闻", "", listOf("https://a.example/live"), "wrong-id", "旧别名", listOf(sourceA))
        val second = first.copy(urls = listOf("https://b.example/live"), tvgId = "right-id", tvgName = "新别名", epgUrls = listOf(sourceB))
        val merged = LiveSourceParser.merge(listOf(first, second)).single()
        val expected = ChannelSchedule(listOf("EPG独有名称"), "", listOf(EpgProgramme(now - 1000, now + 1000, "正在播出")))
        val guide = EpgGuide(mapOf("right-id" to expected))
        assertSame(expected, guide.resolve(merged, sourceB))
        assertNull(guide.resolve(merged, sourceA))
        val store = LiveSourceStore(RuntimeEnvironment.getApplication())
        store.cache("merged-epg-test", listOf(merged))
        assertEquals(merged, store.channels("merged-epg-test").single())
        assertSame(expected, guide.resolve(store.channels("merged-epg-test").single(), sourceB))
    }
    @Test fun decoratedCctvNamesMatchWithoutConfusingSportsPlus() {
        val basic = ChannelSchedule(listOf("CCTV-5"), "", emptyList())
        val plus = ChannelSchedule(listOf("CCTV-5+"), "", emptyList())
        val guide = EpgGuide(mapOf("basic" to basic, "plus" to plus))
        assertSame(basic, guide.resolve(LiveChannel("a", "CCTV-5体育（高清）", "", "", emptyList())))
        assertSame(plus, guide.resolve(LiveChannel("b", "ＣＣＴＶ５＋体育赛事 [HD]", "", "", emptyList())))
        assertSame(basic, guide.resolve(LiveChannel("c", "CCTV05 HD", "", "", emptyList())))
    }
    @Test fun repositoryCachesGzipAndFallsBackToCacheWithoutSendingMovieCredentials() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody(Buffer().write(gzip(xml))))
            val repo = EpgRepository(RuntimeEnvironment.getApplication())
            val url = server.url("/epg.gz").toString()
            val first = repo.load(url, nowMs = now)
            val channel = LiveChannel("a", "CCTV2", "", "", emptyList())
            assertEquals(server.url("/logo.png").toString(), first.resolve(channel)!!.icon)
            assertEquals("下一节目", repo.load(url, nowMs = now).resolve(channel)!!.next(now)!!.title)
            assertEquals(1, server.requestCount)
            val request = server.takeRequest()
            assertNull(request.getHeader("X-Provide-Key")); assertNull(request.getHeader("Authorization"))
            server.enqueue(MockResponse().setResponseCode(500))
            val cached = repo.load(url, force = true, nowMs = now)
            assertTrue(cached.stale)
            assertTrue(cached.resolve(channel)!!.stale)
            assertEquals("正在播出 & 资讯", cached.resolve(channel)!!.current(now)!!.title)
        }
    }
    @Test fun channelCacheRoundTripsMetadataAndOldCacheStillLoads() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv-live", Context.MODE_PRIVATE).edit().clear().commit()
        val store = LiveSourceStore(app)
        val item = LiveChannel("a", "财经", "央视", "https://example.test/logo.png", listOf("https://example.test/live"),
            "CCTV-2", "财经频道", listOf("https://example.test/epg.gz"), listOf("https://example.test/alternate.png"))
        store.cache("source", listOf(item))
        assertEquals(item, store.channels("source").single())
        app.getSharedPreferences("watchtv-live", Context.MODE_PRIVATE).edit().putString("channels:old", """[{"id":"old","name":"旧频道","group":"央视","logo":"","urls":["https://example.test/live"]}]""").commit()
        assertEquals("旧频道", store.channels("old").single().name)
        assertTrue(store.channels("old").single().epgUrls.isEmpty())
    }
}
