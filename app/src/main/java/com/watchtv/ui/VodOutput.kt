package com.watchtv.ui

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

// The decoder owns one output across the two landscape layouts. A TextureView
// only borrows it while attached. Switching pages must not stop the codec on API 21.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class VodOutput(private val player: ExoPlayer) : TextureView.SurfaceTextureListener {
    private var texture: SurfaceTexture? = null
    private var output: Surface? = null
    private var attached = false
    private var released = false

    fun attach(view: PlayerView) {
        val frame = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
        val video = TextureView(view.context)
        video.surfaceTextureListener = this
        if (!attached) texture?.let {
            video.setSurfaceTexture(it)
            attached = true
        }
        frame.addView(video, 0, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.findViewById<android.view.View>(androidx.media3.ui.R.id.exo_shutter)?.visibility = android.view.View.INVISIBLE
    }

    override fun onSurfaceTextureAvailable(next: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        if (texture !== next) {
            val old = output
            val previous = texture
            texture = next
            output = Surface(next)
            player.setVideoSurface(output)
            old?.release()
            if (!attached) previous?.release()
        }
        attached = true
    }

    override fun onSurfaceTextureDestroyed(current: SurfaceTexture): Boolean {
        if (texture !== current || released) return true
        attached = false
        return false
    }
    override fun onSurfaceTextureSizeChanged(current: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(current: SurfaceTexture) = Unit

    fun release() {
        released = true
        output?.release()
        if (!attached) texture?.release()
        texture = null
        output = null
    }
}
