package com.watchtv
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.watchtv.data.*
import com.watchtv.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33])
class Recovery121Test {
    @get:Rule val compose = createComposeRule()
    val app get() = RuntimeEnvironment.getApplication()
    val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val config = ServerConfig("https://example.org",viewerId=9)
    private fun inject(model:AppViewModel, key:String, value:Any) {
        model.javaClass.getDeclaredField(key).apply { isAccessible=true }.set(model,value)
    }
    private fun model(state:AppState, code:Int, recover:Boolean=false):AppViewModel {
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            requests.add(req.method+" "+req.url.encodedPath)
            Response.Builder().request(req).code(if (recover && requests.size > 1) 200 else code).protocol(Protocol.HTTP_1_1).message("mock")
                .body((if (recover && requests.size > 1) """{"code":0}""" else """{"code":$code,"msg":"模拟操作失败"}""").toResponseBody()).build()
        }.build()
        val m=AppViewModel(app,false)
        inject(m,"api",EcoHubApi(config,"test",client))
        inject(m,"cloud",ViewerApi(config,base=client))
        @Suppress("UNCHECKED_CAST")
        val stateFlow = m.javaClass.getDeclaredField("mutable").apply { isAccessible=true }.get(m) as MutableStateFlow<AppState>
        stateFlow.value = state
        return m
    }
    private val movie=Movie("33","测试影片")
    private val viewer=Viewer(9,"actor","test","",false)
    @Test fun slowProgressDoesNotBlockPlaybackOrSeekAfterItStarts() {
        val release = java.util.concurrent.CountDownLatch(1)
        val started = java.util.concurrent.CountDownLatch(1)
        val finished = java.util.concurrent.CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val body = if (chain.request().url.encodedPath.endsWith("/history")) {
                started.countDown()
                release.await(30, java.util.concurrent.TimeUnit.SECONDS)
                finished.countDown()
                """{"code":0,"data":[{"id":"33","mid":"33","revision":"1","sourceId":"A","currentTime":90,"duration":900}]}"""
            } else """{"code":0,"data":{"detail":{"id":"33","name":"title","list":[{"id":"A","linkList":[{"link":"https://example.org/a"}]}]},"currentPlayFrom":"A"}}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("mock").body(body.toResponseBody()).build()
        }.build()
        val m = model(AppState(screen=Screen.HOME,viewer=viewer,autoPreferLine=false),200)
        inject(m,"api",EcoHubApi(config,"test",client))
        inject(m,"cloud",ViewerApi(config,base=client))
        try {
            compose.runOnIdle { m.playMovie(movie) }
            compose.waitUntil(10000) { compose.waitForIdle(); started.count == 0L }
            // ViewModel timeouts use the Android main looper, separate from Compose's frame clock.
            compose.runOnIdle {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                    .idleFor(850, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            compose.waitUntil(10000) { compose.waitForIdle(); !m.state.value.busy }
            assertEquals(m.state.value.error, Screen.PLAYER, m.state.value.screen)
            assertTrue(m.state.value.syncMessage.orEmpty().contains("暂停同步"))
            assertEquals(1L,release.count)
            assertEquals("https://example.org/a",m.state.value.detail?.url)
            release.countDown()
            compose.waitUntil(5000) { finished.count == 0L && client.dispatcher.runningCallsCount() == 0 }
            compose.waitForIdle()
            assertEquals(0L,m.state.value.resumeMs)
        } finally { release.countDown() }
    }
    @Test fun automaticSwitchStopsOnExpiredSession() {
        val lines=listOf("A","B","C").map { PlayLine(it,it,listOf(Episode("1","https://example.org/$it"))) }
        val p=PlayInfo(movie,lines,"A",0,"https://example.org/A")
        val m=model(AppState(screen=Screen.PLAYER,viewer=viewer,detail=p,vodAutoSwitch=true),401)
        compose.runOnIdle { m.onVodPlaybackFailure(p,PlaybackSnapshot(8000,true)) }
        compose.waitUntil(10000){ compose.waitForIdle(); !m.state.value.busy }
        assertEquals(1,requests.size)
        assertTrue(m.state.value.signedOut)
    }
    @Test fun historyDeleteFailureOffersRetryOnSamePage() {
        val m=model(AppState(screen=Screen.HISTORY,viewer=viewer,history=listOf(WatchRecord(movie,"A",0,5000,10000))),503,recover=true)
        compose.setContent { WatchTheme { StudioHistoryContent(m.state.collectAsState().value,{},m::clearHistory,m::removeHistory,onRetryDeletion=m::retryHistoryDeletion) } }
        compose.runOnIdle { m.removeHistory("33") }
        compose.waitUntil(10000){ compose.waitForIdle(); m.state.value.failedHistoryCount==1 }
        assertFalse(m.state.value.failedHistoryClear)
        assertEquals("DELETE /api/account/history/33",requests.single())
        compose.onNodeWithTag("history:33").assertExists()
        compose.onNodeWithText("1 条观看记录删除失败").assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(10000){compose.waitForIdle(); m.state.value.history.isEmpty()}
        assertEquals(2,requests.size)
        assertEquals(0,m.state.value.failedHistoryCount)
    }
    @Test fun firstGuestLoginOpensBeforeHomeResponds() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val home = java.util.concurrent.CountDownLatch(1)
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            val data=when {
                req.url.encodedPath.endsWith("/config/basic") -> """{"state":1,"privateAccess":false}"""
                req.url.encodedPath.endsWith("/home") -> {
                    home.countDown()
                    gate.await(15,java.util.concurrent.TimeUnit.SECONDS)
                    """{"banners":[],"list":[]}"""
                }
                else -> "[]"
            }
            Response.Builder().request(req).code(200).protocol(Protocol.HTTP_1_1).message("mock")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        val m=AppViewModel(app,false)
        val owner=androidx.lifecycle.ViewModelStore().apply { put("view",m) }
        lateinit var task:kotlinx.coroutines.Job
        lateinit var scope:kotlinx.coroutines.CoroutineScope
        compose.setContent { scope=androidx.compose.runtime.rememberCoroutineScope() }
        try {
            compose.runOnIdle {
                task=scope.launch { m.connectAccount(ViewerApi(config.copy(viewerId=0),base=client)) }
            }
            compose.waitUntil(10000){ compose.waitForIdle(); home.count == 0L }
            compose.waitUntil(8000){compose.waitForIdle();task.isCompleted}
            assertEquals(Screen.HOME,m.state.value.screen)
            assertTrue(m.state.value.loadingHome)
            gate.countDown()
            compose.waitUntil(10000){compose.waitForIdle(); task.isCompleted}
            assertEquals(Screen.HOME,m.state.value.screen)
        } finally {gate.countDown();compose.runOnIdle { owner.clear() }}
    }
    @Config(qualifiers = "w960dp-h540dp-land-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun libraryDetailBackRestoresFocusedCardAndTabChangeStartsAtTop() {
        val titles = (0..79).map { Movie("m$it", "影片$it") }
        val m = model(AppState(screen = Screen.LIBRARY, category = "1", categories = listOf(Category("1", "电影")),
            page = MoviePage(titles), autoLoad = false, pageEntries = mapOf("LIBRARY" to 1)), 503)
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            input = androidx.compose.ui.platform.LocalInputModeManager.current
            WatchTheme { WatchApp(m.state.collectAsState().value, m, true) }
        }
        compose.runOnIdle { input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
        compose.onNodeWithTag("library-grid").performScrollToIndex(41)
        val selected = compose.onNodeWithText("影片42")
        selected.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        selected.assertIsFocused().performClick()
        compose.runOnIdle {
            assertEquals(Screen.DETAIL, m.state.value.screen)
            m.back()
        }
        selected.assertIsDisplayed().assertIsFocused()
        compose.runOnIdle { m.navigate(Screen.MINE) }
        compose.onNodeWithTag("library-grid").assertDoesNotExist()
        compose.runOnIdle { m.navigate(Screen.LIBRARY) }
        compose.onNodeWithText("影片0").assertIsDisplayed()
        selected.assertDoesNotExist()
    }

    @Test fun retainedLibraryReissuesCancelledPageOnce() {
        val s=AppState(screen=Screen.LIBRARY,category="1", categories=listOf(Category("1","电影")),
            page=MoviePage(listOf(movie),1,3),pageEntries=mapOf("LIBRARY" to 1))
        val gate=java.util.concurrent.CountDownLatch(1)
        val calls=java.util.concurrent.atomic.AtomicInteger()
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            gate.await(15,java.util.concurrent.TimeUnit.SECONDS)
            Response.Builder().request(chain.request()).code(503).protocol(Protocol.HTTP_1_1).message("mock")
                .body("{}".toResponseBody()).build()
        }.build()
        val m=model(s,503)
        inject(m,"api",EcoHubApi(config,"test",client))
        m.javaClass.getDeclaredField("cloud").apply{isAccessible=true}.set(m,null)
        val more=java.util.concurrent.atomic.AtomicInteger()
        compose.setContent {
            val current=m.state.collectAsState().value
            val active=current.screen==Screen.LIBRARY
            WatchTheme { androidx.compose.runtime.CompositionLocalProvider(LocalPageActive provides active,
                LocalWideMode provides true,LocalTvMode provides true) {
                StudioLibraryContent(if(active) current else s.copy(busy=true),{}, {_,_->}, {},
                    {more.incrementAndGet(); m.nextPage()},m::retryLibrary)
            }}
        }
        try {
            compose.waitUntil(8000){compose.waitForIdle();calls.get()==1}
            compose.runOnIdle { m.navigate(Screen.LIVE) }
            compose.waitForIdle()
            compose.runOnIdle { m.navigate(Screen.LIBRARY) }
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals(s.page,m.state.value.page)
                assertEquals(2,m.state.value.pageEntries["LIBRARY"])
                assertTrue(m.state.value.busy)
                assertNull(m.state.value.pageError)
                assertEquals(2,more.get())
            }
            compose.onNodeWithText("重试").assertDoesNotExist()
        } finally {compose.runOnIdle {m.navigate(Screen.LIVE)};gate.countDown()}
    }
    @Test fun nowOnlyChannelIsReplenishedWithoutReloadingXml() {
        val owner=androidx.lifecycle.ViewModelStore()
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val now=System.currentTimeMillis()/1000
            val fmt=java.text.SimpleDateFormat("yyyyMMddHHmmss Z",java.util.Locale.US)
            val from=fmt.format(java.util.Date((now-120)*1000))
            val until=fmt.format(java.util.Date((now+3600)*1000))
            val count=java.util.concurrent.atomic.AtomicInteger()
            server.dispatcher=object:okhttp3.mockwebserver.Dispatcher(){
                override fun dispatch(req:okhttp3.mockwebserver.RecordedRequest):okhttp3.mockwebserver.MockResponse{
                    val data=when(req.requestUrl!!.encodedPath){
                        "/api/live/channels" -> """{"channels":[{"key":"k","name":"频道A","tvgId":"a","streams":[{"url":"https://example.org/live"}]}]}"""
                        "/api/live/epg/now" -> {
                            if (count.incrementAndGet() > 1)
                                """{"k":{"current":{"start":${now-2},"end":${now+300},"title":"更新节目"}}}"""
                            else """{"k":{"current":{"start":${now-120},"end":${now+60},"title":"节目1"},"next":{"start":${now+60},"end":${now+180},"title":"节目2"}}}"""
                        }
                        "/api/provide/live/epg.xml" -> return okhttp3.mockwebserver.MockResponse().setBody(
                            """<tv><channel id="b"><display-name>频道B</display-name></channel><programme channel="b" start="$from" stop="$until"><title>节目B</title></programme></tv>""")
                        else -> return okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                    }
                    return okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":$data}""")
                }
            }
            server.start()
            val site=ViewerApi(ServerConfig(server.url("/").toString().trimEnd('/')))
            lateinit var vm:LiveSourceViewModel
            try {
                compose.runOnIdle {vm=LiveSourceViewModel(app);owner.put("epg",vm);vm.bindSite(site)}
                compose.waitUntil(10000){compose.waitForIdle();!vm.state.value.busy && vm.state.value.channels.size==1}
                compose.runOnIdle {vm.refreshGuides(false)}
                compose.waitUntil(10000){compose.waitForIdle();!vm.state.value.epgBusy && vm.state.value.schedules.size==1}
                val schedule=vm.state.value.schedules.values.single()
                assertEquals("节目1",schedule.current(now*1000)?.title)
                assertNull(schedule.current((now+300)*1000))
                assertEquals(4*3600000L,vm.state.value.guideRefreshIntervalMs())
                val key=vm.state.value.channels.single().id
                val next=vm.javaClass.getDeclaredField("nextLookup").apply{isAccessible=true}
                @Suppress("UNCHECKED_CAST")
                val lookups=next.get(vm) as MutableMap<String,Long>
                compose.runOnIdle {
                    lookups[key]=0L
                    // Simulate expiry of the two-programme snapshot.
                    val field=vm.javaClass.getDeclaredField("mutable").apply{isAccessible=true}
                    @Suppress("UNCHECKED_CAST")
                    val state=field.get(vm) as MutableStateFlow<LiveState>
                    state.value=state.value.copy(schedules=emptyMap())
                    vm.refreshGuides(false)
                    vm.refreshGuides(false)
                }
                compose.waitUntil(10000){compose.waitForIdle();vm.state.value.schedules[key]?.programmes?.firstOrNull()?.title=="更新节目"}
                assertEquals(2,count.get())
                assertEquals(4,server.requestCount)
            } finally {compose.runOnIdle {owner.clear()}}
        }
    }
    @Test fun stableLivePlaybackRestoresOtherLines() {
        val m=AppViewModel(app,false)
        val first=LiveChannel("x","测试频道","电视","",listOf("https://example.org/a","https://example.org/b")).playInfo()
        m.playLive(first)
        assertTrue(m.onLivePlaybackFailure(first,m.state.value.liveAttemptId,"error"))
        val second=m.state.value.livePlayback!!
        m.onLivePlaybackReady(second,m.state.value.liveAttemptId)
        m.onLiveStable(second,m.state.value.liveAttemptId)
        assertTrue(m.onLivePlaybackFailure(second,m.state.value.liveAttemptId,"error"))
        assertEquals(first.lineId,m.state.value.livePlayback?.lineId)
    }
    @Test fun offlineCheckKeepsPausedTransferAheadOfOlderPackage() {
        val u=AppUpdates(app,OkHttpClient.Builder().addInterceptor { throw java.io.IOException() }.build())
        val old=Release("1.0.22",1000022,"","",100,"a".repeat(64))
        val next=Release("1.0.23",1000023,"","",100,"b".repeat(64))
        u.state.value=UpdateState(Step.Ready,old)
        u.dismiss(Step.Ready)
        u.state.value=UpdateState(Step.Downloading,next,62)
        u.pause()
        u.dismiss(Step.Paused)
        compose.runOnIdle { u.checkForUpdates(true) }
        compose.waitUntil(10000){ compose.waitForIdle(); u.state.value?.step!=Step.Checking }
        assertEquals(Step.Paused,u.state.value?.step)
        assertEquals(next,u.state.value?.release)
        assertEquals(62,u.state.value?.progress)
        u.close()
    }
}
