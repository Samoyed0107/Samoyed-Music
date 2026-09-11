package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.VideoEntity

/** API-ready Artist Detail boundary; introduction remains absent until a data source provides it. */
data class ArtistDetail(
    val id: String,
    val name: String,
    val followerLabel: String?,
    val descriptor: String?,
    val songs: List<Song>,
    val albums: List<ArtistAlbumSummary>,
    val videos: List<VideoEntity>,
    val introduction: String?,
    val artworkIdentity: String? = null,
    val artworkUrl: String? = null,
    val followerCount: Long? = null,
    val sourceSongCount: Int? = null,
    val sourceAlbumCount: Int? = null,
    val sourceMvCount: Int? = null,
    val videosDeferred: Boolean = false,
    val introductionDisclosure: String? = null,
)

data class ArtistAlbumSummary(
    val id: String,
    val title: String,
    val year: String?,
    val artistName: String? = null,
    val artworkUrl: String? = null,
    val artistRefs: List<com.wenking.samoyedmusic.core.model.ArtistRef> = emptyList(),
    val description: String? = null,
)
