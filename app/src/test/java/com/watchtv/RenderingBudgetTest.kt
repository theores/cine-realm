package com.watchtv

import org.junit.Assert.*
import org.junit.Test

class RenderingBudgetTest {
    @Test fun constrainedDevicesUseSerialDecoding() {
        assertTrue(limitedRendering(lowRam = true, cores = 8, heapMb = 512))
        assertTrue(limitedRendering(lowRam = false, cores = 4, heapMb = 256))
        assertTrue(limitedRendering(lowRam = false, cores = 2, heapMb = 512))
        assertFalse(limitedRendering(lowRam = false, cores = 4, heapMb = 512))
        assertFalse(limitedRendering(lowRam = false, cores = 8, heapMb = 256))
    }
}
