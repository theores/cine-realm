package com.watchtv.ui

import android.os.Bundle
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.FrameLayout
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.watchtv.R
import kotlin.math.abs

internal fun cameraZoomIndex(ratios: List<Int>, requested: Double): Int =
    ratios.indices.minByOrNull { abs(ratios[it] / 100.0 - requested) } ?: 0

internal fun cameraZoomStep(ratios: List<Int>, current: Double, direction: Int): Double {
    if (ratios.isEmpty()) return 1.0
    val index = (cameraZoomIndex(ratios, current) + direction.coerceIn(-1, 1)).coerceIn(0, ratios.lastIndex)
    return ratios[index] / 100.0
}

class SyncCaptureActivity : CaptureActivity() {
    private lateinit var scanner: DecoratedBarcodeView
    private lateinit var slider: SeekBar
    private var requestedZoom = 1.0
    private var maximumZoom = 1.0
    private var previewGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        requestedZoom = savedInstanceState?.getDouble("zoom", 1.0) ?: 1.0
        scanner.barcodeView.cameraSettings = scanner.barcodeView.cameraSettings.apply {
            isAutoFocusEnabled = true
            isContinuousFocusEnabled = true
            isMeteringEnabled = true
        }
    }

    override fun initializeContent(): DecoratedBarcodeView {
        setContentView(R.layout.sync_capture)
        val root = findViewById<View>(R.id.sync_capture_root)
        val close = findViewById<ImageButton>(R.id.sync_camera_close)
        val base = close.layoutParams as FrameLayout.LayoutParams
        val top = base.topMargin
        val end = base.marginEnd
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            close.layoutParams = (close.layoutParams as FrameLayout.LayoutParams).apply {
                topMargin = top + cutout.top
                marginEnd = end + if (close.layoutDirection == View.LAYOUT_DIRECTION_RTL) cutout.left else cutout.right
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
        scanner = findViewById(R.id.sync_camera)
        slider = findViewById(R.id.sync_zoom_slider)
        close.setOnClickListener { finish() }
        disableZoom()
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) zoomTo(1.0 + (maximumZoom - 1.0) * progress / 100.0)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        gestures = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomTo(requestedZoom * detector.scaleFactor)
                return true
            }
        })
        slider.contentDescription = "扫码相机缩放"
        scanner.barcodeView.addStateListener(object : CameraPreview.StateListener {
            override fun previewSized() = Unit
            override fun previewStarted() { previewGeneration++; applyZoom() }
            override fun previewStopped() { previewGeneration++; disableZoom() }
            override fun cameraClosed() = Unit
            override fun cameraError(error: Exception) { disableZoom() }
        })
        return scanner
    }

    private var gestures: ScaleGestureDetector? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        gestures?.onTouchEvent(event)
        return super.dispatchTouchEvent(event) || event.pointerCount > 1
    }

    private fun disableZoom() {
        maximumZoom = 1.0
        slider.isEnabled = false
        slider.visibility = View.INVISIBLE
    }

    private fun zoomTo(value: Double) {
        requestedZoom = value.coerceIn(1.0, maximumZoom)
        applyZoom()
    }

    private fun applyZoom() {
        if (!scanner.barcodeView.isPreviewActive) return
        val generation = previewGeneration
        val desired = requestedZoom
        scanner.barcodeView.changeCameraParameters { parameters ->
            val ratios = if (parameters.isZoomSupported) parameters.zoomRatios.orEmpty().take(parameters.maxZoom + 1) else emptyList()
            val index = cameraZoomIndex(ratios, desired)
            val actual = ratios.getOrElse(index) { 100 } / 100.0
            if (ratios.isNotEmpty()) parameters.zoom = index
            runOnUiThread {
                if (!isFinishing && generation == previewGeneration) {
                    maximumZoom = (ratios.maxOrNull() ?: 100) / 100.0
                    requestedZoom = requestedZoom.coerceIn(1.0, maximumZoom)
                    slider.isEnabled = maximumZoom > 1.0
                    slider.visibility = if (slider.isEnabled) View.VISIBLE else View.INVISIBLE
                    if (!slider.isPressed) slider.progress = if (maximumZoom > 1.0) ((actual - 1.0) * 100 / (maximumZoom - 1.0)).toInt() else 0
                }
            }
            parameters
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putDouble("zoom", requestedZoom)
        super.onSaveInstanceState(outState)
    }
}
