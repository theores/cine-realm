package com.watchtv.data

import android.content.Context
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21, 28, 35])
class SettingsTransferTest {
    @Test fun warmedHistoryObservesUpdatesAndDeletionFromAnotherStore() {
        val context = RuntimeEnvironment.getApplication()
        val first = LocalStore(context)
        val second = LocalStore(context)
        val scope = "https://history.example"
        val movie = Movie("history", "历史 \"转义\"")
        val record = WatchRecord(movie, "line", 0, 5_000, 60_000)
        first.saveProgress(scope, record)
        assertEquals(listOf(record), first.history(scope))
        val next = WatchRecord(Movie("next", "另一部"), "line", 0, 8_000, 60_000)
        second.saveProgress(scope, next)
        assertEquals(listOf(next, record), first.history(scope))
        second.removeHistory(scope, "history")
        assertEquals(listOf(next), first.history(scope))
        second.clearHistory(scope)
        assertTrue(first.history(scope).isEmpty())
    }


    @Test fun clockUsesTheFullHourByDefaultButKeepsExplicitPreferences() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("watchtv", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = LocalStore(context)
        assertFalse(store.startInLive)
        assertEquals(PlayerClockMode.HOURLY, store.playerClockMode)
        prefs.edit().putBoolean("showPlayerClock", false).commit()
        assertEquals(PlayerClockMode.CONTROLS, store.playerClockMode)
        prefs.edit().putBoolean("showPlayerClock", true).commit()
        assertEquals(PlayerClockMode.ALWAYS, store.playerClockMode)
        store.playerClockMode = PlayerClockMode.CONTROLS
        assertEquals(PlayerClockMode.CONTROLS, LocalStore(context).playerClockMode)
    }

    @Test fun seekPreviewDefaultsOffAndPersists() {
        val context = RuntimeEnvironment.getApplication()
        val store = LocalStore(context)
        assertFalse(PlayerPreferences().seekPreviewEnabled)
        assertFalse(store.playerPreferences.seekPreviewEnabled)
        store.playerPreferences = store.playerPreferences.copy(seekPreviewEnabled = true)
        assertTrue(LocalStore(context).playerPreferences.seekPreviewEnabled)
        store.playerPreferences = store.playerPreferences.copy(seekPreviewEnabled = false)
        assertFalse(LocalStore(context).playerPreferences.seekPreviewEnabled)
    }

    @Test fun transfersAllSourcesRecordsAndPreferencesButNotIdentityOrCaches() {
        val context = RuntimeEnvironment.getApplication()
        val store = LocalStore(context)
        store.saveConfig(ServerConfig("https://one.example", "key-one"))
        store.saveConfig(ServerConfig("https://two.example", "key-two"))
        store.autoNext = false
        store.startInLive = true
        store.rememberLiveChannel("https://one.example", "site-latest")
        store.audioDecoderMode = AudioDecoderMode.SYSTEM
        val playback = PlayerPreferences(VideoDecoderMode.SOFTWARE, VideoFit.ZOOM, 20, 1.25f, ChannelDirection.REVERSED,
            DanmakuPreset(opacity = .55f, offsetMs = -1000), seekPreviewEnabled = true)
        store.playerPreferences = playback
        store.toggleFavorite("https://one.example", Movie("one", "收藏"))
        store.saveProgress("https://two.example", WatchRecord(Movie("two", "历史"), "line", 2, 12345678901, 22345678901))
        store.rememberSearch("https://two.example", "测试")
        LiveSourceStore(context).save(listOf(LiveSubscription("live", "直播", "https://live.example/list", false)))
        val prefs = context.getSharedPreferences("watchtv", Context.MODE_PRIVATE)
        prefs.edit().putString("home@https://one.example", "cached").commit()
        val transfer = SettingsTransfer(context)
        val data = transfer.export()
        assertFalse(data.toString(Charsets.UTF_8).contains("home@"))
        assertFalse(data.toString(Charsets.UTF_8).contains("site-latest"))
        assertFalse(JSONObject(data.toString(Charsets.UTF_8)).getJSONObject("settings").has("device"))
        prefs.edit().clear().putString("device", "target-device").commit()
        transfer.import(data)
        assertEquals("target-device", LocalStore(context).deviceId)
        assertEquals(playback, LocalStore(context).playerPreferences)
        assertEquals(2, store.servers().size)
        assertEquals("key-two", store.config!!.key)
        assertFalse(store.autoNext)
        assertTrue(store.startInLive)
        assertEquals(AudioDecoderMode.SYSTEM, store.audioDecoderMode)
        assertEquals(.55f, store.danmakuPreset.opacity)
        assertEquals(-1000L, store.danmakuPreset.offsetMs)
        assertEquals("one", store.favorites("https://one.example").single().id)
        assertEquals(12345678901L, store.history("https://two.example").single().positionMs)
        assertEquals(listOf("测试"), store.searchHistory("https://two.example"))
        assertFalse(LiveSourceStore(context).sources().single().enabled)
        assertEquals(TransferSummary(2, 1, 1, 1, 1, 24), SettingsTransfer.summary(data))
    }
    @Test fun importingOneSectionKeepsUnselectedLocalData() {
        val context = RuntimeEnvironment.getApplication()
        val sender = LocalStore(context)
        sender.saveConfig(ServerConfig("https://sender.example"))
        sender.autoNext = false
        val transfer = SettingsTransfer(context)
        val incoming = transfer.export()
        val receiver = LocalStore(context)
        receiver.saveConfig(ServerConfig("https://receiver.example"))
        receiver.autoNext = true
        receiver.toggleFavorite("https://receiver.example", Movie("local", "本机收藏"))
        val source = LiveSubscription("keep", "本机直播", "https://live.example/m3u")
        val live = LiveSourceStore(context)
        live.save(listOf(source))

        transfer.import(incoming, setOf(SyncSection.PREFERENCES))

        assertFalse(LocalStore(context).autoNext)
        assertEquals("https://receiver.example", receiver.config?.origin)
        assertEquals("local", receiver.favorites("https://receiver.example").single().id)
        assertEquals(listOf(source), live.sources())
    }

