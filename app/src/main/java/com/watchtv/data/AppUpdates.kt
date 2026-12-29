package com.watchtv.data

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.watchtv.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

internal data class Release(val version: String, val code: Int, val notes: String, val url: String, val size: Long, val hash: String)

internal fun releaseCode(version: String): Int {
    require(Regex("""(?:0|[1-9]\d{0,3})(?:\.(?:0|[1-9]\d{0,2})){2}""").matches(version))
    val (a,b,c) = version.split('.').map(String::toInt)
    require(a <= 2099)
    return a * 1000000 + b * 1000 + c
}

internal fun parseRelease(json: JSONObject, repo: String, installed: Int): Release? {
    if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
    val version = json.getString("tag_name").removePrefix("v")
    val code = releaseCode(version)
    if (code <= installed) return null
    val assets = json.getJSONArray("assets")
    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.single { it.getString("name").endsWith(".apk") }
    val url = apk.getString("browser_download_url")
    require(url.startsWith("https://github.com/$repo/releases/download/v$version/", ignoreCase = true))
    val hash = apk.getString("digest").removePrefix("sha256:")
    require(hash.matches(Regex("[0-9a-f]{64}")))
    val size = apk.getLong("size")
    require(size in 1L..250_000_000L)
    return Release(version, code, json.optString("body").take(16000), url, size, hash)
}

internal fun siteRelease(json: JSONObject, origin: String, installed: Int): Release? {
    require(origin.startsWith("https://"))
    val version = json.getString("version").removePrefix("v")
    val code = releaseCode(version)
    if (code <= installed) return null
    val digest = json.getString("sha256")
    require(digest.matches(Regex("[0-9a-f]{64}")))
    val size = json.getLong("size")
    require(size in 1L..250_000_000L)
    return Release(version, code, json.optString("notes").take(16000), "$origin/api/cine-realm.apk", size, digest)
}

internal enum class Step { Checking, Current, Syncing, Failed, Available, Downloading, Paused, Ready, Permission }

internal enum class InstallRoute { SETTINGS, CONFIRM, INSTALL }

internal fun requestInstallPermission(context: Context, automatic: Boolean): InstallRoute {
    if (Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()) return InstallRoute.INSTALL
    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        InstallRoute.SETTINGS
    } catch (_: ActivityNotFoundException) {
        // Some TV firmware has an installer but no per-source settings activity.
        if (automatic) InstallRoute.CONFIRM else InstallRoute.INSTALL
    }
}
internal data class UpdateState(val step: Step, val release: Release? = null, val progress: Int = 0,
    val message: String = "", val hidden: Boolean = false, val justDownloaded: Boolean = false)

// Use the same verified certificate chain as the media API on old TVs. Official
// downloads may follow HTTPS redirects, metadata and bound APKs must stay local.
internal fun newUpdateClient(): OkHttpClient = SourceTls.client.newBuilder()
    .followRedirects(true).followSslRedirects(false).callTimeout(120, TimeUnit.SECONDS).build()

