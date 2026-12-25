package com.watchtv

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LaunchFrameTest {
    @Test fun pendingLaunchShowsDotsOnlyAfterDelayAndReleasesOnReady() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val cover = FrameLayout(activity)
        // The visible adaptive icon occupies the central two thirds of its bounds.
        val icon = View(activity).apply {
            background = android.graphics.drawable.InsetDrawable(android.graphics.drawable.ColorDrawable(Color.WHITE), 27)
        }
        cover.addView(icon, FrameLayout.LayoutParams(160, 160, android.view.Gravity.CENTER))
        cover.setBackgroundColor(Color.BLACK)
        activity.setContentView(cover)
        val clock = shadowOf(Looper.getMainLooper())
        clock.idleFor(100, TimeUnit.MILLISECONDS)
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        val start = android.os.SystemClock.uptimeMillis()
        fun elapsed() = android.os.SystemClock.uptimeMillis() - start
        fun advanceTo(ms: Long) {
            while (elapsed() < ms) clock.idleFor(10, TimeUnit.MILLISECONDS)
        }
        val frame = LaunchFrame(cover)
        frame.update(AppState(), false)
        frame.onPreDraw()
        var removed = 0
        var goneAt = -1L
        frame.attach(cover, icon) { removed++; goneAt = elapsed() }
        fun snapshot(): Bitmap = Bitmap.createBitmap(cover.width, cover.height, Bitmap.Config.ARGB_8888)
            .also { cover.draw(Canvas(it)) }
        val initial = snapshot()
        advanceTo(180)
        assertTrue(initial.sameAs(snapshot()))
        advanceTo(540)
        val slow = snapshot()
        assertFalse(initial.sameAs(slow))
        assertEquals(Color.WHITE, slow.getPixel(icon.left + 27, icon.top + 27))
        assertEquals(Color.WHITE, slow.getPixel(icon.right - 28, icon.bottom - 28))
        val pixels = IntArray(cover.width * cover.height)
        slow.getPixels(pixels, 0, cover.width, 0, 0, cover.width, cover.height)
        val blue = pixels.indices.filter { Color.blue(pixels[it]) > 130 && Color.red(pixels[it]) < 160 }
        assertTrue("No dots at ${elapsed()}, goneAt=$goneAt sdk=${android.os.Build.VERSION.SDK_INT}", blue.isNotEmpty())
        assertTrue(blue.first() / cover.width > icon.bottom - 27)
        assertTrue(blue.size < 120)
        advanceTo(1400)
        assertFalse(slow.sameAs(snapshot()))
        assertTrue(frame.covering)
        frame.update(AppState(screen = Screen.HOME), false)
        advanceTo(1900)
        assertEquals("cover alpha=${cover.alpha}", 1, removed)
        assertFalse(frame.covering)
        frame.dispose()
        assertEquals(1, removed)
        controller.pause().stop().destroy()
    }
}
