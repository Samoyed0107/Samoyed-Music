package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video

data class SearchVideoResult(
    val video: Video,
    val relatedSongRef: RemoteCatalogRef? = null,
    /** Raw Pic retained as evidence. Only a complete validated URL is displayable. */
    val artworkToken: String? = null,
    /** Optional normalized relation, exact-ID detail or full Search Pic; never Video identity. */
    val relationArtworkUrl: String? = null,
    /** Search MvHash is retained only as provider evidence; rendition hashes come from relation data. */
    val searchMvHash: String? = null,
)

data class SearchVideoResults(
    val totalCount: Int,
    val videos: List<SearchVideoResult>,
) {
    init {
        require(totalCount >= 0)
        require(totalCount >= videos.size)
        require(videos.distinctBy { it.video.id }.size == videos.size)
    }

    companion object {
        val Empty = SearchVideoResults(totalCount = 0, videos = emptyList())
    }
}
