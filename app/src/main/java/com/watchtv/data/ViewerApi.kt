package com.watchtv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

// Convert common IME punctuation and full-width ASCII without rewriting passwords or usernames.
internal fun cleanEmail(input: String): String = buildString {
    for (c in input) when (c) {
        '\u200B', '\uFEFF', '\u2060', '\u200E', '\u200F' -> Unit
        '。', '｡' -> append('.')
        in '！'..'～' -> append(c - 0xFEE0)
        else -> append(c)
    }
}.trim()

internal fun checkedEmail(input: String): String {
    val email = cleanEmail(input)
    require(email.isNotEmpty()) { "请填写邮箱" }
    require(email.none { it.isWhitespace() || it.isISOControl() }) { "邮箱中不能包含空格或换行" }
    val local = email.substringBefore('@')
    val domain = email.substringAfter('@', "")
    require(email.count { it == '@' } == 1 && local.isNotEmpty() && '.' in domain &&
        domain.split('.').none { it.isEmpty() || it.startsWith('-') || it.endsWith('-') }) {
        "请检查邮箱格式，例如 name@qq.com"
    }
    return email
}

data class Viewer(val id: Long, val name: String, val nickname: String, val email: String, val builtin: Boolean,
                  val avatar: String = "", val avatarBytes: ByteArray? = null) {
    val display get() = nickname.ifBlank { name }
}
data class LoginDevice(val id: String, val label: String, val date: String, val current: Boolean, val type: String = "")
class ViewerError(val status: Int, message: String, val devices: List<LoginDevice> = emptyList()) : IOException(message)
data class CloudLibrary(val history: List<WatchRecord>, val favorites: List<Movie>)

private fun JSONArray.rows() = (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONArray.devices() = rows().map {
    LoginDevice(it.getString("id"), it.optString("label").ifBlank { "未知设备" },
        it.optString("signedInAt").take(10), it.optBoolean("current"), it.optString("deviceType"))
}

// Each connection has its own cookie jar. Do not share sessions with posters, media or redirects.
internal class SiteCookies(private val site: HttpUrl, saved: String = "") : CookieJar {
    private val values = saved.lines().mapNotNull { Cookie.parse(site, it) }.associateBy { it.name }.toMutableMap()
    private fun same(url: HttpUrl) = url.scheme == site.scheme && url.host == site.host && url.port == site.port &&
        url.encodedPath.startsWith(site.encodedPath.substringBeforeLast('/') + "/")
    @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (same(url)) cookies.filter { it.name in setOf("ecohub_auth_token", "ecohub_browser_device") }
            .forEach { values[it.name] = it }
    }
    @Synchronized override fun loadForRequest(url: HttpUrl) =
        if (same(url)) values.values.filter { it.matches(url) && it.expiresAt > System.currentTimeMillis() } else emptyList()
    fun encoded() = loadForRequest(site).joinToString("\n")
}

