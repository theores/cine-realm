package com.watchtv.data

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class EcoHubApiTest {
    @Test fun backendSubscriptionQrCodesPreserveKeysAndDeploymentPrefix() {
        listOf("app", "tvbox", "vod").forEach { kind ->
            val qr = SubscriptionQr.parse("https://host.example/hub/api/provide/$kind?key=a%2Bb%26c")!!
            assertFalse(qr.live)
            assertEquals(ServerConfig("https://host.example/hub", "a+b&c"), ServerConfig.parse(qr.address))
        }
        val live = SubscriptionQr.parse("https://host.example/hub/api/provide/live?key=secret&format=txt")!!
        assertTrue(live.live)
        val url = live.address.toHttpUrl()
        assertEquals("/hub/api/provide/live", url.encodedPath)
        assertEquals("secret", url.queryParameter("key"))
        assertEquals("m3u", url.queryParameter("format"))
        assertFalse(SubscriptionQr.parse("https://host.example")!!.live)
        listOf("watchtv://pair?secret=abc", "https://host.example/manage", "ftp://host.example/api/provide/app",
            "https://user:password@host.example/api/provide/app", "https://host.example/a b").forEach {
            assertNull(SubscriptionQr.parse(it))
        }
    }

    @Test fun announcementHonorsAppAudienceAndHasAStableContentFingerprint() {
        val notice = org.json.JSONObject().put("enabled", true).put("title", "更新").put("content", "## 公告")
            .put("appVersion", "v0.7.33, 0.7.34")
        val site = org.json.JSONObject().put("state", true).put("notice", notice)
        val first = SiteAnnouncement.parse(site, "0.7.33")!!
        assertEquals("## 公告", first.markdown)
        assertEquals(first.fingerprint, SiteAnnouncement.parse(site, "0.7.34")!!.fingerprint)
        assertNull(SiteAnnouncement.parse(site, "0.7.32"))
        notice.put("showInApp", false)
        assertNull(SiteAnnouncement.parse(site, "0.7.33"))
        notice.put("showInApp", true).put("content", "## 新公告")
        assertNotEquals(first.fingerprint, SiteAnnouncement.parse(site, "0.7.33")!!.fingerprint)
        assertNull(SiteAnnouncement.parse(site.put("state", false), "0.7.33"))
    }

    @Test fun connectionErrorsExplainCauseWithoutLeakingSubscriptionSecrets() {
        val dns = java.net.UnknownHostException("secret-key.example")
        assertTrue(connectionFailure(dns).message!!.contains("域名"))
        assertSame(dns, connectionFailure(dns).cause)
        assertTrue(connectionFailure(java.io.IOException("secret", javax.net.ssl.SSLHandshakeException("secret"))).message!!.contains("证书"))
        assertTrue(connectionFailure(java.net.SocketTimeoutException("secret")).message!!.contains("超时"))
        assertTrue(connectionFailure(java.net.ConnectException("secret")).message!!.contains("端口"))
        assertFalse(connectionFailure(dns).message!!.contains("secret"))
    }
    private lateinit var server: MockWebServer
    @Test fun tlsErrorsDistinguishDateTrustIdentityAndProtocolWithoutExposingSecrets() {
        fun handshake(cause: Throwable) = javax.net.ssl.SSLHandshakeException("secret-key").apply { initCause(cause) }
        val cases = listOf(
            handshake(java.security.cert.CertificateExpiredException("secret-key")) to "日期",
            handshake(java.security.cert.CertificateNotYetValidException("secret-key")) to "日期",
            handshake(java.security.cert.CertPathValidatorException("secret-key")) to "证书链",
            javax.net.ssl.SSLPeerUnverifiedException("secret-key") to "身份",
            javax.net.ssl.SSLProtocolException("secret-key") to "协议"
        )
        cases.forEach { (cause, expected) ->
            val error = connectionFailure(cause)
            assertTrue(error.message!!.contains(expected))
            assertFalse(error.message!!.contains("secret-key"))
            assertTrue(error.message!!.contains("设备时间："))
            assertSame(cause, error.cause)
        }
    }
    @Before fun start() { server = MockWebServer(); server.start() }
    @After fun stop() { server.shutdown() }
    private fun api(protocol: Int = 3): EcoHubApi = EcoHubApi(ServerConfig(server.url("/").toString().trimEnd('/'), "test-key", protocol), "test-device")
    private fun enqueue(data: String, code: Int = 0) { server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"code":$code,"data":$data}""")) }

    @Test fun readOnlyDanmakuUsesCompatibleEndpointWithoutPostingAndRejectsLegacy() = runBlocking {
        enqueue("""[{"time":1.25,"text":"服务端真实返回","mode":0}]""", 1)
        assertEquals(1, api().danmaku("42", 2, "片名·附加说明").size)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/film/danmaku", request.requestUrl!!.encodedPath)
        assertEquals("片名", request.requestUrl!!.queryParameter("title"))
        assertEquals("3", request.requestUrl!!.queryParameter("episode"))
        assertTrue(runCatching { api(2).danmaku("42", 0, "片名") }.isFailure)
        assertEquals(1, server.requestCount)
    }
    @Test fun connectsWithSubscriptionProtocolAndSendsIdentityHeaders() = runBlocking {
        enqueue("""{"version":"v2.6.0","protocol":2}""", 1)
        enqueue("""{"state":true}""")
        val connected = api().connect()
        assertEquals(2, connected.config.protocol)
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("/api/provide/app?key=test-key", request.path)
        assertEquals("test-key", request.getHeader("X-Provide-Key"))
        assertEquals("test-device", request.getHeader("X-Device-Id"))
        assertEquals("/api/config/basic", server.takeRequest().path)
    }
    @Test fun legacyFallbackOccursOnlyForNotFound() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        enqueue("null")
        enqueue("""{"state":true}""")
        assertEquals(2, api().connect().config.protocol)
        server.takeRequest()
        assertEquals("/api/health", server.takeRequest().path)
    }
    @Test fun unauthorizedSourceIsNotTreatedAsLegacy() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        try { api().connect(); fail("应拒绝未授权软件源") } catch (e: ApiException) { assertEquals(403, e.status) }
        assertEquals(1, server.requestCount)
    }
    @Test fun businessNotFoundCodeDoesNotTriggerLegacyFallback() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":404,"msg":"影片不存在","data":{}}"""))
        try { api().connect(); fail("业务错误不应触发协议回退") }
        catch (e: ApiException) { assertFalse(e.isHttp); assertEquals(404, e.status) }
        assertEquals(1, server.requestCount)
    }
    @Test fun filterUsesVersionSpecificParameterCasing() = runBlocking {
        enqueue("""{"list":[],"page":{"current":1,"pageCount":1}}""")
        api(3).filter("2", filters = mapOf("Year" to "2026", "Area" to "中国"))
        val v3 = server.takeRequest().requestUrl!!
        assertEquals("/api/films/filter", v3.encodedPath)
        assertEquals("2", v3.queryParameter("pid"))
        assertEquals("score", v3.queryParameter("sort"))
        enqueue("""{"list":[]}""")
        api(3).filter("2", 2, mapOf("Sort" to "update_stamp"))
        val explicit = server.takeRequest().requestUrl!!
        assertEquals(listOf("update_stamp"), explicit.queryParameterValues("sort"))
        assertEquals("2026", v3.queryParameter("year"))
        assertNull(v3.queryParameter("Year"))
        enqueue("""{"list":[]}""")
        api(2).filter("2", filters = mapOf("year" to "2026"))
        val v2 = server.takeRequest().requestUrl!!
        assertEquals("/api/filmClassifySearch", v2.encodedPath)
        assertEquals("2", v2.queryParameter("Pid"))
        assertEquals("2026", v2.queryParameter("Year"))
        assertEquals("score", v2.queryParameter("Sort"))
        enqueue("""{"list":[]}""")
        api(3).filter("2", 2, mapOf("Sort" to ""))
        assertEquals(listOf("score"), server.takeRequest().requestUrl!!.queryParameterValues("sort"))
    }
    @Test fun catalogSearchAndPlayFormRealNetworkRoundTrip() = runBlocking {
        enqueue("""{"banners":[{"mid":42,"name":"影片","picture":"/poster.jpg"}],"content":[]}""")
        val home = api().home()
        assertEquals(server.url("/poster.jpg").toString(), home.banners.single().picture)
        assertEquals("/api/home", server.takeRequest().path)
        enqueue("""{"list":[{"id":42,"name":"影片"}],"page":{"current":1,"pageCount":2},"sources":[{"id":"s1","name":"资源站"}]}""")
        val result = api().search("中文 & test")
        assertEquals("42", result.movies.single().id)
        assertEquals("中文 & test", server.takeRequest().requestUrl!!.queryParameter("keyword"))
        enqueue("""{"detail":{"id":42,"name":"影片","list":[{"id":"a","linkList":[{"episode":"正片","link":"/video.m3u8"}]}]},"current":{"link":"/video.m3u8"},"currentPlayFrom":"a","currentEpisode":0}""")
        val info = api().play("42", "a", 0)
        assertEquals(server.url("/video.m3u8").toString(), info.url)
        assertEquals("a", server.takeRequest().requestUrl!!.queryParameter("playFrom"))
    }
    @Test fun nullLikePosterPathsAreNotResolvedIntoServerUrls() = runBlocking {
        enqueue("""{"list":[{"id":1,"name":"无封面","picture":"null","pictureSlide":" undefined "}]}""")
        val movie = api().search("无封面").movies.single()
        assertEquals("", movie.picture)
        assertEquals("", movie.backdrop)
        assertEquals(1, server.requestCount)
    }
    @Test fun redirectsDoNotForwardSubscriptionCredentials() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.com/other"))
        try { api().home(); fail("不应跟随带密钥的跳转") } catch (e: ApiException) { assertEquals(302, e.status) }
        assertEquals(1, server.requestCount)
    }
    @Test fun backendErrorIsNotShownAsEmptySearchSuccess() = runBlocking {
        enqueue("""{"error":"搜索源暂不可用","list":[]}""")
        try { api().search("test"); fail("应提示错误") } catch (e: java.io.IOException) { assertEquals("搜索源暂不可用", e.message) }
    }
    @Test fun malformedEnvelopeAndMaintenanceAreRejected() = runBlocking {
        server.enqueue(MockResponse().setBody("<html>not EcoHub</html>"))
        try { api().home(); fail("应拒绝非JSON响应") } catch (e: java.io.IOException) { assertEquals("服务端响应格式无效", e.message) }
        enqueue("""{"protocol":3}""")
        enqueue("""{"state":0,"hint":"正在维护"}""")
        try { api().connect(); fail("应显示维护提示") } catch (e: java.io.IOException) { assertEquals("正在维护", e.message) }
    }
}
