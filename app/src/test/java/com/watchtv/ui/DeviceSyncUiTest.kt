package com.watchtv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w393dp-h774dp-port-mdpi")
class DeviceSyncUiTest {
    @get:Rule val compose = createComposeRule()
    private fun capture(name: String) {
        if (java.lang.Boolean.getBoolean("roborazzi.test.record")) {
            File("build/outputs/design").mkdirs()
            compose.onNodeWithTag("sync-stage").captureRoboImage("build/outputs/design/$name.png")
        }
    }
    @Test fun portraitProfilePlacesScanBesideAvatar() {
        var scans = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp).background(StudioColors.Television).testTag("sync-stage")) {
            StudioProfileContent(AppState(viewer=com.watchtv.data.Viewer(1,"test","Alex","",false)), {}, {}, { scans++ })
        } } }
        val button = compose.onNodeWithContentDescription("扫码登录电视")
        val bounds = button.fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.width >= 44f && bounds.right <= 393f)
        assertTrue(bounds.bottom < compose.onNodeWithText("我的收藏").fetchSemanticsNode().boundsInRoot.top)
        assertTrue(bounds.left > compose.onNodeWithText("Alex").fetchSemanticsNode().boundsInRoot.right)
        button.performClick()
        compose.runOnIdle { assertEquals(1, scans) }
        capture("sync-profile-portrait")
    }
    @Test fun cameraZoomUsesClosestSupportedHardwareRatioAndClampsAtEnds() {
        val ratios = listOf(100, 125, 160, 200, 300)
        assertEquals(0, cameraZoomIndex(ratios, .5))
        assertEquals(2, cameraZoomIndex(ratios, 1.55))
        assertEquals(4, cameraZoomIndex(ratios, 9.0))
        assertEquals(0, cameraZoomIndex(emptyList(), 2.0))
        assertEquals(2.0, cameraZoomStep(listOf(100, 200, 400), 1.0, 1), .001)
        assertEquals(2.0, cameraZoomStep(listOf(100, 200, 400), 4.0, -1), .001)
        assertEquals(4.0, cameraZoomStep(listOf(100, 200, 400), 4.0, 1), .001)
        assertEquals(1.0, cameraZoomStep(listOf(100), 1.0, 1), .001)
    }
    @Config(sdk = [21, 28, 35])
    @Test fun supplementalPublicRootLoadsAndBuildsTrustManagerOnSupportedAndroidVersions() {
        val root = SourceTls.supplementalRoot
        val manager = SourceTls.trustManager(listOf(root))
        assertEquals(1, manager.acceptedIssuers.size)
        assertArrayEquals(root.encoded, manager.acceptedIssuers.single().encoded)
        assertTrue(SourceTls.defaultTrustManager().acceptedIssuers.any { it.encoded.contentEquals(root.encoded) })
    }
    @Config(sdk = [21, 28, 35])
    @Test fun scannerEnablesContinuousAutofocusAndKeepsZoomDisabledBeforeCameraIsReady() {
        val controller = org.robolectric.Robolectric.buildActivity(SyncCaptureActivity::class.java).create()
        try {
            val activity = controller.get()
            val camera = activity.findViewById<com.journeyapps.barcodescanner.DecoratedBarcodeView>(com.watchtv.R.id.sync_camera)
            assertTrue(camera.barcodeView.cameraSettings.isAutoFocusEnabled)
            assertTrue(camera.barcodeView.cameraSettings.isContinuousFocusEnabled)
            assertFalse(activity.findViewById<android.widget.SeekBar>(com.watchtv.R.id.sync_zoom_slider).isEnabled)
            activity.findViewById<android.widget.ImageButton>(com.watchtv.R.id.sync_camera_close).performClick()
            assertTrue(activity.isFinishing)
        } finally { controller.destroy() }
    }
    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun tvProfileHasNoScannerEntry() {
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true, LocalTvMode provides true) {
            Box(Modifier.requiredSize(960.dp, 540.dp)) { StudioProfileContent(AppState(viewer=com.watchtv.data.Viewer(1,"test","Alex","",false)), {}, {}, {}) }
        } } }
        compose.onNodeWithContentDescription("扫码登录电视").assertDoesNotExist()
    }
    @Test fun receivingOnlyStartsWhenActiveAndStopsOnBackgroundAndPageExit() {
        fun await(condition: () -> Boolean) = compose.waitUntil(10_000) { compose.waitForIdle(); condition() }
        var active by mutableStateOf(false)
        var visible by mutableStateOf(true)
        var current: SyncReceiver? = null
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalLifecycleOwner provides owner) {
            Box(Modifier.requiredSize(393.dp, 774.dp).background(StudioColors.Television).testTag("sync-stage")) {
                if (visible) SyncReceiveContent(active, { _, _ -> }, {}, hosts = listOf("127.0.0.1"), createReceiver = { SyncReceiver(it).also { receiver -> current = receiver } })
            }
        } } }
        compose.runOnIdle { assertNull(current); active = true }
        await { current?.isAlive == true && compose.onAllNodesWithContentDescription("接收设置二维码").fetchSemanticsNodes().isNotEmpty() }
        val first = current!!
        val previousRecord = System.getProperty("roborazzi.test.record")
        try {
            System.setProperty("roborazzi.test.record", "true")
            val file = File("build/outputs/design/sync-qr-decode.png")
            file.parentFile?.mkdirs()
            compose.onNodeWithTag("sync-qr-frame").captureRoboImage(file.path)
            val bitmap = android.graphics.BitmapFactory.decodeFile(file.path)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val decoded = MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))))
            assertEquals(first.pairing.link, decoded.text)
            val dark = pixels.indices.filter { index ->
                val color = pixels[index]
                android.graphics.Color.alpha(color) >= 250 && android.graphics.Color.red(color) < 8 &&
                    android.graphics.Color.green(color) < 8 && android.graphics.Color.blue(color) < 8
            }
            val left = dark.minOf { it % bitmap.width }
            val right = bitmap.width - 1 - dark.maxOf { it % bitmap.width }
            val top = dark.minOf { it / bitmap.width }
            val bottom = bitmap.height - 1 - dark.maxOf { it / bitmap.width }
            // Check the exact four-module margin plus the integer-scale centering remainder.
            val bounds = loginMatrix(first.pairing.link, bitmap.width).enclosingRectangle
            assertEquals(bounds[0], left)
            assertEquals(bounds[1], top)
            assertEquals(bitmap.width - bounds[0] - bounds[2], right)
            assertEquals(bitmap.height - bounds[1] - bounds[3], bottom)
            assertTrue(minOf(left, right, top, bottom) >= 4)
            bitmap.recycle()
        } finally {
            if (previousRecord == null) System.clearProperty("roborazzi.test.record") else System.setProperty("roborazzi.test.record", previousRecord)
        }
        capture("sync-receive-portrait")
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        await { !first.isAlive }
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        await { current !== first && current?.isAlive == true }
        val resumed = current!!
        compose.runOnIdle { active = false }
        await { !resumed.isAlive }
        compose.runOnIdle { active = true }
        await { current !== resumed && current?.isAlive == true }
        val last = current!!
        compose.runOnIdle { visible = false }
        await { !last.isAlive }
    }
    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun receivedSettingsAreNeverAppliedWithoutExplicitConfirmation() {
        var receiver: SyncReceiver? = null
        var applied = 0
        var actual: ByteArray? = null
        val bytes = SettingsTransfer(RuntimeEnvironment.getApplication()).export()
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalWideMode provides true) {
            Box(Modifier.requiredSize(960.dp, 540.dp).background(StudioColors.Television).testTag("sync-stage")) {
                SyncReceiveContent(true, { data, sections -> actual = data; applied++; assertEquals(setOf(com.watchtv.data.SyncSection.PREFERENCES), sections) }, {}, hosts = listOf("127.0.0.1"),
                    createReceiver = { SyncReceiver(it).also { value -> receiver = value } })
            }
        } } }
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            receiver?.isAlive == true && compose.onAllNodesWithContentDescription("接收设置二维码").fetchSemanticsNodes().isNotEmpty()
        }
        capture("sync-receive-landscape")
        runBlocking { SyncSender.send(receiver!!.pairing, bytes) }
        compose.onNodeWithText("导入所选项目").assertExists()
        compose.runOnIdle { assertEquals(0, applied) }
        compose.onNodeWithText("导入所选项目").assertIsNotEnabled()
        compose.onNodeWithText("播放与应用偏好").performClick()
        compose.onNodeWithText("导入所选项目").performScrollTo().performClick()
        compose.waitUntil(10_000) { applied == 1 }
        assertArrayEquals(bytes, actual)
    }
    @Test fun onboardingRecognizesLiveAddressBeforeOfferingToSave() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        compose.setContent { WatchTheme {
            Box(Modifier.requiredSize(393.dp, 774.dp).testTag("sync-stage")) {
                SetupScreen(AppState(), model, FocusRequester())
            }
        } }
        compose.onNodeWithText("添加订阅").assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        compose.onNodeWithText("扫码").assertIsDisplayed()
        compose.onNodeWithText("从另一台映界导入").assertIsDisplayed()
        compose.onNodeWithTag("sync-receive").assertDoesNotExist()
        capture("subscription-overview-portrait")
        compose.onNode(hasSetTextAction()).performTextInput("https://example.com/channels.m3u")
        compose.onNodeWithText("检查订阅").performClick()
        compose.onNodeWithText("直播订阅").assertIsDisplayed()
        compose.onNodeWithText("example.com").assertIsDisplayed()
        compose.onNodeWithText("测试并保存").assertIsEnabled()
        assertTrue(LiveSourceStore(RuntimeEnvironment.getApplication()).sources().isEmpty())
        capture("subscription-review-portrait")
    }

    @Test fun subscriptionFormShowsSpecificConnectionError() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        val error = "域名无法解析，请检查地址拼写和设备 DNS 设置"
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp)) {
            SetupScreen(AppState(error = error), model, FocusRequester())
        } } }
        compose.onNodeWithText(error).assertExists()
    }

    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun remoteOpensImportAndReturnsToTheSameRow() {
        val model = AppViewModel(RuntimeEnvironment.getApplication(), false)
        val first = FocusRequester()
        lateinit var inputMode: androidx.compose.ui.input.InputModeManager
        compose.setContent { WatchTheme { CompositionLocalProvider(LocalTvMode provides true, LocalWideMode provides true) {
            inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
            Box(Modifier.requiredSize(960.dp, 540.dp).testTag("sync-stage")) { SetupScreen(AppState(), model, first) }
        } } }
        compose.runOnIdle { inputMode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard); first.requestFocus() }
        compose.onNodeWithText("扫码").assertDoesNotExist()
        capture("subscription-overview-tv")
        compose.onNodeWithText("显示配对码").assertIsFocused()
            .performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }
        compose.onNodeWithTag("sync-receive").assertExists()
        compose.onNodeWithText("返回订阅源").performScrollTo().performClick()
        compose.onNodeWithText("显示配对码").assertIsFocused()
            .performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }
        compose.onNodeWithText("用遥控器输入地址").assertIsFocused()
            .performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }
        compose.onNode(hasSetTextAction()).assertIsFocused()
        compose.onNodeWithText("扫码").assertDoesNotExist()
    }

    @Test fun subscriptionOverviewShowsConfiguredServerWithoutFirstLaunchPrompt() {
        val context = RuntimeEnvironment.getApplication()
        LocalStore(context).saveConfig(ServerConfig("https://example.com", key = "private-key"))
        val model = AppViewModel(context, false)
        compose.setContent { WatchTheme {
            Box(Modifier.requiredSize(393.dp, 774.dp).testTag("sync-stage")) {
                SetupScreen(AppState(configured = true, server = "https://example.com"), model, FocusRequester())
            }
        } }
        compose.onNodeWithText("点播").assertIsDisplayed()
        compose.onNodeWithText("example.com").assertIsDisplayed()
        compose.onNodeWithText("添加订阅").assertDoesNotExist()
        compose.onNodeWithText("private-key", substring = true).assertDoesNotExist()
        capture("subscription-management-portrait")
    }

    @Test fun scanFromProfileRequiresConfirmationBeforeReplacingLiveSource() {
        val context = RuntimeEnvironment.getApplication()
        val model = AppViewModel(context, false)
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("#EXTM3U\n#EXTINF:-1,测试频道\nhttps://stream.example.com/1.m3u8"))
            server.start()
            val address = server.url("/api/provide/live?format=m3u").toString()
            compose.runOnIdle { model.reviewScannedSubscription(SubscriptionQr(address, live = true)) }
            lateinit var liveStore: LiveSourceStore
            compose.setContent { WatchTheme {
                val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
                liveStore = remember(appContext) { LiveSourceStore(appContext) }
                val state by model.state.collectAsState()
                SetupScreen(state, model, FocusRequester())
            } }
            compose.onNodeWithText("测试并保存").assertIsEnabled()
            assertEquals(0, server.requestCount)
            compose.runOnIdle { assertTrue(liveStore.sources().isEmpty()) }
            compose.onNodeWithText("测试并保存").performClick()
            compose.waitUntil(10_000) {
                compose.waitForIdle()
                compose.onAllNodesWithText("直播订阅已保存").fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithText("直播订阅操作失败", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("直播订阅已保存").assertExists()
            compose.runOnIdle { assertEquals(address, liveStore.sources().singleOrNull()?.url) }
            assertEquals(1, server.requestCount)
        }
    }
    @Test fun coldStartPairingDoesNotWaitForServerOrAutomaticallyChangeSettings() {
        val context = RuntimeEnvironment.getApplication()
        val store = LocalStore(context)
        store.saveConfig(ServerConfig("https://offline.example", "keep-key"))
        val model = AppViewModel(context, false)
        val pair = SyncPairing("192.168.1.2", 34567, SyncCrypto.random(16).let { okio.ByteString.of(*it).base64Url() }, SyncCrypto.random(32))
        model.offerSyncLink(pair.link)
        assertEquals(com.watchtv.Screen.SYNC, model.state.value.screen)
        assertEquals(pair.link, model.incomingSyncLink.value)
        assertEquals("https://offline.example", store.config!!.origin)
        assertEquals("keep-key", store.config!!.key)
    }
    @Test fun returningFromSourceAfterStartupFailureRestoresErrorInsteadOfIdleLogo() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(503))
            server.start()
            val context = RuntimeEnvironment.getApplication()
            context.getSharedPreferences("watchtv", android.content.Context.MODE_PRIVATE).edit().clear().commit()
            LocalStore(context).saveConfig(ServerConfig(server.url("/").toString().trimEnd('/'), ""))
            lateinit var model: AppViewModel
            compose.setContent {
                model = remember { AppViewModel(context, false).apply { startSaved() } }
                val current by model.state.collectAsState()
                androidx.compose.material3.Text(current.error ?: current.screen.name)
            }
            compose.waitUntil(10_000) { compose.waitForIdle(); model.state.value.error != null }
            val failure = model.state.value.error
            compose.runOnIdle {
                model.navigate(com.watchtv.Screen.SETUP)
                model.back()
                assertEquals(com.watchtv.Screen.STARTUP, model.state.value.screen)
                assertEquals(failure, model.state.value.error)
                assertFalse(model.state.value.busy)
            }
        }
    }
    @Config(sdk = [28, 35], qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun systemStartupLogoStaysCenteredAndDoesNotStretchOnOldAndroid() {
        val context = RuntimeEnvironment.getApplication()
        val drawable = context.getDrawable(com.watchtv.R.drawable.startup_background)!!
        val bitmap = android.graphics.Bitmap.createBitmap(960, 540, android.graphics.Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, bitmap.width, bitmap.height)
        drawable.draw(android.graphics.Canvas(bitmap))
        val background = android.graphics.Color.rgb(11, 13, 20)
        var left = bitmap.width
        var right = 0
        var top = bitmap.height
        var bottom = 0
        for (vertical in 0 until bitmap.height) for (horizontal in 0 until bitmap.width) {
            if (bitmap.getPixel(horizontal, vertical) != background) {
                left = minOf(left, horizontal); right = maxOf(right, horizontal)
                top = minOf(top, vertical); bottom = maxOf(bottom, vertical)
            }
        }
        bitmap.recycle()
        assertTrue("Logo width ${right - left + 1}", right - left + 1 in 90..96)
        assertTrue("Logo height ${bottom - top + 1}", bottom - top + 1 in 90..96)
        assertEquals(959, left + right)
        assertEquals(539, top + bottom)
    }
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    @Config(sdk = [21], qualifiers = "w960dp-h540dp-land-mdpi")
    @Test fun androidFiveLoadsFixedSizeCenteredStartupBitmapWithoutNewLayerAttributes() {
        val context = RuntimeEnvironment.getApplication()
        val background = context.getDrawable(com.watchtv.R.drawable.startup_background) as android.graphics.drawable.LayerDrawable
        val logo = background.getDrawable(1) as android.graphics.drawable.BitmapDrawable
        assertEquals(android.view.Gravity.CENTER, logo.gravity)
        assertEquals(96, logo.intrinsicWidth)
        assertEquals(96, logo.intrinsicHeight)
        assertEquals(96, logo.bitmap.width)
        assertEquals(96, logo.bitmap.height)
    }
    @Test fun importedSettingsRemainSavedWhenServerConnectionFailsAndReturnStaysRecoverable() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(503))
            server.start()
            val context = RuntimeEnvironment.getApplication()
            val store = LocalStore(context)
            store.saveConfig(ServerConfig(server.url("/").toString().trimEnd('/'), "imported-key"))
            val bytes = SettingsTransfer(context).export()
            store.saveConfig(ServerConfig("https://old.example", "old-key"))
            val model = AppViewModel(context, false)
            var imported = false
            compose.setContent {
                LaunchedEffect(Unit) { model.importSettings(bytes); imported = true }
            }
            compose.waitUntil(10_000) { compose.waitForIdle(); imported && model.state.value.error != null }
            compose.runOnIdle {
                assertEquals("imported-key", store.config!!.key)
                assertTrue(model.state.value.error!!.startsWith("设置已导入，影视源连接失败"))
                model.navigate(com.watchtv.Screen.SETUP)
                model.back()
                assertNotNull(model.state.value.error)
                assertEquals(com.watchtv.Screen.STARTUP, model.state.value.screen)
            }
        }
    }
    @Test fun backendQrRoutesToSubscriptionConfigurationWithoutSendingSettings() {
        var link by mutableStateOf("https://host.example/api/provide/app?key=secret")
        var result by mutableStateOf<SubscriptionQr?>(null)
        var sends = 0
        compose.setContent { WatchTheme {
            SyncSendContent(link, true, send = { _, _ -> sends++ }, onSubscription = { result = it })
        } }
        compose.waitUntil(5_000) { compose.waitForIdle(); result != null }
        assertFalse(result!!.live)
        assertEquals("secret", ServerConfig.parse(result!!.address).key)
        compose.onNodeWithText("发送同步资料").assertDoesNotExist()
        compose.runOnIdle { result = null; link = "https://host.example/api/provide/live?key=secret" }
        compose.waitUntil(5_000) { compose.waitForIdle(); result?.live == true }
        assertTrue(result!!.address.contains("format=m3u"))
        assertEquals(0, sends)
    }

    @Test fun scanningNeverSendsUntilConfirmedAndInvalidPairingClearsPreviousTarget() {
        val pair = SyncPairing("192.168.1.2", 34567, SyncCrypto.random(16).let { okio.ByteString.of(*it).base64Url() }, SyncCrypto.random(32))
        var link by mutableStateOf(pair.link)
        var sends = 0
        compose.setContent { WatchTheme { Box(Modifier.requiredSize(393.dp, 774.dp).background(StudioColors.Television)) {
            SyncSendContent(link, true, send = { target, bytes ->
                assertEquals(pair.host, target.host)
                SettingsTransfer.validate(bytes)
                sends++
            })
        } } }
        compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodesWithText("发送同步资料").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(0, sends); link = "not-a-pairing-link" }
        compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodesWithText("无法读取配对或设置，请刷新接收端二维码后重试").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("发送同步资料").assertDoesNotExist()
        compose.runOnIdle { link = pair.link }
        compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodesWithText("发送同步资料").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("发送同步资料").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.waitForIdle(); sends == 1 }
        compose.onNodeWithText("设置已发送").assertExists()
    }
}
