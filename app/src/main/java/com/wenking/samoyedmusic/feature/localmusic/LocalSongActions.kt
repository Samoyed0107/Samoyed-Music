package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.SongMediaOrigin
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemoval
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemovalKind
import com.wenking.samoyedmusic.feature.songaction.localSongInformation
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey

/** Structured, single-item removal truth captured when a production action is opened. */
internal data class LocalRemovalRequest(
    val track: LocalExternalTrack,
    val key: MediaStoreAssetKey,
) {
    init {
        require(track.membershipAuthoritative)
        require(track.mediaStoreAssetKey == key)
    }
}

internal fun Stage1ExternalLocalLibraryState.findAuthoritativeRemovalRequest(
    songId: String,
): LocalRemovalRequest? {
    val track = findAuthoritativeExternalTrack(songId) ?: return null
    val key = track.mediaStoreAssetKey ?: return null
    return LocalRemovalRequest(track = track, key = key)
}

/**
 * Adds the production single-item action only for current authoritative membership.
 * The captured key is revalidated immediately before coordinator admission.
 */
internal fun SongActionRequest.withAuthoritativeLocalRemoval(
    externalLibrary: Stage1ExternalLocalLibraryState,
    removalInProgress: () -> Boolean = { false },
    onRemoveImportedExternal: (MediaStoreAssetKey) -> Boolean,
): SongActionRequest {
    if (context !in setOf(
            SongActionContext.LocalLibrary,
            SongActionContext.LocalArtist,
            SongActionContext.LocalAlbum,
        )
    ) {
        return this
    }
    if (removalInProgress()) return copy(sourceRemoval = null)
    val removalRequest = externalLibrary.findAuthoritativeRemovalRequest(song.id)
        ?: return copy(sourceRemoval = null)
    return copy(
        sourceRemoval = SongSourceRemoval(
            kind = SongSourceRemovalKind.LocalLibrary,
            onConfirmed = removal@{
                if (removalInProgress()) return@removal
                val current = externalLibrary.findAuthoritativeRemovalRequest(removalRequest.track.id)
                if (current?.key == removalRequest.key) {
                    onRemoveImportedExternal(current.key)
                }
            },
            canRequestConfirmation = { !removalInProgress() },
        ),
    )
}

fun localTrackSongActionRequest(
    track: LocalDownloadTrack,
    context: SongActionContext,
    anchor: SongOverflowAnchor? = null,
    onRemoveLocalConfirmed: (() -> Unit)? = null,
): SongActionRequest {
    require(onRemoveLocalConfirmed == null) {
        "ImportedExternal removal must be enriched through withAuthoritativeLocalRemoval"
    }
    val playbackSong = track.asPlaybackSong()
    return when (track) {
        is LocalExternalTrack -> SongActionRequest(
            song = playbackSong,
            context = context,
            capabilities = SongActionCapabilities(
                canPlayNext = track.isPlaybackEligible(),
                favoriteSong = track.kugouSongMapping,
                playlistSong = track.kugouSongMapping,
                canAddToPlaylist = track.kugouSongMapping != null,
                downloadState = SongDownloadState.Unsupported,
                canShare = true,
            ),
            information = localSongInformation(
                song = playbackSong,
                origin = SongMediaOrigin.LocalFile,
                album = track.album,
                format = track.format,
                fileSize = track.fileSizeLabel,
                addedOrDownloaded = track.addedTimeLabel,
                localPath = track.localLocation,
            ),
            anchor = anchor,
            playbackEntry = track.takeIf(LocalDownloadTrack::isPlaybackEligible)?.asPlaybackQueueEntry(),
        )

        is DownloadedKugouTrack -> SongActionRequest(
            song = playbackSong,
            context = SongActionContext.DownloadCollection,
            capabilities = SongActionCapabilities(
                favoriteSong = track.song,
                playlistSong = track.song,
                canAddToPlaylist = true,
                canDownload = true,
                canShare = true,
            ),
            information = localSongInformation(
                song = playbackSong,
                origin = SongMediaOrigin.ManagedDownload,
                album = track.album,
                format = track.format,
                fileSize = track.fileSizeLabel,
                addedOrDownloaded = track.downloadedTimeLabel,
                localPath = track.localLocation,
            ),
            anchor = anchor,
            managedDownloadId = track.managedDownloadId,
            selectedLocalLocation = track.localLocation,
            playbackEntry = track.takeIf(LocalDownloadTrack::isPlaybackEligible)?.asPlaybackQueueEntry(),
        )
    }
}

fun requestLocalTrackSongActions(
    track: LocalDownloadTrack,
    context: SongActionContext,
    anchor: SongOverflowAnchor? = null,
    onRemoveLocalConfirmed: (() -> Unit)? = null,
    onSongActionRequest: (SongActionRequest) -> Unit,
) {
    onSongActionRequest(
        localTrackSongActionRequest(
            track = track,
            context = context,
            anchor = anchor,
            onRemoveLocalConfirmed = onRemoveLocalConfirmed,
        ),
    )
}
