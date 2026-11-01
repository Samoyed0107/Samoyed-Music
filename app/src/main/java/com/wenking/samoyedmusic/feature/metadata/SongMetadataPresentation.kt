package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun metadataTitleLabel(raw: String?): String =
    raw?.trim()?.takeIf(String::isNotEmpty) ?: "未知歌曲"

internal fun metadataArtistLabel(raw: String?): String =
    raw?.trim()?.takeIf(String::isNotEmpty) ?: "未知歌手"

internal fun metadataAlbumLabel(raw: String?): String? =
    raw?.trim()?.takeIf(String::isNotEmpty)

internal fun metadataArtworkModel(raw: String?): String? {
    val candidate = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return candidate.takeIf { candidate.toHttpUrlOrNull() != null }
}

internal fun metadataArtworkIdentity(
    stableIdentity: String,
    artworkUrl: String?,
): String = "${stableIdentity}|${metadataArtworkModel(artworkUrl).orEmpty()}"

internal fun metadataVipBadgeLabel(access: PlaybackAccess): String? =
    if (access is PlaybackAccess.VipRequired) "VIP" else null
