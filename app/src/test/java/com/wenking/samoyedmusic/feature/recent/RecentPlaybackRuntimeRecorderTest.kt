package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.KugouRoutingPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import com.wenking.samoyedmusic.feature.recognition.RecognitionResolvedMatch
import com.wenking.samoyedmusic.playback.AudioPlaybackAlbumContext
import com.wenking.samoyedmusic.playback.AudioPlaybackCollectionContext
import com.wenking.samoyedmusic.playback.AudioPlaybackPlaylistContext
import com.wenking.samoyedmusic.playback.PlaybackEngineSnapshot
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackRecentContext
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentPlaybackRuntimeRecorderTest {
    @Test fun exactLocalArtworkUriIsRecordedWithoutChangingIdentityOrCollectionCover() {
        val key = MediaStoreAssetKey("external_primary", 17)
        val uri = "content://com.wenking.samoyedmusic.artwork/audio/external_primary/17?revision=20"
        val song = remoteSong("fixture").copy(id = canonicalLocalSongId(key), artworkUrl = uri)
        val entry = PlaybackQueueEntry(song = song, source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external_primary/audio/media/17"),
            recentContext = PlaybackRecentContext(localMediaStoreAssetKey = key))
        val history = (entry.toPlaybackHistoryCommandOrNull() as PlaybackHistoryAudioCommand.SongOnly).song
        assertEquals(uri, history.artworkUrl)
        assertEquals(17L, history.localMediaStoreId)
        assertEquals(key.volumeName, history.localVolumeName)
    }

    @Test
    fun recognitionQualifiedMatchWritesNoRecentUntilPlaying_thenPersistsKnownStandardMixIdentity() {
        val repository = RecordingHistoryRepository()
        val recorder = AudioRecentPlaybackRecorder(repository)
        val nativeId = "recognition-recent"
        val remoteBinding = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
            nativeIdentity = KugouNativeIdentity(
                role = KugouNativeIdentityRole.MIX_SONG_ID,
                value = nativeId,
            ),
        )
        val match = RecognitionResolvedMatch(
            song = remoteSong(nativeId),
            routeBinding = KugouOperationRouteBinding(
                capability = KugouCapability.RECOGNIZE_AUDIO,
                requestedBackend = KugouBackend.LITE,
                actualBackend = KugouBackend.STANDARD,
                profileId = KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.id,
                routingPolicy = KugouRoutingPolicy.FixedBackend(KugouBackend.STANDARD),
            ),
            remoteBinding = remoteBinding,
        )
        val occurrence = match.toPlaybackQueueEntry().copy(
            occurrenceId = PlaybackQueueEntryId("recognition-occurrence"),
        )

        recorder.onSnapshot(snapshot(occurrence, isPlaying = false, phase = PlaybackPhase.Ready))
        assertTrue(repository.audioWrites.isEmpty())

        recorder.onSnapshot(snapshot(occurrence, isPlaying = true, phase = PlaybackPhase.Ready))

        val persisted = (repository.audioWrites.single() as PlaybackHistoryAudioCommand.SongOnly).song
        assertEquals(match.song.id, persisted.canonicalSongId)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), persisted.remoteAuthority?.provenance)
        assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, persisted.remoteAuthority?.nativeIdentity?.role)
        assertEquals(nativeId, persisted.remoteAuthority?.nativeIdentity?.value)
        assertTrue(persisted.key != persisted.canonicalSongId)
    }

    @Test
    fun authoritativePlayingAdmissionIsOncePerOccurrenceAcrossRepeatedSnapshotsAndResume() {
        val repository = RecordingHistoryRepository()
        val recorder = AudioRecentPlaybackRecorder(repository)
        val first = remoteEntry("song-a", "occ-a")

        recorder.onSnapshot(snapshot(first, isPlaying = false, phase = PlaybackPhase.Ready))
        recorder.onSnapshot(snapshot(first, isPlaying = true, phase = PlaybackPhase.Ready))
        recorder.onSnapshot(snapshot(first, isPlaying = true, phase = PlaybackPhase.Ready))
        recorder.onSnapshot(
            snapshot(first, isPlaying = true, phase = PlaybackPhase.Ready)
                .copy(playbackMode = PlaybackMode.SingleRepeat),
        )
        recorder.onSnapshot(snapshot(first, isPlaying = false, phase = PlaybackPhase.Buffering))
        recorder.onSnapshot(snapshot(first, isPlaying = true, phase = PlaybackPhase.Ready))

        assertEquals(1, repository.audioWrites.size)

        val second = first.copy(occurrenceId = PlaybackQueueEntryId("occ-b"))
        recorder.onSnapshot(
            PlaybackEngineSnapshot(
                queueEntries = listOf(first, second),
                currentQueueIndex = 1,
                isPlaying = true,
                phase = PlaybackPhase.Ready,
            ),
        )

        assertEquals(2, repository.audioWrites.size)
        assertEquals(
            (repository.audioWrites[0] as PlaybackHistoryAudioCommand.SongOnly).song.key,
            (repository.audioWrites[1] as PlaybackHistoryAudioCommand.SongOnly).song.key,
        )
    }

    @Test
    fun skippedOccurrenceThatNeverPlaysDoesNotPolluteRecent() {
        val repository = RecordingHistoryRepository()
        val recorder = AudioRecentPlaybackRecorder(repository)
        val skipped = remoteEntry("skipped", "occ-skipped")
        val played = remoteEntry("played", "occ-played")

        recorder.onSnapshot(snapshot(skipped, isPlaying = false, phase = PlaybackPhase.Ready))
        recorder.onSnapshot(snapshot(played, isPlaying = true, phase = PlaybackPhase.Ready))

        assertEquals(1, repository.audioWrites.size)
        val persisted = (repository.audioWrites.single() as PlaybackHistoryAudioCommand.SongOnly).song
        assertEquals(played.song!!.id, persisted.canonicalSongId)
        assertTrue(persisted.key != played.song!!.id)
    }

    @Test
    fun providerNativeRankPlaybackNeverFabricatesCanonicalRecent() {
        val repository = RecordingHistoryRepository()
        val recorder = AudioRecentPlaybackRecorder(repository)
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("rank-provider-only"),
            song = null,
            source = PlaybackQueueSource.ProviderNativeRemote,
            sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
                providerAlbumAudioId = "222",
                providerHash = "0123456789abcdef0123456789abcdef",
                rankIdentityKey = "rank:1:kugou-album-audio:222",
            ),
            presentation = PlaybackPresentation(
                title = "Provider Only",
                artist = "Artist",
                durationMs = 245_000L,
            ),
        )

        assertEquals(null, entry.toPlaybackHistoryCommandOrNull())
        recorder.onSnapshot(snapshot(entry, isPlaying = true, phase = PlaybackPhase.Ready))

        assertTrue(repository.audioWrites.isEmpty())
    }

    @Test
    fun sourceIdentityFailsClosedAndManagedDownloadCollapsesToCanonicalRemoteSong() {
        val remote = remoteEntry("shared", "remote", PlaybackQueueSource.RemoteCatalog)
        val managed = remote.copy(
            occurrenceId = PlaybackQueueEntryId("managed"),
            source = PlaybackQueueSource.ManagedDownload,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("/managed/shared.mp3"),
            remoteBinding = null,
        )
        val localKey = MediaStoreAssetKey("external_primary", 73L)
        val local = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("local"),
            song = Song(
                id = "presentation-local-id",
                hash = null,
                title = "Local",
                artist = "Artist",
                album = null,
                artworkUrl = null,
                durationMs = null,
                quality = AudioQuality.Unknown,
                playbackAccess = PlaybackAccess.Free,
            ),
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external_primary/audio/media/73"),
            recentContext = PlaybackRecentContext(localMediaStoreAssetKey = localKey),
        )
        val localWithoutCanonicalIdentity = local.copy(
            occurrenceId = PlaybackQueueEntryId("local-missing-key"),
            recentContext = null,
        )
        val cloud = remote.copy(
            occurrenceId = PlaybackQueueEntryId("cloud"),
            source = PlaybackQueueSource.PrivateMusicCloud,
            sourceContext = com.wenking.samoyedmusic.playback.cloudCanonicalTestEntry(requireNotNull(remote.song)).sourceContext,
            remoteBinding = null,
        )

        val remoteCommand = remote.toPlaybackHistoryCommandOrNull() as PlaybackHistoryAudioCommand.SongOnly
        val managedCommand = managed.toPlaybackHistoryCommandOrNull() as PlaybackHistoryAudioCommand.SongOnly
        val localCommand = local.toPlaybackHistoryCommandOrNull() as PlaybackHistoryAudioCommand.SongOnly

        assertEquals(remote.song!!.id, remoteCommand.song.canonicalSongId)
        assertTrue(remoteCommand.song.key != remote.song!!.id)
        assertEquals(KugouBackendProvenance.UnknownLegacy, remoteCommand.song.remoteAuthority?.provenance)
        assertEquals(KugouBackendProvenance.UnknownLegacy, managedCommand.song.remoteAuthority?.provenance)
        assertEquals(remoteCommand.song.key, managedCommand.song.key)
        assertEquals(PlaybackHistorySongIdentityKind.REMOTE_CATALOG, managedCommand.song.identityKind)
        assertEquals(canonicalLocalSongId(localKey), localCommand.song.key)
        assertEquals(PlaybackHistorySongIdentityKind.LOCAL_MEDIASTORE, localCommand.song.identityKind)
        assertEquals(null, localCommand.song.remoteAuthority)
        assertEquals(null, localWithoutCanonicalIdentity.toPlaybackHistoryCommandOrNull())
        assertEquals(null, cloud.toPlaybackHistoryCommandOrNull())
    }

    @Test
    fun historyQualityComesFromSongMetadataNotResolvedRuntimeQuality() {
        val repository = RecordingHistoryRepository()
        val recorder = AudioRecentPlaybackRecorder(repository)
        val entry = remoteEntry("quality", "occ-quality").copy(
            song = remoteSong("quality").copy(quality = AudioQuality.HiRes),
        )

        recorder.onSnapshot(
            snapshot(entry, isPlaying = true, phase = PlaybackPhase.Ready)
                .copy(resolvedPlaybackQuality = AudioQuality.Standard),
        )

        val persisted = (repository.audioWrites.single() as PlaybackHistoryAudioCommand.SongOnly).song
        assertEquals(AudioQuality.HiRes, persisted.quality)
    }

    @Test
    fun explicitPlaylistAndAlbumProvenanceAreCarriedTogetherAndNoContextMeansSongOnly() {
        val playlistRef = remoteRef(RemoteCatalogEntityKind.Playlist, "playlist-a")
        val albumRef = remoteRef(RemoteCatalogEntityKind.Album, "album-a")
        val context = AudioPlaybackCollectionContext(
            playlist = AudioPlaybackPlaylistContext(playlistRef, "Playlist", "Creator", 12, "https://art/playlist"),
            album = AudioPlaybackAlbumContext(albumRef, "Album", "Artist", 10, "https://art/album"),
        )
        val withContext = remoteEntry("song-context", "occ-context").copy(
            recentContext = PlaybackRecentContext(collection = context),
        )

        val command = withContext.toPlaybackHistoryCommandOrNull() as PlaybackHistoryAudioCommand.SongWithCollections
        assertEquals(2, command.collections.size)
        assertTrue(command.collections.any { it is PlaybackHistoryCollectionRecord.Playlist })
        assertTrue(command.collections.any { it is PlaybackHistoryCollectionRecord.Album })
        assertTrue(remoteEntry("song-only", "occ-only").toPlaybackHistoryCommandOrNull() is PlaybackHistoryAudioCommand.SongOnly)
    }

    @Test
    fun recentReplayIsSourceAwareAndMissingLocalAssetFailsClosed() {
        val remoteSong = remoteSong("replay-remote")
        val remoteBinding = requireNotNull(remoteEntry("replay-remote", "replay-binding").remoteBinding)
        val remote = ProductionRecentSongEntry(
            key = remoteSong.id,
            song = remoteSong,
            localAssetKey = null,
            lastPlayedSequence = 1L,
            canonicalSongId = remoteSong.id,
            remoteBinding = remoteBinding,
        )
        val localKey = MediaStoreAssetKey("external_primary", 104L)
        val localSong = Song(
            id = canonicalLocalSongId(localKey),
            hash = null,
            title = "Local replay",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = null,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Free,
        )
        val local = ProductionRecentSongEntry(
            key = canonicalLocalSongId(localKey),
            song = localSong,
            localAssetKey = localKey,
            lastPlayedSequence = 2L,
        )

        val remoteEntry = remote.toPlaybackQueueEntryOrNull { error("remote replay must not inspect local/download membership") }
        val localEntry = local.toPlaybackQueueEntryOrNull { key ->
            if (key == localKey) "content://media/external_primary/audio/media/104" else null
        }
        val missingLocal = local.toPlaybackQueueEntryOrNull { null }

        assertEquals(PlaybackQueueSource.RemoteCatalog, remoteEntry?.source)
        assertTrue(remoteEntry?.sourceContext is PlaybackSourceContext.RemoteResolution)
        assertEquals(remoteBinding, remoteEntry?.remoteBinding)
        assertEquals(PlaybackQueueSource.LocalLibrary, localEntry?.source)
        assertTrue(localEntry?.sourceContext is PlaybackSourceContext.LocalMediaLocation)
        assertEquals(localKey, localEntry?.recentContext?.localMediaStoreAssetKey)
        assertEquals(null, missingLocal)
    }

    private fun snapshot(
        entry: PlaybackQueueEntry,
        isPlaying: Boolean,
        phase: PlaybackPhase,
    ) = PlaybackEngineSnapshot(
        queueEntries = listOf(entry),
        currentQueueIndex = 0,
        isPlaying = isPlaying,
        phase = phase,
    )

    private fun remoteEntry(
        nativeId: String,
        occurrence: String,
        source: PlaybackQueueSource = PlaybackQueueSource.RemoteCatalog,
    ) = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrence),
        song = remoteSong(nativeId),
        source = source,
        sourceContext = PlaybackSourceContext.RemoteResolution,
    )

    private fun remoteSong(nativeId: String) = Song(
        id = remoteRef(RemoteCatalogEntityKind.Song, nativeId).canonicalId(),
        hash = "HASH-$nativeId",
        title = "Song-$nativeId",
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    private fun remoteRef(kind: RemoteCatalogEntityKind, nativeId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, kind, nativeId)

    private class RecordingHistoryRepository : PlaybackHistoryRepository {
        val audioWrites = mutableListOf<PlaybackHistoryAudioCommand>()
        val videoWrites = mutableListOf<PlaybackHistoryVideo>()
        private var sequence = 0L

        override fun snapshot() = PlaybackHistorySnapshot(PlaybackHistoryPersistentState())

        override fun recordAudio(command: PlaybackHistoryAudioCommand): PlaybackHistoryWriteResult {
            audioWrites += command
            return PlaybackHistoryWriteResult.Applied(sequence = ++sequence)
        }

        override fun recordVideo(video: PlaybackHistoryVideo): PlaybackHistoryWriteResult {
            videoWrites += video
            return PlaybackHistoryWriteResult.Applied(sequence = ++sequence)
        }

        override fun removeSongs(keys: Collection<String>) = PlaybackHistoryWriteResult.Applied(removedCount = 0)

        override fun observe(observer: (PlaybackHistorySnapshot) -> Unit) = AutoCloseable { }
    }
}
