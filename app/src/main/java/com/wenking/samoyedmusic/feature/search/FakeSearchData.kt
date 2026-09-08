package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Immutable
import com.wenking.samoyedmusic.core.model.ArtistRef

@Immutable
data class RecentSearch(
    val id: String,
    val text: String,
)

@Immutable
data class SearchSuggestion(
    val id: String,
    val text: String,
    val artistRef: ArtistRef? = null,
)

object FakeSearchData {
    val recentSearches = listOf(
        RecentSearch(id = "recent-01", text = "where i stand"),
        RecentSearch(id = "recent-02", text = "日落前告别"),
        RecentSearch(id = "recent-03", text = "陈奕迅"),
        RecentSearch(id = "recent-04", text = "Take Me Hand"),
        RecentSearch(id = "recent-05", text = "secret base ～君がくれたもの～"),
        RecentSearch(id = "recent-06", text = "unravel"),
        RecentSearch(id = "recent-07", text = "回忆观影券"),
        RecentSearch(id = "recent-08", text = "夜空中最亮的星"),
        RecentSearch(id = "recent-09", text = "周杰伦"),
        RecentSearch(id = "recent-10", text = "成都"),
    )

    val suggestions = listOf(
        SearchSuggestion(id = "suggestion-you-01", text = "你"),
        SearchSuggestion(id = "suggestion-you-02", text = "你有没有真的爱过我"),
        SearchSuggestion(id = "suggestion-you-03", text = "你存在我深深的脑海里"),
        SearchSuggestion(id = "suggestion-you-04", text = "你瞒我瞒"),
        SearchSuggestion(id = "suggestion-you-05", text = "你想要的"),
        SearchSuggestion(id = "suggestion-you-06", text = "你是真的帅"),
        SearchSuggestion(id = "suggestion-you-07", text = "你总是哭"),
        SearchSuggestion(id = "suggestion-you-08", text = "你这坏坏的扑街仔"),
        SearchSuggestion(id = "suggestion-you-09", text = "你听得到"),
        SearchSuggestion(id = "suggestion-you-10", text = "你从未离去"),
        SearchSuggestion(id = "suggestion-en-01", text = "Where I Stand"),
        SearchSuggestion(id = "suggestion-en-02", text = "Take Me Hand"),
        SearchSuggestion(id = "suggestion-en-03", text = "secret base ～君がくれたもの～"),
        SearchSuggestion(id = "suggestion-en-04", text = "unravel"),
        SearchSuggestion(id = "suggestion-cn-01", text = "日落前告别"),
        SearchSuggestion(id = "suggestion-cn-02", text = "陈奕迅 十年"),
        SearchSuggestion(id = "suggestion-cn-03", text = "回忆观影券"),
        SearchSuggestion(id = "suggestion-cn-04", text = "夜空中最亮的星"),
        SearchSuggestion(id = "suggestion-cn-05", text = "周杰伦 晴天"),
        SearchSuggestion(id = "suggestion-cn-06", text = "成都"),
        SearchSuggestion(
            id = "suggestion-artist-jay-chou",
            text = "周杰伦",
            artistRef = ArtistRef("favorite-artist-jay-chou", "周杰伦"),
        ),
    )

    fun recentSearch(id: String): RecentSearch? = recentSearches.firstOrNull { it.id == id }

    fun suggestionsFor(query: String): List<SearchSuggestion> {
        if (query.isBlank()) return emptyList()
        return suggestions.filter { suggestion ->
            findSearchTextMatch(suggestion.text, query) != null
        }
    }
}
