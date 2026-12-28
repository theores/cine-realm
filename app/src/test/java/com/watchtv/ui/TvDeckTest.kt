package com.watchtv.ui

import android.view.KeyEvent.*
import com.watchtv.data.Movie
import com.watchtv.data.Shelf
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TvDeckTest {
    private val movies = (1..9).map { Movie(it.toString(), "影片$it") }
    private val shelves = listOf(Shelf("空", emptyList()), Shelf("电影", movies, "42"), Shelf("推荐", movies.take(1)))
    private fun deck(position: IntArray = intArrayOf(0,0,0)) =
        TvDeck(RuntimeEnvironment.getApplication(), "", position).apply {
            layout(0,0,1920,1080)
            bind(movies,shelves,emptySet(),180f)
        }

    @Test fun actionsUseCurrentSelectionAndIgnoreHeldOk() {
        val events = mutableListOf<String>()
        with(deck()) {
            detail = { events.add("detail" + it.id) }
            play = { events.add("play" + it.id) }
            favorite = { events.add("save" + it.id) }
            assertTrue(atStart)
            key(KEYCODE_DPAD_RIGHT,0)
            assertFalse(atStart)
            key(KEYCODE_DPAD_CENTER,0)
            key(KEYCODE_DPAD_CENTER,1)
            key(KEYCODE_DPAD_UP,0)
            key(KEYCODE_ENTER,0)
            key(KEYCODE_DPAD_RIGHT,0)
            key(KEYCODE_DPAD_CENTER,0)
            key(KEYCODE_DPAD_DOWN,0)
            key(KEYCODE_ENTER,0)
            assertFalse(key(KEYCODE_BACK,0))
        }
        assertEquals(listOf("detail2","play2","save2","detail2"),events)
    }

    @Test fun categoryAndReturnSurviveShorterFeed() {
        val position = intArrayOf(0,0,0)
        with(deck(position)) {
            var opened = ""
            category = { opened = it }
            key(KEYCODE_DPAD_DOWN,0)
            repeat(8) { key(KEYCODE_DPAD_RIGHT,0) }
            key(KEYCODE_DPAD_UP,0)
            select()
            assertEquals("42",opened)
            key(KEYCODE_DPAD_DOWN,0)
            assertEquals(8,position[1])
        }
        with(deck(position)) {
            var selected = ""
            detail = { selected = it.id }
            select()
            assertEquals("9",selected)
            key(KEYCODE_DPAD_DOWN,0)
            select()
            assertEquals("1",selected)
            bind(movies.take(1),emptyList(),emptySet(),0f)
            assertArrayEquals(intArrayOf(0,0,0),position)
        }
    }
}
