package com.watchtv.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EpgCompatibilityTest {
    @Test fun nativeChannelMatchingAcceptsChineseSuffixesAndKeepsSportsPlusSeparate() {
        val basic = ChannelSchedule(listOf("CCTV-5"), "", emptyList())
        val plus = ChannelSchedule(listOf("CCTV-5+"), "", emptyList())
        val guide = EpgGuide(mapOf("basic" to basic, "plus" to plus))
        assertSame(basic, guide.resolve(LiveChannel("a", "CCTV05体育 高清", "", "", emptyList())))
        assertSame(plus, guide.resolve(LiveChannel("b", "ＣＣＴＶ５＋体育赛事 [HD]", "", "", emptyList())))
        assertNull(guide.resolve(LiveChannel("c", "CCTV6电影", "", "", emptyList())))
    }
}