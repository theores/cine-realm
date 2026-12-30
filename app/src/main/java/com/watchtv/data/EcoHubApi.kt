package com.watchtv.data

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

class ApiException(val status: Int, message: String, val isHttp: Boolean = true) : IOException(message)
class SiteUnavailableException(message: String) : IOException(message)

internal fun connectionFailure(error: IOException): IOException {
    val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
    val message = when {
        causes.any { it is java.net.UnknownHostException } -> "域名无法解析，请检查地址拼写和设备 DNS 设置"
        causes.any { it is java.security.cert.CertificateExpiredException || it is java.security.cert.CertificateNotYetValidException ||
            (android.os.Build.VERSION.SDK_INT >= 24 && it is java.security.cert.CertPathValidatorException && it.reason in listOf(java.security.cert.CertPathValidatorException.BasicReason.EXPIRED,
                java.security.cert.CertPathValidatorException.BasicReason.NOT_YET_VALID)) } -> "HTTPS 证书日期校验失败，请校准设备日期；时间正确时需服务器更新有效证书"
        causes.any { it is javax.net.ssl.SSLPeerUnverifiedException } -> "HTTPS 服务器身份校验失败，请使用证书对应的域名并检查服务器证书配置"
        causes.any { it is java.security.cert.CertPathValidatorException || it is java.security.cert.CertificateException } ->
            "HTTPS 证书链校验失败：设备不信任服务器证书或服务器证书链不完整，请检查系统证书及服务器完整证书链"
        causes.any { it is javax.net.ssl.SSLProtocolException } -> "HTTPS 协议协商失败，请检查设备系统与服务器 TLS 配置"
        causes.any { it is javax.net.ssl.SSLException } -> "HTTPS 安全连接失败，请检查设备日期、系统证书和服务器证书"
        causes.any { it is java.net.SocketTimeoutException } -> "连接服务器超时，请检查网络、地址和端口是否可达"
        causes.any { it is java.net.ConnectException || it is java.net.NoRouteToHostException } -> "无法建立连接，请检查服务器端口、局域网隔离或防火墙"
        else -> "网络连接中断，请检查设备网络后重试"
    }
    val detail = if (causes.any { it is javax.net.ssl.SSLException }) {
        val deviceTime = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm Z", java.util.Locale.ROOT).format(java.util.Date())
        "$message\n设备时间：$deviceTime"
    } else message
    return IOException(detail, error)
}

