package com.watchtv.data

import androidx.compose.ui.test.junit4.createComposeRule
import com.watchtv.BuildConfig
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UpdateFlowTest {
    @get:Rule val compose = createComposeRule()

    @Test fun missingSourceSettingsRequiresExplicitInstallOnTv() {
        val app = RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        val tv = object : android.content.ContextWrapper(app) {
            override fun startActivity(intent: android.content.Intent) {
                assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
                assertEquals("package:" + app.packageName, intent.dataString)
                throw android.content.ActivityNotFoundException()
            }
        }
        assertEquals(InstallRoute.CONFIRM, requestInstallPermission(tv, automatic = true))
        assertEquals(InstallRoute.INSTALL, requestInstallPermission(tv, automatic = false))
        assertEquals(InstallRoute.SETTINGS, requestInstallPermission(app, automatic = false))
    }

    @Test fun installerUsesDistinctUrisAndRejectsStaleContent() {
        val app = RuntimeEnvironment.getApplication()
        val updates = AppUpdates(app)
        val old = Release("1.0.5", 1000005, "", "", 3, "a".repeat(64))
        val next = old.copy(version = "1.0.6", code = 1000006)
        val differentSite = next.copy(hash = "b".repeat(64))
        assertNotEquals(updates.archiveFile(old), updates.archiveFile(next))
        assertNotEquals(updates.archiveFile(next), updates.archiveFile(differentSite))
        // AndroidX FileProvider expects Unix path separators. Exercise it on Linux CI.
        if (java.io.File.separatorChar == '/') {
            fun uri(r: Release) = androidx.core.content.FileProvider.getUriForFile(
                app, app.packageName + ".updates", updates.archiveFile(r))
            assertNotEquals(uri(old), uri(next))
            assertNotEquals(uri(next), uri(differentSite))
        }
        val target = updates.archiveFile(next)
        target.parentFile!!.mkdirs()
        target.writeText("old")
        try {
            assertThrows(IllegalStateException::class.java) { updates.verifyForInstall(next) }
        } finally { target.delete() }
    }

    @Test fun coldStartIgnoresYesterdayThrottleAndStaysSilentUntilNewVersion() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("installation", 0)
        prefs.edit().putString("origin", "https://site.example").commit()
        val oldPrefs = app.getSharedPreferences("updates", 0)
        oldPrefs.edit().putLong("last", System.currentTimeMillis()).commit()
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            val data = """{"data":{"version":"v2099.0.0","notes":"new","size":64,"sha256":"${"a".repeat(64)}"}}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(data.toResponseBody()).build()
        }.build()
        val updates = AppUpdates(app, client)
        try {
            compose.runOnIdle {
                updates.onForeground(0)
                updates.onForeground(1000)
                assertNotEquals(Step.Checking, updates.state.value?.step)
            }
            compose.waitUntil(10000) { compose.waitForIdle(); updates.state.value?.step == Step.Available }
            assertEquals(1, calls.get())
            assertEquals("2099.0.0", updates.state.value?.release?.version)
        } finally {
            updates.close()
            oldPrefs.edit().remove("last").commit()
            prefs.edit().remove("origin").commit()
        }
    }

    @Test fun manualCheckMakesOneRequestAndReportsCurrentThenOffersUpgrade() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("installation", 0)
        prefs.edit().putString("origin", "https://site.example").commit()
        val respond = java.util.concurrent.CountDownLatch(1)
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("https://site.example/api/cine-realm/status", request.url.toString())
            val number = calls.incrementAndGet()
            if (number == 1) check(respond.await(10, java.util.concurrent.TimeUnit.SECONDS))
            val tag = if (number == 1) BuildConfig.VERSION_NAME else "2099.0.0"
            val data = """{"data":{"version":"v$tag","notes":"new","size":64,"sha256":"${"a".repeat(64)}"}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(data.toResponseBody()).build()
        }.build()
        val updates = AppUpdates(app, client)
        try {
            compose.runOnIdle {
                updates.checkForUpdates(true)
                assertEquals(Step.Checking, updates.state.value?.step)
                updates.checkForUpdates(true)
                respond.countDown()
            }
            compose.waitUntil(10000) { compose.waitForIdle(); updates.state.value?.step != Step.Checking }
            assertEquals(updates.state.value.toString(), Step.Current, updates.state.value?.step)
            assertEquals(1, calls.get())
            compose.runOnIdle { updates.checkForUpdates(true) }
            compose.waitUntil(10000) { compose.waitForIdle(); updates.state.value?.step != Step.Checking }
            assertEquals(updates.state.value.toString(), Step.Available, updates.state.value?.step)
            assertEquals("new", updates.state.value?.release?.notes)
            assertEquals(2, calls.get())
        } finally {
            updates.close()
            prefs.edit().remove("origin").commit()
        }
    }
}
