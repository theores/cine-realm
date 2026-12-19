package com.watchtv.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ImagePolicyTest {
    @Test fun knownImageHostsReceiveTheSameRefererAsLegacyClient() {
        assertEquals("https://movie.douban.com/", ImagePolicy.headers("https://img9.doubanio.com/a.jpg")["Referer"])
        assertEquals("https://www.bilibili.com/", ImagePolicy.headers("https://i0.hdslb.com/a.jpg")["Referer"])
        assertEquals("https://v.qq.com/", ImagePolicy.headers("https://puui.qpic.cn/a.jpg")["Referer"])
        assertEquals("https://www.iqiyi.com/", ImagePolicy.headers("https://pic.iqiyipic.com/a.jpg")["Referer"])
    }
    @Test fun similarOrMalformedDomainsDoNotReceiveThirdPartyHeaders() {
        listOf("https://doubanio.com.evil.example/a.jpg", "https://evildoubanio.com/a.jpg", "not-a-url", "").forEach {
            val headers = ImagePolicy.headers(it)
            assertFalse(headers.containsKey("Referer"))
            assertFalse(headers.containsKey("X-Provide-Key"))
            assertTrue(headers["User-Agent"]!!.startsWith("Mozilla/"))
        }
    }
    @Test fun postersAndBackdropsFollowLegacyFieldPriority() {
        val movie = EcoParser.movie(JSONObject("""{"id":1,"picture":"","poster":"/poster.jpg","pictureSlide":"/wide.jpg"}"""))
        assertEquals("/poster.jpg", movie.picture)
        assertEquals("/wide.jpg", movie.backdrop)
        val fallback = EcoParser.movie(JSONObject("""{"id":2,"picture":"/portrait.jpg","poster":"/poster.jpg"}"""))
        assertEquals("/portrait.jpg", fallback.picture)
        assertEquals("/portrait.jpg", fallback.backdrop)
    }
    @Test fun shelfCarriesActualCategoryForViewAllNavigation() {
        val home = EcoParser.home(JSONObject("""{"content":[{"nav":{"id":2,"name":"电影"},"movies":[{"id":42,"name":"影片"}]}]}"""))
        assertEquals("2", home.shelves.single().categoryId)
    }
    @Test fun subscriptionRoundTripRetainsKeyWithoutAddingAnotherInput() {
        val parsed = ServerConfig.parse("https://media.example/site/api/provide/app?key=a%2Bb%26c")
        val restored = ServerConfig.parse(parsed.subscriptionUrl)
        assertEquals(parsed, restored)
        assertEquals("a+b&c", restored.key)
        assertEquals("https://media.example", ServerConfig.parse("media.example").subscriptionUrl)
    }
}
