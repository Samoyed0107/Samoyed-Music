package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import com.wenking.samoyedmusic.playback.AudioPlaybackAlbumContext
import com.wenking.samoyedmusic.playback.AudioPlaybackPlaylistContext
import com.wenking.samoyedmusic.playback.PlaybackEngineSnapshot
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource

/** Runtime-only once-per-occurrence admission fence fed by the authoritative engine snapshot. */
internal class AudioRecentPlaybackRecorder(
    private val repository: PlaybackHistoryRepository,
) {
    private val admittedOccurrences = linkedSetOf<PlaybackQueueEntryId>()

    fun onSnapshot(snapshot: PlaybackEngineSnapshot) {
        val liveOccurrences = snapshot.queueEntries.mapTo(hashSetOf(), PlaybackQueueEntry::occurrenceId)
        admittedOccurrences.retainAll(liveOccurrences)

        val occurrence = snapshot.currentOccurrence ?: return
        if (!snapshot.isPlaying) return
        if (!admittedOccurrences.add(occurrence.occurrenceId)) return

        occurrence.toPlaybackHistoryCommandOrNull()?.let(repository::recordAudio)
    }
}

internal fun PlaybackQueueEntry.toPlaybackHistoryCommandOrNull(): PlaybackHistoryAudioCommand? {
    val song = song ?: return null
    val historySong = when (source) {
        PlaybackQueueSource.RemoteCatalog,
        PlaybackQueueSource.ManagedDownload,
        -> {
            val remoteRef = RemoteCatalogRef.parseCanonicalId(song.id)
                ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Song }
                ?: return null
            val binding = when (source) {
                PlaybackQueueSource.RemoteCatalog -> remoteBinding ?: return null
                PlaybackQueueSource.ManagedDownload -> KugouRemoteBinding(
                    provenance = KugouBackendProvenance.UnknownLegacy,
                    nativeIdentity = KugouNativeIdentity(
                        KugouNativeIdentityRole.MIX_SONG_ID,
                        remoteRef.nativeId,
                    ),
                )
                else -> error("Unreachable remote history source.")
            }
            PlaybackHistorySong(
                key = playbackHistoryQualifiedRemoteKey(binding),
                identityKind = PlaybackHistorySongIdentityKind.REMOTE_CATALOG,
                canonicalSongId = remoteRef.canonicalId(),
                remoteAuthority = PlaybackHistoryRemoteAuthority.from(binding),
                metadataEvidence = when {
                    song.providerAlbumAudioId != null || song.providerAudioId != null ->
                        PlaybackHistoryMetadataEvidenceEnvelope(
                            albumAudioId = song.providerAlbumAudioId,
                            audioId = song.providerAudioId,
                        )
                    else -> null
                },
                hash = song.hash,
                title = song.title,
                artist = song.artist,
                album = song.album,
                artworkUrl = song.artworkUrl,
                durationMs = song.durationMs,
                quality = song.quality,
                artistRefId = song.artistRef?.id,
                artistRefName = song.artistRef?.name,
                lastPlayedSequence = 0L,
            )
        }

        PlaybackQueueSource.LocalLibrary -> {
            val assetKey = recentContext?.localMediaStoreAssetKey ?: return null
            PlaybackHistorySong(
                key = canonicalLocalSongId(assetKey),
                identityKind = PlaybackHistorySongIdentityKind.LOCAL_MEDIASTORE,
                localVolumeName = assetKey.volumeName,
                localMediaStoreId = assetKey.mediaStoreId,
                hash = song.hash,
                title = song.title,
                artist = song.artist,
                album = song.album,
                artworkUrl = song.artworkUrl,
                durationMs = song.durationMs,
                quality = song.quality,
                artistRefId = song.artistRef?.id,
                artistRefName = song.artistRef?.name,
                lastPlayedSequence = 0L,
            )
        }

        PlaybackQueueSource.ProviderNativeRemote,
        PlaybackQueueSource.PrivateMusicCloud,
        -> return null
    }

    val collections = buildList {
        recentContext?.collection?.playlist?.toHistoryRecord()?.let(::add)
        recentContext?.collection?.album?.toHistoryRecord()?.let(::add)
    }
    return if (collections.isEmpty()) {
        PlaybackHistoryAudioCommand.SongOnly(historySong)
    } else {
        PlaybackHistoryAudioCommand.SongWithCollections(historySong, collections)
    }
}

private fun AudioPlaybackPlaylistContext.toHistoryRecord(): PlaybackHistoryCollectionRecord.Playlist =
    PlaybackHistoryCollectionRecord.Playlist(
        PlaybackHistoryPlaylist(
            key = playlistRef.canonicalId(),
            title = title,
            creator = creator,
            songCount = songCount,
            artworkUrl = artworkUrl,
            lastPlayedSequence = 0L,
        ),
    )

private fun AudioPlaybackAlbumContext.toHistoryRecord(): PlaybackHistoryCollectionRecord.Album =
    PlaybackHistoryCollectionRecord.Album(
        PlaybackHistoryAlbum(
            key = albumRef.canonicalId(),
            routeKind = PlaybackHistoryAlbumRouteKind.REMOTE_CATALOG,
            title = title,
            artist = artist,
            songCount = songCount,
            artworkUrl = artworkUrl,
            lastPlayedSequence = 0L,
        ),
    )
