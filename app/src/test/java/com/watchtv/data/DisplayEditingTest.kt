package com.watchtv.data

import com.watchtv.ui.deleteSearchText
import com.watchtv.ui.insertSearchText
import com.watchtv.ui.searchEditor
import com.watchtv.ui.SearchInputState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.TextRange
import org.junit.Assert.*
import org.junit.Test

class DisplayEditingTest {
    @Test fun sharedSearchSubmissionRejectsBlankAndResetsFilterForSourceChanges() {
        val requests = mutableListOf<Pair<String, String>>()
        val search = SearchInputState(TextFieldState(), mutableStateOf(""), mutableStateOf("")) { term, source -> requests += term to source }
        search.submit("  ")
        assertTrue(requests.isEmpty())
        search.submit(" 测试 ")
        assertEquals("测试", search.query)
        assertTrue(search.hasResults)
        assertFalse(search.isReady("旧关键词"))
        assertTrue(search.isReady("测试"))
        search.category = "电影"
        val movies = listOf(Movie("1", "电影", category = "电影"), Movie("2", "剧集", category = "电视剧"))
        assertEquals(listOf(movies.first()), search.filter(movies))
        search.submit(source = "backup")
        assertEquals("", search.category)
        assertEquals(listOf("测试" to "", "测试" to "backup"), requests)
        assertEquals(movies, search.filter(movies))
    }
    @Test fun sharedSearchCursorMovementPreservesResultsButTextEditsInvalidateThem() {
        val search = SearchInputState(TextFieldState("ABC"), mutableStateOf("ABC"), mutableStateOf("电影")) { _, _ -> }
        search.edit(search.editor.copy(selection = TextRange(1)))
        assertTrue(search.isReady("ABC"))
        assertEquals("电影", search.category)
        search.edit(insertSearchText(search.editor, "X"))
        assertFalse(search.hasResults)
        assertEquals("", search.category)
        assertEquals("AXBC", search.query)
    }
    @Test fun updateLabelsDescribeAvailabilityAndLeaveActualEpisodeNamesUnchanged() {
        assertEquals("更新至12集", episodeUpdateLabel("第12集"))
        assertEquals("更新至3集", episodeUpdateLabel("EP03"))
        assertEquals("更新至12集", episodeUpdateLabel("12集"))
        for (label in listOf("全12集", "12集全", "更新至第12集", "已完结", "1080P", "第12集预告", "20261128期")) assertEquals(label, episodeUpdateLabel(label))
        val info = PlayInfo(Movie("1", "测试", remarks = "第12集"), listOf(PlayLine("a", "主站", listOf(Episode("第1集", "file:///one")))), "a", 0, "file:///one")
        assertEquals("更新至12集", info.movie.updateLabel)
        assertEquals("第1集", info.lines[0].episodes[0].name)
    }
    @Test fun deletionUsesCursorOrSelectionAndDoesNotSplitUnicodeCharacters() {
        assertEquals(searchEditor("ACD").copy(selection = TextRange(1)), deleteSearchText(searchEditor("ABCD").copy(selection = TextRange(2))))
        assertEquals(searchEditor("AD").copy(selection = TextRange(1)), deleteSearchText(searchEditor("ABCD").copy(selection = TextRange(3, 1))))
        assertEquals(searchEditor("AB").copy(selection = TextRange(1)), deleteSearchText(searchEditor("A😀B").copy(selection = TextRange(3))))
        assertEquals(TextRange(0), deleteSearchText(searchEditor("ABC").copy(selection = TextRange(0))).selection)
        assertEquals("ABC", deleteSearchText(searchEditor("ABC").copy(selection = TextRange(0))).text)
        assertEquals("AXD", insertSearchText(searchEditor("ABCD").copy(selection = TextRange(1, 3)), "X").text)
    }
    @Test fun liveFailureMessagesStayShortAndDoNotBecomeProgrammeText() {
        assertEquals("线路不可用", liveStatusLabel(false, false, "当前设备不支持音频"))
        assertEquals("全部线路不可用", liveStatusLabel(false, false, "所有线路均已尝试"))
        assertEquals("正在换线", liveStatusLabel(true, true, null, "网络失败，已自动切换至线路2"))
        assertEquals("正在直播", liveStatusLabel(true, false, null, "上次错误"))
    }
}
