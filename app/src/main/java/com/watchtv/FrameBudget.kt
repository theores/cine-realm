package com.watchtv

import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.annotation.RequiresApi

// Count rendered UI frames only, not elapsed time between input events.
internal class FrameBudget {
    private var frames = 0
    private var slow = 0
    private var streak = 0
    fun sample(nanos: Long, deadline: Long): Boolean {
        if (nanos <= 0 || deadline <= 0 || streak >= 2) return false
        if (nanos > deadline + deadline / 2) slow++
        if (++frames < 60) return false
        streak = if (slow >= 15) streak + 1 else 0
        frames = 0
        slow = 0
        return streak == 2
    }
}

@RequiresApi(24)
internal fun observeFrames(window: Window, reduce: () -> Unit): () -> Unit {
    val budget = FrameBudget()
    @Suppress("DEPRECATION")
    val period = (1_000_000_000L / window.windowManager.defaultDisplay.refreshRate.coerceIn(24f, 240f)).toLong()
    val thread = HandlerThread("UiFrameBudget", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
        if (frame.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L) {
            val deadline = if (android.os.Build.VERSION.SDK_INT >= 31)
                frame.getMetric(FrameMetrics.DEADLINE).takeIf { it > 0 } ?: period else period
            if (budget.sample(frame.getMetric(FrameMetrics.TOTAL_DURATION), deadline)) {
                window.decorView.post { reduce() }
            }
        }
    }
    window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
    return {
        window.removeOnFrameMetricsAvailableListener(listener)
        thread.quitSafely()
    }
}
