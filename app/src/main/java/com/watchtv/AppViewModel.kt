package com.watchtv

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.watchtv.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import androidx.compose.runtime.Immutable

enum class Screen { STARTUP, SETUP, HOME, LIBRARY, LIVE, LIVE_SOURCES, LIVE_PLAYER, SEARCH, MINE, HISTORY, PROFILE, PASSWORD, DEVICES, SETTINGS, DETAIL, PLAYER, SYNC }

private val browseScreens = setOf(Screen.HOME, Screen.LIBRARY, Screen.SEARCH)

fun pageKey(screen: Screen): String = screen.name

internal fun AppState.nextPageEntries(screen: Screen): Map<String, Int> {
    val key = pageKey(screen)
    return pageEntries + (key to ((pageEntries[key] ?: 0) + 1))
}

@Immutable
data class AppState(
    val screen: Screen = Screen.STARTUP,
    val restoringNavigation: Boolean = false,
    val announcement: SiteAnnouncement? = null,
    val startupStage: StartupStage = StartupStage.CONNECTING,
    val categoryError: String? = null,
    val viewer: Viewer? = null,
    val syncMessage: String? = null,
    val configured: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val server: String = "",
    val home: Home = Home(),
    val loadingHome: Boolean = false,
    val restoringViewer: Boolean = false,
    val homeError: String? = null,
    val categories: List<Category> = emptyList(),
    val category: String = "",
    val filters: Map<String, String> = emptyMap(),
    val page: MoviePage = MoviePage(),
    val pageError: String? = null,
    val searchSession: Int = 0,
    val keyword: String = "",
    val source: String = "",
    val hotKeywords: List<String> = emptyList(),
    val searches: List<String> = emptyList(),
    val detail: PlayInfo? = null,
    val resumeMs: Long = 0,
    val favorites: List<Movie> = emptyList(),
    val history: List<WatchRecord> = emptyList(),
    val removingFavorites: Set<String> = emptySet(),
    val removingHistory: Set<String> = emptySet(),
    val failedHistoryCount: Int = 0,
    val failedHistoryClear: Boolean = false,
    val historyPending: Boolean = false,
    val autoNext: Boolean = true,
    val detailAutoPlay: Boolean = true,
    val autoPreferLine: Boolean = true,
    val lineProbes: Map<String, ProbedLine> = emptyMap(),
    val lineProbeEpisodes: Map<String, Int> = emptyMap(),
    val lineProbeCompletion: Int = 0,
    val probingLines: Boolean = false,
    val lineChoiceMessage: String = "",
    val autoLoad: Boolean = true,
    val playerClockMode: PlayerClockMode = PlayerClockMode.HOURLY,
    val audioDecoderMode: AudioDecoderMode = AudioDecoderMode.AUTO,
    val playerPreferences: PlayerPreferences = PlayerPreferences(),
    val interactionEffects: Boolean = true,
    val vodAutoSwitch: Boolean = false,
    val liveAutoSwitch: Boolean = true,
    val startInLive: Boolean = false,
    val liveAttemptId: Int = 0,
    val liveSwitchMessage: String = "",
    val backNavigationId: Int = 0,
    val libraryShelfEntry: Int = -1,
    val pageEntries: Map<String, Int> = emptyMap(),
    val pageTopRequests: Map<String, Int> = emptyMap(),
    val playbackSnapshot: PlaybackSnapshot? = null,
    val danmaku: List<DanmakuComment> = emptyList(),
    val danmakuMedia: PlayInfo? = null,
    val danmakuStatus: String = "",
    val detailPlaybackRequested: Boolean = false,
    val livePlayback: PlayInfo? = null,
    val cacheSizeBytes: Long? = null,
    val settingsRevision: Int = 0,
    val signedOut: Boolean = false,
    val sourceSavedRevision: Int = 0,
)

