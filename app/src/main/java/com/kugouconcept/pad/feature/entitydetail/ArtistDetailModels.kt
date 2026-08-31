package com.kugouconcept.pad.feature.entitydetail

import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.core.model.VideoEntity

/** API-ready Artist Detail boundary; introduction remains absent until a data source provides it. */
data class ArtistDetail(
    val id: String,
    val name: String,
    val followerLabel: String?,
    val descriptor: String,
    val songs: List<Song>,
    val albums: List<ArtistAlbumSummary>,
    val videos: List<VideoEntity>,
    val introduction: String?,
    val artworkIdentity: String? = null,
    val introductionDisclosure: String? = null,
)

data class ArtistAlbumSummary(
    val id: String,
    val title: String,
    val year: String,
)
