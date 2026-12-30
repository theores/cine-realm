package com.watchtv.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.data.Viewer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountPanelTest {
    @get:Rule val compose = createComposeRule()
    private val user = Viewer(7,"ada","Ada","a@example.org",false)

    @Test fun channelAboutUsesOnlyTheRegistrableDomain() {
        assertEquals("example.co.uk", channelDomain("https://play.example.co.uk:8090/path?q=X"))
        assertEquals("192.168.1.3", channelDomain("http://192.168.1.3:8080/"))
        assertEquals("", channelDomain(""))
    }

    @Test fun loginCodeHasIntegerModulesQuietZoneAndDecodesAtTvSizes() {
        val link = "https://example.org/cine-login.html#" + "0123456789ab".repeat(4)
        val raw = loginMatrix(link, 0)
        for (side in listOf(210, 315, 420, 630, 840)) {
            val image = loginMatrix(link, side)
            val scale = side / raw.width
            val pad = (side - raw.width * scale) / 2
            val pixels = IntArray(side * side) { i ->
                val x = i % side
                val y = i / side
                val dark = image[x, y]
                if (x < 4 * scale || y < 4 * scale || side - x <= 4 * scale || side - y <= 4 * scale) check(!dark)
                if (dark) check(raw[(x - pad) / scale, (y - pad) / scale])
                if (dark) -16777216 else -1
            }
            val source = com.google.zxing.RGBLuminanceSource(side, side, pixels)
            val code = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source))
            assertEquals(link, com.google.zxing.MultiFormatReader().decode(code).text)
        }
    }

    @Test fun difficultTicketPatternsDecodeWithTheDefaultCameraReaderAtTheirDisplaySize() {
        for ((side, id) in listOf(
            220 to "67899c3d8b438bb53afb3f6b2f4a80a71804bd08b8c1a952",
            258 to "742b137df3e17b5e340e260a67793d55f34292708671bd38",
            420 to "8a8a93baa87e5cd1e427e1f174a77d231fa0bc4f9573a555",
            840 to "c4eb3d9e6d3aca2bb05f43bd92615367703fb3a50399852c"
        )) {
            val link = "https://example.test:666/cine-login.html#" + id
            val image = loginMatrix(link, side)
            val pixels = IntArray(side * side) { if (image[it % side, it / side]) -16777216 else -1 }
            val source = com.google.zxing.RGBLuminanceSource(side, side, pixels)
            val code = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source))
            assertEquals(link, com.google.zxing.MultiFormatReader().decode(code).text)
        }
    }

    @Test fun avatarIsCroppedAndCompressedBeforeUpload() {
        val bitmap = android.graphics.Bitmap.createBitmap(900, 450, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.RED)
        android.graphics.Canvas(bitmap).drawRect(225f,0f,675f,450f, android.graphics.Paint().apply { color = android.graphics.Color.BLUE })
        val data = avatarJpeg(bitmap)
        assertTrue(data.size in 1..65536)
        val decoded = android.graphics.BitmapFactory.decodeByteArray(data,0,data.size)
        assertEquals(192,decoded.width)
        assertEquals(192,decoded.height)
        assertTrue(android.graphics.Color.blue(decoded.getPixel(5,5)) > 230)
    }

    @Config(sdk=[33], qualifiers="w393dp-h774dp-port-mdpi")
    @Test fun approvalKeepsFormSteadyAndSendsNumericEmail() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", 0).edit().clear().commit()
        okhttp3.mockwebserver.MockWebServer().use { server ->
            fun enqueue(data: String) = server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(data))
            enqueue("""{"code":0,"data":{"privateAccess":true,"state":true}}""")
            enqueue("""{"code":0,"data":{"registrationMode":"approval"}}""")
            val release = java.util.concurrent.CountDownLatch(1)
            val dispatcher = server.dispatcher
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    if (request.path == "/api/register") {
                        release.await(6,java.util.concurrent.TimeUnit.SECONDS)
                        return okhttp3.mockwebserver.MockResponse().setBody("""{"code":1,"msg":"请输入有效的邮箱地址"}""")
                    }
                    return dispatcher.dispatch(request)
                }
            }
            val model = AppViewModel(app,false)
            val url = server.url("/").toString()
            compose.setContent { WatchTheme { AccountPage(AppState(), model, url) } }
            compose.onNodeWithText("下一步").performClick()
            compose.waitUntil(10000) { compose.waitForIdle(); compose.onAllNodesWithText("注册新账号").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("注册新账号").performClick()
            val fields = compose.onAllNodes(hasSetTextAction())
            listOf("test3", "1234567890＠qq。com\u200b", "example-Pass", "example-Pass").forEachIndexed { i, value ->
                fields[i].performTextInput(value)
            }
            val button = compose.onNodeWithText("提交注册申请")
            button.performScrollTo()
            val before = button.fetchSemanticsNode().boundsInRoot
            button.performClick()
            try {
                compose.onNodeWithContentDescription("正在加载").assertExists()
                button.assertIsNotEnabled()
                assertEquals(before, button.fetchSemanticsNode().boundsInRoot)
                repeat(2) { server.takeRequest(3,java.util.concurrent.TimeUnit.SECONDS) }
                val req = requireNotNull(server.takeRequest(3,java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("/api/register",req.path)
                assertEquals("1234567890@qq.com",org.json.JSONObject(req.body.readUtf8()).getString("email"))
            } finally { release.countDown() }
            compose.waitUntil(6000) { compose.waitForIdle(); compose.onAllNodesWithText("请输入有效的邮箱地址").fetchSemanticsNodes().isNotEmpty() }
            button.assertIsEnabled()
            assertEquals(before, button.fetchSemanticsNode().boundsInRoot)
        }
    }

    @Test fun cachedHomeAndNavigationDoNotWaitForValidationAndRevokedGuestIsRemoved() {
        val app = RuntimeEnvironment.getApplication()
        val store = com.watchtv.data.LocalStore(app)
        val release = java.util.concurrent.CountDownLatch(1)
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val data = when (request.requestUrl!!.encodedPath) {
                        "/api/config/basic", "/api/home" -> {
                            release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                            if (request.requestUrl!!.encodedPath.endsWith("/home")) """{"banners":[],"list":[]}"""
                            else """{"state":true,"privateAccess":true}"""
                        }
                        else -> "[]"
                    }
                    return okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":$data}""")
                }
            }
            val origin = server.url("/").toString().trimEnd('/')
            val config = com.watchtv.data.ServerConfig(origin, viewerId = -1L)
            store.saveAccount(config)
            store.saveHome(config.scope, com.watchtv.data.Home(banners = listOf(com.watchtv.data.Movie("1", "本地影片"))))
            val model = AppViewModel(app, false)
            compose.setContent { androidx.compose.material3.Text(model.state.collectAsState().value.screen.name) }
            try {
                compose.runOnIdle { model.startSaved() }
                compose.waitUntil(5000) { compose.waitForIdle(); model.state.value.screen == com.watchtv.Screen.HOME }
                assertEquals("本地影片", model.state.value.home.banners.first().name)
                compose.runOnIdle { model.navigate(com.watchtv.Screen.MINE) }
                assertEquals(com.watchtv.Screen.MINE, model.state.value.screen)
                assertEquals(1L, release.count)
                release.countDown()
                waitForSetup(model)
                assertNull(store.config)
                assertTrue(model.state.value.home.banners.isEmpty())
            } finally {
                release.countDown()
                store.disconnect()
            }
        }
    }

    @Test fun verifiedGuestCanNavigateWhileFirstHomeIsBlocked() {
        val app = RuntimeEnvironment.getApplication()
        val release = java.util.concurrent.CountDownLatch(1)
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val data = when (request.requestUrl!!.encodedPath) {
                        "/api/config/basic" -> """{"state":true,"privateAccess":false}"""
                        "/api/home" -> {
                            release.await(12, java.util.concurrent.TimeUnit.SECONDS)
                            """{"banners":[],"list":[]}"""
                        }
                        else -> "[]"
                    }
                    return okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":$data}""")
                }
            }
            val origin = server.url("/").toString().trimEnd('/')
            com.watchtv.data.LocalStore(app).saveAccount(com.watchtv.data.ServerConfig(origin, viewerId = -1L))
            val model = AppViewModel(app, false)
            compose.setContent { androidx.compose.material3.Text(model.state.collectAsState().value.screen.name) }
            try {
                compose.runOnIdle { model.startSaved() }
                try {
                    compose.waitUntil(5000) { compose.runOnIdle { }; model.state.value.loadingHome || model.state.value.error != null }
                } catch (failure: Throwable) {
                    val current = model.state.value
                    throw AssertionError("screen=${current.screen} busy=${current.busy} error=${current.error} requests=${server.requestCount} path=${server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS)?.path}", failure)
                }
                assertNull(model.state.value.error)
                assertEquals(com.watchtv.Screen.HOME, model.state.value.screen)
                compose.runOnIdle { model.navigate(com.watchtv.Screen.MINE) }
                release.countDown()
                compose.waitUntil(5000) { compose.runOnIdle { }; !model.state.value.loadingHome }
                assertEquals(com.watchtv.Screen.MINE, model.state.value.screen)
                assertNull(model.state.value.homeError)
            } finally {
                release.countDown()
                com.watchtv.data.LocalStore(app).disconnect()
            }
        }
    }

    @Test fun publicSiteOpensWithoutLoginAndPrivateRestartBlocksCachedHome() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", 0).edit().clear().commit()
        val restricted = java.util.concurrent.atomic.AtomicBoolean(false)
        val seen = java.util.concurrent.ConcurrentLinkedQueue<String>()
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val path = request.requestUrl!!.encodedPath.removePrefix("/api/")
                    seen.add(path)
                    val data = when(path) {
                        "config/basic" -> """{"state":true,"privateAccess":${restricted.get()}}"""
                        "home" -> """{"banners":[],"list":[]}"""
                        "categories", "search/hot-keywords" -> "[]"
                        else -> return okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                    }
                    return okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":$data}""")
                }
            }
            val model = AppViewModel(app, false)
            val url = server.url("/").toString().trimEnd('/')
            model.showAccount(url)
            compose.setContent {
                val panel = model.accountPanel.collectAsState().value
                if (panel != null) AccountPage(model.state.collectAsState().value,model,panel)
            }
            compose.onNodeWithText("下一步").performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithText("游客访问").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("登录").assertExists()
            assertFalse(seen.contains("home"))
            compose.onNodeWithText("游客访问").performClick()
            try { compose.waitUntil(10000) { compose.waitForIdle(); model.state.value.screen == com.watchtv.Screen.HOME && model.accountPanel.value == null } } catch (e: Throwable) { throw AssertionError("Calls: " + seen + " screen=" + model.state.value.screen + compose.onRoot().printToString(), e) }
            assertNull(model.state.value.viewer)
            assertEquals(-1L, com.watchtv.data.LocalStore(app).config?.viewerId)
            assertFalse(seen.any { it == "login" || it == "provide/app" })
            compose.runOnIdle { model.showAccount() }
            compose.onNodeWithText("下一步").assertDoesNotExist()
            compose.waitUntil(10000) { compose.onAllNodesWithText("游客访问").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { model.closeAccount() }
            lateinit var restored: AppViewModel
            compose.runOnIdle { restored = AppViewModel(app) }
            compose.waitUntil(10000) { compose.waitForIdle(); restored.state.value.screen == com.watchtv.Screen.HOME }
            restricted.set(true)
            lateinit var blocked: AppViewModel
            compose.runOnIdle { blocked = AppViewModel(app) }
            waitForSetup(blocked)
            assertNull(com.watchtv.data.LocalStore(app).config)
        }
    }

    @Test fun qrConfirmationStaysInTheTelevisionQrPane() = pairFlow(wide = true)

    @Config(sdk = [33], qualifiers = "w393dp-h840dp-port-mdpi")
    @Test fun qrConfirmationStaysInThePhoneQrPane() = pairFlow(wide = false)

    private fun pairFlow(wide: Boolean) {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val allowApproval = java.util.concurrent.atomic.AtomicBoolean()
            val info = java.util.concurrent.CountDownLatch(1)
            val starts = java.util.concurrent.atomic.AtomicInteger()
            val code = "a".repeat(48)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val response = okhttp3.mockwebserver.MockResponse()
                    val data = when (request.requestUrl!!.encodedPath.removePrefix("/api/")) {
                        "config/basic" -> """{"state":true,"privateAccess":true}"""
                        "register/config" -> """{"registrationMode":"open"}"""
                        "cine-login/start" -> {
                            starts.incrementAndGet()
                            """{"id":"$code","secret":"private"}"""
                        }
                        "cine-login/poll" -> if (allowApproval.get()) {
                            response.addHeader("Set-Cookie", "ecohub_auth_token=paired; Path=/; HttpOnly")
                            """{"approved":true}"""
                        } else """{"approved":false,"scanned":true}"""
                        "account/info" -> {
                            if (request.getHeader("Cookie") != "ecohub_auth_token=paired") return response.setResponseCode(401)
                            info.await(15, java.util.concurrent.TimeUnit.SECONDS)
                            """{"id":7,"userName":"ada"}"""
                        }
                        "home" -> """{"banners":[],"list":[]}"""
                        "account/history", "account/favorites" -> """{"list":[],"total":0}"""
                        "categories", "search/hot-keywords" -> "[]"
                        else -> return response.setResponseCode(404)
                    }
                    return response.setBody("""{"code":0,"data":$data}""")
                }
            }
            val origin = server.url("/").toString().trimEnd('/')
            val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
            val owner = androidx.lifecycle.ViewModelStore().apply { put("model", model) }
            org.robolectric.util.ReflectionHelpers.setField(model, "boundOrigin", origin)
            model.showAccount(origin)
            compose.setContent {
                val panel = model.accountPanel.collectAsState().value
                val state = model.state.collectAsState().value
                WatchTheme { CompositionLocalProvider(LocalWideMode provides wide, LocalTvMode provides wide) {
                    if (panel != null) AccountPage(state, model, panel)
                } }
            }
            fun awaitText(text: String) = compose.waitUntil(12_000) {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            fun snap(step: String) {
                compose.mainClock.advanceTimeBy(250)
                if (java.lang.Boolean.getBoolean("roborazzi.test.record")) {
                    val device = if (wide) "tv" else "phone"
                    compose.onRoot().captureRoboImage("build/outputs/design/pair-$device-$step.png")
                }
            }
            try {
                awaitText("扫码登录")
                if (!wide) compose.onNodeWithText("扫码登录").performClick()
                awaitText("已扫码")
                snap("scanned")
                compose.onNodeWithText("请在手机上确认登录").assertIsDisplayed()
                assertNull(model.state.value.viewer)
                allowApproval.set(true)
                awaitText("手机已确认")
                snap("confirm")
                compose.onNodeWithText("正在登录…").assertIsDisplayed()
                if (wide) compose.onNodeWithText("登录").assertIsDisplayed()
                assertEquals(1, starts.get())
                info.countDown()
                compose.waitUntil(15_000) { compose.waitForIdle(); model.accountPanel.value == null }
                assertEquals(com.watchtv.Screen.HOME, model.state.value.screen)
                assertEquals(7L, model.state.value.viewer?.id)
                assertEquals(1, starts.get())
            } finally {
                info.countDown()
                compose.runOnIdle { owner.clear() }
            }
        }
    }

    @Test fun signInUsesAccountCookieAndLogoutClearsPersonalData() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val seen = java.util.concurrent.ConcurrentLinkedQueue<String>()
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val path = request.requestUrl!!.encodedPath.removePrefix("/hub/api/")
                    seen.add(path)
                    val response = okhttp3.mockwebserver.MockResponse()
                    if (path !in listOf("config/basic","register/config","login") &&
                        request.getHeader("Cookie")?.contains("ecohub_auth_token=mock") != true)
                        return response.setResponseCode(401)
                    val data = when (path) {
                        "config/basic" -> """{"state":true,"privateAccess":true}"""
                        "register/config" -> """{"registrationMode":"closed"}"""
                        "login" -> {
                            response.addHeader("Set-Cookie", "ecohub_auth_token=mock; Path=/; HttpOnly")
                            """{"isViewer":true}"""
                        }
                        "account/info" -> """{"id":7,"userName":"ada","nickName":"Ada"}"""
                        "account/devices" -> """[{"id":"here","label":"浏览器","current":true},{"id":"other","label":"浏览器","current":false}]"""
                        "account/favorites/43" -> "{}"
                        "account/favorites" -> if (seen.contains("account/favorites/43"))
                            """{"list":[{"id":"43","name":"Refreshed"},{"id":"42","name":"Movie"}],"total":2}"""
                            else """{"list":[{"id":"42","name":"Movie"}],"total":1}"""
                        "live/channels" -> """{"channels":[],"hasMore":false}"""
                        "account/history" -> """{"list":[{"id":"42","name":"Movie","revision":"r1","duration":150,"currentTime":45}],"total":1}"""
                        "home" -> """{"banners":[],"list":[]}"""
                        "categories", "search/hot-keywords" -> "[]"
                        "logout" -> "{}"
                        else -> return response.setResponseCode(404)
                    }
                    return response.setBody("""{"code":0,"data":$data}""")
                }
            }
            val model = AppViewModel(RuntimeEnvironment.getApplication(),false)
            val url = server.url("/hub").toString()
            model.showAccount(url)
            compose.setContent {
                val state = model.state.collectAsState().value
                WatchTheme { WatchApp(state,model,false) }
            }
            compose.onNodeWithText("下一步").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("登录").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("游客访问").assertDoesNotExist()
            compose.onAllNodes(hasSetTextAction())[0].performTextInput("ada")
            compose.onAllNodes(hasSetTextAction())[1].performTextInput("test-input")
            compose.onNodeWithText("登录").performClick()
            compose.waitUntil(12_000) {
                compose.waitForIdle()
                model.state.value.history.isNotEmpty() && model.accountPanel.value == null
            }
            assertEquals("42",model.state.value.favorites.single().id)
            assertEquals(45000L,model.state.value.history.single().positionMs)
            assertFalse(seen.contains("provide/app"))
            val labels = kotlinx.coroutines.runBlocking { model.devices().map { it.label } }
            assertEquals(listOf("浏览器", "浏览器"), labels)
            val added = com.watchtv.data.Movie("43", "New", year = "2026", category = "剧集", score = "9.1", episodeCount = 12)
            compose.runOnIdle { model.toggleFavoriteMovie(added) }
            compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.favorites.firstOrNull() == added }
            compose.runOnIdle { model.navigate(com.watchtv.Screen.MINE) }
            compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.favorites.firstOrNull()?.name == "Refreshed" }
            assertEquals(added.copy(name = "Refreshed"), model.state.value.favorites.first())
            assertFalse(seen.contains("films/play-info"))
            val checks = seen.count { it == "config/basic" }
            compose.onNodeWithTag("profile-list").performScrollToNode(hasText("退出登录"))
            compose.onNodeWithText("退出登录").performClick()
            compose.onNodeWithText("确认退出").performClick()
            compose.waitUntil(5000) { compose.waitForIdle(); model.state.value.screen == com.watchtv.Screen.SETUP }
            assertNull(model.state.value.viewer)
            assertTrue(model.state.value.history.isEmpty() && model.state.value.favorites.isEmpty())
            compose.waitUntil(5_000) { seen.contains("logout") }
            assertEquals(url, model.rememberedServer())
            compose.waitUntil(10_000) {
                compose.waitForIdle()
                compose.onAllNodesWithText("登录").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(10_000) {
                compose.waitForIdle()
                seen.count { it == "config/basic" } == checks + 1 &&
                    compose.onAllNodes(hasText("服务器地址") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("游客访问").assertDoesNotExist()
            compose.onNodeWithText("服务器地址").performClick()
            compose.onNodeWithText(url).assertIsDisplayed()
        }
    }

    // A restored model may have no active composition. Drain its Main dispatcher
    // explicitly after IO completes, even when Compose has no frames pending.
    private fun waitForSetup(model: AppViewModel) {
        compose.waitUntil(20_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            model.state.value.error?.let { throw AssertionError(it) }
            model.state.value.screen == com.watchtv.Screen.SETUP
        }
    }

    @Test fun legacySubscriptionCannotSkipAccountLogin() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("watchtv", 0).edit().clear().commit()
        val store = com.watchtv.data.LocalStore(app)
        store.saveConfig(com.watchtv.data.ServerConfig("https://media.example", "old-key"))
        val model = AppViewModel(app)
        compose.setContent { androidx.compose.material3.Text(model.state.collectAsState().value.screen.name) }
        waitForSetup(model)
        assertNull(store.config)
        assertEquals("https://media.example", model.rememberedServer())
        assertNull(model.state.value.viewer)
    }

    @Test fun tvOffersScanBeforeRequiringServer() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(),false)
        compose.setContent {
            CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
                LoginLanding(AppState(), model, androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }, true)
            }
        }
        compose.onNodeWithText("扫码登录电视").assertIsDisplayed()
        compose.onNodeWithText("刷新二维码").performClick()
        compose.onNodeWithText("订阅地址").assertDoesNotExist()
        compose.onNodeWithText("输入服务器地址").performClick()
        assertNotNull(model.accountPanel.value)
    }

    @Test fun homeOnlyLinksToHistoryWithoutAddingAShelf() {
        val recent = com.watchtv.data.WatchRecord(com.watchtv.data.Movie("42","剧集"),"line",1,30000,90000)
        var opened = false
        compose.setContent {
            WatchTheme {
                StudioHomeContent(AppState(viewer=user,history=listOf(recent)),false,{},{},{},{},{},{},{opened=true})
            }
        }
        compose.onNodeWithText("继续观看").assertDoesNotExist()
        compose.onNodeWithTag("history:42").assertDoesNotExist()
        compose.onNodeWithContentDescription("观看历史").performClick()
        assertTrue(opened)
    }

    @Test fun televisionProfileShowsEditableFieldsWithoutDialog() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        compose.setContent {
            CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
                AccountPage(AppState(screen = com.watchtv.Screen.PROFILE, viewer=user),model)
            }
        }
        compose.onNodeWithText("a@example.org").assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsDisplayed()
        compose.onAllNodes(isDialog()).assertCountEquals(0)
    }

    @Config(sdk=[33], qualifiers="w393dp-h774dp-port-mdpi")
    @Test fun licensesOpenInsideAboutWithoutDeveloperPaths() {
        compose.setContent { WatchTheme {
            StudioProfileContent(AppState(viewer=user), {}, {}, {}, onAccount={})
        } }
        compose.onNodeWithText("关于应用").performScrollTo().performClick()
        compose.onNodeWithText("开源许可").performClick()
        compose.onNodeWithText("assets/", substring=true).assertDoesNotExist()
        compose.onNodeWithText("FFmpeg · LGPL 2.1 或更高版本").performScrollTo().performClick()
        compose.waitUntil(6000) {
            compose.waitForIdle()
            compose.onAllNodesWithText("LESSER GENERAL PUBLIC LICENSE", substring=true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun feedbackDoesNotResizeOtherSwitches() {
        val effects = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent { WatchTheme {
            CompositionLocalProvider(LocalInteractionEffects provides effects.value) {
                StudioSettingsContent(AppState(interactionEffects=effects.value), {}, {}, onInteractionEffects = { effects.value = it })
            }
        } }
        val other = compose.onNodeWithText("详情页自动播放")
        val before = other.fetchSemanticsNode().boundsInRoot
        val settings = compose.onNode(hasScrollAction())
        settings.performScrollToNode(hasText("操作效果反馈"))
        compose.onNodeWithText("操作效果反馈").performClick()
        compose.waitForIdle()
        assertFalse(effects.value)
        settings.performScrollToIndex(0)
        assertEquals(before.size, other.fetchSemanticsNode().boundsInRoot.size)
    }

    @Config(sdk=[33], qualifiers="w393dp-h774dp-port-mdpi")
    @Test fun mobileProfileExposesEditorAndScannerWithoutDuplicateShortcuts() {
        var route: com.watchtv.Screen? = null
        var scan = false
        compose.setContent {
            StudioProfileContent(AppState(viewer=user, server="https://private.example"), {}, {}, {scan=true}, onAccount={route=it})
        }
        compose.onNodeWithText("Ada").assertIsDisplayed().performClick()
        assertEquals(com.watchtv.Screen.PROFILE, route)
        compose.onNodeWithContentDescription("扫码登录电视").performClick()
        assertTrue(scan)
        for (text in listOf("管理账号","观看历史","private.example","云端","订阅")) compose.onNodeWithText(text,substring=true).assertDoesNotExist()
        compose.onNodeWithText("修改密码").performClick()
        assertEquals(com.watchtv.Screen.PASSWORD, route)
        compose.onNodeWithText("登录设备").performClick()
        assertEquals(com.watchtv.Screen.DEVICES, route)
    }
}
