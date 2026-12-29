package com.watchtv

import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModelProvider
import com.watchtv.ui.WatchApp
import com.watchtv.ui.WatchTheme


internal fun usesTelevisionControls(configuration: Configuration, hasTelevisionFeature: Boolean): Boolean {
    val televisionMode = configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
    // 一些投影仪的固件声明普通界面类型，但实际提供横向、无触屏的大屏。
    val largeNonTouchDisplay = configuration.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH &&
        configuration.screenWidthDp > configuration.screenHeightDp &&
        configuration.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK >= Configuration.SCREENLAYOUT_SIZE_LARGE
    return televisionMode || hasTelevisionFeature || largeNonTouchDisplay
}

@Suppress("DEPRECATION")
internal fun PackageManager.hasTelevisionFeature() =
    hasSystemFeature(PackageManager.FEATURE_LEANBACK) || hasSystemFeature(PackageManager.FEATURE_TELEVISION)

class MainActivity : ComponentActivity() {
    private var launch: LaunchFrame? = null
    private var tvFullscreenPlayback = false

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (launch?.covering == true) return true
        return super.dispatchTouchEvent(event)
    }

    override fun onDestroy() {
        launch?.dispose()
        super.onDestroy()
    }
    private var playbackBackKey = KeyEvent.KEYCODE_UNKNOWN

    // Android Activity dispatches TV back down/up here. Delegate all other keys to AndroidX.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (launch?.covering == true && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) return true
        val code = event.keyCode
        if (playbackBackKey != KeyEvent.KEYCODE_UNKNOWN && code == playbackBackKey && event.action == KeyEvent.ACTION_UP) {
            playbackBackKey = KeyEvent.KEYCODE_UNKNOWN
            if (!event.isCanceled && tvFullscreenPlayback) onBackPressedDispatcher.onBackPressed()
            return true
        }
        if (tvFullscreenPlayback && code in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)
            && event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) playbackBackKey = code
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    internal val reduceEffects = androidx.compose.runtime.mutableStateOf(false)
    private var stopSampling: (() -> Unit)? = null

    override fun onStop() {
        stopSampling?.invoke()
        stopSampling = null
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        if (android.os.Build.VERSION.SDK_INT >= 24 &&
            !reduceEffects.value && (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_HARDWARE_ACCELERATED) != 0) {
            stopSampling = observeFrames(window) {
                reduceEffects.value = true
                stopSampling?.invoke()
                stopSampling = null
            }
        }
        if (!BuildConfig.DEBUG) ViewModelProvider(this)[com.watchtv.data.AppUpdates::class.java].onForeground()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(R.style.Theme_WatchTV)
        val frame = LaunchFrame(window.decorView as android.view.ViewGroup)
        launch = frame
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            splashScreen.setOnExitAnimationListener { splash ->
                frame.attach(splash, splash.iconView) { splash.remove() }
            }
        }
        val transparent = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparent, navigationBarStyle = transparent)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val hasTelevisionFeature = packageManager.hasTelevisionFeature()
        val model = ViewModelProvider(this)[AppViewModel::class.java]
        val limited = limitedRendering()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val fullscreenPlayback = state.screen in listOf(Screen.PLAYER, Screen.LIVE_PLAYER)
            val configuration = LocalConfiguration.current
            val isTv = usesTelevisionControls(configuration, hasTelevisionFeature)
            SideEffect { tvFullscreenPlayback = isTv && fullscreenPlayback }
            val playbackVisible = fullscreenPlayback ||
                (state.screen == Screen.DETAIL && state.detailPlaybackRequested && !state.detail?.url.isNullOrBlank()) ||
                (state.screen == Screen.LIVE && !state.livePlayback?.url.isNullOrBlank())
            DisposableEffect(playbackVisible) {
                val original = window.attributes.preferredRefreshRate
                if (playbackVisible && android.os.Build.VERSION.SDK_INT >= 23) {
                    @Suppress("DEPRECATION")
                    val display = windowManager.defaultDisplay
                    val current = display.mode
                    val rate = display.supportedModes.filter {
                        it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
                    }.maxOfOrNull { it.refreshRate }
                    if (rate != null && rate > 60f) {
                        window.attributes = window.attributes.apply { preferredRefreshRate = rate }
                    }
                }
                onDispose {
                    if (playbackVisible) window.attributes = window.attributes.apply { preferredRefreshRate = original }
                }
            }
            val panel by model.accountPanel.collectAsStateWithLifecycle()
            SideEffect { frame.update(state, panel != null) }
            androidx.compose.runtime.CompositionLocalProvider(com.watchtv.ui.LocalLimitedRendering provides limited) {
                WatchTheme { WatchApp(state, model, isTv) }
            }
        }
    }
}

internal fun android.app.Activity.applySystemBars(immersive: Boolean) {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.isAppearanceLightStatusBars = false
    controller.isAppearanceLightNavigationBars = false
    controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (immersive)
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
    }
    if (immersive) controller.hide(WindowInsetsCompat.Type.systemBars())
    else controller.show(WindowInsetsCompat.Type.systemBars())
}
