package com.watchtv

import com.watchtv.data.MoviePage

// Keep tab data separate from the transient request, never across accounts.
internal class BrowseSessions {
    private data class Entry(val page: MoviePage, val keyword: String, val source: String,
        val category: String, val filters: Map<String,String>, val pageError: String?)
    private val entries = mutableMapOf<Screen, Entry>()
    fun clear() = entries.clear()
    fun save(s: AppState) {
        if (s.screen != Screen.SEARCH && s.screen != Screen.LIBRARY) return
        if ((s.busy || s.error != null) && s.page.movies.isEmpty()) {
            entries.remove(s.screen)
            return
        }
        entries[s.screen] = Entry(s.page, s.keyword, s.source, s.category, s.filters, s.pageError)
    }
    fun restore(s: AppState, destination: Screen, newTab: Boolean): AppState {
        val library = destination == Screen.LIBRARY
        val reset = library && newTab
        val first = s.categories.firstOrNull()?.id ?: s.category
        // A page belongs to its query. Never show filtered results under default controls.
        val entry = entries[destination]?.takeUnless {
            reset && (it.category != first || it.filters.isNotEmpty() || it.pageError != null)
        }
        val search = destination == Screen.SEARCH
        return s.copy(page = entry?.page ?: MoviePage(), pageError = entry?.pageError,
            category = if (reset) first else if (library) entry?.category ?: s.category else s.category,
            filters = if (library) entry?.filters.orEmpty() else s.filters,
            keyword = if (search) entry?.keyword.orEmpty() else "",
            source = if (search) entry?.source.orEmpty() else "",
            busy = false, error = null)
    }
}
