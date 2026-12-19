package com.watchtv.data

import com.watchtv.ui.episodeLabel
import com.watchtv.ui.timeLabel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StudioMetadataTest {
    @Test fun validDescriptorScoreWinsButInvalidDescriptorFallsBackToRoot() {
        assertEquals("9.2", EcoParser.movie(JSONObject("""{"id":1,"score":8.8,"descriptor":{"dbScore":"9.2"}}""")).score)
        assertEquals("8.8", EcoParser.movie(JSONObject("""{"id":1,"dbScore":8.8,"descriptor":{"dbScore":"0"}}""")).score)
    }
    @Test fun invalidOrMissingScoreDoesNotBecomeInventedBadge() {
        listOf("", "--", "0", "99", "-1").forEach { score ->
            assertEquals("", EcoParser.movie(JSONObject().put("id", 1).put("score", score)).score)
        }
    }
    @Test fun favoriteRoundTripRetainsSubtitleAndActualScore() {
        val movie = Movie("42", "影片", score = "9.3", subTitle = "正式副标题")
        assertEquals(movie, EcoParser.movie(RecordCodec.encodeMovie(movie)))
    }
    @Test fun episodeCellsNormalizeNumbersWithoutRenamingSpecialEpisodes() {
        assertEquals("20", episodeLabel(0, "第20集"))
        assertEquals("02", episodeLabel(1, "2"))
        assertEquals("正片", episodeLabel(0, "正片"))
        assertEquals("预告·惊蛰初动", episodeLabel(0, "预告·惊蛰初动"))
        assertEquals("01", episodeLabel(0, ""))
    }
    @Test fun playerTimeHandlesUnknownNegativeAndLongDurations() {
        assertEquals("00:00", timeLabel(-1))
        assertEquals("12:45", timeLabel(765_000))
        assertEquals("1:12:00", timeLabel(4_320_000))
    }
    @Test fun switchingLineKeepsLivePositionEvenNearEndButChangingEpisodeUsesHistory() {
        val record = WatchRecord(Movie("1", "测试"), "old", 0, 99_000, 100_000)
        assertEquals(99_000L, PlaybackPolicy.selectionPosition(0, 0, 99_000, record))
        assertEquals(0L, PlaybackPolicy.selectionPosition(0, 1, 99_000, record))
        assertEquals(0L, PlaybackPolicy.gestureSeek(5_000, 30_000, -1f))
        assertEquals(30_000L, PlaybackPolicy.gestureSeek(5_000, 30_000, 1f))
        assertEquals(720_000L, PlaybackPolicy.gestureSeek(0, 3_600_000, 1f))
    }
    @Test fun danmakuParserSkipsInvalidRowsAndNormalizesActualProtocol() {
        val values = EcoParser.danmaku(org.json.JSONArray("""[
            {"time":"2.5","text":"有效","color":16711680,"mode":5,"border":true},
            {"time":1,"text":"较早","color":"#00ff00","mode":4},
            {"time":-1,"text":"错误"},{"time":"NaN","text":"错误"},{"time":3,"text":""}
        ]"""))
        assertEquals(2, values.size)
        assertEquals(1_000L, values[0].timeMs)
        assertEquals(2, values[0].mode)
        assertEquals(0xFF00FF00, values[0].color)
        assertEquals(1, values[1].mode)
        assertTrue(values[1].highlighted)
    }
    @Test fun danmakuPlanningUsesSeparateRowsAndAvoidsFixedMovingOverlap() {
        val comments = listOf(DanmakuComment(0, "一"), DanmakuComment(100, "二"), DanmakuComment(500, "固定", mode = 1))
        val timeline = com.watchtv.ui.DanmakuTimeline(comments)
        for (time in listOf(0L, 100L, 500L)) timeline.update(time, androidx.compose.ui.unit.IntSize(200, 60), 12f, 20f, 1f, 1f, 1f) { 80f }
        assertEquals(3, timeline.active.size)
        assertEquals(3, timeline.active.map { it.y }.distinct().size)
    }
    @Test fun resultCountUsesBackendTotalRatherThanFakeFixedNumbers() {
        assertEquals(120, EcoParser.page(JSONObject("""{"list":[],"page":{"current":1,"pageCount":5,"total":"120"}}""")).total)
    }
}
