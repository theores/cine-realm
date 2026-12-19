package com.watchtv.data

internal fun playerControlsCanAutoHide(show: Boolean, playing: Boolean, panelOpen: Boolean,
    error: String?, scrubPosition: Long?, gestureHint: String?, buffering: Boolean, casting: Boolean): Boolean =
    show && playing && !panelOpen && error == null && scrubPosition == null && gestureHint.isNullOrEmpty() && !buffering && !casting

enum class AudioDecoderMode(val label: String, val description: String) {
    AUTO("自动兼容", "MP2、AC3 等音轨优先兼容解码"),
    SOFTWARE("软件解码优先", "优先软件解码，不支持时使用系统"),
    SYSTEM("仅系统解码", "使用系统音频解码，部分直播可能无声");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.name == value } ?: AUTO
    }
}

enum class VideoDecoderMode(val label: String, val description: String) {
    AUTO("自动兼容", "优先系统解码，H.264 出错时尝试软件解码"),
    SOFTWARE("软件解码优先", "H.264 优先使用软件解码"),
    SYSTEM("仅系统解码", "仅使用设备自带的视频解码器");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.name == value } ?: AUTO
    }
}

enum class VideoFit(val label: String, val resizeMode: Int, val description: String) {
    FIT("适应", 0, "保持比例，完整显示画面"),
    ZOOM("填充", 4, "保持比例铺满，可能裁切边缘"),
    STRETCH("拉伸", 3, "拉伸到屏幕边缘，可能变形")
}

enum class ChannelDirection(val label: String, val multiplier: Int, val description: String) {
    DEFAULT("默认", 1, "上键切到上一个频道"),
    REVERSED("反转", -1, "上键切到下一个频道")
}

data class PlayerPreferences(
    val videoDecoder: VideoDecoderMode = VideoDecoderMode.AUTO,
    val videoFit: VideoFit = VideoFit.FIT,
    val seekSeconds: Int = 10,
    val speed: Float = 1f,
    val channelDirection: ChannelDirection = ChannelDirection.DEFAULT,
    val danmaku: DanmakuPreset = DanmakuPreset(),
    val seekPreviewEnabled: Boolean = false,
) {
    val seekMs get() = seekSeconds * 1_000L
}

internal val playerSeekOptions = listOf(5, 10, 15, 20, 30, 60)
internal val playerSpeedOptions = listOf(.75f, 1f, 1.25f, 1.5f, 2f, 3f)

internal fun filmSkipTarget(position: Long, duration: Long, intro: Long, outro: Long): Long? {
    if (duration <= 0 || intro + outro >= duration - 5_000) return null
    return when {
        intro > 0 && position in 0 until intro -> intro
        outro > 0 && position in (duration - outro) until duration -> duration
        else -> null
    }
}

class LiveLineFailover {
    private val attempted = mutableSetOf<String>()

    fun reset() { attempted.clear() }

    fun next(info: PlayInfo): PlayInfo? {
        if (!info.isLive) return null
        attempted += info.url
        val current = info.lines.indexOfFirst { it.id == info.lineId }.coerceAtLeast(0)
        for (offset in 1..info.lines.size) {
            val line = info.lines[(current + offset) % info.lines.size]
            val url = line.episodes.firstOrNull()?.url.orEmpty()
            if (url.isNotBlank() && attempted.add(url)) return info.copy(lineId = line.id, episode = 0, url = url)
        }
        return null
    }
}

enum class LivePlaybackHealth(val failure: String?, val timeoutMs: Long) {
    PLAYING(null, 0), PAUSED(null, 0),
    OPENING("直播连接超时", 15_000), BUFFERING("直播持续缓冲超时", 20_000),
    AUDIO_ONLY("当前电视线路只有音频，没有视频画面", 3_000),
    UNSUPPORTED_VIDEO("当前设备无法解码这条线路的视频", 1_000),
    UNSUPPORTED_AUDIO("当前设备无法解码这条线路的音频", 1_000),
    ENDED("直播线路已结束", 1_000);
}

class LivePlaybackWatchdog {
    private var previous = LivePlaybackHealth.PAUSED
    private var since = 0L
    private var reported = false

    fun reset() { previous = LivePlaybackHealth.PAUSED; since = 0; reported = false }

    fun check(nowMs: Long, health: LivePlaybackHealth): String? {
        if (health != previous) { previous = health; since = nowMs }
        if (reported || health.failure == null || nowMs - since < health.timeoutMs) return null
        reported = true
        return health.failure
    }
}