internal class AppUpdates @JvmOverloads constructor(app: Application,
    client: OkHttpClient? = null) : AndroidViewModel(app) {
    private val updateClient by lazy { client ?: newUpdateClient() }
    private val prefs = app.getSharedPreferences("updates", 0)
    private val installation = app.getSharedPreferences("installation", 0)
    private val channel get() = installation.getString("origin", null)
    private val localClient by lazy { updateClient.newBuilder().followRedirects(false).build() }
    val autoInstall = MutableStateFlow(prefs.getBoolean("autoInstall", false))
    fun changeAutoInstall(enabled: Boolean) {
        prefs.edit().putBoolean("autoInstall", enabled).apply()
        autoInstall.value = enabled
    }
    private fun metadata(url: String): JSONObject {
        val pending = localClient.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
        pending.timeout().timeout(12, TimeUnit.SECONDS)
        call = pending
        return pending.execute().use {
            check(it.isSuccessful) { "HTTP ${it.code}" }
            JSONObject(it.body!!.string())
        }
    }
    private val directory = File(app.cacheDir, "updates")
    // FileProvider URLs must identify the actual archive, including the channel payload.
    internal fun archiveFile(release: Release): File {
        require(releaseCode(release.version) == release.code && release.hash.matches(Regex("[0-9a-f]{64}")))
        return File(directory, "cine-realm-${release.version}-${release.hash}.apk")
    }
    private var lastForegroundCheck: Long? = null
    private var installing: Job? = null

    fun onForeground(now: Long = android.os.SystemClock.elapsedRealtime()) {
        if (lastForegroundCheck?.let { now - it in 0 until 60_000L } == true) return
        if (state.value?.hidden == false || job?.isActive == true) return
        lastForegroundCheck = now
        checkForUpdates(false)
    }
    val state = MutableStateFlow<UpdateState?>(null)
    private var job: Job? = null
    private val files = Mutex()
    private var ready: UpdateState? = null
    @Volatile private var call: okhttp3.Call? = null

    private fun rememberVerified(release: Release) {
        prefs.edit().putString("verifiedOrigin", channel.orEmpty())
            .putString("verifiedHash", release.hash).putString("verifiedVersion", release.version)
            .putLong("verifiedSize", release.size).apply()
    }

    private suspend fun offlinePackage(): UpdateState? = withContext(Dispatchers.IO) {
        if (prefs.getString("verifiedOrigin", null) != channel.orEmpty()) return@withContext null
        val version = prefs.getString("verifiedVersion", null) ?: return@withContext null
        runCatching {
            val saved = Release(version, releaseCode(version), "", "", prefs.getLong("verifiedSize", 0),
                prefs.getString("verifiedHash", null).orEmpty())
            verifyForInstall(saved)
            UpdateState(Step.Ready, saved, hidden = true)
        }.getOrNull()
    }

    fun close() {
        installing?.cancel()
        job?.cancel()
        call?.cancel()
        state.value = null
    }

    fun dismiss(step: Step) {
        val current = state.value ?: return
        if (current.step != step) return
        when (step) {
            Step.Downloading, Step.Paused -> state.value = current.copy(hidden = true)
            Step.Ready, Step.Permission -> {
                ready = current.copy(step = Step.Ready, hidden = true, justDownloaded = false)
                state.value = ready
                prefs.edit().putString("deferred", current.release?.hash).apply()
            }
            else -> close()
        }
    }

    private class SyncPending(val hint: String, val announced: Int = 0) : Exception(hint)

    private fun channelRelease(origin: String): Release? {
        val json = metadata("$origin/api/cine-realm/status").getJSONObject("data")
        val available = json.optString("version").removePrefix("v").takeIf { it.isNotBlank() }?.let(::releaseCode) ?: 0
        val latest = json.optString("latest").removePrefix("v")
        if (latest.isNotBlank()) {
            val announced = releaseCode(latest)
            if (announced > maxOf(available, BuildConfig.VERSION_CODE)) {
                throw SyncPending("站点正在同步 v$latest，请稍后重试。", announced)
            }
        }
        if (available > BuildConfig.VERSION_CODE) return siteRelease(json, origin, BuildConfig.VERSION_CODE)
        if (json.optBoolean("checking")) throw SyncPending("站点正在检查新版本，请稍后重试。")
        if (json.optString("issue").isNotBlank() || available == 0) throw SyncPending("站点暂时无法同步新版本，请稍后重试。")
        return null
    }

    private suspend fun latestRelease(): Release? = withContext(Dispatchers.IO) {
        val origin = channel
        val siteError = if (origin == null) null else try {
            return@withContext channelRelease(origin)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { e }
        ensureActive()
        val repo = BuildConfig.REPO
        val official = try {
            parseRelease(metadata("https://api.github.com/repos/$repo/releases/latest"), repo, BuildConfig.VERSION_CODE)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw siteError ?: e }
        if (siteError is SyncPending && siteError.announced > (official?.code ?: BuildConfig.VERSION_CODE)) throw siteError
        official
    }

    fun checkForUpdates(manual: Boolean) {
        val current = state.value
        if (current != null && current.step in setOf(Step.Checking, Step.Downloading, Step.Permission)) {
            if (manual) state.value = current.copy(hidden = false)
            return
        }
        if (!manual && (job?.isActive == true || current?.hidden == false)) return
        if (current?.step == Step.Ready) ready = current
        val fallback = ready
        job?.cancel()
        call?.cancel()
        if (manual) state.value = UpdateState(Step.Checking)
        job = viewModelScope.launch {
            try {
                val fresh = latestRelease()
                val result = fresh?.takeIf { it.code >= (fallback?.release?.code ?: 0) }
                if (result != null) {
                    val cached = withContext(Dispatchers.IO) {
                        archiveFile(result).isFile && runCatching { verifyForInstall(result) }.isSuccess
                    }
                    val active = prefs.getString("transfer", null) == result.hash
                    when {
                        cached -> {
                            rememberVerified(result)
                            ready = UpdateState(Step.Ready, result,
                                hidden = !manual && prefs.getString("deferred", null) == result.hash)
                            state.value = ready
                            forgetTransfer()
                        }
                        active && prefs.getBoolean("paused", false) -> {
                            val bytes = withContext(Dispatchers.IO) { partial(result).length() }
                            state.value = UpdateState(Step.Paused, result,
                                (bytes * 100 / result.size).toInt().coerceIn(0, 100), hidden = !manual)
                        }
                        active -> startTransfer(result)
                        else -> state.value = UpdateState(Step.Available, result)
                    }
                } else if (manual) state.value = current?.takeIf { it.step == Step.Paused }?.copy(hidden = false)
                    ?: fallback?.copy(hidden = false) ?: UpdateState(Step.Current)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                val reason = when (e) {
                    is SyncPending -> e.hint
                    is javax.net.ssl.SSLException -> "无法验证更新服务的安全连接，请检查设备日期和时间。"
                    is java.net.UnknownHostException -> "无法解析更新服务地址，请检查网络或 DNS 设置。"
                    is java.io.InterruptedIOException -> "连接超时，请稍后重试。"
                    is java.io.IOException -> "无法连接更新服务，请检查网络后重试。"
                    is IllegalStateException -> "更新服务暂时不可用（${e.message}）"
                    else -> "版本信息格式异常，请稍后重试。"
                }
                if (manual) {
                    val paused = current?.takeIf { it.step == Step.Paused }
                    state.value = paused?.copy(hidden = false, message = reason)
                        ?: (fallback ?: offlinePackage())?.copy(hidden = false, message = "$reason 可安装之前下载的版本。")
                        ?: UpdateState(if (e is SyncPending) Step.Syncing else Step.Failed, message = reason)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(apk: File, release: Release) {
        val context = getApplication<Application>()
        val pm = context.packageManager
        val archive = requireNotNull(pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNATURES))
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        check(archive.packageName == context.packageName && archive.versionName == release.version)
        check(archive.versionCode == release.code && archive.versionCode > installed.versionCode)
        check(!archive.signatures.isNullOrEmpty() && archive.signatures!!.toSet() == installed.signatures!!.toSet())
    }

    private fun partial(release: Release) = File(directory, "${archiveFile(release).name}.part")

    private fun forgetTransfer() {
        prefs.edit().remove("transfer").remove("paused").apply()
    }

    fun pause() {
        val current = state.value?.takeIf { it.step == Step.Downloading } ?: return
        prefs.edit().putBoolean("paused", true).apply()
        job?.cancel()
        call?.cancel()
        state.value = current.copy(step = Step.Paused, hidden = false)
    }

    fun cancelTransfer() {
        val current = state.value ?: return
        if (current.step !in setOf(Step.Paused, Step.Downloading)) return
        val release = current.release ?: return
        forgetTransfer()
        close()
        viewModelScope.launch {
            files.withLock { withContext(Dispatchers.IO) { partial(release).delete() } }
        }
    }

    fun download(release: Release) {
        if (job?.isActive == true) return
        job = viewModelScope.launch { startTransfer(release) }
    }

    private suspend fun startTransfer(release: Release) {
        prefs.edit().putString("transfer", release.hash).putBoolean("paused", false).apply()
        state.value = UpdateState(Step.Downloading, release, hidden = true)
        try {
            files.withLock {
                withContext(Dispatchers.IO) {
                    val source = if (release.url == "$channel/api/cine-realm.apk") localClient else updateClient
                    directory.mkdirs()
                    val file = archiveFile(release)
                    val part = partial(release)
                    directory.listFiles()?.filter { it.extension == "part" && it != part }?.forEach { it.delete() }
                    try {
                        transferUpdate(source, release, part, { call = it }) { next ->
                            withContext(Dispatchers.Main) {
                                state.value = state.value?.copy(progress = next)
                            }
                        }
                        ensureActive()
                        check(part.renameTo(file))
                        try { verify(file, release) }
                        catch (e: Exception) { file.delete(); throw e }
                    } catch (e: CancellationException) { throw e }
                    catch (e: java.io.IOException) { throw e }
                    catch (e: Exception) { part.delete(); throw e }
                    directory.listFiles()?.filter { it.extension == "apk" && it != file }?.forEach { it.delete() }
                }
            }
            forgetTransfer()
            rememberVerified(release)
            ready = UpdateState(Step.Ready, release)
            state.value = ready?.copy(justDownloaded = true)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is java.io.IOException) {
                prefs.edit().putBoolean("paused", true).apply()
                state.value = state.value?.copy(step = Step.Paused, hidden = false, message = "下载中断，可继续下载。")
            } else {
                forgetTransfer()
                state.value = UpdateState(Step.Failed, release, message = "安装包校验失败，请重新检查更新。")
            }
        }
    }

    internal fun verifyForInstall(release: Release): File {
        val file = archiveFile(release)
        verifyDigest(file, release)
        verify(file, release)
        return file
    }

    fun install(context: Context, release: Release, automatic: Boolean = false) {
        if (installing?.isActive == true || state.value?.release != release ||
            state.value?.step !in setOf(Step.Ready, Step.Permission)) return
        installing = viewModelScope.launch {
            val apk = try {
                withContext(Dispatchers.IO) { verifyForInstall(release) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                ready = null
                state.value = UpdateState(Step.Failed, release, message = "安装包复验失败，请重新检查更新。")
                return@launch
            }
            if (state.value?.release != release || state.value?.hidden == true) return@launch
            try {
                when (requestInstallPermission(context, automatic)) {
                    InstallRoute.SETTINGS -> {
                        state.value = UpdateState(Step.Permission, release)
                        return@launch
                    }
                    InstallRoute.CONFIRM -> {
                        state.value = UpdateState(Step.Ready, release, message = "此设备可能直接安装并重启映界，请确认后再安装。")
                        return@launch
                    }
                    InstallRoute.INSTALL -> Unit
                }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                state.value = null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = when (e) {
                    is ActivityNotFoundException -> "未找到系统安装程序，请检查是否已停用。"
                    is SecurityException -> "系统拒绝安装，请在设备设置中允许映界安装应用。"
                    else -> "无法打开系统安装程序，已保留安装包，请稍后重试。"
                }
                state.value = UpdateState(Step.Ready, release, message = message)
            }
        }
    }

    override fun onCleared() { close() }
}