class AppViewModel @JvmOverloads constructor(application: Application, startOnCreate: Boolean = true,
    private val probeLines: (suspend (EcoHubApi, PlayInfo) -> List<ProbedLine>)? = null) : AndroidViewModel(application) {
    internal val boundOrigin = if (startOnCreate) ChannelSource.install(application,
        application.applicationInfo.sourceDir?.let { ChannelSource.read(java.io.File(it)) }) else null
    private val store by lazy { LocalStore(application) }
    private val mutable = MutableStateFlow(AppState())
    val state = mutable.asStateFlow()
    private val mutableSyncLink = MutableStateFlow<String?>(null)
    val incomingSyncLink = mutableSyncLink.asStateFlow()
    private val liveFailover = LiveLineFailover()
    private var api: EcoHubApi? = null
    private val browsing = BrowseSessions()
    private var homeRefresh: Job? = null
    private val cacheRevision = java.util.concurrent.atomic.AtomicLong()
    private val homeWrites = kotlinx.coroutines.sync.Mutex()
    private suspend fun saveHomepage(scope: String, home: Home, revision: Long) =
        withContext(Dispatchers.IO) {
            homeWrites.withLock { if (revision == cacheRevision.get()) store.saveHome(scope, home) }
        }
    private var job: Job? = null
    private var startupJob: Job? = null
    private var startupGeneration = 0
    private var awaitingCatalog = false
    private var featuredJob: Job? = null
    private var liveSubscriptionJob: Job? = null
    private var homeGeneration = 0
    private var danmakuJob: Job? = null
    private var probeJob: Job? = null
    private var probeGeneration = 0
    private fun stopLineProbe() {
        probeGeneration++
        probeJob?.cancel(); probeJob = null
        mutable.update { it.copy(probingLines = false) }
    }
    private var danmakuKey = ""
    private var detailReturn = Screen.HOME
    private val secondaryReturn = mutableMapOf<Screen, Screen>()
    private var setupStartupError: String? = null
    private var retry: (() -> Unit)? = null

    private data class CachedPage(val page: MoviePage, val savedAt: Long)
    private val detailPreviews = DetailPreviews()
    private val libraryCache = LinkedHashMap<Pair<String, Map<String, String>>, CachedPage>()

    fun hasSetupBackTarget(): Boolean = api != null || secondaryReturn.containsKey(Screen.SETUP)
    fun editableServer(): String = store.config?.subscriptionUrl.orEmpty()
    fun serverHistory(): List<ServerConfig> = store.servers()
    fun clearServerHistory() = store.clearServers()
    fun offerSyncLink(link: String) {
        if (link.length > 2048) return
        mutableSyncLink.value = link
        if (state.value.screen == Screen.STARTUP) {
            job?.cancel(); startupJob?.cancel(); featuredJob?.cancel()
            startupGeneration++; homeGeneration++
            mutable.update { it.copy(screen = Screen.SYNC, busy = false, error = null) }
        }
    }
    private var scannedSubscription: SubscriptionQr? = null

    fun reviewScannedSubscription(subscription: SubscriptionQr) {
        val returnScreen = secondaryReturn[Screen.SYNC]
        mutableSyncLink.value = null
        scannedSubscription = subscription
        navigate(Screen.SETUP)
        if (returnScreen != null) secondaryReturn[Screen.SETUP] = returnScreen
    }

    fun takeScannedSubscription(): SubscriptionQr? = scannedSubscription.also { scannedSubscription = null }
    fun openScanner() { mutableSyncLink.value = null; navigate(Screen.SYNC) }
    suspend fun importSettings(bytes: ByteArray, sections: Set<com.watchtv.data.SyncSection> = com.watchtv.data.SyncSection.entries.toSet()) = viewModelScope.async {
        require(boundOrigin == null || SyncSection.FILM !in sections) { "本站安装包不支持导入其他影视站点" }
        liveSubscriptionJob?.cancel()
        job?.cancel(); startupJob?.cancel(); featuredJob?.cancel(); danmakuJob?.cancel()
        startupGeneration++; homeGeneration++; stopLineProbe()
        withContext(Dispatchers.IO) { SettingsTransfer(getApplication()).import(bytes, sections) }
        if (SyncSection.FILM in sections) credentials.clear()
        val revision = state.value.settingsRevision + 1
        activate(null, null); libraryCache.clear(); secondaryReturn.clear(); mutableSyncLink.value = null
        mutable.value = AppState(settingsRevision = revision)
        restoreSaved(allowLive = false)
    }.await()

    private val credentials by lazy { ViewerSession(getApplication()) }
    private var cloud: ViewerApi? = null
    private val siteFeed = MutableStateFlow<ViewerApi?>(null)
    internal val siteChannels = siteFeed.asStateFlow()
    private val cloudLock = kotlinx.coroutines.sync.Mutex()
    private val progressLock = kotlinx.coroutines.sync.Mutex()
    private var pendingProgress: Job? = null
    private var flushProgress: (() -> Unit)? = null
    private var blockedMovie: String? = null
    fun flushPlayback() {
        pendingProgress?.cancel()
        val send = flushProgress
        flushProgress = null
        send?.invoke()
    }
    private var lastSent = 0L
    private var lastMedia: Triple<String, String, Int>? = null
    private val panel = MutableStateFlow<String?>(null)
    val accountPanel = panel.asStateFlow()
    fun showAccount(address: String = state.value.server) { panel.value = boundOrigin ?: address }
    private var incomingLogin: LanLogin? = null
    internal fun viewerClient(config: ServerConfig, saved: String = ""): ViewerApi {
        require(boundOrigin == null || config.origin == boundOrigin) { "请使用本站账号" }
        val app = getApplication<Application>()
        val tv = usesTelevisionControls(app.resources.configuration, app.packageManager.hasTelevisionFeature())
        val brand = android.os.Build.BRAND.orEmpty().trim()
        val model = android.os.Build.MODEL.orEmpty().trim()
        val label = if (model.startsWith(brand, ignoreCase = true)) model else "$brand $model".trim()
        return ViewerApi(config, saved, television = tv, tablet = app.resources.configuration.smallestScreenWidthDp >= 600,
            deviceModel = label.take(48), deviceId = store.deviceId)
    }

    internal fun rememberedServer() = boundOrigin ?: store.loginOrigin
    internal fun rememberServer(config: ServerConfig) = store.rememberOrigin(config.origin)
    internal fun receiveLan(input: LanLogin) {
        if (boundOrigin != null) return
        if (state.value.screen != Screen.SETUP || panel.value != null || state.value.viewer != null) return
        incomingLogin = input
        showAccount(input.site.origin)
    }
    internal fun takeLanLogin() = incomingLogin.also { incomingLogin = null }
    fun closeAccount() { incomingLogin = null; panel.value = null }

    internal suspend fun connectAccount(site: ViewerApi) {
        require(boundOrigin == null || site.config.origin == boundOrigin)
        connectViewer(site, true)
    }

    private suspend fun connectViewer(site: ViewerApi, cancelJob: Boolean, launchLive: Boolean = false) {
        val profile = site.viewer
        val config = site.config.copy(viewerId = profile?.id ?: -1)
        val connected = EcoHubApi(config, store.deviceId, site.client)
        if (cancelJob) connected.checkSite() else checkStartupSite(connected)
        val previous = state.value
        if (cancelJob) job?.cancel()
        featuredJob?.cancel(); liveSubscriptionJob?.cancel()
        homeGeneration++
        try {
            prepareStartup(connected, checkConnection = false, openWhileLoading = true, launchLive = launchLive, account = if (profile == null) null else site) {
                if (profile == null) credentials.clear()
                store.saveAccount(config)
                activate(connected, site.takeIf { profile != null })
                siteFeed.value = site
            }
        } catch (e: Exception) {
            if (api !== connected) mutable.value = previous
            throw e
        }
        if (profile != null && cloud === site && !withContext(Dispatchers.IO) { credentials.save(config.origin, site.session()) }) {
            mutable.update { it.copy(syncMessage = "本设备无法安全保存登录，下次启动需重新登录") }
        }
        retry = ::startSaved
        closeAccount()
    }

    private fun activate(connected: EcoHubApi?, account: ViewerApi?) {
        if (api !== connected || cloud !== account) detailPreviews.clear()
        awaitingCatalog = false
        homeRefresh?.cancel()
        browsing.clear()
        vodAttempts.clear()
        pendingProgress?.cancel()
        flushProgress = null
        blockedMovie = null
        failedDeletes.clear()
        lastSent = 0; lastMedia = null
        refreshingLibrary = null
        cloud = account
        siteFeed.value = account
        api = connected
        if (connected == null || account != null) secondaryReturn.clear()
    }

    fun signOut(expired: Boolean = false) {
        val old = cloud
        startupGeneration++; homeGeneration++
        startupJob?.cancel(); featuredJob?.cancel(); job?.cancel(); danmakuJob?.cancel()
        stopLineProbe()
        activate(null, null)
        credentials.clear(); store.disconnect(); libraryCache.clear()
        closeAccount()
        mutable.value = AppState(screen = Screen.SETUP, signedOut = true, settingsRevision = state.value.settingsRevision + 1,
            syncMessage = if (expired) "登录已失效，请重新登录" else null)
        if (store.loginOrigin.isNotBlank()) showAccount(store.loginOrigin)
        if (!expired && old != null) viewModelScope.launch { runCatching { old.signOut() } }
    }

    internal suspend fun markPairScanned(id: String) {
        val current = requireNotNull(cloud)
        require(current.config.origin == boundOrigin)
        current.scanPair(id)
    }
    internal suspend fun approvePair(id: String): Boolean? {
        val current = requireNotNull(cloud)
        require(current.config.origin == boundOrigin)
        return current.approvePair(id)
    }
    internal suspend fun devices() = requireNotNull(cloud).devices()
    internal suspend fun removeDevice(id: String) = requireNotNull(cloud).removeDevice(id)
    internal suspend fun loadProfileAvatar() {
        val site = cloud ?: return
        val user = state.value.viewer ?: return
        if (user.avatarBytes != null || user.avatar.isBlank()) return
        val bytes = try { site.loadAvatar() } catch (_: java.io.IOException) { null } ?: return
        if (cloud === site) mutable.update {
            if (it.viewer === user) it.copy(viewer = user.copy(avatarBytes = bytes)) else it
        }
    }

    internal suspend fun profile(changes: org.json.JSONObject, avatar: ByteArray? = null) {
        val site = requireNotNull(cloud)
        site.editProfile(changes, avatar)
        if (changes.has("password") || changes.has("email") && site.viewer?.builtin == true) {
            signOut(true)
        } else {
            val updated = site.info()
            if (site === cloud) mutable.update { it.copy(viewer = updated) }
        }
    }

    private fun cloudAction(site: ViewerApi, removingFavorite: String? = null, removingRecord: String? = null,
                            lock: kotlinx.coroutines.sync.Mutex = cloudLock,
                            action: suspend () -> Unit) {
        // Keep optimistic removals hidden while queued behind other account operations.
        viewModelScope.launch {
            if (site !== cloud) return@launch
            removingFavorite?.let { id -> mutable.update { it.copy(removingFavorites = it.removingFavorites + id) } }
            removingRecord?.let { id -> mutable.update { it.copy(removingHistory = it.removingHistory + id) } }
            try {
                lock.withLock {
                    if (site !== cloud) return@launch
                    action()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (site !== cloud) return@launch
                if (e is ViewerError && e.status == 401) signOut(true)
                else mutable.update { it.copy(syncMessage = e.message ?: "同步失败，请重试") }
            } finally {
                if (site === cloud) {
                    removingFavorite?.let { id -> mutable.update { it.copy(removingFavorites = it.removingFavorites - id) } }
                    removingRecord?.let { id -> mutable.update { it.copy(removingHistory = it.removingHistory - id) } }
                }
            }
        }
    }

    private val siteCache by lazy { SiteCache(getApplication<Application>().cacheDir) }
    private var refreshingLibrary: ViewerApi? = null

    fun refreshAccount() {
        val site = cloud ?: return
        if (refreshingLibrary === site) return
        refreshingLibrary = site
        if (site.viewer == null) {
            // Restore the account independently of page navigation and playback.
            viewModelScope.launch {
                try {
                    val viewer = site.info()
                    if (site !== cloud) return@launch
                    if (viewer.id != site.config.viewerId) {
                        signOut(true)
                        return@launch
                    }
                    mutable.update { it.copy(viewer = viewer, restoringViewer = false, syncMessage = null) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (site !== cloud) return@launch
                    if (e is ViewerError && e.status == 401) signOut(true)
                    else mutable.update { it.copy(syncMessage = "暂时无法同步账号") }
                    return@launch
                } finally {
                    if (refreshingLibrary === site) refreshingLibrary = null
                }
                if (cloud === site) {
                    siteFeed.value = site
                    if (!awaitingCatalog || state.value.screen !in listOf(Screen.LIVE, Screen.LIVE_PLAYER)) refreshAccount()
                }
            }
            return
        }
        cloudAction(site) {
            try {
                val before = state.value.history
                val library = site.library(updateRevisions = false)
                val current = state.value
                val updated = withContext(Dispatchers.Default) {
                    val known = buildMap<String, Movie> {
                        if (current.favorites.isEmpty()) {
                            withContext(Dispatchers.IO) { siteCache.cards(site) }.forEach { put(it.id, it) }
                        }
                        fun addCard(movie: Movie) { put(movie.id, movie.withCardDetails(get(movie.id))) }
                        current.history.forEach { addCard(it.movie) }
                        current.favorites.forEach(::addCard)
                        current.home.shelves.forEach { it.movies.forEach(::addCard) }
                        current.home.banners.forEach(::addCard)
                        current.page.movies.forEach(::addCard)
                        current.detail?.movie?.let(::addCard)
                    }
                    library.copy(favorites = library.favorites.map { it.withCardDetails(known[it.id]) },
                        history = library.history.map { it.copy(movie = it.movie.withCardDetails(known[it.movie.id])) })
                }
                if (cloud === site) mutable.update {
                    val local = if (before === it.history) emptyList() else {
                        val original = before.associateBy { record -> record.movie.id }
                        it.history.filter { record -> original[record.movie.id] != record }
                    }
                    val history = if (local.isEmpty()) updated.history else (local + updated.history).distinctBy { r -> r.movie.id }
                    it.copy(history = history, favorites = updated.favorites, syncMessage = null)
                }
                if (cloud === site && updated.favorites != current.favorites)
                    withContext(Dispatchers.IO) { siteCache.saveCards(site, updated.favorites) }
            } finally {
                if (refreshingLibrary === site) refreshingLibrary = null
            }
        }
    }

    private fun cloudFavorite(site: ViewerApi, movie: Movie, add: Boolean) =
        cloudAction(site, removingFavorite = if (add) null else movie.id) {
            site.favorite(movie.id, add)
            if (cloud === site) mutable.update { state ->
                val others = state.favorites.filterNot { it.id == movie.id }
                state.copy(favorites = if (add) listOf(movie) + others else others, syncMessage = null)
            }
            val cards = state.value.favorites
            if (cloud === site) withContext(Dispatchers.IO) { siteCache.saveCards(site, cards) }
        }

    private val failedDeletes = linkedSetOf<String?>()

    fun retryHistoryDeletion() {
        val site = cloud ?: return
        // A bulk delete must be confirmed again. Never include newly added records silently.
        failedDeletes.filterNotNull().forEach { deleteProgress(site, it) }
    }

    private fun deleteProgress(site: ViewerApi, id: String?) {
        if (id == null || lastMedia?.first == id) {
            pendingProgress?.cancel()
            flushProgress = null
        }
        if (id == null) failedDeletes.clear() else failedDeletes.remove(id)
        cloudAction(site, removingRecord = id) {
            mutable.update { it.copy(historyPending = true, failedHistoryCount = 0, failedHistoryClear = false) }
            try {
                progressLock.withLock { site.removeHistory(id) }
                if (cloud === site) mutable.update { state ->
                    state.copy(history = state.history.filterNot { id == null || it.movie.id == id })
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is ViewerError && e.status == 401) throw e
                if (cloud === site) failedDeletes.add(id)
            } finally {
                if (cloud === site) mutable.update { it.copy(historyPending = false,
                    failedHistoryCount = failedDeletes.size, failedHistoryClear = null in failedDeletes) }
            }
        }
    }

    private fun syncProgress(site: ViewerApi, record: WatchRecord, info: PlayInfo) {
        if (blockedMovie == record.movie.id) return
        val key = Triple(record.movie.id, record.lineId, record.episode)
        if (key != lastMedia) flushPlayback()
        val now = android.os.SystemClock.elapsedRealtime()
        val delayMs = if (key != lastMedia || now - lastSent >= 30_000) 0L else 6000L
        lastMedia = key
        pendingProgress?.cancel()
        flushProgress = {
            lastSent = android.os.SystemClock.elapsedRealtime()
            cloudAction(site, lock = progressLock) {
                if (blockedMovie == record.movie.id) return@cloudAction
                val name = info.lines.find { it.id == info.lineId }?.episodes?.getOrNull(info.episode)?.name.orEmpty()
                try {
                    site.save(record, name)
                    if (cloud === site) mutable.update { it.copy(syncMessage = null) }
                } catch (e: ViewerError) {
                    if (e.status != 409) throw e
                    blockedMovie = record.movie.id
                    if (cloud === site) mutable.update { it.copy(syncMessage = "其他设备已更新进度，重新打开影片后继续同步") }
                }
            }
        }
        if (delayMs == 0L) flushPlayback()
        else pendingProgress = viewModelScope.launch {
            kotlinx.coroutines.delay(delayMs)
            flushPlayback()
        }
    }

    private suspend fun checkStartupSite(site: EcoHubApi) {
        withTimeoutOrNull(6_000) { site.checkSite() }
            ?: throw java.io.IOException("连接站点超时，请重试")
    }

    internal fun startSaved() = restoreSaved(allowLive = true)

    private fun restoreSaved(allowLive: Boolean) {
        featuredJob?.cancel()
        homeGeneration++
        startupJob?.cancel()
        startupGeneration++
        retry = ::startSaved
        mutable.update { it.copy(screen = Screen.STARTUP, startupStage = StartupStage.CONNECTING) }
        work {
            val config = withContext(Dispatchers.IO) { store.config }
            val launchLive = allowLive && store.startInLive
            val localPreferences = withContext(Dispatchers.IO) { (store.detailAutoPlay to store.autoNext) }
            mutable.update { it.copy(detailAutoPlay = localPreferences.first, autoNext = localPreferences.second, autoPreferLine = store.autoPreferLine, playerClockMode = store.playerClockMode,
                audioDecoderMode = store.audioDecoderMode, playerPreferences = store.playerPreferences, startInLive = store.startInLive, liveAutoSwitch = store.liveAutoSwitch, vodAutoSwitch = store.vodAutoSwitch, interactionEffects = store.interactionEffects) }
            if (config == null) {
                val origin = boundOrigin
                if (origin != null) {
                    val site = viewerClient(ServerConfig(origin))
                    try {
                        // checkSite validates public access and maintenance in one request.
                        connectViewer(site, false, launchLive)
                        return@work
                    } catch (e: CancellationException) { throw e }
                    catch (e: ApiException) { if (e.status != 401) throw e }
                    showAccount(origin)
                }
                mutable.update { it.copy(screen = Screen.SETUP) }
            } else coroutineScope saved@{
                val cached = if (launchLive) null else async(Dispatchers.IO) { store.cachedHome(config.scope) }
                if (config.viewerId > 0) {
                    val saved = withContext(Dispatchers.IO) { credentials.load(config.origin) }
                    if (saved == null) { signOut(true); return@saved }
                    val site = viewerClient(config, saved)
                    val restored = EcoHubApi(config, store.deviceId, site.client)
                    activate(restored, site)
                    prepareStartup(restored, checkConnection = false, account = site, cached = cached,
                        openWhileLoading = true, validateInBackground = true, launchLive = launchLive)
                    return@saved
                }
                val current = EcoHubApi(config, withContext(Dispatchers.IO) { store.deviceId })
                activate(current, null)
                val guest = config.viewerId == -1L
                if (guest) siteFeed.value = viewerClient(config)
                prepareStartup(current, checkConnection = !guest, cached = cached, openWhileLoading = guest,
                    validateInBackground = guest || launchLive, launchLive = launchLive)
            }
        }
    }

    private suspend fun prepareStartup(current: EcoHubApi, checkConnection: Boolean, stayInSetup: Boolean = false, account: ViewerApi? = null, cached: kotlinx.coroutines.Deferred<Home?>? = null, openWhileLoading: Boolean = false, validateInBackground: Boolean = false, launchLive: Boolean = false, onReady: () -> Unit = {}) {
        startupJob?.cancel()
        val generation = ++startupGeneration
        val setupScreen = state.value.screen
        if (!stayInSetup) mutable.update { it.copy(screen = Screen.STARTUP, server = current.config.origin, configured = true) }
        val local = withContext(Dispatchers.IO) {
            AppState(screen = Screen.STARTUP, configured = true, server = current.config.origin,
                settingsRevision = state.value.settingsRevision,
                viewer = account?.viewer, restoringViewer = account != null && account.viewer == null,
                favorites = if (account == null && !launchLive) store.favorites(current.config.scope) else emptyList(),
                history = if (account == null && !launchLive) store.history(current.config.scope) else emptyList(),
                searches = if (launchLive) emptyList() else store.searchHistory(current.config.scope), autoNext = store.autoNext,
                detailAutoPlay = store.detailAutoPlay, autoPreferLine = store.autoPreferLine, playerClockMode = store.playerClockMode,
                audioDecoderMode = store.audioDecoderMode, playerPreferences = store.playerPreferences, startInLive = store.startInLive, liveAutoSwitch = store.liveAutoSwitch, vodAutoSwitch = store.vodAutoSwitch, interactionEffects = store.interactionEffects)
        }
        val ready = local.copy(screen = if (stayInSetup) setupScreen else Screen.HOME,
            sourceSavedRevision = state.value.sourceSavedRevision + if (stayInSetup) 1 else 0)
        libraryCache.clear()
        val snapshot = if (launchLive) null else if (cached != null) cached.await() else withContext(Dispatchers.IO) { store.cachedHome(current.config.scope) }
        val cachedHome = snapshot?.takeIf { it.banners.isNotEmpty() || it.shelves.any { shelf -> shelf.movies.isNotEmpty() } }
        val homeReady = kotlinx.coroutines.CompletableDeferred<Unit>()
        if (cachedHome != null) {
            // Decode the cached hero in parallel with composition, without waiting for the network.
            viewModelScope.launch(Dispatchers.IO) { PosterRepository.prepareCachedHero(getApplication(), cachedHome) }
        }
        if (launchLive) {
            onReady()
            // Never render HOME on this route. The fullscreen player owns channel lookup.
            awaitingCatalog = true
            mutable.value = ready.copy(screen = Screen.LIVE_PLAYER, announcement = unreadAnnouncement(current))
            homeReady.complete(Unit)
        } else if (cachedHome != null || openWhileLoading) {
            onReady()
            mutable.value = ready.copy(home = cachedHome ?: Home(), loadingHome = cachedHome == null, announcement = unreadAnnouncement(current))
            homeReady.complete(Unit)
        } else if (!stayInSetup) mutable.value = local.copy(busy = true)
        val requestedHomeGeneration = homeGeneration
        val cacheToken = cacheRevision.get()
        val bootstrap = viewModelScope.launch {
            if (validateInBackground) launch validate@{
                try {
                    checkStartupSite(current)
                    if (generation == startupGeneration && api === current) {
                        mutable.update { it.copy(announcement = unreadAnnouncement(current)) }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (generation != startupGeneration || api !== current) return@validate
                    when {
                        e is ApiException && e.status == 401 -> signOut(true)
                        e is SiteUnavailableException -> {
                            job?.cancel()
                            startupGeneration++
                            retry = ::startSaved
                            mutable.update { it.copy(screen = Screen.STARTUP, busy = false,
                                error = e.message ?: "站点维护中", detailPlaybackRequested = false, livePlayback = null) }
                            startupJob?.cancel()
                        }
                        // A transient connection failure must not erase the saved session.
                    }
                }
            }
            try {
                // Keep site/session checks active but defer even the disk home snapshot, category
                // prefetch, trending searches and image work until the viewer asks for on-demand.
                val firstBrowse = if (launchLive) {
                    val destination = mutable.first { it.screen in browseScreens || it.screen == Screen.MINE || it.screen == Screen.HISTORY }
                    if (generation != startupGeneration || api !== current) return@launch
                    launch {
                        val scope = current.config.scope
                        val lists = withContext(Dispatchers.IO) {
                            Triple(if (account == null) store.favorites(scope) else emptyList(),
                                if (account == null) store.history(scope) else emptyList(), store.searchHistory(scope))
                        }
                        if (generation == startupGeneration && api === current) mutable.update {
                            it.copy(favorites = it.favorites.ifEmpty { lists.first }, history = it.history.ifEmpty { lists.second },
                                searches = it.searches.ifEmpty { lists.third })
                        }
                    }
                    if (destination.screen in browseScreens) destination.screen
                    else mutable.first { it.screen in browseScreens }.screen
                } else null
                if (launchLive) {
                    if (generation != startupGeneration || current !== api) return@launch
                    awaitingCatalog = false
                    mutable.update { it.copy(loadingHome = true) }
                    if (account?.viewer != null) refreshAccount()
                    val saved = withContext(Dispatchers.IO) { store.cachedHome(current.config.scope) }
                    if (generation != startupGeneration || current !== api) return@launch
                    if (saved != null && requestedHomeGeneration == homeGeneration) {
                        mutable.update { it.copy(home = saved, loadingHome = false) }
                    }
                }
                val catalog = StartupCoordinator(
                    checkSite = current::checkSite,
                    loadHome = {
                        // A saved manual source can open as soon as checkSite succeeds.
                        if (checkConnection && cached != null && !homeReady.isCompleted) {
                            withContext(Dispatchers.Main.immediate) {
                                if (generation != startupGeneration || api !== current) throw CancellationException()
                                onReady()
                                mutable.value = ready.copy(loadingHome = true, announcement = unreadAnnouncement(current))
                                homeReady.complete(Unit)
                            }
                        }
                        current.home()
                    },
                    loadCategories = { if (firstBrowse == Screen.LIBRARY) emptyList() else current.categories() },
                    loadKeywords = current::hotKeywords,
                    warmImages = { PosterRepository.warm(getApplication(), it) },
                    loadLibrary = { current.filter(it) },
                ).load(checkConnection && !launchLive, onHomeReady = { home ->
                    val accepted = withContext(Dispatchers.Main.immediate) {
                        if (generation != startupGeneration) throw CancellationException()
                        if (homeReady.isCompleted && requestedHomeGeneration != homeGeneration) false else {
                            if (!homeReady.isCompleted) {
                                onReady()
                                mutable.value = ready.copy(home = home, announcement = unreadAnnouncement(current))
                                homeReady.complete(Unit)
                            } else mutable.update { it.copy(home = home, loadingHome = false, homeError = null, announcement = unreadAnnouncement(current)) }
                            true
                        }
                    }
                    if (accepted) {
                        if (requestedHomeGeneration == homeGeneration) saveHomepage(current.config.scope, home, cacheToken)
                        withContext(Dispatchers.Main.immediate) {
                            if (generation == startupGeneration && requestedHomeGeneration == homeGeneration && cacheToken == cacheRevision.get()) enrichFeaturedCounts(current, home)
                        }
                    }
                }) { stage -> mutable.update { if (generation == startupGeneration && it.screen == Screen.STARTUP) it.copy(startupStage = stage) else it } }
                if (generation != startupGeneration) return@launch
                val firstCategory = catalog.categories.firstOrNull()?.id.orEmpty()
                catalog.initialLibrary?.let { if (!libraryCache.containsKey(firstCategory to emptyMap())) cacheLibrary(firstCategory, emptyMap(), it) }
                mutable.update { state ->
                    val initialPage = state.screen in listOf(Screen.HOME, Screen.LIBRARY) && state.category.isBlank() &&
                        state.filters.isEmpty() && state.page.movies.isEmpty()
                    state.copy(categories = state.categories.ifEmpty { catalog.categories },
                        hotKeywords = state.hotKeywords.ifEmpty { catalog.hotKeywords },
                        categoryError = if (state.categories.isEmpty()) catalog.categoryError else state.categoryError,
                        category = state.category.ifBlank { firstCategory },
                        page = if (initialPage) catalog.initialLibrary ?: state.page else state.page)
                }
            } catch (cancelled: CancellationException) {
                if (!homeReady.isCompleted) homeReady.cancel(cancelled)
                throw cancelled
            } catch (error: Exception) {
                if (!homeReady.isCompleted) homeReady.completeExceptionally(error)
                else if (generation == startupGeneration && requestedHomeGeneration == homeGeneration) {
                    if (error is ApiException && error.status == 401 && (account != null || validateInBackground)) signOut(true)
                    else mutable.update { if (it.loadingHome) it.copy(loadingHome = false,
                        homeError = error.message ?: "首页加载失败") else it }
                }
            }
        }
        startupJob = bootstrap
        try { homeReady.await(); if (account != null && account === cloud) refreshAccount() }
        catch (cancelled: CancellationException) {
            if (!homeReady.isCompleted) bootstrap.cancel()
            throw cancelled
        }
    }

    private fun cacheLibrary(id: String, filters: Map<String, String>, page: MoviePage) {
        val key = id to filters.toMap()
        libraryCache.remove(key)
        libraryCache[key] = CachedPage(page, android.os.SystemClock.elapsedRealtime())
        if (libraryCache.size > 8) libraryCache.remove(libraryCache.keys.first())
    }

    private fun work(action: suspend () -> Unit) {
        job?.cancel()
        mutable.update { it.copy(busy = true, error = null) }
        job = viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (cloud != null && ((e is ApiException && e.status == 401) || (e is ViewerError && e.status == 401))) { signOut(true); return@launch }
                mutable.update {
                val message = e.message ?: "操作失败，请重试"
                it.copy(error = if (it.screen == Screen.STARTUP && it.settingsRevision > 0) "设置已导入，影视源连接失败：\n$message" else message)
            } }
            finally { if (coroutineContext[Job]?.isActive == true) mutable.update { it.copy(busy = false) } }
        }
    }
    fun retry() {
        when {
            state.value.pageError != null && state.value.screen in listOf(Screen.LIBRARY, Screen.SEARCH) -> nextPage()
            state.value.screen == Screen.LIBRARY -> retryLibrary()
            else -> retry?.invoke()
        }
    }

    fun retryLibrary() {
        val s = state.value
        if (s.categories.isEmpty() || s.category.isBlank()) reloadCategories()
        else category(s.category, s.filters, forceReload = true)
    }

    fun connect(address: String, stayInSetup: Boolean = false) {
        if (boundOrigin != null) return
        liveSubscriptionJob?.cancel()
        featuredJob?.cancel()
        homeGeneration++
        startupJob?.cancel()
        startupGeneration++
        retry = { connect(address, stayInSetup) }
        val previous = state.value
        work {
            val connected = EcoHubApi(ServerConfig.parse(address), withContext(Dispatchers.IO) { store.deviceId }).connect()
            try {
                prepareStartup(connected, checkConnection = false, stayInSetup = stayInSetup) {
                    store.saveConfig(connected.config)
                    activate(connected, null)
                    credentials.clear()
                    discoverLiveSubscription(connected.config)
                }
                retry = ::startSaved
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutable.value = previous.copy(screen = if (stayInSetup) previous.screen else Screen.SETUP, busy = true, error = null)
                throw e
            }
        }
    }

    private fun discoverLiveSubscription(config: ServerConfig) {
        liveSubscriptionJob?.cancel()
        liveSubscriptionJob = viewModelScope.launch {
            val live = LiveSourceStore(getApplication())
            val previous = withContext(Dispatchers.IO) { live.sources() }
            val url = config.endpoint("provide/live", mapOf("format" to "m3u", "key" to config.key)).toString()
            try {
                val channels = withTimeoutOrNull(8_000) { LiveSourceRepository().fetch(url) } ?: return@launch
                withContext(Dispatchers.IO) {
                    // A late probe must not replace a newer server or a manually edited live subscription.
                    if (store.config == config && live.sources() == previous) {
                        val source = LiveSubscription(LiveSourceParser.id(url), config.endpoint("provide/live").host, url)
                        live.cache(source.id, channels)
                        live.upsert(source)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Optional live discovery must not fail the film subscription. */ }
        }
    }

    fun reloadCategories() {
        val current = api ?: return
        retry = ::reloadCategories
        work {
            val categories = current.categories()
            val selected = state.value
            val id = selected.category.takeIf { chosen -> categories.any { it.id == chosen } } ?: categories.firstOrNull()?.id.orEmpty()
            val filters = selected.filters.takeIf { id == selected.category }.orEmpty()
            val page = if (id.isEmpty()) MoviePage() else current.filter(id, filters = filters)
            if (id.isNotEmpty()) cacheLibrary(id, filters, page)
            mutable.update { it.copy(categories = categories, categoryError = null, category = id, filters = filters, page = page) }
        }
    }
    fun navigate(screen: Screen) = navigateTo(screen, true)
    private fun navigateTo(screen: Screen, recordReturn: Boolean) {
        val from = state.value.screen
        if (from == Screen.DETAIL || from == Screen.PLAYER) flushPlayback()
        if (screen == Screen.MINE || screen == Screen.HISTORY) refreshAccount()
        val tab = screen in listOf(Screen.HOME, Screen.LIBRARY, Screen.LIVE, Screen.MINE, Screen.SEARCH, Screen.HISTORY)
        val changingTab = screen != from && tab && (recordReturn || from == Screen.SEARCH || from == Screen.HISTORY || from == Screen.LIBRARY)
        if (changingTab) {
            job?.cancel()
            browsing.save(state.value)
        }
        if (recordReturn && screen == from && tab) {
            requestPageTop()
            return
        }
        if (recordReturn && screen != from && screen in listOf(Screen.SETUP, Screen.PROFILE, Screen.PASSWORD, Screen.DEVICES, Screen.SETTINGS, Screen.SEARCH, Screen.LIVE_SOURCES, Screen.HISTORY, Screen.SYNC) &&
            (from in listOf(Screen.HOME, Screen.LIBRARY, Screen.MINE, Screen.HISTORY, Screen.LIVE, Screen.SETUP, Screen.SETTINGS) || (screen == Screen.SETUP && from == Screen.STARTUP))) {
            secondaryReturn[screen] = from
            if (screen == Screen.SETUP) setupStartupError = state.value.error.takeIf { from == Screen.STARTUP }
        }
        if (screen !in listOf(Screen.DETAIL, Screen.PLAYER)) stopLineProbe()
        job?.cancel()
        mutable.update { old ->
            val it = if (changingTab) browsing.restore(old, screen, newTab = recordReturn) else old
            it.copy(screen = screen, busy = false, error = null, restoringNavigation = !recordReturn,
            loadingHome = it.loadingHome || (awaitingCatalog && screen == Screen.HOME),
            pageEntries = if (recordReturn && screen != from) it.nextPageEntries(screen) else it.pageEntries,
            backNavigationId = it.backNavigationId + if (recordReturn) 0 else 1,
            detailPlaybackRequested = it.detailPlaybackRequested && screen in listOf(Screen.DETAIL, Screen.PLAYER),
            livePlayback = if (screen in listOf(Screen.LIVE, Screen.LIVE_PLAYER)) it.livePlayback else null) }
        when (screen) {
            Screen.LIBRARY -> if (changingTab && state.value.page.movies.isEmpty()) {
                val id = state.value.category.ifBlank { state.value.categories.firstOrNull()?.id.orEmpty() }
                if (id.isNotEmpty()) category(id, state.value.filters)
                else reloadCategories()
            }
            Screen.SEARCH -> Unit
            Screen.HOME -> if (!state.value.loadingHome && state.value.home.shelves.isEmpty() && state.value.home.banners.isEmpty()) refreshHome()
            else -> Unit
        }
    }
    fun back() {
        if (state.value.screen == Screen.SYNC) mutableSyncLink.value = null
        when (state.value.screen) {
            Screen.LIVE_PLAYER -> navigateTo(Screen.LIVE, false)
            Screen.PLAYER -> navigateTo(Screen.DETAIL, false)
            Screen.DETAIL -> navigateTo(detailReturn, false)
            Screen.HOME -> Unit
            Screen.SETUP -> {
                val destination = secondaryReturn[Screen.SETUP]
                if (destination == Screen.STARTUP) {
                    val failure = setupStartupError
                    if (failure == null) startSaved()
                    else mutable.update { it.copy(screen = Screen.STARTUP, busy = false, error = failure) }
                } else if (destination != null) navigateTo(destination, false) else if (api != null) restoreSaved(allowLive = false)
            }
            Screen.SYNC -> secondaryReturn[Screen.SYNC]?.let { navigateTo(it, false) } ?: restoreSaved(allowLive = false)
            Screen.PROFILE, Screen.PASSWORD, Screen.DEVICES, Screen.SETTINGS, Screen.SEARCH, Screen.LIVE_SOURCES, Screen.HISTORY -> navigateTo(secondaryReturn[state.value.screen] ?: Screen.HOME, false)
            else -> navigateTo(Screen.HOME, false)
        }
    }
    private fun unreadAnnouncement(current: EcoHubApi): SiteAnnouncement? = current.announcement?.takeUnless {
        store.announcementAcknowledged(current.config.scope, it)
    }

    fun acknowledgeAnnouncement(announcement: SiteAnnouncement) {
        val current = api ?: return
        if (state.value.announcement != announcement) return
        store.acknowledgeAnnouncement(current.config.scope, announcement)
    }

    fun refreshHome() {
        refreshAccount()
        val current = api ?: return
        featuredJob?.cancel()
        val generation = ++homeGeneration
        val token = cacheRevision.get()
        homeRefresh?.cancel()
        mutable.update { it.copy(loadingHome = true, homeError = null) }
        homeRefresh = viewModelScope.launch {
            val home = try {
                withTimeoutOrNull(20_000) { current.home() } ?: throw java.io.IOException("首页加载超时")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == homeGeneration && current === api) {
                    if (e is ApiException && e.status == 401) signOut(true)
                    else mutable.update { it.copy(loadingHome = false, homeError = e.message ?: "首页加载失败") }
                }
                return@launch
            }
            if (current !== api || generation != homeGeneration) return@launch
            mutable.update { it.copy(home = home, loadingHome = false) }
            saveHomepage(current.config.scope, home, token)
            if (token == cacheRevision.get() && generation == homeGeneration) enrichFeaturedCounts(current, home)
            viewModelScope.launch {
                try {
                    val checked = withTimeoutOrNull(3_000) { current.checkSite(); true } == true
                    if (checked && api === current) mutable.update { it.copy(announcement = unreadAnnouncement(current)) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* The home refresh already succeeded. */ }
            }
        }
    }
    private fun enrichFeaturedCounts(current: EcoHubApi, home: Home) {
        featuredJob?.cancel()
        val generation = ++homeGeneration
        val cacheToken = cacheRevision.get()
        val candidates = home.banners.ifEmpty { home.shelves.firstOrNull()?.movies.orEmpty() }.filter {
            it.episodeCount == null && episodeCountFromRemark(it.remarks) == null &&
                (it.category.contains("综艺") || Regex("\\d{8}期").containsMatchIn(it.remarks))
        }.distinctBy { it.id }.take(8)
        if (candidates.isEmpty()) return
        featuredJob = viewModelScope.launch {
            val limit = Semaphore(2)
            val metadata = coroutineScope { candidates.map { movie -> async {
                limit.withPermit {
                    try {
                        withTimeoutOrNull(6_000) { current.play(movie.id) }?.let { info ->
                            if (api === current && generation == homeGeneration && cacheToken == cacheRevision.get()) {
                                detailPreviews.remember(info)
                            }
                            val count = info.movie.episodeCount ?: info.lines.maxOfOrNull { it.episodes.size }
                            count?.takeIf { it > 0 }?.let { movie.id to (it to info.movie.completed) }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                }
            } }.awaitAll().filterNotNull().toMap() }
            if (generation != homeGeneration || api !== current || metadata.isEmpty()) return@launch
            fun enriched(movie: Movie): Movie = metadata[movie.id]?.let { (count, completed) ->
                movie.copy(episodeCount = count, completed = movie.completed ?: completed)
            } ?: movie
            val updated = state.value.home.let { it.copy(banners = it.banners.map(::enriched),
                shelves = it.shelves.map { shelf -> shelf.copy(movies = shelf.movies.map(::enriched)) }) }
            mutable.update { it.copy(home = updated) }
            saveHomepage(current.config.scope, updated, cacheToken)
        }
    }
    fun requestPageTop() {
        mutable.update { state ->
            val key = pageKey(state.screen)
            state.copy(pageTopRequests = state.pageTopRequests + (key to ((state.pageTopRequests[key] ?: 0) + 1)))
        }
    }
    fun category(id: String, filters: Map<String, String> = emptyMap(), forceReload: Boolean = false) {
        val current = api ?: return
        val fromShelf = state.value.screen == Screen.HOME
        if (state.value.screen != Screen.LIBRARY) browsing.save(state.value)
        fun AppState.libraryVisit(): AppState {
            if (!fromShelf) return this
            val entries = nextPageEntries(Screen.LIBRARY)
            return copy(pageEntries = entries, libraryShelfEntry = entries.getValue("LIBRARY"), restoringNavigation = false)
        }
        val selected = filters.toMap()
        retry = { category(id, selected, forceReload = true) }
        val entry = libraryCache[id to selected]
        val cached = entry?.takeIf { !forceReload && android.os.SystemClock.elapsedRealtime() - it.savedAt < 120_000 }?.page
        if (cached != null) {
            job?.cancel()
            mutable.update { it.libraryVisit().copy(screen = Screen.LIBRARY, category = id, filters = selected, pageError = null, page = cached, busy = false, error = null) }
            return
        }
        mutable.update { it.libraryVisit().copy(screen = Screen.LIBRARY, category = id, filters = selected, pageError = null, page = entry?.page ?: MoviePage(), busy = true, error = null) }
        work {
            val result = current.filter(id, filters = selected)
            cacheLibrary(id, selected, result)
            mutable.update { it.copy(page = result) }
        }
    }
    fun search(keyword: String, source: String = "") = search(keyword, source, rememberHistory = true)

    fun previewSearch(keyword: String, source: String = "") {
        if (state.value.screen != Screen.SEARCH) return
        if (keyword.isBlank()) {
            job?.cancel()
            mutable.update { it.copy(keyword = "", source = "", pageError = null, page = MoviePage(), busy = false, error = null) }
        } else search(keyword, source, rememberHistory = false)
    }

    private fun search(keyword: String, source: String, rememberHistory: Boolean) {
        val clean = keyword.trim()
        if (clean.isEmpty()) return
        val current = api ?: return
        if (state.value.screen == Screen.LIBRARY) browsing.save(state.value)
        if (rememberHistory) store.rememberSearch(current.config.scope, clean)
        mutable.update { it.copy(screen = Screen.SEARCH, pageError = null, keyword = clean, source = source,
            page = MoviePage(sources = if (it.keyword == clean) it.page.sources else emptyList()),
            searches = if (rememberHistory) store.searchHistory(current.config.scope) else it.searches) }
        retry = { search(clean, source, rememberHistory) }
        work { val result = current.search(clean, source = source); mutable.update { it.copy(page = result.copy(sources = result.sources.ifEmpty { it.page.sources })) } }
    }
    fun nextPage() {
        val s = state.value
        if (s.busy || s.error != null || s.screen !in listOf(Screen.SEARCH, Screen.LIBRARY) || s.page.current >= s.page.pageCount) return
        val current = api ?: return
        mutable.update { it.copy(pageError = null) }
        work {
            val next = try {
                if (s.screen == Screen.SEARCH) current.search(s.keyword, s.page.current + 1, s.source)
                else current.filter(s.category, s.page.current + 1, s.filters)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is ApiException && e.status == 401) throw e
                mutable.update { it.copy(pageError = e.message ?: "加载下一页失败") }
                return@work
            }
            val merged = next.copy(movies = (s.page.movies + next.movies).distinctBy(Movie::id),
                sources = next.sources.ifEmpty { s.page.sources }, filters = next.filters.ifEmpty { s.page.filters })
            if (s.screen == Screen.LIBRARY) cacheLibrary(s.category, s.filters, merged)
            mutable.update { it.copy(page = merged) }
        }
    }
    fun openMovie(movie: Movie) = openMovieInternal(movie, false)
    fun playMovie(movie: Movie) = openMovieInternal(movie, true)

    private fun openMovieInternal(movie: Movie, startPlayback: Boolean) {
        danmakuJob?.cancel()
        stopLineProbe()
        danmakuKey = ""
        vodAttempts.clear()
        browsing.save(state.value)
        if (state.value.screen != Screen.DETAIL && state.value.screen != Screen.PLAYER) detailReturn = state.value.screen
        val current = api ?: return
        val account = cloud
        flushPlayback()
        val resumeRecord = state.value.history.find { it.movie.id == movie.id }
        val snapshot = state.value
        val matchingCards = sequence {
            yieldAll(snapshot.home.banners)
            for (shelf in snapshot.home.shelves) yieldAll(shelf.movies)
            yieldAll(snapshot.favorites)
            for (page in libraryCache.values) yieldAll(page.page.movies)
        }
        val card = matchingCards.filter { it.id == movie.id && it !== movie }
            .fold(movie) { currentCard, other -> currentCard.withDetailFallback(other) }
        val preview = detailPreviews.preview(card, resumeRecord)
        mutable.update { it.copy(screen = Screen.DETAIL, busy = true, error = null, restoringNavigation = false, detail = preview, detailPlaybackRequested = false,
            pageEntries = it.nextPageEntries(Screen.DETAIL),
            playbackSnapshot = null, danmaku = emptyList(), danmakuMedia = null, danmakuStatus = "", lineProbes = emptyMap(), lineProbeEpisodes = emptyMap(), lineChoiceMessage = "",
            resumeMs = PlaybackPolicy.resumePosition(resumeRecord)) }
        retry = { openMovieInternal(movie, startPlayback) }
        work {
            val (history, canonical) = coroutineScope {
                val video = async {
                    val result = current.play(movie.id)
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val resolved = result.copy(movie = result.movie.withDetailFallback(card))
                    // Publish metadata independently of cloud progress and any resume request.
                    if (api === current && state.value.detail === preview) {
                        detailPreviews.remember(resolved)
                        val catalogue = detailPreviews.preview(resolved.movie, resumeRecord)
                        mutable.update { it.copy(detail = catalogue.copy(lines = resolved.lines)) }
                    }
                    resolved
                }
                val progress = if (account == null) resumeRecord else {
                    try {
                        // A null record is a successful lookup for a previously unwatched movie.
                        val lookup = withTimeoutOrNull(800L) {
                            progressLock.withLock { Result.success(account.latest(movie.id)) }
                        } ?: throw java.io.IOException("读取进度超时")
                        blockedMovie = null
                        lookup.getOrThrow()
                    }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (e is ViewerError && e.status == 401) throw e
                        blockedMovie = movie.id
                        mutable.update { it.copy(syncMessage = "读取进度失败，本次播放暂停同步") }
                        resumeRecord
                    }
                }
                progress to video.await()
            }
            val selected = if (history != null && canonical.lines.any { it.id == history.lineId && history.episode in it.episodes.indices } &&
                (canonical.lineId != history.lineId || canonical.episode != history.episode)) {
                try { current.play(movie.id, history.lineId, history.episode).let { it.copy(lines = stablePlayLines(canonical.lines, it.lines)) } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (e is ApiException && e.status == 401) throw e
                    canonical
                }
            } else canonical
            val info = if (selected === canonical) canonical else selected.copy(movie = selected.movie.withDetailFallback(canonical.movie))
            val matching = history?.takeIf { it.lineId == info.lineId && it.episode == info.episode }
            mutable.update { it.copy(detail = info, resumeMs = PlaybackPolicy.resumePosition(matching),
                detailPlaybackRequested = info.url.isNotBlank() && (startPlayback || it.detailAutoPlay),
                screen = if (startPlayback && info.url.isNotBlank()) Screen.PLAYER else Screen.DETAIL) }
            if (state.value.autoPreferLine) probeDetailLines(current, info)
        }
    }
    private fun probeDetailLines(current: EcoHubApi, info: PlayInfo) {
        stopLineProbe()
        val generation = probeGeneration
        mutable.update { it.copy(probingLines = true) }
        probeJob = viewModelScope.launch {
            try {
                val results = if (probeLines != null) probeLines.invoke(current, info) else LineProber().probe(current, info) { result ->
                    mutable.update { state ->
                        if (generation == probeGeneration && state.detail?.movie?.id == info.movie.id && state.detail.episode == info.episode && state.autoPreferLine)
                            state.copy(lineProbes = state.lineProbes + (result.lineId to result),
                                lineProbeEpisodes = state.lineProbeEpisodes + (result.lineId to info.episode)) else state
                    }
                }
                if (generation != probeGeneration || state.value.detail?.movie?.id != info.movie.id || state.value.detail?.episode != info.episode || !state.value.autoPreferLine) return@launch
                mutable.update { state ->
                    state.copy(
                        lineProbes = results.associateBy { it.lineId },
                        lineProbeEpisodes = results.associate { it.lineId to info.episode },
                        lineProbeCompletion = state.lineProbeCompletion + 1,
                        probingLines = false,
                        lineChoiceMessage = "",
                    )
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (generation == probeGeneration) mutable.update { it.copy(probingLines = false) } }
            finally { if (generation == probeGeneration && kotlin.coroutines.coroutineContext[Job]?.isActive == true) mutable.update { it.copy(probingLines = false) } }
        }
    }
    fun startDetailPlayback() {
        if (state.value.detail?.url.isNullOrBlank()) return
        mutable.update { it.copy(detailPlaybackRequested = true) }
    }
    fun enterFullscreen(startPlayback: Boolean = false) {
        if (state.value.detail?.url.isNullOrBlank()) return
        mutable.update { it.copy(detailPlaybackRequested = true, screen = Screen.PLAYER,
            playbackSnapshot = if (startPlayback) (it.playbackSnapshot ?: PlaybackSnapshot(it.resumeMs, true)).copy(playWhenReady = true) else it.playbackSnapshot) }
    }
    internal fun finishLiveStartup(owner: ViewerApi?, channels: List<LiveChannel>) {
        val s = state.value
        if (s.screen != Screen.LIVE_PLAYER || s.livePlayback != null || owner !== siteFeed.value) return
        val current = api ?: return
        val channel = LiveChannelNavigation.startup(channels, store.lastLiveChannel(current.config.scope))
        if (channel == null) navigateTo(Screen.LIVE, false)
        else startLive(channel.playInfo(), Screen.LIVE_PLAYER)
    }

    private fun startLive(info: PlayInfo, screen: Screen) {
        liveFailover.reset()
        mutable.update { it.copy(screen = screen, livePlayback = info, liveAttemptId = it.liveAttemptId + 1,
            liveSwitchMessage = "", detailPlaybackRequested = false, busy = false, error = null) }
    }
    fun previewLive(info: PlayInfo) { startLive(info, Screen.LIVE) }
    fun playLive(info: PlayInfo) {
        job?.cancel()
        if (state.value.screen == Screen.LIVE && state.value.livePlayback == info) {
            mutable.update { it.copy(screen = Screen.LIVE_PLAYER) }
        } else startLive(info, Screen.LIVE_PLAYER)
    }
    fun selectLiveLine(lineId: String, episode: Int = 0) {
        val current = state.value.livePlayback ?: return
        val line = current.lines.firstOrNull { it.id == lineId } ?: return
        val url = line.episodes.getOrNull(episode)?.url?.takeIf(String::isNotBlank) ?: return
        startLive(current.copy(lineId = lineId, episode = episode, url = url), state.value.screen)
    }
    fun onLivePlaybackReady(info: PlayInfo, attemptId: Int) {
        val s = state.value
        if (s.livePlayback != info || s.liveAttemptId != attemptId) return
        api?.let { store.rememberLiveChannel(it.config.scope, info.movie.id.removePrefix("live:")) }
        mutable.update { it.copy(liveSwitchMessage = "") }
    }
    fun onLiveStable(info: PlayInfo, attemptId: Int) {
        val s = state.value
        if (s.livePlayback == info && s.liveAttemptId == attemptId) liveFailover.reset()
    }
    fun onLivePlaybackFailure(info: PlayInfo, attemptId: Int, reason: String): Boolean {
        val current = state.value
        if (!current.liveAutoSwitch || current.liveAttemptId != attemptId || current.livePlayback != info ||
            current.screen !in listOf(Screen.LIVE, Screen.LIVE_PLAYER)) return false
        val next = liveFailover.next(info) ?: run {
            mutable.update { it.copy(liveSwitchMessage = "所有线路均不可用，可手动切线或重试") }
            return false
        }
        val label = next.lines.first { it.id == next.lineId }.name
        mutable.update { it.copy(livePlayback = next, liveAttemptId = it.liveAttemptId + 1,
            liveSwitchMessage = "$reason，已自动切换至$label") }
        return true
    }
    internal suspend fun resolveCastEpisode(info: PlayInfo, episode: Int): PlayInfo {
        val source = checkNotNull(api)
        val next = source.play(info.movie.id, info.lineId, episode)
        require(next.url.isNotBlank())
        return next.copy(lines = stablePlayLines(info.lines, next.lines), movie = info.movie)
    }

    private val vodAttempts = VodAttempts()
    fun onVodStable(info: PlayInfo) { if (state.value.detail == info) vodAttempts.clear() }

    fun onVodPlaybackFailure(info: PlayInfo, snapshot: PlaybackSnapshot) {
        if (!state.value.vodAutoSwitch || state.value.detail != info || state.value.busy ||
            state.value.screen !in listOf(Screen.DETAIL, Screen.PLAYER)) return
        vodAttempts.failed(info)
        play(episode = info.episode, startPlayback = true, snapshot = snapshot, autoFailover = true)
    }

    fun setInteractionEffects(value: Boolean) {
        store.interactionEffects = value
        mutable.update { it.copy(interactionEffects = value) }
    }

    fun setVodAutoSwitch(value: Boolean) {
        store.vodAutoSwitch = value
        vodAttempts.clear()
        mutable.update { it.copy(vodAutoSwitch = value) }
    }

    fun play(line: String? = null, episode: Int? = null, startPlayback: Boolean = false, snapshot: PlaybackSnapshot? = null, autoFailover: Boolean = false) {
        if (!autoFailover) vodAttempts.clear()
        val s = state.value
        val info = s.detail ?: return
        if (episode != null && episode != info.episode) stopLineProbe()
        if (line == null && episode == null && info.url.isNotBlank()) {
            startDetailPlayback()
            return
        }
        val current = api ?: return
        val lineId = line ?: info.lineId
        val index = episode ?: info.episode
        val target = if (s.screen == Screen.PLAYER) Screen.PLAYER else Screen.DETAIL
        val shouldPlay = startPlayback || s.detailPlaybackRequested || s.detailAutoPlay || target == Screen.PLAYER
        val captured = snapshot ?: s.playbackSnapshot?.copy(positionMs = s.resumeMs) ?: PlaybackSnapshot(s.resumeMs, true)
        mutable.update { it.copy(playbackSnapshot = captured) }
        retry = { play(lineId, index, shouldPlay, captured) }
        work {
            val resolved = if (!autoFailover) current.play(info.movie.id, lineId, index) else {
                var candidate: PlayInfo? = null
                for (source in info.lines) {
                    if (source.episodes.getOrNull(index) == null || !vodAttempts.claim(source.id)) continue
                    try {
                        candidate = current.play(info.movie.id, source.id, index).takeIf { it.url.isNotBlank() }
                        if (candidate != null) break
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (e: Exception) {
                        if (e is ApiException && e.status == 401) throw e
                        continue
                    }
                }
                candidate ?: throw java.io.IOException("所有线路均无法播放，可手动切换线路或重试")
            }
            val next = resolved.copy(lines = stablePlayLines(info.lines, resolved.lines), movie = info.movie)
            require(next.url.isNotBlank()) { "该剧集暂无可用播放地址，请更换线路" }
            val record = (if (cloud == null) store.history(current.config.scope) else state.value.history).find {
                it.movie.id == next.movie.id && it.lineId == next.lineId && it.episode == next.episode
            }
            val resume = PlaybackPolicy.selectionPosition(info.episode, next.episode, captured.positionMs, record)
            val carry = captured.copy(positionMs = resume, playWhenReady = if (startPlayback) true else captured.playWhenReady)
            val validLines = next.lines.map { it.id }.toSet()
            mutable.update { it.copy(detail = next, resumeMs = resume, playbackSnapshot = carry, screen = target, detailPlaybackRequested = shouldPlay,
                lineProbes = it.lineProbes.filterKeys { id -> id in validLines }, lineProbeEpisodes = it.lineProbeEpisodes.filterKeys { id -> id in validLines }) }
            if (next.episode != info.episode && state.value.autoPreferLine) probeDetailLines(current, next)
        }
    }
    fun saveProgress(info: PlayInfo, position: Long, duration: Long) {
        val current = api ?: return
        val record = WatchRecord(info.movie, info.lineId, info.episode, position, duration)
        val history = cloud?.let { site ->
            if (info.isLive || position < 0 || info.movie.id.toLongOrNull() == null) return
            syncProgress(site, record, info)
            listOf(record) + state.value.history.filterNot { it.movie.id == info.movie.id }
        } ?: store.saveProgress(current.config.scope, record)
        mutable.update { state -> state.copy(history = history,
            resumeMs = if (state.detail?.movie?.id == info.movie.id && state.detail?.lineId == info.lineId && state.detail?.episode == info.episode)
                PlaybackPolicy.resumePosition(record) else state.resumeMs) }
    }
    fun toggleFavorite() { state.value.detail?.movie?.let(::toggleFavoriteMovie) }
    fun toggleFavoriteMovie(movie: Movie) {
        val current = api ?: return
        cloud?.let { return cloudFavorite(it, movie, state.value.favorites.none { item -> item.id == movie.id }) }
        store.toggleFavorite(current.config.scope, movie)
        mutable.update { it.copy(favorites = store.favorites(current.config.scope)) }
    }
    fun removeFavoriteMovie(movie: Movie) {
        val current = api ?: return
        cloud?.let { return cloudFavorite(it, movie, false) }
        val favorites = store.removeFavorite(current.config.scope, movie.id)
        mutable.update { it.copy(favorites = favorites) }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    suspend fun refreshCacheSize() {
        val bytes = withContext(Dispatchers.IO) { cacheSizeBytes() }
        mutable.update { it.copy(cacheSizeBytes = bytes) }
    }

    private fun cacheSizeBytes(): Long =
        (PosterRepository.get(getApplication()).diskCache?.size ?: 0L) + store.homeCacheSizeBytes() + siteCache.size

    suspend fun clearPosterCache() {
        featuredJob?.cancel()
        cacheRevision.incrementAndGet()
        viewModelScope.async {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val loader = PosterRepository.get(getApplication())
                    loader.memoryCache?.clear()
                    loader.diskCache?.clear()
                    homeWrites.withLock { store.clearHomeCache() }
                    siteCache.clear()
                    cacheSizeBytes()
                }
                detailPreviews.clear()
                libraryCache.clear()
                mutable.update { it.copy(cacheSizeBytes = bytes) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.update { it.copy(error = "缓存清理失败，请稍后重试") } }
        }.await()
    }
    fun loadDanmaku() {
        val info = state.value.detail ?: return
        val current = api ?: return
        val key = "${current.config.scope}:${info.movie.id}:${info.lineId}:${info.episode}:${info.url}"
        if (key == danmakuKey && state.value.danmakuStatus.isNotEmpty()) return
        danmakuJob?.cancel()
        danmakuKey = key
        mutable.update { it.copy(danmaku = emptyList(), danmakuMedia = null, danmakuStatus = "弹幕加载中") }
        danmakuJob = viewModelScope.launch {
            try {
                val comments = current.danmaku(info.movie.id, info.episode, info.movie.name)
                if (key == danmakuKey) mutable.update { if (it.detail == info && it.screen == Screen.PLAYER)
                    it.copy(danmaku = comments, danmakuMedia = info, danmakuStatus = "共${comments.size}条弹幕") else it }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (key == danmakuKey) mutable.update { it.copy(danmakuStatus = "弹幕暂不可用，可关闭后重开重试") } }
        }
    }
    fun suspendDanmaku() {
        danmakuJob?.cancel()
        danmakuKey = ""
        mutable.update { it.copy(danmaku = emptyList(), danmakuMedia = null, danmakuStatus = "") }
    }
    fun updatePlayerPreferences(update: (PlayerPreferences) -> PlayerPreferences) {
        val before = state.value.playerPreferences
        val value = update(before)
        if (value == before) return
        store.playerPreferences = value
        val decoderChanged = value.videoDecoder != before.videoDecoder
        if (decoderChanged) liveFailover.reset()
        mutable.update { it.copy(playerPreferences = value,
            liveSwitchMessage = if (decoderChanged) "" else it.liveSwitchMessage,
            liveAttemptId = it.liveAttemptId + if (decoderChanged && it.livePlayback != null) 1 else 0) }
    }

    fun setAudioDecoderMode(value: AudioDecoderMode) {
        if (value == state.value.audioDecoderMode) return
        store.audioDecoderMode = value
        liveFailover.reset()
        mutable.update { it.copy(audioDecoderMode = value, liveSwitchMessage = "",
            liveAttemptId = it.liveAttemptId + if (it.livePlayback != null) 1 else 0) }
    }
    fun setStartInLive(value: Boolean) { store.startInLive = value; mutable.update { it.copy(startInLive = value) } }
    fun setLiveAutoSwitch(value: Boolean) { store.liveAutoSwitch = value; mutable.update { it.copy(liveAutoSwitch = value) } }
    fun setPlayerClockMode(value: PlayerClockMode) { store.playerClockMode = value; mutable.update { it.copy(playerClockMode = value) } }
    fun setDetailAutoPlay(value: Boolean) { store.detailAutoPlay = value; mutable.update { it.copy(detailAutoPlay = value) } }
    fun setAutoPreferLine(value: Boolean) {
        store.autoPreferLine = value
        if (!value) stopLineProbe()
        mutable.update { it.copy(autoPreferLine = value, lineProbes = if (value) it.lineProbes else emptyMap(), lineProbeEpisodes = if (value) it.lineProbeEpisodes else emptyMap(), lineChoiceMessage = "") }
    }
    fun setAutoNext(value: Boolean) { store.autoNext = value; mutable.update { it.copy(autoNext = value) } }
    fun clearHistory() { cloud?.let { return deleteProgress(it, null) }; api?.let { store.clearHistory(it.config.scope) }; mutable.update { it.copy(history = emptyList()) } }
    fun removeHistory(movieId: String) {
        val current = api ?: return
        cloud?.let { return deleteProgress(it, movieId) }
        store.removeHistory(current.config.scope, movieId)
        mutable.update { it.copy(history = store.history(current.config.scope)) }
    }
    fun clearSearches() { api?.let { store.clearSearches(it.config.scope) }; mutable.update { it.copy(searches = emptyList()) } }

    // Main.immediate may resume before the constructor returns. Initialize every dependency first.
    init {
        if (startOnCreate) {
            boundOrigin?.let { store.rememberOrigin(it) }
            store.config?.let {
                if (store.loginOrigin.isBlank()) store.rememberOrigin(it.origin)
                if (it.viewerId == 0L) store.disconnect()
            }
            startSaved()
        }
    }
}
