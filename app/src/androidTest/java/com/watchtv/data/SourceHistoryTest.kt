package com.watchtv.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SourceHistoryTest {
    private lateinit var preferences: SharedPreferences
    private lateinit var store: LocalStore

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        preferences = base.getSharedPreferences("source-history-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        store = LocalStore(object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) = preferences
        })
    }
    @After fun clear() { preferences.edit().clear().commit() }

    @Test fun legacySavedAddressAndKeyAreAvailableAsOneSubscriptionLink() {
        preferences.edit().putString("server", "https://example.com/site").putString("key", "a+b&c").putInt("protocol", 2).commit()
        val config = store.config!!
        assertEquals(config.copy(protocol = 3), ServerConfig.parse(config.subscriptionUrl))
        assertEquals(listOf(config), store.servers())
    }
    @Test fun historyIsBoundedAndUpdatingSameOriginDoesNotDuplicateIt() {
        repeat(12) { store.saveConfig(ServerConfig("https://source$it.example", "key$it")) }
        assertEquals(10, store.servers().size)
        store.saveConfig(ServerConfig("https://source8.example", "updated"))
        assertEquals("updated", store.servers().first().key)
        assertEquals(1, store.servers().count { it.origin == "https://source8.example" })
        assertEquals(store.servers().first(), store.config)
    }
    @Test fun clearingHistoryDoesNotRemoveCurrentConfigurationOrRepopulateHistory() {
        store.saveConfig(ServerConfig("https://example.com", "secret"))
        store.clearServers()
        assertTrue(store.servers().isEmpty())
        assertEquals("secret", store.config!!.key)
        assertTrue(LocalStore(object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getSharedPreferences(name: String, mode: Int) = preferences
        }).servers().isEmpty())
    }
}
