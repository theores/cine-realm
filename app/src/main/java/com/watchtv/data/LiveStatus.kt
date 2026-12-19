package com.watchtv.data

fun liveStatusLabel(playing: Boolean, buffering: Boolean, error: String?, switchingMessage: String = ""): String = when {
    error != null -> if (error.contains("所有线路") || error.contains("全部线路")) "全部线路不可用" else "线路不可用"
    buffering && switchingMessage.isNotBlank() -> "正在换线"
    buffering -> "连接中"
    playing -> "正在直播"
    else -> "已暂停"
}
