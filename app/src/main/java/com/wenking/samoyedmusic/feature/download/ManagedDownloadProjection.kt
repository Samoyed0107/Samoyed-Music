package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.feature.localmusic.LocalAudioAssetCapability
import com.wenking.samoyedmusic.feature.localmusic.LocalBackingFileAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.LocalLibraryMembership
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.mediaStoreAudioContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey

/** Only exact canonical Standard completions with reconciled Available assets compete. */
fun preferredAvailableStandardCompletedForSong(
    sourceKey: String,
    completions: Collection<CompletedDownload>,
): CompletedDownload? = completions.asSequence()
    .filter { it.requestIdentity.backendProvenance == KugouBackendProvenance.Known(KugouBackend.STANDARD) }
    .filter { it.requestIdentity.songRef != null && it.requestIdentity.sourceKey == sourceKey }
    .filter { it.availability == ManagedDownloadAvailability.Available }
    .maxWithOrNull(compareBy<CompletedDownload>(
        { AudioQuality.providerRequestable.indexOf(it.resolvedQuality) },
        { it.completedAtEpochMillis },
        { it.managedDownloadId },
    ))

fun completedDownloadLocalMembership(completed: CompletedDownload): LocalLibraryMembership.ManagedDownload? =
    completed.takeIf(CompletedDownload::contributesManagedLocalMembership)
        ?.let { LocalLibraryMembership.ManagedDownload(it.managedDownloadId) }

fun completedDownloadLocalTrack(
    completed: CompletedDownload,
    contentLocation: (MediaStoreAssetKey) -> String = ::mediaStoreAudioContentUri,
): DownloadedKugouTrack? {
    if (completed.availability == ManagedDownloadAvailability.Missing) return null
    val presentation = completed.presentation
    val canRead = completed.availability == ManagedDownloadAvailability.Available
    val song = Song(
        id = completed.requestIdentity.sourceKey,
        hash = completed.requestIdentity.providerContentKey,
        title = presentation.title,
        artist = presentation.artist,
        album = presentation.album,
        artworkUrl = com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel(presentation.artworkUrl)
            ?: if (canRead) com.wenking.samoyedmusic.feature.localmusic.artwork.localEmbeddedArtworkUri(
                completed.mediaStoreAssetKey, completed.completedAtEpochMillis,
            ) else null,
        durationMs = presentation.durationMs,
        quality = completed.resolvedQuality,
        playbackAccess = PlaybackAccess.Free,
        artistRef = null,
    )
    return DownloadedKugouTrack(
        id = "managed-download:${completed.managedDownloadId}",
        song = song,
        artworkStyle = LocalArtworkStyle.Missing,
        downloadedQualityLabel = completed.resolvedQuality.name,
        format = completed.extension.uppercase(),
        fileSizeLabel = null,
        downloadedTimeLabel = null,
        localLocation = contentLocation(completed.mediaStoreAssetKey),
        audioAssetCapability = LocalAudioAssetCapability(
            backingFileAvailability = if (canRead) {
                LocalBackingFileAvailability.Available
            } else {
                LocalBackingFileAvailability.Unavailable
            },
            sizeBytes = completed.byteSize,
        ),
        managedDownloadId = completed.managedDownloadId,
        mediaStoreAssetKey = completed.mediaStoreAssetKey,
        isPlayable = canRead,
        canonicalBaseContentKey = completed.requestIdentity.canonicalBaseContentKey,
    )
}
