package com.watchtv.ui

import androidx.media3.common.MimeTypes
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class AudioDecoderDeviceTest {
    @Test fun packagedNativeDecoderLoadsAndSupportsProblematicLiveAudio() {
        assertTrue("当前设备架构的音频原生库必须能加载", FfmpegLibrary.isAvailable())
        for (mime in listOf(MimeTypes.AUDIO_MPEG_L2, MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3)) {
            assertTrue("安装包缺少音频解码能力：$mime", FfmpegLibrary.supportsFormat(mime))
        }
    }
}
