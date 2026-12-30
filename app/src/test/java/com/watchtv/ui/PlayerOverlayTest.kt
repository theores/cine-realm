package com.watchtv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerOverlayTest {
    @Test fun loadingRateUsesElapsedTimeAndMediaBytes() {
        assertEquals("0 KB/s", formatLoadingRate(0, 500))
        assertEquals("256 KB/s", formatLoadingRate(128 * 1024, 500))
        assertEquals("1.5 MB/s", formatLoadingRate(3 * 1024 * 1024, 2000))
    }
    @Test fun bufferingYieldsToFeedback() {
        assertEquals(PlayerOverlay.BUFFERING, playerOverlay(buffering = true))
        assertEquals(PlayerOverlay.SEEK, playerOverlay(seeking = true, gesture = true, buffering = true))
        assertEquals(PlayerOverlay.GESTURE, playerOverlay(gesture = true, buffering = true))
        assertEquals(PlayerOverlay.SWITCHING, playerOverlay(switching = true, failed = true, buffering = true))
        assertEquals(PlayerOverlay.SWITCH_FAILED, playerOverlay(switchFailed = true, buffering = true))
        assertEquals(PlayerOverlay.ERROR, playerOverlay(failed = true, buffering = true))
    }

    @Test fun panelsCastingAndLiveStatus() {
        assertEquals(PlayerOverlay.NONE, playerOverlay())
        assertEquals(PlayerOverlay.BLOCKED, playerOverlay(blocked = true, switching = true))
        assertEquals(PlayerOverlay.BLOCKED, playerOverlay(buffering = true, liveStatus = true))
        assertEquals(PlayerOverlay.CHANNEL, playerOverlay(channel = true, buffering = true))
        assertEquals(PlayerOverlay.CAST, playerOverlay(casting = true, buffering = true))
        assertEquals(PlayerOverlay.SEEK, playerOverlay(seeking = true, casting = true))
    }
}
