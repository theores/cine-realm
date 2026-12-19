package com.watchtv.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.watchtv.data.Movie

internal class SearchInputState(
    val textField: TextFieldState,
    private val submittedState: MutableState<String>,
    private val categoryState: MutableState<String>,
    private val onSearch: (String, String) -> Unit
) {
    val editor get() = TextFieldValue(textField.text.toString(), textField.selection)
    var query: String
        get() = textField.text.toString()
        set(value) { edit(searchEditor(value)) }
    val submitted get() = submittedState.value
    var category: String
        get() = categoryState.value
        set(value) { categoryState.value = value }
    val hasResults get() = submitted.isNotBlank() && query.trim() == submitted
    fun isReady(keyword: String) = hasResults && keyword == submitted
    fun edit(value: TextFieldValue) {
        if (query != value.text) { submittedState.value = ""; category = "" }
        textField.edit {
            if (asCharSequence().toString() != value.text) replace(0, length, value.text)
            selection = value.selection
        }
    }
    fun moveCursor(forward: Boolean): Boolean {
        val current = textField.selection
        if (current.collapsed && current.end == (if (forward) textField.text.length else 0)) return false
        textField.edit {
            val range = selection
            val next = if (!range.collapsed) {
                if (forward) range.max else range.min
            } else {
                val boundaries = java.text.BreakIterator.getCharacterInstance()
                boundaries.setText(asCharSequence().toString())
                val boundary = if (forward) boundaries.following(range.end) else boundaries.preceding(range.start)
                if (boundary == java.text.BreakIterator.DONE) range.end else boundary
            }
            selection = TextRange(next)
        }
        return true
    }

    fun preview(onPreview: (String, String) -> Unit) {
        val keyword = query.trim()
        submittedState.value = keyword
        category = ""
        onPreview(keyword, "")
    }

    fun submit(term: String = query, source: String = "") {
        val keyword = term.trim()
        if (keyword.isEmpty()) return
        edit(searchEditor(keyword))
        submittedState.value = keyword
        category = ""
        onSearch(keyword, source)
    }
    fun filter(movies: List<Movie>, classify: (Movie) -> String = { it.category }) =
        movies.filter { category.isEmpty() || classify(it) == category }
}

@Composable
internal fun rememberSearchInput(keyword: String, source: String, onSearch: (String, String) -> Unit, session: Int = 0): SearchInputState {
    val editor = rememberSaveable(session, saver = TextFieldState.Saver) { TextFieldState(keyword) }
    val submitted = rememberSaveable(session) { mutableStateOf(keyword) }
    val category = rememberSaveable(session, keyword, source) { mutableStateOf("") }
    val search = rememberUpdatedState(onSearch)
    LaunchedEffect(editor, submitted, category) {
        snapshotFlow { editor.text.toString() }.collect { text ->
            if (text.trim() != submitted.value && submitted.value.isNotEmpty()) {
                submitted.value = ""
                category.value = ""
            }
        }
    }
    return remember(editor, submitted, category) { SearchInputState(editor, submitted, category) { term, origin -> search.value(term, origin) } }
}

internal fun searchEditor(text: String) = TextFieldValue(text, TextRange(text.length))
internal fun limitSearchEditor(value: TextFieldValue, limit: Int = 64): TextFieldValue {
    if (value.text.length <= limit) return value
    val end = if (limit > 0 && Character.isHighSurrogate(value.text[limit - 1])) limit - 1 else limit
    return TextFieldValue(value.text.take(end), TextRange(value.selection.start.coerceAtMost(end), value.selection.end.coerceAtMost(end)))
}
internal fun insertSearchText(value: TextFieldValue, text: String): TextFieldValue {
    val from = value.selection.min
    val to = value.selection.max
    val available = (64 - value.text.length + to - from).coerceAtLeast(0)
    val inserted = text.take(available)
    return limitSearchEditor(TextFieldValue(value.text.replaceRange(from, to, inserted), TextRange(from + inserted.length)))
}
internal fun deleteSearchText(value: TextFieldValue): TextFieldValue {
    val to = value.selection.max
    val from = if (!value.selection.collapsed) value.selection.min else if (to > 0) Character.offsetByCodePoints(value.text, to, -1) else 0
    return TextFieldValue(value.text.removeRange(from, to), TextRange(from))
}
