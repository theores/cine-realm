package com.watchtv.ui

import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.watchtv.AppState
import com.watchtv.Screen
import com.watchtv.data.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1100dp-h1000dp-mdpi")
class DesignSnapshotTest {
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    @Test fun playerSwitchFeedback() {
        compose.setContent { WatchTheme {
            val info = playInfo.copy(url = "file:///offline-switch")
            val session = remember { PlaybackSession(org.robolectric.RuntimeEnvironment.getApplication(),
                info, 0, false, { _, _ -> }).apply { controls = true } }
            DisposableEffect(session) { onDispose { session.player.release() } }
            PlayerScreen(info, 0, false, { _, _ -> }, { _, _ -> }, {}, session = session,
                embedded = true, switching = true, embeddedBack = {})
        } }
        compose.onNodeWithText("正在切换线路").assertExists()
        compose.onNodeWithContentDescription("正在加载").assertExists()
    }
    @get:Rule val compose = createComposeRule()
    private val movies = listOf(
        Movie("0", "幻影特工·极限营救", category = "动作/枪战", year = "2026", remarks = "4K", score = "9.3"),
        Movie("1", "星际迷航·未知边界", category = "科幻冒险", year = "2026", remarks = "独播", score = "9.5"),
        Movie("2", "深海潜航·风暴起源", category = "灾难惊悚", year = "2025", score = "9.1"),
        Movie("3", "庆余年 第三季", category = "古装权谋", score = "9.4"),
        Movie("4", "暗夜迷雾·破晓时刻", category = "悬疑刑侦", score = "9.2"),
        Movie("5", "繁华盛世·商界风云", category = "年代商战", score = "8.9"),
    )
    private val state = AppState(screen = Screen.HOME, configured = true,
        home = Home(banners = listOf(Movie("hero", "《谷雨》第一季·惊蛰初动", category = "悬疑 / 犯罪", remarks = "30集全", score = "9.6"),
            Movie("hero-next", "《幻影特工》", category = "动作", remarks = "4K"), Movie("hero-previous", "《长安幻夜》", category = "古装")),
            shelves = listOf(Shelf("电影", movies, "1"), Shelf("电视剧", movies.map { it.copy(id = "tv-${it.id}") }, "2"))),
        categories = listOf(Category("1", "电影"), Category("2", "电视剧"), Category("3", "综艺"), Category("4", "动漫")),
        page = MoviePage(movies = movies, total = 6, filters = mapOf(
            "area" to listOf(FilterOption("内地", "内地"), FilterOption("中国香港", "中国香港"), FilterOption("欧美", "欧美")),
            "year" to listOf(FilterOption("2026", "2026"), FilterOption("2025", "2025"), FilterOption("2024", "2024")),
            "sort" to listOf(FilterOption("按热度降序", "hits"), FilterOption("按评分降序", "score"), FilterOption("最新上线", "update_stamp")))), category = "1",
        searches = listOf("谷雨", "庆余年3", "星际迷航", "王家卫"), hotKeywords = listOf("谷雨 第一季", "庆余年 第三季", "幻影特工", "星际迷航：深空"))
    private val detailMovie = Movie("detail", "《谷雨》", year = "2026", area = "内地", category = "悬疑/犯罪", remarks = "更新至30集 (完结)", score = "9.2",
        description = "沿海重镇滨江市接连发生数起跨国金融走私洗钱案，经侦支队长带队抽丝剥茧，一场触及权力和金钱深渊的正邪博弈在暴雨将至的清晨展开…")
    private val playInfo = PlayInfo(detailMovie, listOf(
        PlayLine("fast", "蓝光极速源", (1..30).map { Episode("第%02d集".format(it), "") }),
        PlayLine("cloud", "云播 4K 源", (1..30).map { Episode("第%02d集".format(it), "") }),
        PlayLine("backup", "嗅探备用源", (1..30).map { Episode("第%02d集".format(it), "") })), "fast", 0, "fixture://offline")
    private val detailState = state.copy(screen = Screen.DETAIL, detail = playInfo, resumeMs = 765_000,
        history = listOf(WatchRecord(detailMovie, "fast", 0, 765_000, 2_700_000)))
    private val channels = listOf(
        ChannelPresentation("CCTV-1 综合", "央视频道", "正播：今日说法 · 深度破案实录", "4K"),
        ChannelPresentation("CCTV-2 财经", "央视频道", "正播：天下财经 · 实时行情直击", "1080P"),
        ChannelPresentation("CCTV-5+ 体育", "央视频道", "正播：欧冠联赛 精选巅峰对决", "4K超清"),
        ChannelPresentation("CCTV-13 新闻", "央视频道", "正播：新闻直播间 · 国际视点", "1080P"),
        ChannelPresentation("湖南卫视 4K", "各省卫视", "正播：声生不息 · 华语音乐季盛典", "4K"),
        ChannelPresentation("浙江卫视 1080P", "各省卫视", "正播：奔跑吧 · 黄金档精彩放送", "卫视"))

