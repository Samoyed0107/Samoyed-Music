package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video

data class SearchVideoResult(
    val video: Video,
    val relatedSongRef: RemoteCatalogRef? = null,
    /** Raw Search Pic provider evidence only; never production display authority or Video identity. */
    val artworkToken: String? = null,
    /** Relation-authorized, normalized artwork for Search presentation only; never Video identity. */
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
