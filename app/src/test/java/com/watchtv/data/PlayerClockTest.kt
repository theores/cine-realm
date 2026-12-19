package com.watchtv.data

import java.util.Calendar
import org.junit.Assert.*
import org.junit.Test

class PlayerClockTest {
    private fun at(hour: Int, minute: Int, second: Int) = Calendar.getInstance().apply {
        set(2026, Calendar.NOVEMBER, 27, hour, minute, second); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    @Test fun controlsAlwaysShowClockRegardlessOfHiddenClockMode() {
        PlayerClockMode.entries.forEach { mode -> assertTrue(playerClockVisible(mode, true, at(12, 34, 40))) }
    }
    @Test fun hiddenControlsUseHourlyBoundaryOrAlwaysModeWithoutMinuteFalsePositives() {
        assertFalse(playerClockVisible(PlayerClockMode.CONTROLS, false, at(12, 0, 0)))
        assertTrue(playerClockVisible(PlayerClockMode.HOURLY, false, at(12, 0, 0)))
        assertTrue(playerClockVisible(PlayerClockMode.HOURLY, false, at(12, 0, 9)))
        assertFalse(playerClockVisible(PlayerClockMode.HOURLY, false, at(12, 0, 10)))
        assertFalse(playerClockVisible(PlayerClockMode.HOURLY, false, at(12, 1, 0)))
        assertTrue(playerClockVisible(PlayerClockMode.HOURLY, false, at(0, 0, 0)))
        assertTrue(playerClockVisible(PlayerClockMode.ALWAYS, false, at(12, 34, 40)))
    }
}