    private fun capture(name: String, wide: Boolean, width: Int = if (wide) 960 else 393,
        height: Int = if (wide) 540 else 774, input: String? = null, typing: String? = null, t9: Boolean = false, playerPanel: String? = null,
        longPressTag: String? = null,
        content: @androidx.compose.runtime.Composable () -> Unit) {
        File("build/outputs/design").mkdirs()
        compose.setContent {
            WatchTheme {
                CompositionLocalProvider(LocalWideMode provides wide, LocalTvMode provides wide, LocalStudioScale provides .5f,
                    LocalStudioClock provides "20:15") {
                    Box(Modifier.requiredSize(width.dp, height.dp)
                        .background(if (wide) StudioColors.Television else Ink).testTag("design-root")) { content() }
                }
            }
        }
        compose.waitForIdle()
        if (input != null) compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(input)
        if (t9) compose.onNodeWithText("T9 键盘").performClick()
        if (typing != null) {
            typing.forEach { compose.onNodeWithText(it.toString()).performClick() }
            compose.mainClock.advanceTimeBy(350)
            compose.waitForIdle()
        }
        if (playerPanel != null) compose.onNodeWithContentDescription(playerPanel).performClick()
        if (longPressTag != null) compose.onNodeWithTag(longPressTag).performTouchInput { longClick() }
        val captureTag = when {
            playerPanel?.startsWith("查看") == true -> "live-programme-dialog"
            else -> "design-root"
        }
        compose.onNodeWithTag(captureTag).captureRoboImage("build/outputs/design/$name.png")
    }
    @Test fun brandStartup() = capture("brand-launch",false) {
        StartupScreen(null,{},{})
    }
    @Test fun brandSetup() = capture("brand-setup",false) {
        val model = androidx.compose.runtime.remember { com.watchtv.AppViewModel(org.robolectric.RuntimeEnvironment.getApplication(),false) }
        AccountPage(AppState(),model,"")
    }
    @Test fun brandSetupWide() = capture("brand-wide",true) {
        val model = androidx.compose.runtime.remember { com.watchtv.AppViewModel(org.robolectric.RuntimeEnvironment.getApplication(),false) }
        AccountPage(AppState(),model,"")
    }
    @Test fun brandLogin() = loginSnapshot("brand-login", true)
    @Test fun brandPublicLogin() = loginSnapshot("brand-public", false)
    private fun loginSnapshot(name: String, restricted: Boolean) {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":{"privateAccess":$restricted,"state":true}}"""))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":{"registrationMode":"open"}}"""))
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            val model = com.watchtv.AppViewModel(app,false)
            val config = com.watchtv.data.ServerConfig.parse(server.url("/").toString())
            model.rememberServer(config)
            capture(name,false) { AccountPage(AppState(),model,config.origin) }
            compose.waitUntil(8000) { compose.onAllNodesWithText("注册新账号").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("design-root").captureRoboImage("build/outputs/design/$name.png")
        }
    }
    @Test fun brandGuest() = capture("brand-guest",false) {
        MobileShell(Screen.MINE,{},{}) { StudioProfileContent(state, {}, {}) }
    }
    @Test fun mobileHome() = capture("mobile-home", false) {
        MobileShell(Screen.HOME, {}, {}) { HomeFeed(state, false, {}, {}, {}) }
    }
    @Test fun mobileSavedHero() = capture("mobile-saved-hero", false) {
        MobileShell(Screen.HOME, {}, {}) { HomeFeed(state.copy(favorites=state.home.banners), false, {}, {}, {}) }
    }
    @Test fun mobileNarrowEpisodes() = capture("mobile-episodes", false, width = 360, height = 920) {
        val episodes = (1..36).map { Episode("第${it}集", "") }
        val detail = playInfo.copy(movie = detailMovie.copy(remarks = "36集全"), lines = playInfo.lines.map { it.copy(episodes = episodes) })
        StudioDetailContent(detailState.copy(detail = detail), {}, {}, {}, { _, _, _ -> })
    }
    @Test fun mobileLibrary() = capture("mobile-library", false) {
        MobileShell(Screen.LIBRARY, {}, {}) { StudioLibraryContent(state, {}, { _, _ -> }, {}, {}, {}) }
    }
    @Test fun televisionHome() = capture("tv-home", true) {
        TvShell(state, {}, {}, remoteControls = false) { HomeFeed(state, true, {}, {}, {}) }
    }
    @Test fun mobileLive() = capture("mobile-live", false) {
        MobileShell(Screen.LIVE, {}, {}) { StudioLiveContent(channels, isPlaying = true) {} }
    }
    @Test fun inlineSynopsis() = capture("detail-inline", false, width = 350) {
        StudioDetailContent(detailState.copy(detail = playInfo.copy(movie = detailMovie.copy(description = detailMovie.description.repeat(3)))), {}, {}, {}, { _, _, _ -> })
    }
    @Test fun mobileDetail() = capture("mobile-detail", false) {
        StudioDetailContent(detailState, {}, {}, {}, { _, _, _ -> })
    }
    @Test fun mobilePlayer() = capture("mobile-player", false, width = 792, height = 393) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(0xFF0D1B2A), androidx.compose.ui.graphics.Color(0xFF1B263B))))) {
            StudioPlayerChrome(playInfo, 1_112_000, 2_700_000, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> })
        }
    }
    @Test fun liveFullscreenModernLayout() = capture("live-fullscreen-0.7.7", true, width = 960, height = 540) {
        val now = EpgXml.time("20261128193000 +0800")!!
        val channel = LiveChannel("c2", "CCTV-2 财经", "央视频道", "", listOf("file:///fixture"))
        val schedule = ChannelSchedule(emptyList(), "", listOf(EpgProgramme(now - 1800000, now + 1800000, "经济信息联播"),
            EpgProgramme(now + 1800000, now + 3600000, "经济半小时")))
        CompositionLocalProvider(LocalLiveGuide provides LiveGuideUiState(mapOf(channel.id to schedule), nowMs = now)) {
            StudioPlayerChrome(channel.playInfo(), 0, 0, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> },
                liveChannels = listOf(channel, channel.copy(id = "c1", name = "CCTV-1 综合")))
        }
    }
    @Test fun liveFullscreenUnavailableStatus() = capture("live-failure-0.7.7", true, width = 792, height = 393) {
        val now = EpgXml.time("20261128193000 +0800")!!
        val channel = LiveChannel("c2", "CCTV-2 财经", "央视频道", "", listOf("file:///fixture"))
        CompositionLocalProvider(LocalLiveGuide provides LiveGuideUiState(mapOf(channel.id to ChannelSchedule(emptyList(), "",
            listOf(EpgProgramme(now - 1800000, now + 1800000, "经济信息联播")))), nowMs = now)) {
            StudioPlayerChrome(channel.playInfo(), 0, 0, false, 1f, true, {}, "所有线路均不可用，请手动重试", {}, {}, {}, {}, {}, {}, { _, _ -> }, liveChannels = listOf(channel))
        }
    }
    @Test fun mobileLiveIdlePicture() = capture("live-idle-0.7.7", false) {
        MobileShell(Screen.LIVE, {}, {}) { StudioLiveContent(channels) {} }
    }
    @Test fun televisionLivePlayerChannels() = capture("tv-live-player-channels", true, playerPanel = "频道列表") {
        val live = (1..12).map { com.watchtv.data.LiveChannel("c$it", "CCTV-$it", if (it < 10) "央视频道" else "各省卫视", "", listOf("file:///fixture-$it")) }
        StudioPlayerChrome(live[0].playInfo(), 0, 0, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> }, liveChannels = live)
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun playerModernSettings() = capture("player-modern-settings", false, width = 792, height = 393, playerPanel = "播放设置") {
        val session = remember { PlaybackSession(org.robolectric.RuntimeEnvironment.getApplication(), playInfo.copy(url = "file:///offline-player-settings"), 765_000, false, { _, _ -> }) }
        DisposableEffect(session) { onDispose { session.player.release() } }
        StudioPlayerChrome(playInfo, 765_000, 2_700_000, false, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> }, session = session)
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun playerDanmakuControls078() = capture("player-danmaku-settings-078", false, width = 1100, height = 600, playerPanel = "弹幕设置") {
        val current = remember { PlaybackSession(org.robolectric.RuntimeEnvironment.getApplication(), playInfo, 1000, false, { _, _ -> }, prepareImmediately = false).apply {
            position = 1000; buffering = false
        } }
        DisposableEffect(current) { onDispose { current.player.release() } }
        Box(Modifier.fillMaxSize()) {
            DanmakuOverlay(current, listOf(DanmakuComment(0, "弹幕已显示", 0xFFFFFFFF, 1, true)))
            StudioPlayerChrome(playInfo, 1000, 2_700_000, false, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> }, session = current, danmakuStatus = "共168条弹幕")
        }
    }
    @Test fun detailReferenceSortedLines078() = capture("detail-probe-reference-078", false) {
        StudioDetailContent(detailState.copy(lineProbes = mapOf("fast" to ProbedLine("fast", 320), "cloud" to ProbedLine("cloud", 60), "backup" to ProbedLine("backup", error = "超时")),
            lineProbeEpisodes = mapOf("fast" to -1, "cloud" to -1, "backup" to -1), probingLines = true), {}, {}, {}, { _, _, _ -> })
    }
    @Test fun televisionSettingsFocus() {
        lateinit var input: androidx.compose.ui.input.InputModeManager
        capture("tv-settings-focus",true) {
            input = androidx.compose.ui.platform.LocalInputModeManager.current
            Box(Modifier.fillMaxSize().padding(24.dp)) { StudioSettingsContent(state, {}, {}) }
        }
        compose.runOnIdle { input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("操作效果反馈"))
        compose.onNodeWithText("操作效果反馈").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText("操作效果反馈").assertIsFocused()
        compose.onNodeWithTag("design-root").captureRoboImage("build/outputs/design/tv-settings-focus.png")
    }

    @Test fun mobileSettings() = capture("mobile-settings", false) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.height(48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                CircularBackButton({})
                androidx.compose.material3.Text("应用设置", Modifier.padding(start = 12.dp))
            }
            StudioSettingsContent(state, {}, {})
        }
    }
    private val member = com.watchtv.data.Viewer(7, "alex", "海盐汽水", "alex@example.org", false)
    @Test fun tabletHome() = capture("tablet-home", true, width = 1024, height = 768) {
        CompositionLocalProvider(LocalTvMode provides false, LocalStudioScale provides (1024f/1920f)) {
            TvShell(state, {}, {}, remoteControls = false) { HomeFeed(state, true, {}, {}, {}) }
        }
    }
    @Test fun tabletSeries() = widePreview(true)
    @Test fun tabletMovie() = widePreview(false)

    private fun widePreview(series: Boolean) = capture(if (series) "wide-series" else "wide-movie", true, width = 1100, height = 500) {
        val film = Movie("featured", if (series) "此刻的生活" else "七犬特攻·沙漠惊天",
            category = if (series) "国产剧" else "喜剧片", episodeCount = if (series) 30 else null,
            year = "2026", description = "这是一段轮播简介，用于对比集数标签显示和隐藏时各行的位置。", director = "导演甲", actor = "演员乙")
        val preview = state.copy(home = state.home.copy(banners = listOf(film) + movies.take(5)))
        CompositionLocalProvider(LocalTvMode provides false, LocalStudioScale provides .6f) {
            TvShell(preview, {}, {}, remoteControls = false) { HomeFeed(preview, true, {}, {}, {}) }
        }
    }
    @Test fun mobileProfile() = capture("mobile-profile", false) {
        MobileShell(Screen.MINE, {}, {}) { StudioProfileContent(state.copy(viewer=member, favorites = movies.take(4)), {}, {}, {}, onAccount = {}, signOut = {}) }
    }
    @Test fun accountEmpty() = capture("profile-empty", false) {
        MobileShell(Screen.MINE, {}, {}) { StudioProfileContent(state.copy(viewer=member), {}, {}, {}, onAccount = {}, signOut = {}) }
    }
    @Test fun accountTv() = capture("profile-tv", true) {
        TvShell(state.copy(screen=Screen.MINE), {}, {}, remoteControls = false) {
            StudioProfileContent(state.copy(viewer=member), {}, {}, {}, onAccount = {}, signOut = {})
        }
    }
    @Test fun accountPassword() = capture("profile-password", false) {
        val model = androidx.compose.runtime.remember { com.watchtv.AppViewModel(org.robolectric.RuntimeEnvironment.getApplication(), false) }
        androidx.compose.foundation.layout.Column {
            SecondaryPageHeader("修改密码", {})
            AccountPage(state.copy(screen=Screen.PASSWORD, viewer=member), model)
        }
    }
    @Test fun accountEdit() = capture("profile-edit", false) {
        val model = androidx.compose.runtime.remember { com.watchtv.AppViewModel(org.robolectric.RuntimeEnvironment.getApplication(), false) }
        androidx.compose.foundation.layout.Column {
            SecondaryPageHeader("编辑资料", {}, androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() })
            AccountPage(state.copy(screen=Screen.PROFILE, viewer=member), model)
        }
    }
    @Test fun mobileHistoryGrid() = capture("mobile-history-grid", false) {
        val records = movies.take(6).mapIndexed { index, movie -> WatchRecord(movie, "a", index, (index + 1) * 120_000L, 2_700_000) }
        Column { Row(Modifier.height(48.dp)) { CircularBackButton({}); androidx.compose.material3.Text("观看历史") }
            StudioHistoryContent(state.copy(history = records), {}, {}) }
    }
    @Test fun mobileHistoryDeleteOverlay() = capture("mobile-history-delete", false, longPressTag = "history:detail") {
        StudioHistoryContent(state.copy(history = detailState.history), {}, {}, onBack = {})
    }
    @Test fun mobileFeedback() = capture("mobile-feedback", false) {
        StudioProfileContent(state, {}, {}, onRemoveFavorite = {})
        FeedbackPill("已是最新版本") {}
        FeedbackPill("已取消收藏", "favorite", undo = {}) {}
    }
    @Test fun landscapeHistoryGrid() = capture("wide-history-grid", true) {
        val records = movies.take(12).mapIndexed { index, movie -> WatchRecord(movie, "a", index, (index + 1) * 120_000L, 2_700_000) }
        TvShell(state.copy(screen = Screen.HISTORY), {}, {}, remoteControls = false) {
            StudioHistoryContent(state.copy(history = records), {}, {})
        }
    }
    @Test fun mobileSearchIdle() = capture("mobile-search-idle", false) {
        StudioSearchContent(state, { _, _ -> }, {}, {}, {}, {}, {})
    }
    @Test fun mobileSearchSuggest() = capture("mobile-search-suggest", false, input = "谷") {
        StudioSearchContent(state, { _, _ -> }, {}, {}, {}, {}, {})
    }
    @Test fun mobileSearchResults() = capture("mobile-search-results", false) {
        StudioSearchContent(state.copy(keyword = "谷雨", page = MoviePage(movies = listOf(detailMovie, movies.first()), total = 2)), { _, _ -> }, {}, {}, {}, {}, {})
    }
    @Test fun televisionLibrary() = capture("tv-library", true) {
        TvShell(state.copy(screen = Screen.LIBRARY), {}, {}, remoteControls = false) { StudioLibraryContent(state, {}, { _, _ -> }, {}, {}, {}) }
    }
    @Test fun televisionLiveProgrammeGuide() = capture("tv-live-guide", true) {
        val now = EpgXml.time("20261128123000 +0800")!!
        val schedule = ChannelSchedule(listOf("CCTV-2"), "", listOf(
            EpgProgramme(now - 3_600_000, now - 1_800_000, "财经观察"),
            EpgProgramme(now - 1_800_000, now + 1_800_000, "经济半小时"),
            EpgProgramme(now + 1_800_000, now + 3_600_000, "财经报道")))
        CompositionLocalProvider(LocalLiveGuide provides LiveGuideUiState(nowMs = now)) {
            LiveGuideDialog("CCTV-2", emptyList(), schedule, "") {}
        }
    }
    @Test fun playerCastControls() = capture("player-cast-controls", false, width = 792, height = 393) {
        val device = com.watchtv.data.cast.CastDevice("tv", "客厅电视", "http://192.168.1.8/root", "192.168.1.8", "http://192.168.1.8/control", "urn:schemas-upnp-org:service:AVTransport:1")
        val controls = CastControls(true, com.watchtv.data.cast.CastState(active = true, device = device,
            media = com.watchtv.data.cast.CastMedia(playInfo, 765_000, 2_700_000, true), positionMs = 765_000, durationMs = 2_700_000, positionKnown = true, playing = true))
        CompositionLocalProvider(LocalCastControls provides controls) {
            Box(Modifier.fillMaxSize()) {
                CastPlaybackHud(controls, Modifier.align(androidx.compose.ui.Alignment.Center))
                StudioPlayerChrome(playInfo, 765_000, 2_700_000, true, 1f, true, {}, null, {}, {}, {}, {}, {}, {}, { _, _ -> })
            }
        }
    }
    @Test fun managedHomeCategories() = capture("managed-home", false) {
        val home = Home(shelves = listOf(Shelf("编辑精选", movies, id = "selected", kind = "recommend"),
            Shelf("本周热门电影", movies, "1", "films")), navigation = listOf(Category("1", "电影"), Category("3", "综艺")))
        MobileShell(Screen.HOME, {}, {}) { HomeFeed(state.copy(home = home), false, {}, {}, {}) }
    }
    @Test fun televisionLive() = capture("tv-live", true) {
        TvShell(state.copy(screen = Screen.LIVE), {}, {}, remoteControls = false) { StudioLiveContent(channels) {} }
    }
    @Test fun televisionDetail() = capture("tv-detail", true) {
        StudioDetailContent(detailState.copy(resumeMs = 930_000), {}, {}, {}, { _, _, _ -> })
    }
    @Test fun televisionSearchIdle() = capture("tv-search-idle", true) {
        StudioSearchContent(state.copy(screen = Screen.SEARCH), { _, _ -> }, {}, {}, {}, {}, {})
    }
    @Test fun televisionSearchWide() = capture("tv-search-wide", true, width = 1100, height = 480) {
        val model = remember { com.watchtv.AppViewModel(org.robolectric.RuntimeEnvironment.getApplication(), false) }
        WatchApp(state.copy(screen = Screen.SEARCH), model, true)
    }
    @Test fun televisionSearchTyping() = capture("tv-search-typing", true, typing = "GY") {
        StudioSearchContent(state.copy(screen = Screen.SEARCH), { _, _ -> }, {}, {}, {}, {}, {})
    }
    @Test fun televisionSearchT9() = capture("tv-search-t9", true, t9 = true) {
        StudioSearchContent(state.copy(screen = Screen.SEARCH), { _, _ -> }, {}, {}, {}, {}, {})
    }
    @Test fun televisionSearch() = capture("tv-search", true) {
        val result = state.copy(screen = Screen.SEARCH, keyword = "谷雨", page = MoviePage(movies = listOf(detailMovie, movies.first()), total = 2,
            sources = listOf(SearchSource("a", "影视源甲"), SearchSource("b", "影视源乙"))))
        TvShell(result, {}, {}, remoteControls = false) { StudioSearchContent(result, { _, _ -> }, {}, {}, {}, {}, {}) }
    }
}
