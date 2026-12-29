package com.watchtv
import com.watchtv.data.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import androidx.compose.ui.test.junit4.createComposeRule
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.coroutines.flow.MutableStateFlow

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33])
class RecoveryTest {
  @get:Rule val compose = createComposeRule()
  val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
  val client = OkHttpClient.Builder().addInterceptor { chain ->
    val url = chain.request().url
    val line = url.queryParameter("playFrom")
    val page = url.queryParameter("current")
    calls.add(line ?: page ?: "metadata")
    val result = if (line!=null)
      """{"code":0,"data":{"detail":{"id":"1","name":"title","list":[{"id":"A","linkList":[{"link":"https://example.org/a"}]},{"id":"B","linkList":[{"link":"https://example.org/b"}]}]},"currentPlayFrom":"$line"}}"""
    else if (page == null) """{"tag_name":"v2099.0.0","assets":[{"name":"cine-realm-2099.0.0.apk","browser_download_url":"https://github.com/${BuildConfig.REPO}/releases/download/v2099.0.0/cine-realm-2099.0.0.apk","size":128,"digest":"sha256:${"b".repeat(64)}"}]}"""
    else """{"code":0,"data":{"page":{"current":$page,"pageCount":3},"list":[{"id":"1","name":"first"}]}}"""
    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if(page=="3" && calls.size==1)503 else 200)
      .message("mock").body(result.toResponseBody()).build()
  }.build()
  val app get() = RuntimeEnvironment.getApplication()
  fun model(s:AppState): AppViewModel {
    val m = AppViewModel(app,false)
    fun field(k:String) = m.javaClass.getDeclaredField(k).apply { isAccessible = true }
    field("api").set(m,EcoHubApi(ServerConfig("https://example.org"),"test",client))
    (field("mutable").get(m) as MutableStateFlow<AppState>).value=s
    return m
  }
  @Test fun laterThenManualFindsNewerRelease() {
    val u = AppUpdates(app,client)
    val old = Release("1.0.20",1000020,"","",100,"a".repeat(64))
    u.state.value=UpdateState(Step.Ready,old)
    u.dismiss(Step.Ready)
    compose.runOnIdle { u.checkForUpdates(true) }
    compose.waitUntil(10000){compose.waitForIdle();u.state.value?.step != Step.Checking}
    assertEquals("2099.0.0",u.state.value?.release?.version)
    assertEquals(Step.Available,u.state.value?.step)
    assertEquals(listOf("metadata"),calls.toList())
  }
  @Test fun offlineCheckKeepsDeferredRelease() {
    val u = AppUpdates(app,OkHttpClient.Builder().addInterceptor { throw java.io.IOException() }.build())
    val old = Release("1.0.20",1000020,"","",100,"a".repeat(64))
    u.state.value=UpdateState(Step.Ready,old)
    u.dismiss(Step.Ready)
    compose.runOnIdle { u.checkForUpdates(true) }
    compose.waitUntil(10000){compose.waitForIdle();u.state.value?.step != Step.Checking}
    assertEquals(old,u.state.value?.release)
    assertEquals(Step.Ready,u.state.value?.step)
    assertFalse(u.state.value!!.hidden)
  }
  @Test fun retryThirdPageKeepsSecond() {
    val m=model(AppState(screen=Screen.LIBRARY,categories=listOf(Category("1","series")),category="1",
       page=MoviePage(listOf(Movie("2","second")),2,3)))
    compose.runOnIdle { m.nextPage() }
    compose.waitUntil(10000){compose.waitForIdle();m.state.value.pageError!=null}
    compose.runOnIdle { m.retry() }
    compose.waitUntil(10000){compose.waitForIdle();!m.state.value.busy}
    assertEquals(listOf("3","3"),calls.toList())
    assertEquals(3,m.state.value.page.current)
    assertEquals(listOf("2","1"),m.state.value.page.movies.map { it.id })
  }
  @Test fun repeatedPlaybackFailuresStopAfterBothLines() {
    val lines=listOf("A","B").map { PlayLine(it,it,listOf(Episode("1","https://example.org/$it"))) }
    val p=PlayInfo(Movie("1","title"),lines,"A",0,"https://example.org/a")
    val m=model(AppState(screen=Screen.PLAYER,detail=p,vodAutoSwitch=true))
    repeat(4) {
      compose.runOnIdle {
        m.onVodPlaybackFailure(m.state.value.detail!!, PlaybackSnapshot(5000,true))
      }
      compose.waitUntil(10000){compose.waitForIdle();!m.state.value.busy}
    }
    assertEquals(listOf("B"),calls.toList())
  }
}