internal class ViewerApi(val config: ServerConfig, saved: String = "", base: OkHttpClient = SourceTls.client,
                         private val television: Boolean = false, private val tablet: Boolean = false,
                         private val deviceModel: String = "", private val deviceId: String = "") {
    private val jar = SiteCookies(config.endpoint("login"), saved)
    val client = base.newBuilder().cookieJar(jar).followRedirects(false).followSslRedirects(false).build()
    var viewer: Viewer? = null
        private set
    private val revisions = mutableMapOf<String, String>()
    fun session() = jar.encoded()

    private suspend fun request(path: String, method: String = "GET", json: JSONObject = JSONObject(),
                                query: Map<String, String> = emptyMap(), upload: RequestBody? = null): Any? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(config.endpoint(path, query))
            .header("Accept", "application/json")
            .header("User-Agent", "EcoHub-Android/${com.watchtv.BuildConfig.VERSION_NAME} (CineRealm)")
        if (deviceId.isNotBlank()) req.header("X-Device-Id", deviceId).header("Device-Id", deviceId)
        (viewer?.id ?: config.viewerId).takeIf { it > 0 }?.let { req.header("X-EcoHub-Account", it.toString()) }
        if (method != "GET") req.method(method, upload ?: json.toString().toRequestBody("application/json".toMediaType()))
        val call = client.newCall(req.build())
        if (path == "account/cine-login") call.timeout().timeout(22, java.util.concurrent.TimeUnit.SECONDS)
        else if (path.startsWith("cine-login/") || path.startsWith("live/epg")) call.timeout().timeout(8, java.util.concurrent.TimeUnit.SECONDS)
        fun decode(response: Response): Any? = response.use {
            val root = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrNull()
            val detail = root?.optJSONObject("data")
            if (!response.isSuccessful || root?.optInt("code", -1) != 0) {
                val reason = detail?.optString("reviewReason").orEmpty().trim()
                val msg = when {
                    response.code == 404 -> "此服务器未提供账号服务"
                    response.code == 401 -> "登录已失效，请重新登录"
                    detail?.optBoolean("registrationRejected") == true -> "注册申请未通过" + if (reason.isBlank()) "" else " · $reason"
                    else -> root?.optString("msg").orEmpty().ifBlank { "服务器未返回有效数据（HTTP " + response.code + "）" }
                }
                throw ViewerError(if (detail?.optString("reason") == "account_changed") 401 else response.code,
                    msg, detail?.optJSONArray("devices")?.devices().orEmpty())
            }
            root.opt("data")
        }
        if (path != "account/history" || "mid" !in query) return@withContext decode(call.execute())
        // A cancelled resume lookup must not hold the playback queue until the socket times out.
        kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWith(Result.failure(e))
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { decode(response) })
                }
            })
        }
    }

    suspend fun startPair(): JSONObject {
        requireLoginTransport()
        val device = JSONObject().put("type", if (television) "tv" else if (tablet) "tablet" else "phone")
            .put("platform", if (television) "Android TV" else "Android").put("model", deviceModel)
        return request("cine-login/start", "POST", JSONObject().put("clientDevice", device)) as JSONObject
    }
    suspend fun scanPair(id: String) {
        requireLoginTransport()
        // Never send the viewer session with this optional, public acknowledgement.
        ViewerApi(ServerConfig.parse(config.origin), base = client)
            .request("cine-login/scan", "POST", JSONObject().put("id", id))
    }

    suspend fun pollPair(ticket: JSONObject, onScanned: () -> Unit = {}): Boolean {
        // A response body can be interrupted after OkHttp has received the one-use session cookie.
        val approved = try {
            val result = request("cine-login/poll", "POST", ticket) as JSONObject
            result.getBoolean("approved").also { if (!it && result.optBoolean("scanned")) onScanned() }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            if (!hasPairSession()) throw e
            true
        }
        if (approved && !hasPairSession()) throw ViewerError(401, "未收到登录凭证，请刷新二维码")
        return approved
    }
    private fun hasPairSession() = jar.loadForRequest(config.endpoint("account/info"))
        .any { it.name == "ecohub_auth_token" && it.value.isNotBlank() }

    suspend fun completePair() {
        repeat(3) { attempt ->
            try { info(); return }
            catch (e: IOException) {
                if (attempt == 2 || (e is ViewerError && e.status in 400..499)) throw e
                kotlinx.coroutines.delay(500L * (attempt + 1))
            }
        }
    }
    suspend fun approvePair(id: String): Boolean? {
        requireLoginTransport()
        val result = request("account/cine-login", "POST", JSONObject().put("id", id).put("wait", true)) as? JSONObject
        return result?.opt("issued") as? Boolean
    }

    suspend fun registration() = (request("register/config") as JSONObject).getString("registrationMode")
    suspend fun privateSite() = (request("config/basic") as JSONObject).getBoolean("privateAccess")
    fun requireLoginTransport() {
        require(config.endpoint("login").isHttps || config.endpoint("login").host in setOf("localhost", "127.0.0.1", "::1")) {
            "登录和注册请使用 HTTPS 站点地址"
        }
    }

    suspend fun authenticate(name: String, password: String, email: String?, invite: String, replace: String): Boolean {
        requireLoginTransport()
        val account = if (email == null && ('@' in name || '＠' in name)) cleanEmail(name) else name.trim()
        val device = JSONObject().put("type", if (television) "tv" else if (tablet) "tablet" else "phone")
            .put("platform", if (television) "Android TV" else "Android").put("model", deviceModel)
        val body = JSONObject().put("userName", account).put("password", password).put("clientDevice", device)
        if (replace.isNotBlank()) body.put("replaceDevice", replace)
        if (email != null) body.put("email", checkedEmail(email)).put("inviteCode", invite.trim())
        val result = request(if (email == null) "login" else "register", "POST", body)
        if ((result as? JSONObject)?.optBoolean("pendingApproval") == true) return false
        if (email != null && (result as? JSONObject)?.optBoolean("signedIn", true) == false) {
            throw ViewerError(200, "账号已创建，请返回登录")
        }
        info()
        return true
    }
    suspend fun info(): Viewer {
        val v = request("account/info") as JSONObject
        val id = v.getLong("id")
        if (config.viewerId > 0 && id != config.viewerId) throw ViewerError(401, "登录账号已变更")
        val avatar = v.optString("avatar").takeIf { it.matches(Regex("/api/profile-avatar/$id/[A-Za-z0-9_-]{32}")) }
            ?.let { config.origin + it }.orEmpty()
        return Viewer(id, v.getString("userName"), v.optString("nickName"),
            v.optString("email"), v.optBoolean("builtin"), avatar).also { viewer = it }
    }
    suspend fun loadAvatar(): ByteArray? = withContext(Dispatchers.IO) {
        val url = viewer?.avatar?.takeIf { it.isNotBlank() } ?: return@withContext null
        // Private sites require the same scoped session as account/info.
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful || response.body?.contentType()?.subtype != "jpeg") return@use null
            response.peekBody(65537).bytes().takeIf { it.size in 1..65536 }
        }
    }
    suspend fun signOut() { request("logout", "POST") }
    suspend fun devices() = (request("account/devices") as JSONArray).devices()
    suspend fun removeDevice(id: String) { request("account/devices/" + android.net.Uri.encode(id), "DELETE") }
    suspend fun editProfile(body: JSONObject, avatar: ByteArray? = null) {
        if (body.has("email")) body.put("email", checkedEmail(body.getString("email")))
        if (avatar == null) {
            request("account/profile", "POST", body)
            return
        }
        require(avatar.size in 1..65536 && !body.has("password")) { "头像无效，请重新选择" }
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("avatar", "avatar.jpg", avatar.toRequestBody("image/jpeg".toMediaType()))
        for (field in listOf("nickName", "email", "oldPassword")) {
            if (body.has(field)) form.addFormDataPart(field, body.getString(field))
        }
        request("account/avatar", "POST", upload = form.build())
    }

    private suspend fun pages(path: String): List<JSONObject> {
        val rows = mutableListOf<JSONObject>()
        var page = 1
        do {
            val result = request("account/$path", query = mapOf("current" to page.toString(), "pageSize" to "100")) as JSONObject
            val batch = result.getJSONArray("list").rows()
            rows.addAll(batch)
            if (batch.isEmpty() || rows.size >= result.getInt("total")) break
            page++
        } while (page <= 100)
        return rows.distinctBy { it.getString("id") }
    }
    private fun movie(row: JSONObject): Movie {
        val card = EcoParser.movie(row)
        return card.copy(id = row.getString("id"), name = row.optString("name").ifBlank { "影片已下架" },
            picture = config.resolveMedia(card.picture), backdrop = config.resolveMedia(row.optString("pictureSlide")))
    }
    private fun record(row: JSONObject, rememberRevision: Boolean = true): WatchRecord {
        val movie = movie(row)
        if (rememberRevision) revisions[movie.id] = row.getString("revision")
        return WatchRecord(movie, row.optString("sourceId"), row.optInt("episodeIndex"),
            (row.optDouble("currentTime", 0.0) * 1000).toLong(), (row.optDouble("duration", 0.0) * 1000).toLong(),
            runCatching { Instant.parse(row.getString("updatedAt")).toEpochMilli() }.getOrDefault(0L))
    }
    suspend fun channels(): List<LiveChannel> = withContext(Dispatchers.Default) {
        val result = mutableListOf<LiveChannel>()
        var page = 1
        do {
            val data = request("live/channels", query = mapOf("page" to page.toString(), "pageSize" to "200", "httpsOnly" to "false")) as JSONObject
            val rows = data.optJSONArray("channels")?.rows().orEmpty()
            if (rows.isEmpty()) break
            for (row in rows) {
                val urls = row.optJSONArray("streams")?.rows().orEmpty().mapNotNull { stream ->
                    stream.optString("url").takeIf { it.startsWith("https://") || it.startsWith("http://") }
                }.distinct()
                if (urls.isEmpty()) continue
                val id = LiveSourceParser.id(config.origin + "#" + row.getString("key"))
                result.add(LiveChannel("site-$id", row.getString("name"), row.optString("groupName"),
                    row.optString("logo"), urls, row.optString("tvgId"), row.optString("tvgName"),
                    epgUrls = listOf(config.endpoint("provide/live/epg.xml").toString()), siteKey = row.getString("key")))
            }
            page++
        } while (data.optBoolean("hasMore") && page <= 100)
        result.distinctBy { it.id }
    }

    private fun programme(row: JSONObject?): EpgProgramme? {
        row ?: return null
        val start = row.optLong("start")
        val end = row.optLong("end")
        val title = row.optString("title").trim()
        if (start <= 0 || end <= start || title.isBlank()) return null
        return EpgProgramme(start * 1000L, end * 1000L, title)
    }

    suspend fun nowPlaying(channels: List<LiveChannel>): Map<String, ChannelSchedule> {
        val keys = channels.map { it.siteKey }.filter { it.isNotBlank() && ',' !in it }.distinct()
        if (keys.isEmpty()) return emptyMap()
        val data = request("live/epg/now", query = mapOf("keys" to keys.joinToString(","))) as JSONObject
        return channels.mapNotNull { channel ->
            val row = data.optJSONObject(channel.siteKey) ?: return@mapNotNull null
            val items = listOfNotNull(programme(row.optJSONObject("current")), programme(row.optJSONObject("next")))
            if (items.isEmpty()) null else channel.id to ChannelSchedule(listOf(channel.name), "", items)
        }.toMap()
    }

    suspend fun dayGuide(channel: LiveChannel): ChannelSchedule {
        require(channel.siteKey.isNotBlank())
        val data = request("live/epg", query = mapOf("key" to channel.siteKey)) as JSONObject
        require(data.getString("key") == channel.siteKey)
        val items = data.getJSONArray("programs").rows().mapNotNull(::programme).sortedBy { it.startMs }
        return ChannelSchedule(listOf(channel.name), "", items)
    }

    suspend fun library(updateRevisions: Boolean = true): CloudLibrary {
        val favorites = pages("favorites").map(::movie)
        val history = pages("history")
        if (updateRevisions) revisions.clear()
        return CloudLibrary(history.map { record(it, updateRevisions) }, favorites)
    }
    suspend fun latest(id: String): WatchRecord? {
        val list = request("account/history", query = mapOf("mid" to id)) as JSONArray
        revisions.remove(id)
        return list.optJSONObject(0)?.let { record(it) }
    }
    suspend fun favorite(id: String, add: Boolean) {
        request("account/favorites/" + id.toLong(), if (add) "PUT" else "DELETE")
    }
    suspend fun removeHistory(id: String?) {
        request("account/history" + (id?.let { "/" + it.toLong() } ?: ""), "DELETE")
        if (id == null) revisions.clear() else revisions.remove(id)
    }
    suspend fun save(record: WatchRecord, episodeName: String) {
        val id = record.movie.id
        val data = JSONObject().put("sourceId", record.lineId).put("episodeIndex", record.episode)
            .put("episode", episodeName).put("currentTime", record.positionMs / 1000.0)
            .put("duration", record.durationMs.coerceAtLeast(0) / 1000.0).put("baseRevision", revisions[id].orEmpty())
        val result = request("account/history/" + id.toLong(), "PUT", data) as JSONObject
        revisions[id] = result.getString("revision")
    }
}
