package com.wenking.samoyedmusic.feature.search

enum class SearchResultCategory(
    val label: String,
) {
    Songs(label = "歌曲"),
    Videos(label = "视频"),
    Albums(label = "专辑"),
    Playlists(label = "歌单"),
}

internal val visibleSearchResultCategories = listOf(
    SearchResultCategory.Songs,
    SearchResultCategory.Videos,
    SearchResultCategory.Albums,
    SearchResultCategory.Playlists,
)

internal val enabledSearchResultCategories = setOf(
    SearchResultCategory.Songs,
    SearchResultCategory.Videos,
    SearchResultCategory.Albums,
    SearchResultCategory.Playlists,
)
