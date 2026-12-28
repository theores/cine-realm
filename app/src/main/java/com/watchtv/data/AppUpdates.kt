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
import java.security.MessageDigest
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

internal enum class Step { Checking, Current, Failed, Available, Downloading, Ready, Permission }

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

internal class AppUpdates @JvmOverloads constructor(app: Application,
    private val client: OkHttpClient = OkHttpClient.Builder().followSslRedirects(false)
        .callTimeout(120, TimeUnit.SECONDS).build()) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("updates", 0)
    private val channel = app.getSharedPreferences("installation", 0).getString("origin", null)
    private val localClient by lazy { client.newBuilder().followRedirects(false).build() }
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
        if (state.value != null || job?.isActive == true) return
        lastForegroundCheck = now
        checkForUpdates(false)
    }
    val state = MutableStateFlow<UpdateState?>(null)
    private var job: Job? = null
    private var call: okhttp3.Call? = null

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
            Step.Downloading -> state.value = current.copy(hidden = true)
            Step.Ready, Step.Permission -> state.value = current.copy(step = Step.Ready, hidden = true, justDownloaded = false)
            else -> close()
        }
    }

    fun checkForUpdates(manual: Boolean) {
        val current = state.value
        if (current != null && current.step in setOf(Step.Checking, Step.Downloading, Step.Ready, Step.Permission)) {
            if (manual) state.value = current.copy(hidden = false)
            return
        }
        if (!manual && (job?.isActive == true || state.value != null)) return
        close()
        if (manual) state.value = UpdateState(Step.Checking)
        val repo = BuildConfig.REPO
        job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (channel != null) try {
                        val json = metadata("$channel/api/cine-realm/status").getJSONObject("data")
                        val release = siteRelease(json, channel, BuildConfig.VERSION_CODE)
                        val latest = json.optString("latest").removePrefix("v")
                        val stale = latest.isNotBlank() && releaseCode(latest) > releaseCode(json.getString("version").removePrefix("v"))
                        if (!stale && (release != null || (json.optString("issue").isBlank() && !json.optBoolean("checking"))))
                            return@withContext release
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { ensureActive() }
                    ensureActive()
                    parseRelease(metadata("https://api.github.com/repos/$repo/releases/latest"), repo, BuildConfig.VERSION_CODE)
                }
                if (result != null) {
                    val cached = withContext(Dispatchers.IO) {
                        archiveFile(result).isFile && runCatching { verifyForInstall(result) }.isSuccess
                    }
                    state.value = UpdateState(if (cached) Step.Ready else Step.Available, result)
                } else if (manual) state.value = UpdateState(Step.Current)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                val reason = when (e) {
                    is java.io.InterruptedIOException -> "连接超时，请稍后重试。"
                    is java.io.IOException -> "无法连接更新服务，请检查网络后重试。"
                    is IllegalStateException -> "更新服务暂时不可用（${e.message}）"
                    else -> "版本信息格式异常，请稍后重试。"
                }
                if (manual) state.value = UpdateState(Step.Failed, message = reason)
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

    fun download(release: Release) {
        if (job?.isActive == true) return
        val pending = (if (release.url == "$channel/api/cine-realm.apk") localClient else client).newCall(Request.Builder().url(release.url).build())
        call = pending
        state.value = UpdateState(Step.Downloading, release, hidden = true)
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    directory.mkdirs()
                    val file = archiveFile(release)
                    directory.listFiles()?.filter { it.name == "release.apk" ||
                        (it.name.startsWith("cine-realm-") && it.extension == "apk" && it != file)
                    }?.forEach { it.delete() }
                    val temp = File.createTempFile("update", ".apk", directory)
                    try {
                        val digest = MessageDigest.getInstance("SHA-256")
                        var count = 0L
                        var percent = 0
                        pending.execute().use { response ->
                            check(response.isSuccessful)
                            val input = response.body!!.byteStream()
                            temp.outputStream().use { out ->
                                val buffer = ByteArray(65536)
                                while (true) {
                                    ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    count += n
                                    check(count <= release.size)
                                    digest.update(buffer, 0, n)
                                    out.write(buffer, 0, n)
                                    val next = (count * 100 / release.size).toInt()
                                    if (next != percent) withContext(Dispatchers.Main) {
                                        percent = next
                                        state.value = state.value?.copy(progress = next)
                                    }
                                }
                            }
                        }
                        check(count == release.size && digest.digest().joinToString("") { "%02x".format(it) } == release.hash)
                        verify(temp, release)
                        ensureActive()
                        check(temp.renameTo(file))
                    } finally { temp.delete() }
                }
                state.value = UpdateState(Step.Ready, release, justDownloaded = true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                ensureActive()
                state.value = UpdateState(Step.Failed, release, message = "下载未完成或安装包校验失败，请重新下载。")
            }
        }
    }

    internal fun verifyForInstall(release: Release): File {
        val file = archiveFile(release)
        check(file.isFile && file.length() == release.size)
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                sha.update(buffer, 0, n)
            }
        }
        check(sha.digest().joinToString("") { "%02x".format(it) } == release.hash)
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
