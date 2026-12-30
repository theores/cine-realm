package com.watchtv.ui

import android.content.Context
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.watchtv.data.AudioDecoderMode

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackRenderersFactory(context: Context, private val mode: AudioDecoderMode,
    private val softwareAvc: Boolean = false) : DefaultRenderersFactory(context) {
    init { setEnableDecoderFallback(true) }

    override fun buildVideoRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, eventHandler: Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>) {
        if (softwareAvc) out.add(SoftwareAvcRenderer(allowedVideoJoiningTimeMs, eventHandler, eventListener, 50, false))
        super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
        if (!softwareAvc) out.add(SoftwareAvcRenderer(allowedVideoJoiningTimeMs, eventHandler, eventListener, 50, true))
    }

    override fun buildAudioRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: Handler,
        eventListener: AudioRendererEventListener, out: ArrayList<Renderer>) {
        val firstAudio = out.size
        super.buildAudioRenderers(context, EXTENSION_RENDERER_MODE_OFF, mediaCodecSelector, true,
            audioSink, eventHandler, eventListener, out)
        if (mode != AudioDecoderMode.SYSTEM) {
            val software = FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
            out.add(firstAudio, if (mode == AudioDecoderMode.AUTO) CompatibleAudioRenderer(software) else software)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class CompatibleAudioRenderer(private val software: Renderer) : Renderer by software {
    private val compatible = object : RendererCapabilities by software.capabilities {
        override fun supportsFormat(format: Format): Int = if (prefersCompatibleAudio(format.sampleMimeType))
            software.capabilities.supportsFormat(format) else RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
    }
    override fun getCapabilities(): RendererCapabilities = compatible
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun prefersCompatibleAudio(mimeType: String?) = mimeType in setOf(
    MimeTypes.AUDIO_MPEG_L1, MimeTypes.AUDIO_MPEG_L2, MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC,
)
