package com.wenking.samoyedmusic.feature.favorite

import com.wenking.samoyedmusic.core.model.Video

internal data class FavoriteVideoRecord(
    val id: String,
    val title: String,
    val artistDisplayName: String?,
    val durationMs: Long?,
    val artworkIdentity: String?,
)

internal fun FavoriteVideo.toFavoriteVideoRecord(): FavoriteVideoRecord = FavoriteVideoRecord(
    id = id,
    title = title,
    artistDisplayName = artist.takeIf(String::isNotBlank),
    durationMs = durationMs,
    artworkIdentity = artworkIdentity,
)

internal fun Video.toFavoriteVideoRecord(): FavoriteVideoRecord = FavoriteVideoRecord(
    id = id,
    title = title,
    artistDisplayName = artistDisplayNames
        .ifEmpty { artistRefs.map { it.name } }
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" / "),
    durationMs = durationMs,
    artworkIdentity = null,
)
