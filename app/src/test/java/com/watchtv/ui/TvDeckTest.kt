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
    @Test fun heldDirectionsRetargetFromActualFrameAtDifferentRefreshRates() {
        for (hz in listOf(30, 50, 60, 120)) {
            val motion = DeckMotion()
            val step = 1000L / hz
            var previous = 0f
            for (i in 1..12) {
                val now = i * 75L
                val before = motion.sample(now)
                motion.move(i * 263f, now, 100)
                assertEquals(before, motion.sample(now), .001f)
                for (t in 0L..74L step step) {
                    val value = motion.sample(now+t)
                    assertTrue(value >= previous && value <= i * 263f)
                    previous = value
                }
            }
            val turn = motion.sample(980)
            motion.move(0f, 980, 115)
            assertEquals(turn, motion.sample(980), .001f)
            assertTrue(motion.sample(1010) < turn)
            assertEquals(0f, motion.sample(1095), 0f)
            motion.move(42f, 1100, 0)
            assertEquals(42f, motion.sample(1100), 0f)
        }
    }

    @Test fun rapidNavigationDrawsAtDifferentOutputSizesAndOpensFocusedMovie() {
        for ((w,h) in listOf(1280 to 720, 1920 to 1080, 3840 to 2160)) {
            val view = deck()
            val bitmap = android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(bitmap)
                var selected = ""
                view.detail = { selected = it.id }
                view.layout(0,0,w,h)
                view.bind(movies, List(5) { Shelf("列表$it",movies) }, emptySet(),w/10f)
                view.highlight = true
                repeat(8) {
                    view.key(KEYCODE_DPAD_RIGHT,it)
                    android.os.SystemClock.sleep(50)
                    view.draw(canvas)
                }
                repeat(4) {
                    view.key(KEYCODE_DPAD_DOWN,it)
                    android.os.SystemClock.sleep(64)
                    view.draw(canvas)
                }
                view.key(KEYCODE_DPAD_RIGHT,0)
                android.os.SystemClock.sleep(200)
                view.draw(canvas)
                view.key(KEYCODE_DPAD_CENTER,0)
                assertEquals("2",selected)
            } finally { view.release(); bitmap.recycle() }
        }
    }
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
