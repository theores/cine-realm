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
    private var pending = true
    init {
        decor.viewTreeObserver.addOnPreDrawListener(this)
    }

    fun update(state: AppState, accountOpen: Boolean) {
        if (disposed) return
        val home = state.screen == Screen.HOME && !accountOpen && state.error == null && state.homeError == null
        pending = !accountOpen && state.error == null && (state.screen == Screen.STARTUP ||
            (home && state.loadingHome && state.home.banners.isEmpty() && state.home.shelves.none { it.movies.isNotEmpty() }))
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
        var line: LaunchLine? = null
        release = {
            line?.let { cover.overlay.remove(it) }
            covering = false
            remove()
        }
        fun tick() {
            if (disposed || finished) return
            val now = SystemClock.uptimeMillis()
            if (!pending || now - firstDraw >= 950) {
                finished = true
                cover.animate().alpha(0f).setDuration(125L).withEndAction {
                    release?.invoke()
                    release = null
                }.start()
                return
            }
            if (line == null && cover.width > 0 && cover.height > 0) {
                val density = cover.resources.displayMetrics.density
                val w = minOf((112 * density).toInt(), cover.width / 3)
                val h = (3 * density).toInt().coerceAtLeast(2)
                val x = (cover.width - w) / 2
                val halfIcon = if (icon != null && icon.height > 0) icon.height * (if (android.os.Build.VERSION.SDK_INT >= 31) .32f else .5f)
                    else (cover.background?.intrinsicHeight ?: 0).coerceAtLeast(0) / 2f
                val top = (cover.height / 2 + halfIcon + 24 * density).toInt().coerceAtMost(cover.height - 5 * h)
                line = LaunchLine(cover.context).also {
                    it.layout(x, top, x + w, top + h)
                    cover.overlay.add(it)
                }
            }
            cover.postOnAnimation { tick() }
        }
        tick()
    }

    fun dispose() {
        disposed = true
        if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnPreDrawListener(this)
        release?.invoke()
        release = null
    }
}

// Indeterminate: network transfer has no measurable percentage at this point.
private class LaunchLine(context: android.content.Context) : View(context) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val began = SystemClock.uptimeMillis()

    override fun onDraw(canvas: android.graphics.Canvas) {
        val elapsed = SystemClock.uptimeMillis() - began
        val opacity = (elapsed / 100f).coerceAtMost(1f)
        val h = height.toFloat()
        val w = width.toFloat()
        paint.color = android.graphics.Color.WHITE
        paint.alpha = (34 * opacity).toInt()
        canvas.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, paint)
        val travel = (.5 - .5 * kotlin.math.cos(elapsed * Math.PI / 840)).toFloat()
        val length = w * (.27f + .48f * travel * (1 - travel))
        val left = travel * (w - length)
        paint.color = 0xff79c6ff.toInt()
        paint.alpha = (240 * opacity).toInt()
        canvas.drawRoundRect(left, 0f, left + length, h, h / 2, h / 2, paint)
        postInvalidateOnAnimation()
    }
}
