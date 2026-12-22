package com.watchtv.data

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ChannelSourceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val a = "https://a.example:666"
    private val b = "https://b.example"

    @Test fun readsSiteFromGeneratedApk() {
        val apk = System.getenv("CINE_TEST_RESULT")
        org.junit.Assume.assumeNotNull(apk)
        assertEquals(a, ChannelSource.read(java.io.File(requireNotNull(apk))))
    }

    @Test fun ignoresLabelsAndSecrets() {
        for (raw in listOf("lab-a", "https://user@host", "$a?key=x", "$a#x", "http://host", "$a/a b"))
            assertNull(ChannelSource.resolve(raw))
        assertEquals(a, ChannelSource.resolve("$a/"))
    }

    @Test fun sameSiteAndOfficialUpdateKeepAccount() {
        LocalStore(app).saveAccount(ServerConfig(a, viewerId = 7))
        assertEquals(a, ChannelSource.install(app, a))
        assertEquals(a, ChannelSource.install(app, null))
        assertEquals(7L, LocalStore(app).config?.viewerId)
    }

    @Test fun switchClearsAccountAndLocalData() {
        ChannelSource.install(app, a)
        LocalStore(app).saveAccount(ServerConfig(a, viewerId = 9))
        val names = listOf("viewer_session", "watchtv", "watchtv-live", "watchtv-film-skip")
        names.forEach { app.getSharedPreferences(it, 0).edit().putString("test", "old").commit() }
        assertEquals(b, ChannelSource.install(app, b))
        names.forEach { assertTrue(app.getSharedPreferences(it, 0).all.isEmpty()) }
        assertNull(LocalStore(app).config)
    }

    @Test fun replacesManualGuest() {
        assertNull(ChannelSource.install(app, null))
        LocalStore(app).saveAccount(ServerConfig(a, viewerId = -1))
        assertEquals(b, ChannelSource.install(app, b))
        assertNull(LocalStore(app).config)
    }
}
