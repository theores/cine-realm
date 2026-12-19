package com.watchtv.data

import org.junit.Assert.*
import org.junit.Test

class PlaybackPolicyTest {
    @Test fun filmSkipUsesPlaybackPositionAndIgnoresOverlappingRanges() {
        assertEquals(30_000L, filmSkipTarget(5_000L, 120_000L, 30_000L, 10_000L))
        assertEquals(120_000L, filmSkipTarget(112_000L, 120_000L, 30_000L, 10_000L))
        assertEquals(null, filmSkipTarget(65_000L, 120_000L, 30_000L, 10_000L))
        assertEquals(null, filmSkipTarget(5_000L, 35_000L, 30_000L, 10_000L))
        assertEquals(null, filmSkipTarget(0L, 0L, 30_000L, 0L))
    }

    @Test fun controlsOnlyAutoHideDuringUninterruptedLocalPlayback() {
        assertTrue(playerControlsCanAutoHide(true, true, false, null, null, "", false, false))
        assertTrue(playerControlsCanAutoHide(true, true, false, null, null, null, false, false))
        assertFalse(playerControlsCanAutoHide(false, true, false, null, null, "", false, false))
        assertFalse(playerControlsCanAutoHide(true, false, false, null, null, "", false, false))
        assertFalse(playerControlsCanAutoHide(true, true, true, null, null, "", false, false))
        assertFalse(playerControlsCanAutoHide(true, true, false, "error", null, "", false, false))
        assertFalse(playerControlsCanAutoHide(true, true, false, null, 0L, "", false, false))
        assertFalse(playerControlsCanAutoHide(true, true, false, null, null, "seek", false, false))
        assertFalse(playerControlsCanAutoHide(true, true, false, null, null, "", true, false))
        assertFalse(playerControlsCanAutoHide(true, true, false, null, null, "", false, true))
    }
    private fun live(vararg urls: String) = LiveChannel("test", "测试频道", "电视", "", urls.toList()).playInfo()

    @Test fun failoverTriesEachDistinctUrlOnceAndStops() {
        val failover = LiveLineFailover()
        val first = live("https://example.test/a", "https://example.test/a", "https://example.test/b", "https://example.test/c")
        val second = failover.next(first)!!
        val third = failover.next(second)!!
        assertEquals("https://example.test/b", second.url)
        assertEquals("https://example.test/c", third.url)
        assertNull(failover.next(third))
        assertNull(failover.next(third))
        failover.reset()
        assertEquals(first.url, failover.next(third)!!.url)
    }

    @Test fun failoverWrapsAfterManualMiddleSelectionAndNeverAppliesToFilms() {
        val failover = LiveLineFailover()
        val info = live("https://example.test/a", "https://example.test/b", "https://example.test/c")
        val middle = info.copy(lineId = "live-1", url = info.lines[1].episodes[0].url)
        val last = failover.next(middle)!!
        val wrapped = failover.next(last)!!
        assertEquals("live-2", last.lineId)
        assertEquals("live-0", wrapped.lineId)
        assertNull(failover.next(wrapped))
        assertNull(LiveLineFailover().next(info.copy(movie = Movie("film", "普通影视"))))
    }

    @Test fun shortBufferingPauseAndRecoveryDoNotConsumeTimeoutBudget() {
        val watchdog = LivePlaybackWatchdog()
        assertNull(watchdog.check(0, LivePlaybackHealth.BUFFERING))
        assertNull(watchdog.check(19_000, LivePlaybackHealth.BUFFERING))
        assertNull(watchdog.check(19_500, LivePlaybackHealth.PAUSED))
        assertNull(watchdog.check(90_000, LivePlaybackHealth.BUFFERING))
        assertNull(watchdog.check(109_000, LivePlaybackHealth.PLAYING))
        assertNull(watchdog.check(200_000, LivePlaybackHealth.PLAYING))
        assertNull(watchdog.check(210_000, LivePlaybackHealth.BUFFERING))
        assertEquals("直播持续缓冲超时", watchdog.check(230_000, LivePlaybackHealth.BUFFERING))
        assertNull(watchdog.check(240_000, LivePlaybackHealth.BUFFERING))
    }

    @Test fun audioOnlyRequiresStableTrackDetectionAndResetAllowsRetry() {
        val watchdog = LivePlaybackWatchdog()
        assertNull(watchdog.check(0, LivePlaybackHealth.OPENING))
        assertNull(watchdog.check(14_500, LivePlaybackHealth.AUDIO_ONLY))
        assertNull(watchdog.check(17_000, LivePlaybackHealth.AUDIO_ONLY))
        assertNull(watchdog.check(17_100, LivePlaybackHealth.PLAYING))
        assertNull(watchdog.check(20_000, LivePlaybackHealth.AUDIO_ONLY))
        assertNotNull(watchdog.check(23_000, LivePlaybackHealth.AUDIO_ONLY))
        watchdog.reset()
        assertNull(watchdog.check(100_000, LivePlaybackHealth.OPENING))
        assertNotNull(watchdog.check(115_000, LivePlaybackHealth.OPENING))
    }
}
