package com.watchtv.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppUpdatesTest {
    @Test fun siteUpdatesOnlyUpgradeFromTheBoundOrigin() {
        val origin = "https://example.org:666"
        val json = JSONObject().put("version", "v1.0.2").put("notes", "修复")
            .put("size", 100).put("sha256", "b".repeat(64)).put("url", "https://elsewhere.test/")
        val update = requireNotNull(siteRelease(json, origin, 1000001))
        assertEquals(origin + "/api/cine-realm.apk", update.url)
        assertEquals("修复", update.notes)
        assertNull(siteRelease(json, origin, 1000002))
        assertNull(siteRelease(json, origin, 1000003))
        assertTrue(runCatching { siteRelease(json.put("sha256", ""), origin, 1000001) }.isFailure)
    }
    private val repo = "owner/app"
    private fun fixture() = JSONObject("""{"tag_name":"v1.2.3","body":"## Fix","assets":[
        {"name":"test.apk","browser_download_url":"https://github.com/owner/app/releases/download/v1.2.3/test.apk",
        "size":123,"digest":"sha256:${"a".repeat(64)}"}]}""")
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
