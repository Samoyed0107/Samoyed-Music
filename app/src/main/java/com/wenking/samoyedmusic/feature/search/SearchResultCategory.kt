package com.wenking.samoyedmusic.feature.search

enum class SearchResultCategory(
    val label: String,
) {
    Songs(label = "歌曲"),
    Videos(label = "视频"),
    Albums(label = "专辑"),
    Playlists(label = "歌单"),
    Artists(label = "歌手"),
}

internal val visibleSearchResultCategories = listOf(
    SearchResultCategory.Songs,
    SearchResultCategory.Videos,
    SearchResultCategory.Albums,
    SearchResultCategory.Playlists,
    SearchResultCategory.Artists,
)

internal val enabledSearchResultCategories = setOf(
    SearchResultCategory.Songs,
    SearchResultCategory.Videos,
    SearchResultCategory.Albums,
    SearchResultCategory.Playlists,
    SearchResultCategory.Artists,
)
