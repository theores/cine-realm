package com.watchtv.data.cast

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.watchtv.data.PlayInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

data class CastMedia(val info: PlayInfo, val positionMs: Long, val durationMs: Long, val playWhenReady: Boolean, val sourceOrigin: String = "") {
    val title: String get() = info.movie.name + if (info.isLive) "" else info.lines.firstOrNull { it.id == info.lineId }?.episodes?.getOrNull(info.episode)?.name?.let { " · $it" }.orEmpty()
}
data class CastReturn(val id: Long, val media: CastMedia, val positionMs: Long, val playWhenReady: Boolean)
data class CastState(val devices: List<CastDevice> = emptyList(), val scanning: Boolean = false, val connecting: Boolean = false,
    val active: Boolean = false, val stopping: Boolean = false, val commandBusy: Boolean = false,
    val device: CastDevice? = null, val media: CastMedia? = null, val positionMs: Long = 0, val durationMs: Long = 0,
    val positionKnown: Boolean = false, val playing: Boolean = false, val volume: Int? = null, val ended: Boolean = false,
    val error: String? = null, val returnToLocal: CastReturn? = null, val transport: String = "")

class CastViewModel @JvmOverloads constructor(application: Application, private val client: DlnaClient = DlnaClient(application)) : AndroidViewModel(application) {
    private val mutable = MutableStateFlow(CastState())
    val state = mutable.asStateFlow()
    private val mutex = Mutex()
    private var generation = 0L
    @Volatile private var scanGeneration = 0L
    private var scanJob: Job? = null
    private var command: Job? = null
    private var polling: Job? = null
    private var foreground = false
    private var launchedAt = 0L

