package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Immutable

@Immutable
data class RecentSearch(
    val id: String,
    val text: String,
)

@Immutable
data class SearchSuggestion(
    val id: String,
    val text: String,
)