class EcoHubApi(
    val config: ServerConfig,
    private val deviceId: String,
    private val client: OkHttpClient = SourceTls.client,
) {
    private fun endpoint(v3: String, v2: String) = if (config.protocol >= 3) v3 else v2

    private suspend fun get(path: String, params: Map<String, String> = emptyMap(), provide: Boolean = false, allowEmpty: Boolean = false): Any {
        val request = Request.Builder().url(config.endpoint(path, params))
            .header("Accept", "application/json").header("User-Agent", "EcoHub-App/CineRealm-${com.watchtv.BuildConfig.VERSION_NAME}")
            .header("X-Device-Id", deviceId).header("Device-Id", deviceId)
            .apply { if (config.key.isNotEmpty()) header("X-Provide-Key", config.key) }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(connectionFailure(e))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (!it.isSuccessful) throw ApiException(it.code, when (it.code) {
                                401, 403 -> "订阅密钥无效或无权访问"
                                404 -> "接口不存在（404），请检查服务器地址"
                                else -> "服务端请求失败（${it.code}）"
                            })
                            val body = JSONObject(it.body?.string().orEmpty())
                            val code = body.optInt("code", -1)
                            if (code != 0 && !(provide && code == 1)) {
                                val message = EcoParser.text(body, "msg", "服务端返回错误")
                                throw ApiException(code, if (config.key.isEmpty()) message else message.replace(config.key, "***"), isHttp = false)
                            }
                            body.opt("data")?.takeUnless { data -> data == JSONObject.NULL }
                                ?: if (allowEmpty) JSONObject() else throw IOException("服务端响应缺少数据")
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(
                            if (e is ApiException) e else IOException("服务端响应格式无效"))
                    }
                }
            })
        }
    }

    suspend fun connect(): EcoHubApi {
        val protocol = try {
            val result = get("provide/app", if (config.key.isEmpty()) emptyMap() else mapOf("key" to config.key), true) as? JSONObject
                ?: throw IOException("服务器响应格式不正确")
            val version = EcoParser.text(result, "version").lowercase().removePrefix("v")
            when {
                result.optInt("protocol") >= 3 || version.startsWith("3.") -> 3
                result.optInt("protocol") == 2 || version.startsWith("2.") -> 2
                else -> 3
            }
        } catch (e: ApiException) {
            if (!e.isHttp || e.status != 404) throw e
            get("health", allowEmpty = true)
            2
        }
        val api = EcoHubApi(config.copy(protocol = protocol), deviceId, client)
        api.checkSite()
        return api
    }
    @Volatile var announcement: SiteAnnouncement? = null
        private set

    suspend fun checkSite() {
        val site = get("config/basic") as? JSONObject ?: throw IOException("无效的站点配置")
        if (!EcoParser.boolean(site, "state")) throw SiteUnavailableException(EcoParser.text(site, "hint", "站点维护中"))
        if (config.viewerId == -1L && site.optBoolean("privateAccess", true))
            throw ApiException(401, "请登录后访问")
        announcement = SiteAnnouncement.parse(site, com.watchtv.BuildConfig.VERSION_NAME)
    }

    suspend fun home(): Home = withContext(Dispatchers.Default) {
        EcoParser.home(get(endpoint("home", "index")) as JSONObject).let { home ->
            home.copy(banners = home.banners.map(::resolveMovie), shelves = home.shelves.map { shelf -> shelf.copy(movies = shelf.movies.map(::resolveMovie)) })
        }
    }
    suspend fun categories(): List<Category> = withContext(Dispatchers.Default) {
        EcoParser.categories(get(endpoint("categories", "navCategory")) as? JSONArray)
    }
    suspend fun hotKeywords(): List<String> = withContext(Dispatchers.Default) {
        val data = get(endpoint("search/hot-keywords", "hotKeywords"), mapOf("limit" to "8")) as? JSONArray
        (0 until (data?.length() ?: 0)).map { data!!.optString(it) }.filter(String::isNotBlank)
    }
    suspend fun search(keyword: String, page: Int = 1, source: String = ""): MoviePage = withContext(Dispatchers.Default) {
        val result = get(endpoint("films/search", "searchFilm"), mapOf("keyword" to keyword, "current" to "$page", "source" to source)) as JSONObject
        val error = EcoParser.text(result, "error")
        if (error.isNotEmpty()) throw IOException(error)
        resolvePage(EcoParser.page(result))
    }
    suspend fun filter(category: String, page: Int = 1, filters: Map<String, String> = emptyMap()): MoviePage = withContext(Dispatchers.Default) {
        val sort = filters.entries.firstOrNull { it.key.equals("sort", true) && it.value.isNotBlank() }?.value ?: "score"
        val order = filters.filterKeys { !it.equals("sort", true) } + ("sort" to sort)
        resolvePage(EcoParser.page(get(endpoint("films/filter", "filmClassifySearch"), order.mapKeys { (key, _) -> if (config.protocol >= 3) key.lowercase() else key.replaceFirstChar(Char::uppercaseChar) } + mapOf((if (config.protocol >= 3) "pid" else "Pid") to category, "current" to "$page", "pageSize" to "24")) as JSONObject))
    }

    suspend fun play(id: String, line: String = "", episode: Int = 0): PlayInfo = withContext(Dispatchers.Default) {
        EcoParser.play(get(endpoint("films/play-info", "filmPlayInfo"), mapOf("id" to id, "playFrom" to line, "episode" to "$episode")) as JSONObject, line, episode).let {
            it.copy(movie = resolveMovie(it.movie), url = config.resolveMedia(it.url))
        }
    }
    suspend fun danmaku(id: String, episode: Int, title: String): List<DanmakuComment> = withContext(Dispatchers.Default) {
        if (config.protocol < 3) throw IOException("当前旧版协议不支持弹幕")
        kotlinx.coroutines.withTimeout(10_000) {
            EcoParser.danmaku(get("film/danmaku", mapOf("mid" to id, "episode" to "${episode + 1}", "title" to title.substringBefore('·').trim()), provide = true, allowEmpty = true) as? JSONArray ?: JSONArray())
        }
    }
    private fun resolvePage(page: MoviePage) = page.copy(movies = page.movies.map(::resolveMovie))
    private fun resolveMovie(movie: Movie) = movie.copy(picture = config.resolveMedia(movie.picture), backdrop = config.resolveMedia(movie.backdrop))
}
