package com.watchtv.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ViewerApiTest {
    private fun MockWebServer.site() = ViewerApi(ServerConfig.parse(url("/hub").toString()), base = OkHttpClient())
    private fun MockWebServer.ok(data: String) = enqueue(MockResponse().setBody("""{"code":0,"data":$data}"""))
    @Test fun browserApprovalTransfersSessionToPollingClient() = runBlocking {
        MockWebServer().use { server ->
            val device = server.site()
            server.ok("""{"id":"request","secret":"only-on-device"}""")
            val ticket = device.startPair()
            server.ok("""{"approved":false}""")
            assertFalse(device.pollPair(ticket))
            server.enqueue(MockResponse().addHeader("Set-Cookie", "ecohub_auth_token=approved; Path=/; HttpOnly")
                .setBody("""{"code":0,"data":{"approved":true}}"""))
            assertTrue(device.pollPair(ticket))
            server.ok("""{"id":7,"userName":"viewer"}""")
            assertEquals(7L, device.info().id)
            assertEquals("/hub/api/cine-login/start", server.takeRequest().path)
            repeat(2) {
                val poll = server.takeRequest()
                assertEquals("/hub/api/cine-login/poll", poll.path)
                assertEquals("only-on-device", JSONObject(poll.body.readUtf8()).getString("secret"))
            }
            assertEquals("ecohub_auth_token=approved", server.takeRequest().getHeader("Cookie"))
        }
    }
    @Test fun scanIsAnonymousAndPairedDeviceWaitsForExplicitApproval() = runBlocking {
        MockWebServer().use { server ->
            val site = ServerConfig.parse(server.url("/hub").toString())
            val phone = ViewerApi(site.copy(viewerId = 41), saved = "ecohub_auth_token=phone; Path=/", base = OkHttpClient())
            server.ok("{}")
            phone.scanPair("qr-id")
            val scan = server.takeRequest()
            assertEquals("/hub/api/cine-login/scan", scan.path)
            assertNull(scan.getHeader("Cookie"))
            assertNull(scan.getHeader("X-EcoHub-Account"))
            assertEquals("qr-id", JSONObject(scan.body.readUtf8()).getString("id"))
            val device = server.site()
            var scans = 0
            server.ok("""{"approved":false,"scanned":true}""")
            assertFalse(device.pollPair(JSONObject()) { scans++ })
            assertEquals(1, scans)
            assertTrue(device.session().isEmpty())
            server.takeRequest()
            server.ok("""{"issued":true}""")
            assertEquals(true, phone.approvePair("qr-id"))
            val approval = server.takeRequest()
            assertEquals("ecohub_auth_token=phone", approval.getHeader("Cookie"))
            assertTrue(JSONObject(approval.body.readUtf8()).getBoolean("wait"))
            server.ok("""{"issued":false}""")
            assertEquals(false, phone.approvePair("qr-id"))
            server.ok("{}")
            assertNull(phone.approvePair("older-site"))
        }
    }

    @Test fun interruptedPairBodyCanStillCompleteWithIssuedCookie() = runBlocking {
        MockWebServer().use { server ->
            val device = server.site()
            server.enqueue(MockResponse().setBody("{").addHeader("Set-Cookie", "ecohub_auth_token=issued; Path=/; HttpOnly"))
            assertTrue(device.pollPair(JSONObject()))
            server.enqueue(MockResponse().setResponseCode(503))
            server.ok("""{"id":17,"userName":"viewer"}""")
            device.completePair()
            assertEquals(17L, device.viewer?.id)
            assertEquals(3, server.requestCount)
        }
    }
    @Test fun approvalWithoutSessionIsAnExplicitFailure() = runBlocking {
        MockWebServer().use { server ->
            server.ok("""{"approved":true}""")
            assertTrue(runCatching { server.site().pollPair(JSONObject()) }.exceptionOrNull() is ViewerError)
        }
    }
    @Test fun siteSchedulesUseExactKeysAndSeconds() = runBlocking {
        MockWebServer().use { server ->
            val api = server.site()
            server.ok("""{"channels":[{"key":"CCTV2","name":"CCTV-2","tvgId":"CCTV-2","streams":[{"url":"https://example.org/tv"}]}]}""")
            val channel = ChannelCodec.decode(ChannelCodec.encode(api.channels())).single()
            assertEquals("CCTV2", channel.siteKey)
            assertTrue(channel.epgUrls.single().endsWith("/hub/api/provide/live/epg.xml"))
            server.ok("""{"CCTV2":{"current":{"start":100,"end":200,"title":"新闻"},"next":{"start":200,"end":300,"title":"专题"}}}""")
            val now = api.nowPlaying(listOf(channel)).getValue(channel.id)
            assertEquals("新闻", now.current(150000)?.title)
            assertEquals("专题", now.next(150000)?.title)
            server.ok("""{"key":"CCTV2","programs":[{"start":100,"end":200,"title":"新闻"}]}""")
            assertEquals(100000L, api.dayGuide(channel).programmes.single().startMs)
            server.takeRequest()
            assertEquals("CCTV2", server.takeRequest().requestUrl?.queryParameter("keys"))
            assertEquals("CCTV2", server.takeRequest().requestUrl?.queryParameter("key"))
        }
    }
    @Test fun registrationAndProfileUseTheSameMailboxFormat() = runBlocking {
        MockWebServer().use { server ->
            val site = server.site()
            val normal = "1234567890@qq.com"
            server.ok("""{"pendingApproval":true}""")
            assertFalse(site.authenticate("test3","example-Pass",normal,"",""))
            assertEquals(normal,JSONObject(server.takeRequest().body.readUtf8()).getString("email"))
            server.ok("{}")
            site.editProfile(JSONObject().put("email"," １２３４５６７８９０＠qq．com\u200b "))
            assertEquals(normal,JSONObject(server.takeRequest().body.readUtf8()).getString("email"))
            assertTrue(runCatching { checkedEmail("123 456@qq.com") }.isFailure)
            assertTrue(runCatching { checkedEmail("123@@qq.com") }.isFailure)
        }
    }

    @Test fun deviceMetadataIsGenericAndLabelsComeFromServer() = runBlocking {
        MockWebServer().use { server ->
            val site = ViewerApi(ServerConfig.parse(server.url("/hub").toString()), base = OkHttpClient(), television = true, deviceModel = "Living TV")
            server.ok("{}")
            server.ok("""{"id":3,"userName":"ada"}""")
            site.authenticate("１２３＠qq。com", "pw＠", null, "", "")
            val login = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals("123@qq.com", login.getString("userName"))
            assertEquals("pw＠", login.getString("password"))
            val device = login.getJSONObject("clientDevice")
            assertEquals("Android TV", device.getString("platform"))
            assertEquals("tv", device.getString("type"))
            assertEquals("Living TV", device.getString("model"))
            server.takeRequest()
            server.ok("""[{"id":"one","current":true,"label":"Living TV · Android TV · 客户端","deviceType":"tv"},{"id":"two","label":"Chrome"}]""")
            val devices = site.devices()
            assertEquals("tv", devices.first().type)
            assertEquals(listOf("Living TV · Android TV · 客户端", "Chrome"), devices.map { it.label })
        }
    }

    @Test fun profileAvatarUsesAccountMultipartAndServerBasePath() = runBlocking {
        MockWebServer().use { server ->
            val site = server.site()
            val path = "/api/profile-avatar/7/" + "a".repeat(32)
            server.enqueue(MockResponse().addHeader("Set-Cookie","ecohub_auth_token=mock; Path=/; HttpOnly")
                .setBody("""{"code":0,"data":{"id":7,"userName":"ada","avatar":"$path"}}"""))
            assertEquals(server.url("/hub$path").toString(), site.info().avatar)
            server.takeRequest()
            server.enqueue(MockResponse().addHeader("Content-Type","image/jpeg").setBody("image"))
            assertArrayEquals("image".toByteArray(),site.loadAvatar())
            val image = server.takeRequest()
            assertEquals("/hub$path",image.path)
            assertTrue(image.getHeader("Cookie")!!.contains("ecohub_auth_token=mock"))
            server.ok("{}")
            site.editProfile(JSONObject().put("nickName","Ada").put("email","123＠qq。com"), byteArrayOf(1,2,3))
            val upload = server.takeRequest()
            assertEquals("/hub/api/account/avatar",upload.path)
            assertEquals("7",upload.getHeader("X-EcoHub-Account"))
            assertTrue(upload.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
            val payload = upload.body.readUtf8()
            for (value in listOf("avatar.jpg","image/jpeg","nickName","Ada","123@qq.com")) assertTrue(payload.contains(value))
            assertTrue(runCatching { site.editProfile(JSONObject(), ByteArray(65537)) }.isFailure)
        }
    }

    @Test fun cookiesAreScopedAndProgressUsesServerRevision() = runBlocking {
        MockWebServer().use { server ->
            val site = server.site()
            server.enqueue(MockResponse().addHeader("Set-Cookie", "ecohub_auth_token=abc; Path=/; HttpOnly")
                .addHeader("Set-Cookie", "ecohub_browser_device=tv; Path=/").setBody("""{"code":0,"data":{}}"""))
            server.ok("""{"id":14,"userName":"ada","nickName":"Ada"}""")
            assertTrue(site.authenticate("ada","password",null,"",""))
            assertEquals("/hub/api/login", server.takeRequest().path)
            val info = server.takeRequest()
            assertEquals("/hub/api/account/info", info.path)
            assertTrue(info.getHeader("Cookie")!!.contains("ecohub_auth_token=abc"))
            assertNull(info.getHeader("X-Provide-Key"))
            val jar = SiteCookies(site.config.endpoint("login"), site.session())
            assertEquals(2, jar.loadForRequest(server.url("/hub/api/home")).size)
            assertTrue(jar.loadForRequest(server.url("/other/api/home")).isEmpty())
            assertTrue(jar.loadForRequest(server.url("/hub/api/home").newBuilder().port(1234).build()).isEmpty())
            server.ok("""{"list":[{"id":"2","name":"Movie"}],"total":1}""")
            server.ok("""{"list":[{"id":"2","name":"Movie","revision":"r1","currentTime":12.5,"duration":100,"sourceId":"s","episodeIndex":2}],"total":1}""")
            val library = site.library()
            assertEquals("2", library.favorites.single().id)
            val record = library.history.single()
            assertEquals(12500L, record.positionMs)
            assertEquals("14",server.takeRequest().getHeader("X-EcoHub-Account"))
            server.takeRequest()
            server.ok("""{"revision":"r2"}""")
            site.save(record, "three")
            val saved = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals("r1", saved.getString("baseRevision"))
            assertEquals(12.5, saved.getDouble("currentTime"), 0.0)
            server.enqueue(MockResponse().setResponseCode(409).setBody("""{"code":409,"msg":"conflict"}"""))
            assertEquals(409,(runCatching { site.save(record,"three") }.exceptionOrNull() as ViewerError).status)
            assertEquals("r2",JSONObject(server.takeRequest().body.readUtf8()).getString("baseRevision"))
        }
    }
    @Test fun publicAndApprovalDoNotUseSubscription() = runBlocking {
        MockWebServer().use { server ->
            val site = server.site()
            server.ok("""{"privateAccess":false}""")
            server.ok("""{"registrationMode":"approval"}""")
            server.ok("""{"pendingApproval":true}""")
            assertFalse(site.privateSite())
            assertEquals("approval",site.registration())
            assertFalse(site.authenticate("ada","password","a@example.org","",""))
            assertEquals("/hub/api/config/basic",server.takeRequest().path)
            assertEquals("/hub/api/register/config",server.takeRequest().path)
            val reg=server.takeRequest()
            assertEquals("/hub/api/register",reg.path)
            assertEquals("a@example.org",JSONObject(reg.body.readUtf8()).getString("email"))
            assertNull(site.viewer)
        }
    }
    @Test fun siteLiveUsesNativeChannelPagesWithAllRoutes() = runBlocking {
        MockWebServer().use { server ->
            server.ok("""{"channels":[{"key":"1","name":"News","streams":[{"url":"http://media.example/live"},{"url":"https://media.example/backup"}]}],"hasMore":true}""")
            server.ok("""{"channels":[{"key":"2","name":"Empty","streams":[]}],"hasMore":false}""")
            val api = ViewerApi(ServerConfig.parse(server.url("/hub").toString()),
                "ecohub_auth_token=test; Path=/", OkHttpClient(), deviceId = "device")
            val item = api.channels().single()
            assertEquals("News", item.name)
            assertEquals(listOf("http://media.example/live", "https://media.example/backup"), item.urls)
            val request = server.takeRequest()
            assertEquals("/hub/api/live/channels", request.requestUrl!!.encodedPath)
            assertEquals("200", request.requestUrl!!.queryParameter("pageSize"))
            assertEquals("false", request.requestUrl!!.queryParameter("httpsOnly"))
            assertEquals("device", request.getHeader("X-Device-Id"))
            assertTrue(request.getHeader("User-Agent")!!.startsWith("EcoHub-Android/"))
            assertTrue(request.getHeader("Cookie")!!.contains("ecohub_auth_token=test"))
            assertNull(request.getHeader("X-Provide-Key"))
            assertEquals("2", server.takeRequest().requestUrl!!.queryParameter("page"))
        }
    }

    @Test fun deviceLimitAndSessionExpiryAreDistinct() = runBlocking {
        MockWebServer().use { server ->
            val site = server.site()
            server.enqueue(MockResponse().setBody("""{"code":-1,"data":{"devices":[{"id":"tv","label":"TV"}]}}"""))
            val err = runCatching { site.authenticate("user","pw",null,"","") }.exceptionOrNull() as ViewerError
            assertEquals("tv",err.devices.single().id)
            server.enqueue(MockResponse().setResponseCode(401))
            assertEquals(401,(runCatching { site.info() }.exceptionOrNull() as ViewerError).status)
        }
    }
}