    fun scan() {
        cancelScan()
        val token = ++scanGeneration
        mutable.update { it.copy(scanning = true, error = null, devices = listOfNotNull(it.device.takeIf { _ -> it.active })) }
        scanJob = viewModelScope.launch {
            try {
                val devices = client.discover { list -> if (token == scanGeneration) mutable.update { it.copy(devices = list) } }
                if (token == scanGeneration) mutable.update { it.copy(devices = devices) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (token == scanGeneration) mutable.update { it.copy(error = "搜索失败，请检查局域网和电视投屏开关") } }
            finally { if (token == scanGeneration) mutable.update { it.copy(scanning = false) } }
        }
    }
    fun cancelScan() { scanGeneration++; scanJob?.cancel(); client.cancelDiscovery(); mutable.update { it.copy(scanning = false) } }
    fun clearError() { mutable.update { it.copy(error = null) } }
    fun showError(message: String) { mutable.update { it.copy(error = message) } }
    fun setForeground(value: Boolean) { foreground = value; if (value) startPolling() else { polling?.cancel(); polling = null } }

    private suspend fun <T> probe(block: suspend () -> T): T? =
        try { withTimeoutOrNull(1200) { block() } } catch (_: IOException) { null }

    // A receiver can start playback before replying to either SOAP command.
    // Never resend the URI during recovery: that would restart a playing movie.
    private suspend fun startReceiver(device: CastDevice, media: CastMedia): Boolean {
        val url = media.info.url
        var loaded = false
        var acknowledged = false
        try {
            client.setMedia(device, url, media.title, if (media.info.isLive) 0 else media.durationMs)
            loaded = true
            client.play(device)
            acknowledged = true
        } catch (fault: CastSoapFault) {
            if (fault.code != 701) throw fault
        } catch (_: IOException) {
            // Lost acknowledgement. Confirm using the renderer's current media and state below.
        }
        var previous: Long? = null
        var missing = 0
        repeat(if (acknowledged) 24 else 8) { attempt ->
            val transport = probe { readTransport(device) ?: "UNSUPPORTED" }
            if (acknowledged && transport == "UNSUPPORTED") return false
            val playing = transport == "PLAYING" || transport == "PAUSED_PLAYBACK"
            if (acknowledged && playing) return true
            if (!acknowledged || attempt >= 2) {
                val position = probe { client.position(device) }
                val track = position?.trackUri?.takeIf { it.startsWith("http", ignoreCase = true) }
                val current = when {
                    acknowledged || track == url -> track
                    else -> probe { client.currentUri(device) }?.takeIf { it.startsWith("http", ignoreCase = true) } ?: track
                }
                val matches = current == url || (loaded && current == null)
                val elapsed = position?.positionMs
                if (matches && playing) return true
                if (matches && elapsed != null && previous?.let { elapsed > it } == true) return true
                previous = elapsed.takeIf { matches }
            }
            // Devices without transport status accept Play, but may not support seeking.
            missing = if (transport.isNullOrBlank()) missing + 1 else 0
            if (acknowledged && missing >= 3) return false
            delay(500)
        }
        throw IOException("电视未确认播放当前影片")
    }

    fun startCast(device: CastDevice, media: CastMedia) {
        if (state.value.connecting && state.value.device?.id == device.id && state.value.media?.info?.url == media.info.url) return
        if (state.value.stopping) return
        if (state.value.active && state.value.device?.id != device.id) { mutable.update { it.copy(error = "请先停止当前投屏，再选择其他设备") }; return }
        cancelScan(); command?.cancel(); polling?.cancel(); polling = null
        val token = ++generation
        val wasActive = state.value.active
        mutable.update { it.copy(connecting = true, commandBusy = false, error = null, device = device, media = media,
            positionMs = media.positionMs, durationMs = if (media.info.isLive) 0 else media.durationMs, positionKnown = false, ended = false,
            volume = if (it.active) it.volume else null, returnToLocal = null) }
        command = viewModelScope.launch {
            try {
                var seekFailed = false
                var pauseFailed = false
                mutex.withLock {
                    val verifiedTransport = withTimeout(if (listOf("kodi", "macast", "mpv").any { device.name.contains(it, true) }) 35_000L else 20_000L) {
                        startReceiver(device, media)
                    }
                    if (token != generation) throw CancellationException()
                    mutable.update { it.copy(active = true, playing = true) }
                    if (!media.info.isLive && media.positionMs >= 2000) {
                        try { seekFailed = !verifiedTransport || (withTimeoutOrNull(2500) { client.seek(device, media.positionMs); false } ?: true) }
                        catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { seekFailed = true }
                    }
                    if (!media.playWhenReady) {
                        try { pauseFailed = withTimeoutOrNull(1500) { client.pause(device); false } ?: true }
                        catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { pauseFailed = true }
                    }
                }
                if (token != generation) return@launch
                launchedAt = System.nanoTime()
                mutable.update { it.copy(active = true, connecting = false, playing = media.playWhenReady || pauseFailed,
                    transport = if (media.playWhenReady || pauseFailed) "PLAYING" else "PAUSED_PLAYBACK",
                    positionMs = if (seekFailed) 0 else media.positionMs,
                    error = when { seekFailed -> "设备不支持续播定位，已从设备当前进度播放"; pauseFailed -> "设备不支持暂停，正在继续播放"; else -> null }) }
                startPolling()
                val volume = try { withTimeoutOrNull(1200) { mutex.withLock { client.volume(device) } } }
                    catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                if (token == generation && volume != null) mutable.update { it.copy(volume = volume) }
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (token == generation) {
                    if (wasActive) returnLocally("续投失败，已回到本机", media.playWhenReady)
                    else mutable.update { it.copy(active = false, connecting = false, device = null, media = null, error = "投屏失败，请确认设备能访问并播放当前媒体地址") }
                }
            }
        }
    }
    fun replaceMedia(media: CastMedia) { state.value.device?.takeIf { state.value.active }?.let { startCast(it, media) } }
    fun cancelConnection() {
        if (!state.value.connecting) return
        generation++; command?.cancel()
        if (state.value.active) returnLocally("已取消续投，回到本机", state.value.media?.playWhenReady == true)
        else mutable.update { it.copy(connecting = false, active = false, device = null, media = null) }
    }
    fun toggle() { val pause = state.value.playing; control { device -> if (pause) client.pause(device) else client.play(device); mutable.update { it.copy(playing = !pause, ended = false) } } }
    fun seek(positionMs: Long) {
        if (state.value.media?.info?.isLive != false) return
        val target = positionMs.coerceIn(0, state.value.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
        control { device -> client.seek(device, target); mutable.update { it.copy(positionMs = target, positionKnown = true, ended = false) } }
    }
    fun setVolume(value: Int) { control { device -> client.setVolume(device, value); mutable.update { it.copy(volume = value.coerceIn(0, 100)) } } }
    private fun control(block: suspend (CastDevice) -> Unit) {
        val current = state.value
        val device = current.device ?: return
        if (!current.active || current.connecting || current.commandBusy || current.stopping) return
        val token = generation
        mutable.update { it.copy(commandBusy = true, error = null) }
        command = viewModelScope.launch {
            try { mutex.withLock { if (token == generation && state.value.active) block(device) }; if (token == generation) startPolling() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (token == generation) mutable.update { it.copy(error = "设备不支持该操作或暂时无响应") } }
            finally { if (token == generation) mutable.update { it.copy(commandBusy = false) } }
        }
    }
    fun stop() {
        val current = state.value
        if (current.stopping) return
        if (!current.active) { cancelConnection(); return }
        generation++; command?.cancel(); polling?.cancel(); polling = null
        mutable.update { it.copy(stopping = true, commandBusy = true) }
        val token = generation
        command = viewModelScope.launch {
            try {
                mutex.withLock {
                    val position = if (current.media?.info?.isLive == true) null else try { withTimeoutOrNull(1200) { current.device?.let { client.position(it) } } }
                        catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                    val stopped = try { withTimeoutOrNull(1500) { current.device?.let { client.stop(it) }; true } ?: false }
                        catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { false }
                    if (token == generation) {
                        mutable.update { it.copy(positionMs = position?.positionMs ?: it.positionMs,
                            durationMs = position?.durationMs?.takeIf { value -> value > 0 } ?: it.durationMs) }
                        returnLocally(if (stopped) null else "已回到本机，未能确认电视停止；必要时请用电视遥控器停止播放",
                            if (current.connecting) current.media?.playWhenReady == true else current.playing)
                    }
                }
            } finally { if (token == generation) mutable.update { it.copy(stopping = false, commandBusy = false) } }
        }
    }
    private fun returnLocally(message: String?, shouldPlay: Boolean) {
        val current = state.value
        val returned = current.media?.let { CastReturn(generation, it.copy(durationMs = current.durationMs), current.positionMs, shouldPlay) }
        mutable.update { it.copy(active = false, connecting = false, commandBusy = false, device = null, media = null, error = message, returnToLocal = returned) }
    }
    fun consumeReturn(id: Long) { mutable.update { if (it.returnToLocal?.id == id) it.copy(returnToLocal = null) else it } }

    private suspend fun readTransport(device: CastDevice): String? = try {
        client.transport(device)
    } catch (fault: CastSoapFault) {
        if (fault.code == 401) null else throw fault
    }

    private fun startPolling() {
        if (!foreground || !state.value.active || state.value.connecting || state.value.ended || polling?.isActive == true) return
        val token = generation
        polling = viewModelScope.launch {
            var failures = 0
            var stopped = 0
            while (isActive && foreground && token == generation && state.value.active && !state.value.ended) {
                try {
                    mutex.withLock {
                        val device = state.value.device ?: return@withLock
                        val transport = readTransport(device).orEmpty()
                        val position = if (state.value.media?.info?.isLive == true) null else try { withTimeoutOrNull(1200) { client.position(device) } } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                        if (token != generation) return@withLock
                        failures = 0
                        val advancing = (position?.positionMs ?: 0L) > state.value.positionMs
                        mutable.update { it.copy(positionMs = position?.positionMs ?: it.positionMs,
                            durationMs = if (it.media?.info?.isLive == true) 0 else position?.durationMs?.takeIf { duration -> duration > 0 } ?: it.durationMs,
                            positionKnown = position?.positionMs != null, transport = transport.ifBlank { it.transport },
                            playing = when (transport) { "PLAYING" -> true; "PAUSED_PLAYBACK", "STOPPED", "NO_MEDIA_PRESENT" -> false; else -> it.playing }) }
                        stopped = if (!advancing && transport in listOf("STOPPED", "NO_MEDIA_PRESENT")) stopped + 1 else 0
                        if (stopped >= 2 && (System.nanoTime() - launchedAt) / 1_000_000 > 5000) {
                            val current = state.value
                            if (current.durationMs > 0 && current.positionMs >= current.durationMs - 5000 && current.media?.info?.isLive == false)
                                mutable.update { it.copy(ended = true, playing = false) }
                            else { generation++; returnLocally("电视端已停止播放，已回到本机", false) }
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (++failures >= 3 && token == generation) { generation++; returnLocally("投屏连接中断，已回到本机", state.value.playing) } }
                delay(2000)
            }
        }
    }
    override fun onCleared() { client.cancelDiscovery(); super.onCleared() }
}
