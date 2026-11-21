package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult

internal fun interface SearchArtistRepository {
    suspend fun searchArtists(query: String, page: Int): RemoteDataResult<SearchArtistResults>
}

internal data class SearchArtistResult(
    val artist: ArtistRef,
    val artworkUrl: String? = null,
    val followerCount: Long? = null,
)

internal data class SearchArtistResults(
    val artists: List<SearchArtistResult>,
    val totalCount: Int,
    val page: Int,
    val pageSize: Int,
    val rawRowCount: Int,
    val from: Int = (page - 1) * pageSize,
    val size: Int = rawRowCount,
)
