package com.watchtv.data

import com.watchtv.ui.DanmakuTimeline
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.*
import org.junit.Test

class DanmakuPolicyTest {
    @Test fun densityLimitsConcurrentCommentsWithoutRestrictingVerticalArea() {
        val comments = (0..600).map { DanmakuComment(it * 100L, "测试弹幕$it") }
        val low = DanmakuTimeline(comments)
        val high = DanmakuTimeline(comments)
        var lowCount = 0
        var highCount = 0
        val heights = mutableSetOf<Float>()
        for (time in 0L..30_000L step 100) {
            low.update(time, IntSize(800, 400), 16f, 28f, 1f, 1f, .2f) { lowCount++; 120f }
            high.update(time, IntSize(800, 400), 16f, 28f, 1f, 1f, 1f) { highCount++; 120f }
            heights += low.active.map { it.y }
        }
        assertTrue(lowCount < highCount)
        assertTrue(heights.all { it >= 0 && it < 400 })
        assertTrue("稀疏弹幕不应轮流铺满所有行", heights.size < 14)
        val crowded = (0..999).map { DanmakuComment(0, "拥挤弹幕$it") }
        val limited = DanmakuTimeline(crowded)
        limited.update(0, IntSize(800, 400), 16f, 28f, .5f, 1f, .2f) { 120f }
        assertEquals("a same-timestamp burst must not fill every lane on the first frame", 1, limited.active.size)
    }
    @Test fun greetingPrecedesFirstCommentWithoutOverlappingItsEntrance() {
        val timeline = DanmakuTimeline(listOf(DanmakuComment(5_000, "第一条"), DanmakuComment(6_000, "后续")), announce = true)
        fun tick(ms: Long) = timeline.update(ms, IntSize(800, 400), 16f, 26f, .5f, 1f, 1f) { 220f }
        for (ms in 0L..2400L step 100) tick(ms)
        assertTrue(timeline.active.isEmpty())
        tick(2_500)
        val lead = timeline.active.single()
        assertTrue(lead.comment.text.endsWith("2条弹幕来袭"))
        assertNotEquals(0xFFFFFFFF, lead.comment.color)
        for (ms in 2600L..5400L step 100) {
            tick(ms)
            assertEquals(1, timeline.active.size)
        }
        tick(5_700)
        assertEquals("第一条", timeline.active.last().comment.text)
        assertTrue(lead.x + lead.width < timeline.active.last().x)
    }

    @Test fun saturatedFeedVariesSpacingAndLaneOrder() {
        val timeline = DanmakuTimeline((0..2000).map { DanmakuComment(it * 10L, "弹幕$it") })
        val arrivals = mutableListOf<Long>()
        val lanes = mutableListOf<Float>()
        for (ms in 0L..12000L step 10) {
            timeline.update(ms, IntSize(960, 540), 18f, 32f, .5f, 1f, .35f) { arrivals += ms; 98f }
            if (arrivals.last() == ms) lanes += timeline.active.last().y
        }
        val gaps = arrivals.zipWithNext { a, b -> b - a }
        assertTrue(gaps.distinct().size > 3)
        assertTrue(gaps.all { it in 60L..960L })
        assertTrue(lanes.zipWithNext().any { (a, b) -> b > a + 32 })
    }

    @Test fun lateDataArrivesFromTheEdgeOnceAndDoesNotReplayPastCommentsAfterSeeking() {
        val timeline = DanmakuTimeline((0..1500).map { DanmakuComment(it * 100L, "弹幕$it") }, announce = true)
        fun tick(ms: Long) = timeline.update(ms, IntSize(800, 400), 16f, 26f, .5f, 1f, 1f) { 105f }
        tick(82_000)
        assertTrue(timeline.active.none { it.comment.text.endsWith("来袭") })
        assertTrue(timeline.active.single().comment.timeMs >= 81_700)
        timeline.resetPosition()
        tick(104_000)
        assertFalse(timeline.active.any { it.comment.text.endsWith("来袭") })
    }

    @Test fun changingDensityOnASaturatedFeedThinsTheCurrentFrameAndFutureAdmissions() {
        val timeline = DanmakuTimeline((0..4_000).map { DanmakuComment(it * 10L, "密集$it") })
        fun tick(ms: Long, density: Float) {
            timeline.update(ms, IntSize(960, 432), 18f, 32f, .6f, 1f, density) { 98f }
        }
        for (time in 0L..15_000L step 20) tick(time, 1f)
        val busy = timeline.active.size
        assertTrue(busy > 16)
        for (time in 15_020L..15_400L step 20) tick(time, .15f)
        assertTrue(timeline.active.size < busy / 2)
        val seen = mutableSetOf<String>()
        for (time in 15_420L..35_000L step 20) {
            tick(time, .15f)
            seen += timeline.active.map { it.comment.text }
            assertTrue(timeline.active.size <= 8)
        }
        assertTrue(seen.size in 3..18)
    }

