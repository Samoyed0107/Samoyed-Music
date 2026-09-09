package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Immutable
import com.wenking.samoyedmusic.core.model.Song

@Immutable
data class SearchSongResult(
    val id: String,
    val song: Song,
    val albumTitle: String?,
    val qualityLabel: String?,
    val artworkIdentity: String,
)

@Immutable
data class SearchSongResults(
    val totalCount: Int,
    val songs: List<SearchSongResult>,
) {
    init {
        require(totalCount >= songs.size)
    }

    companion object {
        val Empty = SearchSongResults(totalCount = 0, songs = emptyList())
    }
}

internal data class SearchPlaybackRequest(
    val queue: List<Song>,
    val startIndex: Int,
)

internal fun searchPlaybackRequest(
    results: List<SearchSongResult>,
    startIndex: Int,
): SearchPlaybackRequest? {
    if (results.isEmpty() || startIndex !in results.indices) return null
    return SearchPlaybackRequest(
        queue = results.map(SearchSongResult::song),
        startIndex = startIndex,
    )
}
