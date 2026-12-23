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

    @Test fun manualCheckMakesOneRequestAndReportsCurrentThenOffersUpgrade() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("installation", 0)
        prefs.edit().putString("origin", "https://site.example").commit()
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("https://site.example/api/cine-realm/status", request.url.toString())
            val number = calls.incrementAndGet()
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
