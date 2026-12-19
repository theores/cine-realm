package com.watchtv.ui

import com.watchtv.Screen
import org.junit.Assert.*
import org.junit.Test

class WindowLayoutTest {
    @Test fun castRemoteUsesSecondaryPageBarsEvenOverFullscreenPlayback() {
        for (screen in listOf(Screen.PLAYER, Screen.LIVE_PLAYER, Screen.DETAIL, Screen.LIVE)) {
            for (wide in listOf(false, true)) {
                assertEquals(WindowLayout.immersive(wide, Screen.SETTINGS, false),
                    WindowLayout.immersive(wide, screen, true))
            }
        }
        assertFalse(WindowLayout.immersive(false, Screen.PLAYER, true))
        assertTrue(WindowLayout.immersive(false, Screen.PLAYER, false))
        assertTrue(WindowLayout.immersive(false, Screen.LIVE_PLAYER, false))
        assertTrue(WindowLayout.immersive(true, Screen.LIVE_PLAYER, true))
    }

    @Test fun rotatingPhoneSwitchesLayoutWithoutPretendingDeviceIsTelevision() {
        assertFalse(WindowLayout.isWide(360, 792))
        assertTrue(WindowLayout.isWide(792, 360))
    }
    @Test fun tabletUsesPortraitLayoutUntilRotatedToLandscape() {
        assertFalse(WindowLayout.isWide(800, 1280))
        assertTrue(WindowLayout.isWide(1280, 800))
    }
    @Test fun narrowMultiWindowDoesNotKeepOversizedTabletLayout() {
        assertFalse(WindowLayout.isWide(400, 720))
        assertTrue(WindowLayout.isWide(450, 300))
        assertTrue(WindowLayout.isWide(540, 280))
    }
    @Test fun layoutDependsOnlyOnWindowDirectionAtAnyResolution() {
        assertTrue(WindowLayout.isWide(480, 320))
        assertFalse(WindowLayout.isWide(800, 1280))
    }
}
