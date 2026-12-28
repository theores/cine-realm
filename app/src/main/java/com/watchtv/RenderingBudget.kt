package com.watchtv

import android.app.ActivityManager
import android.content.Context

// Conservative proxy for decode and compositing headroom, independent of the OS version.
internal fun limitedRendering(lowRam: Boolean, cores: Int, heapMb: Int): Boolean =
    lowRam || cores <= 2 || (cores <= 4 && heapMb in 1..256)

internal fun Context.limitedRendering(): Boolean {
    val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    return limitedRendering(manager.isLowRamDevice, Runtime.getRuntime().availableProcessors(), manager.memoryClass)
}
