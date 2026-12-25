package com.watchtv

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.ViewTreeObserver

// One gate per Activity, never re-armed on tab switches or refreshes.
internal class LaunchFrame(private val decor: ViewGroup) : ViewTreeObserver.OnPreDrawListener {
    private var finished = false
    private var disposed = false
    private var firstDraw = -1L
    private var release: (() -> Unit)? = null
    var covering = false
        private set
    private var wake: (() -> Unit)? = null
    private var effects = true
    private var pending = true
    private var selectingDestination = true
    init {
        decor.viewTreeObserver.addOnPreDrawListener(this)
    }

    fun update(state: AppState, accountOpen: Boolean) {
        if (disposed || finished) return
        effects = state.interactionEffects
        val home = state.screen == Screen.HOME && !accountOpen && state.error == null && state.homeError == null
        selectingDestination = !accountOpen && state.screen == Screen.STARTUP && state.error == null
        pending = selectingDestination || (home && state.loadingHome && state.home.banners.isEmpty() &&
            state.home.shelves.none { it.movies.isNotEmpty() })
        wake?.invoke()
    }

    override fun onPreDraw(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (firstDraw < 0) firstDraw = now
        decor.viewTreeObserver.removeOnPreDrawListener(this)
        if (android.os.Build.VERSION.SDK_INT < 31 && pending) {
            // The pre-Android 12 starting window uses this same layer-list.
            val cover = FrameLayout(decor.context)
            cover.setBackgroundColor(0xff0b0d14.toInt())
            val logo = android.widget.ImageView(decor.context).apply { setImageResource(R.drawable.startup_logo) }
            cover.addView(logo, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
            cover.measure(View.MeasureSpec.makeMeasureSpec(decor.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(decor.height, View.MeasureSpec.EXACTLY))
            cover.layout(0, 0, decor.width, decor.height)
            decor.overlay.add(cover)
            attach(cover, logo) { decor.overlay.remove(cover) }
        }
        return true
    }

    // Keep the platform's actual icon and background. A separate view in its
    // overlay does not affect icon layout, including on OEM splash screens.
    fun attach(cover: ViewGroup, icon: View?, remove: () -> Unit) {
        if (disposed || finished) { remove(); return }
        covering = true
        var dots: LaunchDots? = null
        val start = firstDraw.takeIf { it >= 0 } ?: SystemClock.uptimeMillis()
        val motion = effects && (android.os.Build.VERSION.SDK_INT < 26 ||
            android.animation.ValueAnimator.areAnimatorsEnabled())
        val reveal = Runnable {
            if (finished || disposed || !pending || cover.width == 0 || cover.height == 0) return@Runnable
            val dp = cover.resources.displayMetrics.density
            val center = icon?.takeIf { it.height > 0 }?.let { it.top + it.height / 2 } ?: cover.height / 2
            val y = (center + 84 * dp).toInt().coerceAtMost(cover.height - (18 * dp).toInt())
            if (y < center + 62 * dp) return@Runnable
            val x = cover.width / 2
            dots = LaunchDots(cover.context, motion).also {
                it.layout(x - (24 * dp).toInt(), y - (9 * dp).toInt(),
                    x + (24 * dp).toInt(), y + (9 * dp).toInt())
                cover.overlay.add(it)
            }
        }
        val deadline = Runnable { wake?.invoke() }
        release = {
            wake = null
            cover.removeCallbacks(reveal)
            cover.removeCallbacks(deadline)
            dots?.let { cover.overlay.remove(it) }
            covering = false
            remove()
        }
        fun finish() {
            release?.invoke()
            release = null
        }
        // State changes wake the splash. No polling or minimum logo duration.
        wake = {
            if (!disposed && !finished && (!pending ||
                    (!selectingDestination && SystemClock.uptimeMillis() - start >= 950))) {
                finished = true
                wake = null
                if (motion) cover.animate().alpha(0f).setDuration(210)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .withEndAction { finish() }.start()
                else finish()
            }
        }
        cover.postDelayed(reveal, 240)
        cover.postDelayed(deadline, (start + 950 - SystemClock.uptimeMillis()).coerceAtLeast(0))
        wake?.invoke()
    }

    fun dispose() {
        disposed = true
        if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnPreDrawListener(this)
        release?.invoke()
        release = null
    }
}

private class LaunchDots(context: android.content.Context, private val motion: Boolean) : View(context) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val start = SystemClock.uptimeMillis()
    private val colors = intArrayOf(0xff7adefa.toInt(), 0xff95b6ff.toInt(), 0xffb7a6f7.toInt())

    override fun onDraw(canvas: android.graphics.Canvas) {
        val elapsed = SystemClock.uptimeMillis() - start
        val fade = if (motion) (elapsed / 170f).coerceIn(0f, 1f) else 1f
        for (i in 0..2) {
            val phase = (elapsed - i * 125L) * (2.0 * Math.PI / 1150)
            val wave = if (motion) ((1 - kotlin.math.cos(phase)) * .5).toFloat() else .7f
            paint.color = colors[i]
            paint.alpha = ((82 + 163 * wave) * fade).toInt()
            canvas.drawCircle(width * (i + 1) / 4f, height * (.55f - .12f * wave),
                height * (.115f + .055f * wave), paint)
        }
        if (motion && isAttachedToWindow) postInvalidateOnAnimation()
    }
}
