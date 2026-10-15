package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.feature.localmusic.LocalAudioAssetCapability
import com.wenking.samoyedmusic.feature.localmusic.LocalBackingFileAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.LocalLibraryMembership
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.mediaStoreAudioContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey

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
        artworkUrl = presentation.artworkUrl,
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
    )
}
