package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class MetadataTextPresentation(
    val label: String,
    val matchRanges: List<IntRange>,
)

internal enum class MetadataQualityEvidence {
    Catalog,
    CatalogWithoutDefaultStandard,
    Unavailable,
}

internal enum class MetadataVipStatus {
    Unknown,
    Free,
    Required,
}

/**
 * Catalog/presentation truth only. None of these fields are runtime rendition or physical-source
 * authority and this projection never grants playback/download access.
 */
internal data class SongMetadataPresentation(
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationLabel: String,
    val highestKnownQuality: AudioQuality,
    val vipStatus: MetadataVipStatus,
    val vipLabel: String?,
    val identityKey: String?,
) {
    val isRuntimeOrPhysicalQuality: Boolean = false
    val createsPlaybackOrDownloadAuthority: Boolean = false
}

/**
 * Comparison key for asynchronous presentation evidence. It is deliberately not a second session
 * system: callers must derive these values from the existing backend/account/generation owners.
 */
internal data class MetadataPublicationScope(
    val backend: KugouBackend,
    val identityKey: String,
    val accountKey: String? = null,
    val generationKey: String? = null,
)

internal fun metadataTitleLabel(raw: String?): String =
    raw?.trim()?.takeIf(String::isNotEmpty) ?: "未知歌曲"

internal fun metadataArtistLabel(raw: String?): String =
    raw?.trim()?.takeIf(String::isNotEmpty) ?: "未知歌手"

internal fun metadataAlbumLabel(raw: String?): String? =
    raw?.trim()?.takeIf(String::isNotEmpty)

internal fun metadataArtworkModel(raw: String?): String? {
    val candidate = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return candidate.takeIf {
        it.toHttpUrlOrNull() != null ||
            com.wenking.samoyedmusic.feature.localmusic.artwork.localArtworkKey(it) != null
    }
}

internal fun metadataArtworkIdentity(
    stableIdentity: String,
    artworkUrl: String?,
): String = "${stableIdentity}|${metadataArtworkModel(artworkUrl).orEmpty()}"

internal fun metadataVipBadgeLabel(access: PlaybackAccess): String? =
    if (access is PlaybackAccess.VipRequired) "VIP" else null

internal fun metadataVipStatus(access: PlaybackAccess): MetadataVipStatus = when (access) {
    PlaybackAccess.Free -> MetadataVipStatus.Free
    is PlaybackAccess.VipRequired -> MetadataVipStatus.Required
    PlaybackAccess.Unresolved,
    is PlaybackAccess.Unavailable,
    -> MetadataVipStatus.Unknown
}

internal fun metadataDurationLabel(durationMs: Long?): String {
    val millis = durationMs?.takeIf { it > 0L } ?: return "--:--"
    val totalSeconds = millis / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return minutes.toString() + ":" + seconds.toString().padStart(2, '0')
}

internal fun metadataCatalogQualityLabel(quality: AudioQuality): String? = when (quality) {
    AudioQuality.Standard -> "标准"
    AudioQuality.HighQuality -> "HQ"
    AudioQuality.SuperQuality -> "SQ"
    AudioQuality.HiRes -> "Hi-Res"
    AudioQuality.Unknown -> null
}

internal fun songMetadataPresentation(
    song: Song,
    qualityEvidence: MetadataQualityEvidence = MetadataQualityEvidence.Catalog,
): SongMetadataPresentation {
    val highestKnownQuality = when (qualityEvidence) {
        MetadataQualityEvidence.Catalog -> song.quality
        MetadataQualityEvidence.CatalogWithoutDefaultStandard ->
            if (song.quality == AudioQuality.Standard) AudioQuality.Unknown else song.quality
        MetadataQualityEvidence.Unavailable -> AudioQuality.Unknown
    }
    return SongMetadataPresentation(
        title = metadataTitleLabel(song.title),
        artist = metadataArtistLabel(song.artist),
        album = metadataAlbumLabel(song.album),
        artworkUrl = metadataArtworkModel(song.artworkUrl),
        durationLabel = metadataDurationLabel(song.durationMs),
        highestKnownQuality = highestKnownQuality,
        vipStatus = metadataVipStatus(song.playbackAccess),
        vipLabel = metadataVipBadgeLabel(song.playbackAccess),
        identityKey = metadataProviderIdentityKey(song),
    )
}

internal fun metadataProviderIdentityKey(song: Song): String? =
    song.providerAlbumAudioId?.trim()?.takeIf(String::isNotEmpty)?.let { "album-audio:" + it }
        ?: song.providerAudioId?.trim()?.takeIf(String::isNotEmpty)?.let { "audio:" + it }
        ?: RemoteCatalogRef.parseCanonicalId(song.id)?.canonicalId()?.let { "canonical:" + it }

internal fun metadataEvidenceCanPublish(
    current: MetadataPublicationScope,
    evidence: MetadataPublicationScope,
): Boolean =
    current.backend == evidence.backend &&
        current.identityKey == evidence.identityKey &&
        current.accountKey == evidence.accountKey &&
        current.generationKey == evidence.generationKey

internal fun metadataTitlePresentation(
    raw: String?,
    matchRanges: List<IntRange> = emptyList(),
): MetadataTextPresentation =
    metadataTextPresentation(raw, "未知歌曲", matchRanges)

internal fun metadataArtistPresentation(
    raw: String?,
    matchRanges: List<IntRange> = emptyList(),
): MetadataTextPresentation =
    metadataTextPresentation(raw, "未知歌手", matchRanges)

private fun metadataTextPresentation(
    raw: String?,
    fallback: String,
    matchRanges: List<IntRange>,
): MetadataTextPresentation {
    val source = raw.orEmpty()
    val label = source.trim().takeIf(String::isNotEmpty)
        ?: return MetadataTextPresentation(fallback, emptyList())
    val leadingTrim = source.indexOf(label).coerceAtLeast(0)
    val sourceStart = leadingTrim
    val sourceEnd = leadingTrim + label.lastIndex
    val rebased = matchRanges.mapNotNull { range ->
        val start = maxOf(range.first, sourceStart)
        val end = minOf(range.last, sourceEnd)
        if (start > end) null else (start - leadingTrim)..(end - leadingTrim)
    }
    return MetadataTextPresentation(label, rebased)
}
