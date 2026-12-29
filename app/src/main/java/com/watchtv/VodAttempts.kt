package com.watchtv

import com.watchtv.data.PlayInfo

internal class VodAttempts {
    private val attempted = mutableSetOf<String>()
    private var episode: Pair<String, Int>? = null
    fun clear() { attempted.clear(); episode = null }
    fun failed(info: PlayInfo) {
        val key = info.movie.id to info.episode
        if (key != episode) { clear(); episode = key }
        attempted += info.lineId
    }
    fun claim(line: String) = attempted.add(line)
}
