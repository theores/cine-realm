package com.watchtv.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppUpdatesTest {
    private val repo = "owner/app"
    private fun fixture() = JSONObject("""{"tag_name":"v1.2.3","body":"## Fix","assets":[
        {"name":"test.apk","browser_download_url":"https://github.com/owner/app/releases/download/v1.2.3/test.apk",
        "size":123,"digest":"sha256:${"a".repeat(64)}"}]}""")
    @Test fun siteUpdatesStayOnConfiguredHost() {
        val json = JSONObject().put("package", "app.test").put("version", "1.0.1").put("code", 1000001)
            .put("sha256", "a".repeat(64)).put("size", 1024).put("url", "https://other.example")
        fun checkSite() = parseSiteRelease(json, "https://site.example/", "app.test", 1000000)
        assertEquals("https://site.example/api/client/download/1.0.1", checkSite()?.url)
        assertNull(parseSiteRelease(json, "https://site.example", "app.test", 1000001))
        json.put("package", "app.other")
        assertTrue(runCatching { checkSite() }.isFailure)
        assertNull(parseSiteRelease(JSONObject().put("empty", true), "", "", 0))
    }

    @Test fun orderAndFilter() {
        assertEquals(1002003, releaseCode("1.2.3"))
        assertTrue(releaseCode("1.10.0") > releaseCode("1.9.99"))
        assertEquals("## Fix",parseRelease(fixture(),repo,1)?.notes)
        assertNull(parseRelease(fixture(),repo,1002003))
        assertNull(parseRelease(fixture().put("prerelease", true), repo, 1))
        assertNull(parseRelease(fixture().put("draft", true), repo, 1))
    }
    @Test fun rejectInvalidMetadata() {
        for (v in listOf("1.0", "1.1000.0", "1.00.0","-1.2.3","1.2.3-beta"))
            assertTrue(runCatching { releaseCode(v) }.isFailure)
        assertTrue(runCatching { parseRelease(fixture(),"wrong/repo",1) }.isFailure)
        val broken = fixture()
        broken.getJSONArray("assets").getJSONObject(0).remove("digest")
        assertTrue(runCatching { parseRelease(broken,repo,1) }.isFailure)
    }
}