    @Test fun sparseCommentsReuseTheFirstLaneRatherThanFormingADiagonal() {
        val timeline = DanmakuTimeline((0..20).map { DanmakuComment(it * 2000L, "弹幕$it") })
        for (time in 0L..20_000L step 100) {
            timeline.update(time, IntSize(800, 400), 16f, 28f, 1f, 1f, 1f) { 80f }
            assertTrue(timeline.active.all { it.y == 0f })
        }
    }
    @Test fun densityChangesAdmissionCountEvenForSparseSource() {
        val comments = (0..30).map { DanmakuComment(it * 1000L, "弹幕$it") }
        val low = DanmakuTimeline(comments)
        val high = DanmakuTimeline(comments)
        val lowSeen = mutableSetOf<String>()
        val highSeen = mutableSetOf<String>()
        for (time in 0L..30_000L step 100) {
            low.update(time, IntSize(800, 400), 16f, 28f, 1f, 1f, .15f) { 80f }
            high.update(time, IntSize(800, 400), 16f, 28f, 1f, 1f, 1f) { 80f }
            lowSeen += low.active.map { it.comment.text }
            highSeen += high.active.map { it.comment.text }
        }
        assertTrue(lowSeen.size < highSeen.size / 2)
        assertEquals(31, highSeen.size)
    }
    @Test fun speedChangesTravelDurationAndFixedCommentsRespectArea() {
        val comments = listOf(DanmakuComment(0, "滚动"), DanmakuComment(200, "顶部", mode = 1), DanmakuComment(400, "底部", mode = 2))
        val timeline = DanmakuTimeline(comments)
        fun advance(time: Long, speed: Float) = timeline.update(time, IntSize(800, 400), 16f, 25f, .5f, speed, 1f) { 80f }
        advance(0, 1f)
        val item = timeline.active.first()
        advance(100, 1f)
        val firstDistance = 800 - item.x
        val before = item.x
        advance(200, 1.5f)
        assertSame(item, timeline.active.first())
        assertEquals(firstDistance * 1.5f, before - item.x, .01f)
        advance(400, 1.5f)
        assertEquals(3, timeline.active.size)
        assertTrue(timeline.active.all { it.y < 200 })
    }
    @Test fun continuousSourceHasNoBatchGapsAcrossRepeatedSettingsChanges() {
        val comments = (0..1000).map { DanmakuComment(it * 100L, "弹幕$it") }
        val timeline = DanmakuTimeline(comments)
        val admitted = mutableSetOf<String>()
        var lastNew = 0L
        for (time in 0L..60_000L step 16) {
            val speed = if ((time / 2_000) % 2 == 0L) .7f else 1.5f
            val font = if ((time / 3_000) % 2 == 0L) 16f else 22f
            timeline.update(time, IntSize(800, 400), font, font * 1.8f, 1f, speed, .35f) { 120f }
            if (timeline.active.any { admitted.add(it.comment.text) }) lastNew = time
            assertTrue("有持续弹幕时不应长时间停止入场：$time", time - lastNew < 1_000)
            assertTrue(timeline.active.isNotEmpty())
        }
    }
    @Test fun idleFramesDoNotRemeasureOrScanWholeCommentList() {
        val timeline = DanmakuTimeline((0..19_999).map { DanmakuComment(it * 1000L, "弹幕$it") })
        var measured = 0
        for (time in 0L..960L step 16) timeline.update(time, IntSize(800, 400), 16f, 28f, 1f, 1f, .35f) { measured++; 80f }
        assertEquals(1, measured)
    }
    @Test fun probeSortingKeepsSelectionIndependentAndDisplaysPlainTiming() {
        val slow = PlayLine("slow", "原播放线路", emptyList())
        val fast = PlayLine("fast", "快速", emptyList())
        val unknown = PlayLine("unknown", "未测", emptyList())
        val failed = PlayLine("failed", "失败", emptyList())
        val original = listOf(slow, failed, unknown, fast)
        val probes = mapOf("slow" to ProbedLine("slow", 400), "fast" to ProbedLine("fast", 20), "failed" to ProbedLine("failed", error = "超时"))
        assertEquals(listOf("fast", "slow", "unknown", "failed"), sortedPlaybackLines(original, probes).map { it.id })
        assertEquals("slow", original.first().id)
        assertEquals("20ms", probeDisplay(probes["fast"], true))
        assertEquals("20ms", probeDisplay(probes["fast"], false))
    }
}
