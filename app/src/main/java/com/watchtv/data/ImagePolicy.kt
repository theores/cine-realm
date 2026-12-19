package com.watchtv.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ImagePolicy {
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    fun headers(url: String): Map<String, String> {
        val host = url.toHttpUrlOrNull()?.host.orEmpty()
        fun matches(vararg domains: String) = domains.any { host == it || host.endsWith(".$it") }
        val referer = when {
            matches("hdslb.com", "bilibili.com", "bilivideo.com") -> "https://www.bilibili.com/"
            matches("doubanio.com", "douban.com") -> "https://movie.douban.com/"
            matches("sinaimg.cn", "weibo.com") -> "https://weibo.com/"
            matches("xhscdn.com", "xiaohongshu.com") -> "https://www.xiaohongshu.com/"
            matches("iqiyipic.com", "iqiyi.com") -> "https://www.iqiyi.com/"
            matches("qq.com", "qpic.cn") -> "https://v.qq.com/"
            matches("youku.com", "ykimg.com") -> "https://www.youku.com/"
            matches("mgtv.com") -> "https://www.mgtv.com/"
            else -> null
        }
        return buildMap {
            put("User-Agent", USER_AGENT)
            referer?.let { put("Referer", it) }
        }
    }
}
