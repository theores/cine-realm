package com.watchtv.ui

import com.watchtv.Screen

object WindowLayout {
    internal fun immersive(wide: Boolean, screen: Screen, castRemote: Boolean) =
        wide || (!castRemote && (screen == Screen.PLAYER || screen == Screen.LIVE_PLAYER))

    fun isWide(widthDp: Int, heightDp: Int): Boolean = widthDp > heightDp
}
