package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Immutable
import com.wenking.samoyedmusic.core.model.PlaylistSummary

@Immutable
data class SearchPlaylistResult(
    val playlist: PlaylistSummary,
    val creator: String?,
    val playCount: Long?,
    val artworkIdentity: String? = null,
    val artworkUrl: String? = null,
    val creatorId: String? = null,
    val qualifiedLiteSelection: com.wenking.samoyedmusic.feature.playlist.LitePlaylistSearchSnapshot? = null,
    val detailActionEnabled: Boolean = true,
    /** Original cloudlist global collection ID from a qualified provider Search row; not specialid. */
    val sourceGlobalId: String? = null,
)

@Immutable
data class SearchPlaylistResults(
    val totalCount: Int,
    val playlists: List<SearchPlaylistResult>,
) {
    init {
        require(totalCount >= playlists.size)
        require(playlists.distinctBy { it.playlist.id }.size == playlists.size)
    }

    companion object {
        val Empty = SearchPlaylistResults(totalCount = 0, playlists = emptyList())
    }
}
