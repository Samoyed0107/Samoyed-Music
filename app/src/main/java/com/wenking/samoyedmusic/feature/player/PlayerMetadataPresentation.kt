package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.MetadataVipStatus
import com.wenking.samoyedmusic.feature.metadata.metadataAlbumLabel
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataCatalogQualityLabel
import com.wenking.samoyedmusic.feature.metadata.metadataDurationLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.metadata.metadataVipBadgeLabel
import com.wenking.samoyedmusic.feature.metadata.metadataVipStatus
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState

/**
 * Player display truth only. Highest Known is metadata/catalog evidence; runtimeResolvedQuality is
 * emitted only when the current queue occurrence owns resolved remote-source authority.
 *
 * Requested quality is intentionally absent: the current Player presentation boundary has no
 * stable requested-quality state owner, so a request must not be guessed from metadata or runtime.
 */
internal data class PlayerMetadataPresentation(
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationLabel: String,
    val highestKnownQuality: AudioQuality,
    val runtimeResolvedQuality: AudioQuality?,
    val vipStatus: MetadataVipStatus,
    val vipLabel: String?,
) {
    val createsPlaybackOrDownloadAuthority: Boolean = false
}

internal fun playerMetadataPresentation(state: PlayerUiState): PlayerMetadataPresentation? {
    val playback = state.currentPresentation ?: return null
    val canonical = state.currentSong?.let { song ->
        songMetadataPresentation(song, MetadataQualityEvidence.CatalogWithoutDefaultStandard)
    }
    val runtimeResolved = state.qualityInfo
        ?.currentQuality
        ?.takeIf {
            state.hasCurrentResolvedRemoteSourceAuthority &&
                it in AudioQuality.providerRequestable
        }
    val durationMs = state.durationMs.takeIf { it > 0L }
        ?: playback.durationMs?.takeIf { it > 0L }
    return PlayerMetadataPresentation(
        title = metadataTitleLabel(playback.title),
        artist = metadataArtistLabel(playback.artist),
        album = metadataAlbumLabel(playback.album),
        artworkUrl = metadataArtworkModel(playback.artworkUrl),
        durationLabel = metadataDurationLabel(durationMs),
        highestKnownQuality = canonical?.highestKnownQuality ?: AudioQuality.Unknown,
        runtimeResolvedQuality = runtimeResolved,
        vipStatus = metadataVipStatus(playback.playbackAccess),
        vipLabel = metadataVipBadgeLabel(playback.playbackAccess),
    )
}

internal fun playerHighestKnownQualityBadgeLabel(quality: AudioQuality): String? =
    metadataCatalogQualityLabel(quality)?.let { "最高 $it" }

internal fun playerRuntimeResolvedQualityBadgeLabel(quality: AudioQuality?): String? =
    quality?.let(::metadataCatalogQualityLabel)?.let { "当前 $it" }
