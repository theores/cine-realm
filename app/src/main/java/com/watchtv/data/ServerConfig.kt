package com.watchtv.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// viewerId distinguishes the original subscription (0), native guest (-1), and a signed-in account (>0).
// Cookies are never included in server history or shareable URLs.
data class ServerConfig(val origin: String, val key: String = "", val protocol: Int = 3, val viewerId: Long = 0) {
    val scope: String get() = if (viewerId > 0) "$origin#viewer=$viewerId" else origin
    val subscriptionUrl: String get() = if (key.isEmpty()) origin else endpoint("provide/app", mapOf("key" to key)).toString()
    internal fun resolveMedia(path: String): String {
        if (path.trim().lowercase() in setOf("", "null", "undefined")) return ""
        return (path.toHttpUrlOrNull() ?: "$origin/".toHttpUrlOrNull()?.resolve(path))?.toString().orEmpty()
    }

    fun endpoint(path: String, params: Map<String, String> = emptyMap()): HttpUrl {
        val builder = requireNotNull("$origin/api/${path.trimStart('/')}".toHttpUrlOrNull()).newBuilder()
        params.filterValues { it.isNotBlank() }.forEach { (k, v) -> builder.addQueryParameter(k, v) }
        return builder.build()
    }

    companion object {
        fun parse(raw: String, explicitKey: String = ""): ServerConfig {
            val input = raw.trim()
            require(input.isNotEmpty()) { "请输入服务器地址" }
            val url = (if ("://" in input) input else "https://$input").toHttpUrlOrNull()
                ?: throw IllegalArgumentException("地址无效，仅支持 HTTP 或 HTTPS")
            require(url.username.isEmpty() && url.password.isEmpty()) { "请勿在地址中填写账号密码" }
            var path = url.encodedPath.trimEnd('/')
            for (suffix in listOf("/api/provide/app", "/api/provide/tvbox", "/api/provide/vod",
                "/provide/app", "/provide/tvbox", "/provide/vod", "/api")) {
                if (path.endsWith(suffix, ignoreCase = true)) { path = path.dropLast(suffix.length); break }
            }
            val origin = url.newBuilder().encodedPath(path.ifEmpty { "/" }).query(null).fragment(null)
                .build().toString().trimEnd('/')
            return ServerConfig(origin, explicitKey.trim().ifEmpty { url.queryParameter("key").orEmpty() })
        }
    }
}

/** EcoHub backend QR codes contain ordinary subscription URLs. */
data class SubscriptionQr(val address: String, val live: Boolean) {
    companion object {
        fun parse(raw: String): SubscriptionQr? {
            val text = raw.trim()
            if (text.length > 4096 || text.any(Char::isWhitespace)) return null
            val url = text.toHttpUrlOrNull() ?: return null
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            val path = url.encodedPath.trimEnd('/').lowercase()
            if (path.endsWith("/api/provide/live")) return SubscriptionQr(
                url.newBuilder().setQueryParameter("format", "m3u").fragment(null).build().toString(), true)
            val source = path.isEmpty() || path.endsWith("/api") ||
                listOf("app", "tvbox", "vod").any { path.endsWith("/provide/$it") }
            if (!source) return null
            return runCatching { SubscriptionQr(ServerConfig.parse(text).subscriptionUrl, false) }.getOrNull()
        }
    }
}