    @Test fun malformedUnsupportedAndOversizedDataCannotChangeExistingPreferences() {
        val context = RuntimeEnvironment.getApplication()
        val store = LocalStore(context)
        store.saveConfig(ServerConfig("https://keep.example", "private-key"))
        val transfer = SettingsTransfer(context)
        val invalid = JSONObject(transfer.export().toString(Charsets.UTF_8))
        invalid.getJSONObject("settings").put("device", JSONObject().put("type", "string").put("value", "attacker"))
        for (bytes in listOf(invalid.toString().toByteArray(), "bad".toByteArray(), ByteArray(SettingsTransfer.MAX_BYTES + 1))) {
            assertTrue(runCatching { transfer.import(bytes) }.isFailure)
            assertEquals("https://keep.example", store.config!!.origin)
            assertEquals("private-key", store.config!!.key)
        }
        val deeplyNested = "[".repeat(100) + "0" + "]".repeat(100)
        assertTrue(runCatching { transfer.import(deeplyNested.toByteArray()) }.isFailure)
        val nestedHistory = JSONObject(transfer.export().toString(Charsets.UTF_8))
        nestedHistory.getJSONObject("settings").put("history@https://keep.example", JSONObject().put("type", "string").put("value", deeplyNested))
        assertTrue(runCatching { transfer.import(nestedHistory.toString().toByteArray()) }.isFailure)
        assertEquals("private-key", store.config!!.key)
    }
    @Test fun unstoredDefaultsReplaceDifferentTargetPreferencesAndActiveSourceIsCounted() {
        val context = RuntimeEnvironment.getApplication()
        val store = LocalStore(context)
        store.saveConfig(ServerConfig("https://active.example", "active-key"))
        store.clearServers()
        val transfer = SettingsTransfer(context)
        val bytes = transfer.export()
        assertEquals(1, SettingsTransfer.summary(bytes).servers)
        store.autoNext = false
        store.detailAutoPlay = false
        store.autoPreferLine = false
        store.audioDecoderMode = AudioDecoderMode.SOFTWARE
        store.playerClockMode = PlayerClockMode.ALWAYS
        transfer.import(bytes)
        assertTrue(store.autoNext)
        assertTrue(store.detailAutoPlay)
        assertTrue(store.autoPreferLine)
        assertEquals(AudioDecoderMode.AUTO, store.audioDecoderMode)
        assertEquals(PlayerClockMode.HOURLY, store.playerClockMode)
    }
}
