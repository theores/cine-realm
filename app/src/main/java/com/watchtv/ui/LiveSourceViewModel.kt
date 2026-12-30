package com.watchtv.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.watchtv.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.update
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class LiveState(val sources: List<LiveSubscription> = emptyList(), val channels: List<LiveChannel> = emptyList(),
    val busy: Boolean = false, val error: String? = null, val savedRevision: Int = 0,
    val sourceErrors: Map<String, String> = emptyMap(), val schedules: Map<String, ChannelSchedule> = emptyMap(),
    val epgBusy: Boolean = false, val epgFailed: Boolean = false, val guideNowMs: Long = System.currentTimeMillis(),
    val epgIncomplete: Boolean = false, val catalog: LiveCatalog = LiveCatalog(emptyList()))

internal fun LiveState.guideRefreshIntervalMs(): Long = if (epgFailed || epgIncomplete) 5 * 60_000L else 4 * 3_600_000L

class LiveSourceViewModel(application: Application) : AndroidViewModel(application) {
    private val store = LiveSourceStore(application)
    private val repository = LiveSourceRepository()
    private val epgRepository = EpgRepository(application)
    private var retrySources = emptySet<String>()
    private var guideJob: Job? = null
    private var guideChannels = emptyList<LiveChannel>()
    private var lastGuideRefresh = 0L
    private var nowJob: Job? = null
    private val nextLookup = mutableMapOf<String, Long>()
    private var guideDay = 0
    private val mutable = MutableStateFlow(LiveState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private val reloadMutex = Mutex()
    private val prefs = application.getSharedPreferences("watchtv-live", android.content.Context.MODE_PRIVATE)
    private val sourcesListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "sources") viewModelScope.launch { reload() }
    }
    init {
        prefs.registerOnSharedPreferenceChangeListener(sourcesListener)
        viewModelScope.launch { reload() }
    }
    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(sourcesListener)
        super.onCleared()
    }
    private var site: ViewerApi? = null
    private var siteChannels = emptyList<LiveChannel>()

    private val snapshots = SiteCache(application.cacheDir)
    private var checkedAt = 0L

    internal fun bindSite(next: ViewerApi?) {
        if (site === next) return
        job?.cancel()
        guideJob?.cancel()
        nowJob?.cancel()
        nextLookup.clear()
        guideChannels = emptyList()
        retrySources = emptySet()
        lastGuideRefresh = 0L
        site = next
        siteChannels = emptyList()
        checkedAt = 0L
        mutable.value = LiveState()
        if (next == null) { viewModelScope.launch { reload() }; return }
        execute {
            val now = System.currentTimeMillis()
            val cached = withContext(Dispatchers.IO) { snapshots.channels(next, now) }
            if (site !== next) return@execute
            if (cached != null) {
                checkedAt = if (cached.second.any { it.siteKey.isBlank() }) 0L else cached.first
                siteChannels = cached.second
                reload()
            }
            if (needsRefresh(now)) updateSite(next)
        }
    }

    // Use exactly the same site, cache and in-flight refresh as the live guide.
    // A slow site must not trap the viewer in fullscreen, or resurrect playback on Back.
    internal suspend fun startupChannels(owner: ViewerApi?): List<LiveChannel> {
        bindSite(owner)
        if (owner == null) {
            reload()
            if (site != null) return emptyList()
            if (state.value.channels.isEmpty() && state.value.sources.any { it.enabled }) refreshIfNeeded()
        }
        kotlinx.coroutines.withTimeoutOrNull(8_000) { job?.join() }
        return if (site === owner) state.value.channels else emptyList()
    }

    private fun needsRefresh(now: Long) = now - checkedAt !in 0 until 30 * 60_000L

    fun refreshIfNeeded() {
        if (job?.isActive == true || !needsRefresh(System.currentTimeMillis())) return
        refresh()
    }

    private suspend fun updateSite(current: ViewerApi) {
        try {
            val list = current.channels()
            if (site !== current) return
            checkedAt = System.currentTimeMillis()
            siteChannels = list
            reload()
            withContext(Dispatchers.IO) { snapshots.saveChannels(current, list) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (site !== current) return
            if (e is ViewerError && e.status in listOf(401, 403)) {
                siteChannels = emptyList()
                reload()
                withContext(Dispatchers.IO) { snapshots.clear() }
            }
            mutable.update { it.copy(error = if (it.channels.isEmpty()) "暂时无法加载站点直播" else "更新失败，正在显示缓存频道") }
        }
    }

    private suspend fun reload() = reloadMutex.withLock {
        val owner = site
        val local = if (owner != null) emptyList<LiveSubscription>() to siteChannels
            else withContext(Dispatchers.IO) { store.sources() to store.enabledChannels() }
        val previous = state.value
        val (catalog, channelIds) = withContext(Dispatchers.Default) {
            if (local.second == previous.channels) return@withContext previous.catalog to null
            val catalog = LiveCatalog(local.second.map {
                ChannelPresentation(it.name, it.group, id = it.id, logos = it.logoCandidates, hasGuideSource = it.epgUrls.isNotEmpty())
            })
            catalog to local.second.mapTo(HashSet()) { it.id }
        }
        val cached = if (previous.channels.isEmpty() && !channelIds.isNullOrEmpty()) withContext(Dispatchers.IO) {
            epgRepository.readDailySchedules(channelIds, System.currentTimeMillis())
        } else emptyMap()
        if (site !== owner) return@withLock
        val sourceIds = local.first.filter { it.enabled }.mapTo(HashSet()) { it.id }
        mutable.update { current ->
            current.copy(sources = local.first, channels = if (channelIds == null) current.channels else local.second, catalog = catalog,
                schedules = if (channelIds == null) current.schedules else cached + current.schedules.filterKeys { it in channelIds },
                sourceErrors = current.sourceErrors.filterKeys { it in sourceIds })
        }
        // Cast discovery needs channels on startup. Only LiveGuideScope needs the guide.
    }
    fun updateGuideClock() { mutable.update { it.copy(guideNowMs = System.currentTimeMillis()) } }
    internal suspend fun dayGuide(id: String): ChannelSchedule? {
        val owner = site ?: return null
        val channel = siteChannels.find { it.id == id && it.siteKey.isNotBlank() } ?: return null
        val result = owner.dayGuide(channel)
        return result.takeIf { site === owner }
    }

    // A /now response often covers only two programmes. Its lifetime is independent of XML caching.
    private suspend fun fetchNow(owner: ViewerApi, channels: List<LiveChannel>) {
        for (chunk in channels.filter { it.siteKey.isNotBlank() }.chunked(80)) {
            val live = try { owner.nowPlaying(chunk) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyMap() }
            if (owner !== site) return
            val now = System.currentTimeMillis()
            for (channel in chunk) {
                val end = live[channel.id]?.programmes?.maxOfOrNull { it.endMs }
                nextLookup[channel.id] = if (end == null || end <= now) now + 300_000
                    else maxOf(now + 60_000, end - 60_000)
            }
            if (live.isNotEmpty()) mutable.update { old -> old.copy(schedules = old.schedules + live.mapValues { (id, fresh) ->
                mergeChannelSchedule(old.schedules[id], fresh, now)
            }, guideNowMs = now) }
        }
    }

    private fun replenishNow(channels: List<LiveChannel>) {
        val owner = site ?: return
        if (nowJob?.isActive == true) return
        val now = System.currentTimeMillis()
        val schedules = state.value.schedules
        val due = channels.filter { channel ->
            if (channel.siteKey.isBlank() || now < (nextLookup[channel.id] ?: 0L)) return@filter false
            val schedule = schedules[channel.id]
            val current = schedule?.current(now)
            current == null || (current.endMs <= now + 60_000 && schedule.current(current.endMs) == null)
        }
        if (due.isNotEmpty()) nowJob = viewModelScope.launch { fetchNow(owner, due) }
    }

    fun refreshGuides(force: Boolean = true) {
        val channels = state.value.channels
        val today = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.YEAR) * 366 + it.get(java.util.Calendar.DAY_OF_YEAR) }
        if (!force && today == guideDay && channels == guideChannels) {
            if (guideJob?.isActive == true) return
            if (System.currentTimeMillis() - lastGuideRefresh < state.value.guideRefreshIntervalMs()) {
                replenishNow(channels)
                return
            }
        }
        nowJob?.cancel()
        nextLookup.clear()
        guideJob?.cancel()
        guideChannels = channels
        guideDay = today
        val urls = channels.flatMap { it.epgUrls }.distinct()
        val retry = retrySources
        if (urls.isEmpty()) {
            lastGuideRefresh = System.currentTimeMillis()
            mutable.update { it.copy(schedules = emptyMap(), epgBusy = false, epgFailed = false, epgIncomplete = false) }; return
        }
        mutable.update { it.copy(epgBusy = true, epgFailed = false) }
        val owner = site
        guideJob = viewModelScope.launch {
            try {
                if (owner != null) launch { fetchNow(owner, channels) }
                val guides = linkedMapOf<String, Result<EpgGuide>>()
                channelFlow {
                    val limit = Semaphore(3)
                    urls.forEach { url -> launch {
                        val result = limit.withPermit {
                            try {
                                Result.success(epgRepository.load(url, force || url in retry,
                                    onCached = { send(url to Result.success(it)) }))
                            }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: Exception) { Result.failure<EpgGuide>(error) }
                        }
                        send(url to result)
                    } }
                }.collect { (url, result) ->
                    guides[url] = result
                    val now = System.currentTimeMillis()
                    val schedules = withContext(Dispatchers.IO) { channels.mapNotNull { channel ->
                        val matches = channel.epgUrls.mapNotNull { guides[it]?.getOrNull()?.resolve(channel, it) }
                        val schedule = matches.firstOrNull { it.today(now).isNotEmpty() } ?: matches.firstOrNull()
                        schedule?.let { channel.id to it }
                    }.toMap() }
                    mutable.update {
                        val merged = it.schedules + schedules.mapValues { (id, schedule) ->
                            mergeChannelSchedule(it.schedules[id], schedule, now)
                        }
                        it.copy(schedules = merged, guideNowMs = now,
                        epgIncomplete = channels.any { channel ->
                            channel.epgUrls.isNotEmpty() && merged[channel.id]?.today(now).isNullOrEmpty() &&
                                channel.epgUrls.any { url -> guides[url]?.let { it.isFailure || it.getOrNull()?.stale == true } == true }
                        },
                        epgFailed = guides.values.any { guide -> guide.isFailure || guide.getOrNull()?.stale == true }) }
                }
                // A valid schedule can legitimately omit some channels. Only bypass
                // the four-hour disk cache for sources that actually failed.
                retrySources = guides.filterValues { it.isFailure || it.getOrNull()?.stale == true }.keys.toSet()
                lastGuideRefresh = System.currentTimeMillis()
                val schedules = state.value.schedules
                val now = lastGuideRefresh
                withContext(Dispatchers.IO) { epgRepository.writeDailySchedules(schedules, now) }
            } finally { if (coroutineContext.isActive) mutable.update { it.copy(epgBusy = false) } }
        }
    }
    fun clearError() { mutable.update { it.copy(error = null) } }
    fun saveAddress(address: String) {
        val url = address.trim().toHttpUrlOrNull()
        if (url == null) { mutable.update { it.copy(error = "请输入有效的 HTTP/HTTPS 直播订阅地址") }; return }
        execute {
            val channels = repository.fetch(url.toString())
            withContext(Dispatchers.IO) {
                val item = LiveSubscription(LiveSourceParser.id(url.toString()), url.host, url.toString())
                store.cache(item.id, channels)
                store.upsert(item)
            }
            reload()
            mutable.update { it.copy(savedRevision = it.savedRevision + 1) }
        }
    }
    fun cancelOperation() { job?.cancel(); mutable.update { it.copy(busy = false) } }
    fun refresh(id: String? = null) = execute {
        val current = site
        if (current != null && id == null) return@execute updateSite(current)
        reload()
        if (current != null || site != null) return@execute
        val sources = withContext(Dispatchers.IO) { store.sources().filter { it.enabled && (id == null || it.id == id) } }
        mutable.update { it.copy(sourceErrors = it.sourceErrors.filterKeys { key -> sources.none { source -> source.id == key } }) }
        val limit = Semaphore(3)
        coroutineScope {
            sources.map { source -> async {
                limit.withPermit {
                    try {
                        val channels = repository.fetch(source.url)
                        withContext(Dispatchers.IO) { store.cache(source.id, channels) }
                        reload()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { mutable.update { it.copy(sourceErrors = it.sourceErrors + (source.id to (e.message ?: "订阅暂不可用"))) } }
                }
            } }.awaitAll()
        }
        reload()
        val failed = state.value.sourceErrors.size
        if (failed == 0) checkedAt = System.currentTimeMillis()
        if (failed > 0) mutable.update { it.copy(error = if (it.channels.isEmpty()) "暂时无法获取直播频道，请检查订阅地址或网络" else "$failed 个源更新失败，继续使用可用频道与缓存") }
    }
    fun remove(id: String) = execute { withContext(Dispatchers.IO) { store.remove(id) }; reload() }
    fun setEnabled(id: String, enabled: Boolean) = execute {
        withContext(Dispatchers.IO) { store.save(store.sources().map { if (it.id == id) it.copy(enabled = enabled) else it }) }
        reload()
    }
    private fun execute(block: suspend () -> Unit) {
        job?.cancel()
        mutable.update { it.copy(busy = true, error = null) }
        job = viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.update { it.copy(error = "直播订阅操作失败，请检查格式、网络及内容大小（最多 4MB）") } }
            finally { if (coroutineContext.isActive) mutable.update { it.copy(busy = false) } }
        }
    }
}

@androidx.compose.runtime.Composable
internal fun liveSourceModel(): LiveSourceViewModel {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as Application
    return androidx.lifecycle.viewmodel.compose.viewModel { LiveSourceViewModel(app) }
}
