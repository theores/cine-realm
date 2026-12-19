package com.watchtv.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.watchtv.data.Movie
import com.watchtv.data.PlayInfo
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SeekPreviewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cachedPreviewTracksRequestedTimeAndDisappearsOnRelease() {
        var target by mutableStateOf<Long?>(20_000L)
        compose.setContent { WatchTheme {
            val session = remember {
                PlaybackSession(RuntimeEnvironment.getApplication(),
                    PlayInfo(Movie("preview", "预览"), emptyList(), "", 0, "file:///test.mp4"),
                    0, false, { _, _ -> }, prepareImmediately = false).apply { buffering = false }.apply {
                    previewFrames.put(20_000, Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888))
                    previewFrames.put(24_000, Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888))
                }
            }
            DisposableEffect(session) { onDispose { session.player.release() } }
            Box(Modifier.requiredSize(390.dp, 220.dp)) { SeekPreview(session, target, 84_000, embedded = true, allowFrames = true) }
        } }
        compose.onNodeWithText("00:20 / 01:24").assertIsDisplayed()
        compose.runOnIdle { target = 24_000L }
        compose.onNodeWithText("00:20 / 01:24").assertDoesNotExist()
        compose.onNodeWithText("00:24 / 01:24").assertIsDisplayed()
        compose.runOnIdle { target = null }
        compose.onNodeWithText("00:24 / 01:24").assertDoesNotExist()
    }


    @Test fun movingTargetCoalescesRequestsAndNeverShowsWrongFrame() {
        var target by mutableStateOf<Long?>(20_000L)
        val calls = mutableListOf<Long>()
        val results = mutableListOf<kotlinx.coroutines.CompletableDeferred<Bitmap>>()
        var closed = false
        val frames = object : SeekPreviewFrames {
            override suspend fun frame(positionMs: Long): Bitmap {
                calls.add(positionMs)
                val result = kotlinx.coroutines.CompletableDeferred<Bitmap>()
                results.add(result)
                return result.await()
            }
            override fun close() { closed = true }
        }
        compose.setContent { WatchTheme {
            val session = remember {
                PlaybackSession(RuntimeEnvironment.getApplication(),
                    PlayInfo(Movie("preview", "预览"), emptyList(), "", 0, "file:///test.mp4"),
                    0, false, { _, _ -> }, prepareImmediately = false).apply { buffering = false }
            }
            DisposableEffect(session) { onDispose { session.player.release() } }
            Box(Modifier.requiredSize(390.dp, 220.dp)) {
                SeekPreview(session, target, 84_000, embedded = true, allowFrames = true, createSource = { _, _ -> frames })
            }
        } }
        compose.waitUntil(5_000) { calls.size == 1 }
        compose.runOnIdle { target = 24_000L }
        compose.runOnIdle { target = 28_000L }
        assertEquals(listOf(20_000L), calls)
        compose.runOnIdle { results[0].complete(Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888)) }
        compose.waitUntil(5_000) { calls.size == 2 }
        assertEquals(listOf(20_000L, 28_000L), calls)
        compose.onNodeWithContentDescription("进度画面预览").assertDoesNotExist()
        compose.runOnIdle { results[1].complete(Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888)) }
        compose.onNodeWithContentDescription("进度画面预览").assertIsDisplayed()
        compose.runOnIdle { target = null }
        compose.onNodeWithContentDescription("进度画面预览").assertDoesNotExist()
        assertTrue(closed)
    }

    @Test fun failedFrameKeepsTimeWithoutEmptyLoadingBoxAndCanRetry() {
        var target by mutableStateOf<Long?>(20_000L)
        val attempts = java.util.concurrent.atomic.AtomicInteger(0)
        val frames = object : SeekPreviewFrames {
            override suspend fun frame(positionMs: Long): Bitmap {
                val attempt = attempts.incrementAndGet()
                if (attempt == 1) throw java.io.IOException("temporary test failure")
                return Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888)
            }
            override fun close() { }
        }
        compose.setContent { WatchTheme {
            val session = remember {
                PlaybackSession(RuntimeEnvironment.getApplication(),
                    PlayInfo(Movie("preview", "预览"), emptyList(), "", 0, "file:///test.mp4"),
                    0, false, { _, _ -> }, prepareImmediately = false).apply { buffering = false }
            }
            DisposableEffect(session) { onDispose { session.player.release() } }
            SeekPreview(session, target, 84_000, embedded = true, allowFrames = true, createSource = { _, _ -> frames })
        } }
        compose.waitUntil(5_000) { attempts.get() == 1 }
        compose.onNodeWithText("00:20 / 01:24").assertIsDisplayed()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
        compose.runOnIdle {
            target = 24_000L
        }
        compose.onNodeWithText("00:24 / 01:24").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(4_000)
        compose.waitUntil(5_000) { attempts.get() == 2 }
        compose.onNodeWithContentDescription("进度画面预览").assertIsDisplayed()
    }


    @Test fun previewIsOptInDemandOnlyAndYieldsToPlayback() {
        var enabled by mutableStateOf(false)
        var target by mutableStateOf<Long?>(null)
        lateinit var session: PlaybackSession
        var opened = 0
        var closed = 0
        var requests = 0
        val never = kotlinx.coroutines.CompletableDeferred<Bitmap>()
        compose.setContent { WatchTheme {
            session = remember {
                PlaybackSession(RuntimeEnvironment.getApplication(),
                    PlayInfo(Movie("preview", "预览"), emptyList(), "", 0, "file:///test.mp4"),
                    0, true, { _, _ -> }, prepareImmediately = false).apply {
                    buffering = false; bufferedPosition = 30_000
                }
            }
            DisposableEffect(session) { onDispose { session.player.release() } }
            Box(Modifier.requiredSize(390.dp, 220.dp)) {
            SeekPreview(session, target, 84_000, embedded = true, allowFrames = enabled, createSource = { _, _ ->
                opened++
                object : SeekPreviewFrames {
                    override suspend fun frame(positionMs: Long): Bitmap { requests++; return never.await() }
                    override fun close() { closed++ }
                }
            })
            }
        } }
        compose.runOnIdle { enabled = true }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(0, opened) // Enabling alone must not start background preheating.
        compose.runOnIdle { enabled = false; target = 20_000L }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(0, opened)
        compose.runOnIdle { enabled = true }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(enabled); assertFalse(session.buffering); assertEquals(30_000L, session.bufferedPosition) }
        compose.waitUntil(5_000) { requests == 1 }
        compose.runOnIdle { session.buffering = true }
        compose.waitForIdle()
        compose.waitUntil(5_000) { closed == 1 }
        compose.runOnIdle { session.buffering = false; session.bufferedPosition = 0 }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        assertEquals(1, opened) // A starved main player takes priority over preview.
        compose.runOnIdle { session.bufferedPosition = 30_000 }
        compose.waitForIdle()
        compose.waitUntil(5_000) { requests == 2 }
        compose.runOnIdle {
            session.previewFrames.put(20_000, Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888))
            enabled = false
        }
        compose.waitForIdle()
        compose.waitUntil(5_000) { closed == 2 }
        compose.runOnIdle { assertEquals(0, session.previewFrames.size()) }
        compose.onNodeWithContentDescription("进度画面预览").assertDoesNotExist()
        compose.onNodeWithText("00:20 / 01:24").assertExists()
    }


    @Test fun currentFramePlaceholderIsCapturedOnceAndReplacedOnlyByMatchingTarget() {
        var target by mutableStateOf<Long?>(20_000L)
        var captures = 0
        val results = mutableListOf<kotlinx.coroutines.CompletableDeferred<Bitmap>>()
        val frames = object : SeekPreviewFrames {
            override suspend fun frame(positionMs: Long): Bitmap {
                val result = kotlinx.coroutines.CompletableDeferred<Bitmap>(); results.add(result); return result.await()
            }
            override fun close() { }
        }
        compose.setContent { WatchTheme {
            val session = remember {
                PlaybackSession(RuntimeEnvironment.getApplication(),
                    PlayInfo(Movie("preview", "预览"), emptyList(), "", 0, "file:///test.mp4"),
                    0, false, { _, _ -> }, prepareImmediately = false).apply { buffering = false }
            }
            DisposableEffect(session) { onDispose { session.player.release() } }
            Box(Modifier.requiredSize(390.dp, 220.dp)) {
                SeekPreview(session, target, 84_000, embedded = true, allowFrames = true, createSource = { _, _ -> frames },
                    captureCurrentFrame = { captures++; Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888) })
            }
        } }
        compose.onNodeWithContentDescription("当前画面占位").assertExists()
        compose.waitUntil(5_000) { results.size == 1 }
        compose.runOnIdle { target = 24_000L }
        compose.waitForIdle()
        compose.runOnIdle { results[0].complete(Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888)) }
        compose.waitUntil(5_000) { results.size == 2 }
        compose.onNodeWithContentDescription("当前画面占位").assertExists()
        compose.onNodeWithContentDescription("进度画面预览").assertDoesNotExist()
        assertEquals(1, captures)
        compose.runOnIdle { results[1].complete(Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888)) }
        compose.onNodeWithContentDescription("当前画面占位").assertDoesNotExist()
        compose.onNodeWithContentDescription("进度画面预览").assertExists()
        compose.runOnIdle { target = null }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("当前画面占位").assertDoesNotExist()
    }

    @Test fun frameCacheIsBoundedAndBucketsCoalesceNearbyPositions() {
        val cache = SeekFrameCache()
        repeat(40) { cache.put(it * 2_000L, Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888)) }
        assertTrue(cache.size() <= 3 * 1024 * 1024)
        assertNull(cache.get(0L))
        assertNotNull(cache.get(78_000L))
        assertEquals(previewBucket(20_100), previewBucket(20_900))
        assertNotEquals(previewBucket(21_900), previewBucket(22_000))
    }
}
