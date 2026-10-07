package com.wenking.samoyedmusic.feature.recent

import android.content.Context
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PlaybackHistoryRepositoryTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        playbackHistoryStorageFile(context).parentFile?.deleteRecursively()
        ProductionPlaybackHistoryRepositoryProvider.resetForTests()
    }

    @After
    fun tearDown() {
        ProductionPlaybackHistoryRepositoryProvider.resetForTests()
        playbackHistoryStorageFile(context).parentFile?.deleteRecursively()
    }

    @Test
    fun freshRepositoryIsRealAndEmpty() {
        val snapshot = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile()).snapshot()

        assertEquals(0L, snapshot.state.lastAssignedSequence)
        assertTrue(snapshot.state.songsByKey.isEmpty())
        assertTrue(snapshot.state.playlistsByKey.isEmpty())
        assertTrue(snapshot.state.albumsByKey.isEmpty())
        assertTrue(snapshot.state.videosByKey.isEmpty())
        assertEquals(null, snapshot.storageCondition)
    }

    @Test
    fun v2CodecRoundTripPreservesAllCategoriesAndSharedSequence() {
        val file = MemoryHistoryStateFile()
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val song = remoteSong("song-a", title = "A")
        val playlist = remotePlaylist("playlist-a")
        val album = remoteAlbum("album-a")
        val video = remoteVideo("video-a", "song-a")

        val audio = repository.recordAudio(
            PlaybackHistoryAudioCommand.SongWithCollection(
                song = song,
                collection = PlaybackHistoryCollectionRecord.Playlist(playlist),
            ),
        ) as PlaybackHistoryWriteResult.Applied
        repository.recordAudio(
            PlaybackHistoryAudioCommand.SongWithCollection(
                song = song,
                collection = PlaybackHistoryCollectionRecord.Album(album),
            ),
        )
        repository.recordVideo(video)

        val payload = requireNotNull(file.committed)
        val reopened = AtomicFilePlaybackHistoryRepository(file).snapshot().state
        assertTrue(payload.contains("\"schemaVersion\":2"))
        assertTrue(reopened.songsByKey.containsKey(song.key))
        assertEquals(song.hash, reopened.songsByKey.getValue(song.key).hash)
        assertEquals(song.durationMs, reopened.songsByKey.getValue(song.key).durationMs)
        assertEquals(song.title, reopened.songsByKey.getValue(song.key).title)
        assertEquals(song.artist, reopened.songsByKey.getValue(song.key).artist)
        assertEquals(audio.sequence, reopened.playlistsByKey.getValue(playlist.key).lastPlayedSequence)
        assertEquals(album.key, reopened.albumsByKey.getValue(album.key).key)
        assertEquals(3L, reopened.lastAssignedSequence)
        assertEquals(video.key, reopened.videosByKey.getValue(video.key).key)
    }

    @Test
    fun realAtomicFileUsesNoBackupDirectoryAndReopensCommittedState() {
        val first = AtomicFilePlaybackHistoryRepository(context)
        val song = remoteSong("persisted")
        assertTrue(first.recordAudio(PlaybackHistoryAudioCommand.SongOnly(song)) is PlaybackHistoryWriteResult.Applied)

        val storageFile = playbackHistoryStorageFile(context)
        assertTrue(storageFile.absolutePath.startsWith(context.noBackupFilesDir.absolutePath))
        assertFalse(storageFile.absolutePath.startsWith(context.filesDir.absolutePath + java.io.File.separator))
        assertTrue(storageFile.path.replace('\\', '/').endsWith("recent_playback/playback_history_v1.json"))

        val reopened = AtomicFilePlaybackHistoryRepository(context).snapshot()
        assertTrue(reopened.state.songsByKey.containsKey(song.key))
    }

    @Test
    fun corruptStateFailsClosedAndCannotBeOverwrittenByLaterMutation() {
        val file = MemoryHistoryStateFile("not-json")
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val original = file.committed

        val corrupt = repository.snapshot()
        assertTrue(corrupt.state.songsByKey.isEmpty())
        assertTrue(corrupt.storageCondition is PlaybackHistoryStorageCondition.ReadFailure)

        val song = remoteSong("after-corruption")
        val result = repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(song))
        assertTrue(result is PlaybackHistoryWriteResult.StorageFailure)
        assertTrue((result as PlaybackHistoryWriteResult.StorageFailure).condition is PlaybackHistoryStorageCondition.ReadFailure)
        assertEquals(original, file.committed)
        assertTrue(repository.snapshot().storageCondition is PlaybackHistoryStorageCondition.ReadFailure)
    }

    @Test
    fun writeFailureIsNonfatalAndDoesNotExposeUncommittedHistory() {
        val file = MemoryHistoryStateFile()
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val first = remoteSong("first")
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(first))
        file.failWrites = true

        val result = repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("second")))

        assertTrue(result is PlaybackHistoryWriteResult.StorageFailure)
        file.failWrites = false
        val reopened = AtomicFilePlaybackHistoryRepository(file).snapshot().state
        assertEquals(setOf(first.key), reopened.songsByKey.keys)
        assertEquals(1L, reopened.lastAssignedSequence)
    }

    @Test
    fun canonicalSongValidationRejectsWrongRemoteKindAndMismatchedLocalIdentity() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val wrongRemote = remoteSong("playlist-shaped").copy(
            key = remoteRef(RemoteCatalogEntityKind.Playlist, "playlist-shaped").canonicalId(),
        )
        val localKey = MediaStoreAssetKey("external_primary", 41L)
        val wrongLocal = localSong(localKey).copy(key = "local_mediastore_v1:not-the-canonical-id")

        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(wrongRemote)) is PlaybackHistoryWriteResult.Rejected)
        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(wrongLocal)) is PlaybackHistoryWriteResult.Rejected)
        assertTrue(repository.snapshot().state.songsByKey.isEmpty())
    }

    @Test
    fun oneGlobalSequenceOrdersCategoriesAndAtomicSongPlaylistSharesSequence() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val first = repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("a"))) as PlaybackHistoryWriteResult.Applied
        val second = repository.recordAudio(
            PlaybackHistoryAudioCommand.SongWithCollection(
                remoteSong("b"),
                PlaybackHistoryCollectionRecord.Playlist(remotePlaylist("p")),
            ),
        ) as PlaybackHistoryWriteResult.Applied
        val third = repository.recordVideo(remoteVideo("v", "b")) as PlaybackHistoryWriteResult.Applied
        val state = repository.snapshot().state

        assertEquals(1L, first.sequence)
        assertEquals(2L, second.sequence)
        assertEquals(3L, third.sequence)
        assertEquals(second.sequence, state.songsByKey.getValue(remoteSong("b").key).lastPlayedSequence)
        assertEquals(second.sequence, state.playlistsByKey.getValue(remotePlaylist("p").key).lastPlayedSequence)
    }

    @Test
    fun oneQualifiedOccurrenceCanAtomicallyRecordSongPlaylistAndAlbumAtOneSequence() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val song = remoteSong("multi-context")
        val playlist = remotePlaylist("multi-playlist")
        val album = remoteAlbum("multi-album")

        val result = repository.recordAudio(
            PlaybackHistoryAudioCommand.SongWithCollections(
                song = song,
                collections = listOf(
                    PlaybackHistoryCollectionRecord.Playlist(playlist),
                    PlaybackHistoryCollectionRecord.Album(album),
                ),
            ),
        ) as PlaybackHistoryWriteResult.Applied
        val state = repository.snapshot().state

        assertEquals(result.sequence, state.songsByKey.getValue(song.key).lastPlayedSequence)
        assertEquals(result.sequence, state.playlistsByKey.getValue(playlist.key).lastPlayedSequence)
        assertEquals(result.sequence, state.albumsByKey.getValue(album.key).lastPlayedSequence)
        assertEquals(1L, state.lastAssignedSequence)
    }

    @Test
    fun replayDeduplicatesEveryCategoryReplacesMetadataAndMovesToTop() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val songA = remoteSong("a", title = "old")
        val replayedSongA = songA.copy(title = "new")
        val songB = remoteSong("b")
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(songA))
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(songB))
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(replayedSongA))

        val playlist = remotePlaylist("p", title = "old")
        repository.recordAudio(PlaybackHistoryAudioCommand.SongWithCollection(replayedSongA, PlaybackHistoryCollectionRecord.Playlist(playlist)))
        repository.recordAudio(PlaybackHistoryAudioCommand.SongWithCollection(songB, PlaybackHistoryCollectionRecord.Playlist(playlist.copy(title = "new"))))

        val album = remoteAlbum("album", title = "old")
        repository.recordAudio(PlaybackHistoryAudioCommand.SongWithCollection(replayedSongA, PlaybackHistoryCollectionRecord.Album(album)))
        repository.recordAudio(PlaybackHistoryAudioCommand.SongWithCollection(songB, PlaybackHistoryCollectionRecord.Album(album.copy(title = "new"))))

        val video = remoteVideo("video", "a", title = "old")
        repository.recordVideo(video)
        repository.recordVideo(video.copy(title = "new"))

        val projection = repository.snapshot().toProductionRecentPlaybackProjection()
        assertEquals(listOf(songB.key, songA.key), projection.songs.map { it.key }.take(2))
        assertEquals("new", repository.snapshot().state.songsByKey.getValue(songA.key).title)
        assertEquals(1, projection.playlists.count { it.key == playlist.key })
        assertEquals("new", projection.playlists.single { it.key == playlist.key }.title)
        assertEquals(1, projection.albums.count { it.key == album.key })
        assertEquals("new", projection.albums.single { it.key == album.key }.title)
        assertEquals(1, projection.videos.count { it.key == video.key })
        assertEquals("new", projection.videos.single { it.key == video.key }.title)
    }

    @Test
    fun deterministicNewestFirstUsesCanonicalKeyAsTieBreaker() {
        val a = remoteSong("a").copy(lastPlayedSequence = 7L)
        val b = remoteSong("b").copy(lastPlayedSequence = 7L)
        val state = PlaybackHistoryPersistentState(
            lastAssignedSequence = 7L,
            songsByKey = linkedMapOf(b.key to b, a.key to a),
        )
        val projection = PlaybackHistorySnapshot(state).toProductionRecentPlaybackProjection()

        assertEquals(listOf(a.key, b.key), projection.songs.map { it.key })
    }

    @Test
    fun songRemovalIsMembershipOnlyAndReplayReaddsAtNewTopSequence() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val song = remoteSong("remove-me")
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(song))
        val removal = repository.removeSongs(listOf(song.key)) as PlaybackHistoryWriteResult.Applied
        assertEquals(1, removal.removedCount)
        assertTrue(repository.snapshot().state.songsByKey.isEmpty())

        val replay = repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(song)) as PlaybackHistoryWriteResult.Applied
        assertEquals(2L, replay.sequence)
        assertEquals(2L, repository.snapshot().state.songsByKey.getValue(song.key).lastPlayedSequence)
    }

    @Test
    fun atomicSongAlbumMutationSharesExactlyOneSequence() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val song = remoteSong("song")
        val album = remoteAlbum("album")

        val result = repository.recordAudio(
            PlaybackHistoryAudioCommand.SongWithCollection(song, PlaybackHistoryCollectionRecord.Album(album)),
        ) as PlaybackHistoryWriteResult.Applied
        val state = repository.snapshot().state

        assertEquals(1L, state.lastAssignedSequence)
        assertEquals(result.sequence, state.songsByKey.getValue(song.key).lastPlayedSequence)
        assertEquals(result.sequence, state.albumsByKey.getValue(album.key).lastPlayedSequence)
    }

    @Test
    fun collectionCommandWithoutProvenanceIsRejectedWithoutConsumingSequence() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val result = repository.recordAudio(
            PlaybackHistoryAudioCommand.SongWithCollection(remoteSong("song"), collection = null),
        )

        assertTrue(result is PlaybackHistoryWriteResult.Rejected)
        assertEquals(0L, repository.snapshot().state.lastAssignedSequence)
        assertTrue(repository.snapshot().state.songsByKey.isEmpty())
    }

    @Test
    fun stage1OwnedPlaylistAndWrongRemotePlaylistKindAreRejected() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val song = remoteSong("song")
        val stage1 = remotePlaylist("valid").copy(key = "owned-playlist-0001")
        val wrongKind = remotePlaylist("valid").copy(key = remoteRef(RemoteCatalogEntityKind.Album, "album").canonicalId())

        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongWithCollection(song, PlaybackHistoryCollectionRecord.Playlist(stage1))) is PlaybackHistoryWriteResult.Rejected)
        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongWithCollection(song, PlaybackHistoryCollectionRecord.Playlist(wrongKind))) is PlaybackHistoryWriteResult.Rejected)
        assertTrue(repository.snapshot().state.playlistsByKey.isEmpty())
    }

    @Test
    fun albumRouteKindsValidateRemoteLocalAndDownloadNamespaces() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val song = remoteSong("song")
        val remote = remoteAlbum("remote")
        val local = localAlbum("local-album-0123456789abcdef01234567", PlaybackHistoryAlbumRouteKind.LOCAL_LIBRARY)
        val download = localAlbum("download-album-fedcba987654321001234567", PlaybackHistoryAlbumRouteKind.MANAGED_DOWNLOAD)
        val mismatched = local.copy(routeKind = PlaybackHistoryAlbumRouteKind.MANAGED_DOWNLOAD)

        listOf(remote, local, download).forEach { album ->
            assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongWithCollection(song, PlaybackHistoryCollectionRecord.Album(album))) is PlaybackHistoryWriteResult.Applied)
        }
        val rejected = repository.recordAudio(PlaybackHistoryAudioCommand.SongWithCollection(song, PlaybackHistoryCollectionRecord.Album(mismatched)))
        assertTrue(rejected is PlaybackHistoryWriteResult.Rejected)
        assertEquals(setOf(remote.key, local.key, download.key), repository.snapshot().state.albumsByKey.keys)
    }

    @Test
    fun videoRequiresCanonicalVideoKeyAndCanonicalRelationSongKey() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val valid = remoteVideo("video", "song")
        val wrongVideo = valid.copy(key = remoteRef(RemoteCatalogEntityKind.Song, "video").canonicalId())
        val wrongRelation = valid.copy(relationSongKey = remoteRef(RemoteCatalogEntityKind.Playlist, "song").canonicalId())

        assertTrue(repository.recordVideo(valid) is PlaybackHistoryWriteResult.Applied)
        assertTrue(repository.recordVideo(wrongVideo) is PlaybackHistoryWriteResult.Rejected)
        assertTrue(repository.recordVideo(wrongRelation) is PlaybackHistoryWriteResult.Rejected)
        assertEquals(setOf(valid.key), repository.snapshot().state.videosByKey.keys)
    }

    @Test
    fun streamedAndManagedDownloadCopiesCollapseToSameCanonicalRemoteSongKey() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val streamed = remoteSong("same", title = "stream")
        val managedDownload = remoteSong("same", title = "download")

        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(streamed))
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(managedDownload))

        val state = repository.snapshot().state
        assertEquals(1, state.songsByKey.size)
        assertEquals("download", state.songsByKey.getValue(streamed.key).title)
        assertEquals(2L, state.songsByKey.getValue(streamed.key).lastPlayedSequence)
    }

    @Test
    fun localMediaStoreSongRequiresAndProjectsCanonicalCompositeIdentity() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val key = MediaStoreAssetKey("0123-4567", 77L)
        val local = localSong(key)

        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(local)) is PlaybackHistoryWriteResult.Applied)
        val projected = repository.snapshot().toProductionRecentPlaybackProjection().songs.single()

        assertEquals(canonicalLocalSongId(key), projected.key)
        assertEquals(key, projected.localAssetKey)
        assertEquals(PlaybackAccess.Free, projected.song.playbackAccess)
    }

    @Test
    fun remoteProjectionNeverRestoresPersistedPrivilegeAuthority() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("remote")))

        val projected = repository.snapshot().toProductionRecentPlaybackProjection().songs.single().song
        assertEquals(PlaybackAccess.Unresolved, projected.playbackAccess)
    }

    @Test
    fun providerReturnsOneProcessSharedRepositoryForSameApplication() {
        val first = ProductionPlaybackHistoryRepositoryProvider.get(context)
        val second = ProductionPlaybackHistoryRepositoryProvider.get(context)
        assertSame(first, second)
    }

    @Test
    fun stateOwnerIsObserverProjectionAndMyRecentCountComesFromRepositorySongs() {
        val repository = AtomicFilePlaybackHistoryRepository(MemoryHistoryStateFile())
        val owner = RecentPlaybackStateOwner(repository)
        assertEquals(0, owner.recentSongCount)

        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("a")))
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("b")))

        assertEquals(2, owner.recentSongCount)
        assertEquals(2, owner.projection.songs.size)
        owner.close()
    }

    @Test
    fun concurrentMutationsAreSerializedWithoutLostUpdates() {
        val file = ObservingHistoryStateFile()
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val executor = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val done = CountDownLatch(40)

        repeat(40) { index ->
            executor.execute {
                start.await()
                try {
                    repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("song-$index")))
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        executor.shutdownNow()

        assertEquals(1, file.maxConcurrentWrites.get())
        val state = repository.snapshot().state
        assertEquals(40, state.songsByKey.size)
        assertEquals(40L, state.lastAssignedSequence)
        assertEquals((1L..40L).toSet(), state.songsByKey.values.map { it.lastPlayedSequence }.toSet())
    }

    @Test
    fun committedPublicationsAreDeliveredInCommitOrderEvenWhenOlderObserverCallbackIsDelayed() {
        val file = GateableHistoryStateFile()
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val firstCallbackEntered = CountDownLatch(1)
        val releaseFirstCallback = CountDownLatch(1)
        val observedSequences = CopyOnWriteArrayList<Long>()
        val latest = AtomicReference<PlaybackHistorySnapshot>()
        val subscription = repository.observe { snapshot ->
            when (snapshot.state.lastAssignedSequence) {
                0L -> Unit
                1L -> {
                    firstCallbackEntered.countDown()
                    releaseFirstCallback.await(5, TimeUnit.SECONDS)
                    observedSequences += 1L
                    latest.set(snapshot)
                }
                2L -> {
                    observedSequences += 2L
                    latest.set(snapshot)
                }
            }
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("ordered-a")))
            }
            assertTrue(firstCallbackEntered.await(5, TimeUnit.SECONDS))

            val second = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("ordered-b")))
            }
            second.get(5, TimeUnit.SECONDS)

            releaseFirstCallback.countDown()
            first.get(5, TimeUnit.SECONDS)

            assertEquals(listOf(1L, 2L), observedSequences.toList())
            assertEquals(2L, latest.get().state.lastAssignedSequence)
            assertEquals(setOf(remoteSong("ordered-a").key, remoteSong("ordered-b").key), latest.get().state.songsByKey.keys)
        } finally {
            releaseFirstCallback.countDown()
            subscription.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun initialSnapshotCannotOverwriteNewerMutationPublication() {
        val repository = AtomicFilePlaybackHistoryRepository(GateableHistoryStateFile())
        val initialCallbackEntered = CountDownLatch(1)
        val releaseInitialCallback = CountDownLatch(1)
        val latest = AtomicReference<PlaybackHistorySnapshot>()
        val observedSequences = CopyOnWriteArrayList<Long>()
        val executor = Executors.newFixedThreadPool(2)
        val subscriptionRef = AtomicReference<AutoCloseable>()
        try {
            val registration = executor.submit {
                subscriptionRef.set(
                    repository.observe { snapshot ->
                        if (snapshot.state.lastAssignedSequence == 0L) {
                            initialCallbackEntered.countDown()
                            releaseInitialCallback.await(5, TimeUnit.SECONDS)
                        }
                        observedSequences += snapshot.state.lastAssignedSequence
                        latest.set(snapshot)
                    },
                )
            }
            assertTrue(initialCallbackEntered.await(5, TimeUnit.SECONDS))

            val mutation = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("initial-race")))
            }
            mutation.get(5, TimeUnit.SECONDS)

            releaseInitialCallback.countDown()
            registration.get(5, TimeUnit.SECONDS)

            assertEquals(listOf(0L, 1L), observedSequences.toList())
            assertEquals(setOf(remoteSong("initial-race").key), latest.get().state.songsByKey.keys)
        } finally {
            releaseInitialCallback.countDown()
            subscriptionRef.get()?.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun delayedWriteFailurePublicationCannotOverwriteLaterSuccessfulCommit() {
        val file = GateableHistoryStateFile()
        val repository = AtomicFilePlaybackHistoryRepository(file)
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("seed")))

        val failureCallbackEntered = CountDownLatch(1)
        val releaseFailureCallback = CountDownLatch(1)
        val latest = AtomicReference<PlaybackHistorySnapshot>()
        val observedConditions = CopyOnWriteArrayList<PlaybackHistoryStorageCondition?>()
        val subscription = repository.observe { snapshot ->
            if (snapshot.storageCondition is PlaybackHistoryStorageCondition.WriteFailure) {
                failureCallbackEntered.countDown()
                releaseFailureCallback.await(5, TimeUnit.SECONDS)
            }
            observedConditions += snapshot.storageCondition
            latest.set(snapshot)
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            file.failWrites = true
            val failed = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("will-fail")))
            }
            assertTrue(failureCallbackEntered.await(5, TimeUnit.SECONDS))

            file.failWrites = false
            val successful = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("after-failure")))
            }
            successful.get(5, TimeUnit.SECONDS)

            releaseFailureCallback.countDown()
            failed.get(5, TimeUnit.SECONDS)

            assertTrue(observedConditions.any { it is PlaybackHistoryStorageCondition.WriteFailure })
            assertEquals(null, latest.get().storageCondition)
            assertEquals(
                setOf(remoteSong("seed").key, remoteSong("after-failure").key),
                latest.get().state.songsByKey.keys,
            )
        } finally {
            releaseFailureCallback.countDown()
            subscription.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun removalPublicationOrdersCorrectlyWithoutAllocatingNewPlaybackSequence() {
        val repository = AtomicFilePlaybackHistoryRepository(GateableHistoryStateFile())
        val song = remoteSong("remove-race")
        repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(song))

        val initialCallbackEntered = CountDownLatch(1)
        val releaseInitialCallback = CountDownLatch(1)
        val latest = AtomicReference<PlaybackHistorySnapshot>()
        val observedMembershipSizes = CopyOnWriteArrayList<Int>()
        val executor = Executors.newFixedThreadPool(2)
        val subscriptionRef = AtomicReference<AutoCloseable>()
        try {
            val registration = executor.submit {
                subscriptionRef.set(
                    repository.observe { snapshot ->
                        if (snapshot.state.songsByKey.containsKey(song.key)) {
                            initialCallbackEntered.countDown()
                            releaseInitialCallback.await(5, TimeUnit.SECONDS)
                        }
                        observedMembershipSizes += snapshot.state.songsByKey.size
                        latest.set(snapshot)
                    },
                )
            }
            assertTrue(initialCallbackEntered.await(5, TimeUnit.SECONDS))

            val removal = executor.submit { repository.removeSongs(listOf(song.key)) }
            removal.get(5, TimeUnit.SECONDS)

            releaseInitialCallback.countDown()
            registration.get(5, TimeUnit.SECONDS)

            assertEquals(listOf(1, 0), observedMembershipSizes.toList())
            assertEquals(1L, latest.get().state.lastAssignedSequence)
            assertTrue(latest.get().state.songsByKey.isEmpty())
        } finally {
            releaseInitialCallback.countDown()
            subscriptionRef.get()?.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun multipleObserversEachReceiveNonRegressingPublicationStream() {
        val repository = AtomicFilePlaybackHistoryRepository(GateableHistoryStateFile())
        val firstObserverEntered = CountDownLatch(1)
        val releaseFirstObserver = CountDownLatch(1)
        val observerA = CopyOnWriteArrayList<Long>()
        val observerB = CopyOnWriteArrayList<Long>()
        val subscriptionA = repository.observe { snapshot ->
            val sequence = snapshot.state.lastAssignedSequence
            if (sequence == 1L) {
                firstObserverEntered.countDown()
                releaseFirstObserver.await(5, TimeUnit.SECONDS)
            }
            if (sequence > 0L) observerA += sequence
        }
        val subscriptionB = repository.observe { snapshot ->
            val sequence = snapshot.state.lastAssignedSequence
            if (sequence > 0L) observerB += sequence
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("multi-a")))
            }
            assertTrue(firstObserverEntered.await(5, TimeUnit.SECONDS))

            val second = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("multi-b")))
            }
            second.get(5, TimeUnit.SECONDS)

            releaseFirstObserver.countDown()
            first.get(5, TimeUnit.SECONDS)

            assertEquals(listOf(1L, 2L), observerA.toList())
            assertEquals(listOf(1L, 2L), observerB.toList())
        } finally {
            releaseFirstObserver.countDown()
            subscriptionA.close()
            subscriptionB.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun slowObserverDoesNotMakeAnotherObserverFinishOnOlderState() {
        val repository = AtomicFilePlaybackHistoryRepository(GateableHistoryStateFile())
        val slowObserverEntered = CountDownLatch(1)
        val releaseSlowObserver = CountDownLatch(1)
        val slowObserved = CopyOnWriteArrayList<Long>()
        val fastLatest = AtomicReference<PlaybackHistorySnapshot>()
        val fastObserved = CopyOnWriteArrayList<Long>()
        val slowSubscription = repository.observe { snapshot ->
            val sequence = snapshot.state.lastAssignedSequence
            if (sequence == 1L) {
                slowObserverEntered.countDown()
                releaseSlowObserver.await(5, TimeUnit.SECONDS)
            }
            if (sequence > 0L) slowObserved += sequence
        }
        val fastSubscription = repository.observe { snapshot ->
            val sequence = snapshot.state.lastAssignedSequence
            if (sequence > 0L) fastObserved += sequence
            fastLatest.set(snapshot)
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("slow-a")))
            }
            assertTrue(slowObserverEntered.await(5, TimeUnit.SECONDS))

            val second = executor.submit {
                repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(remoteSong("slow-b")))
            }
            second.get(5, TimeUnit.SECONDS)
            assertEquals(2L, repository.snapshot().state.lastAssignedSequence)

            releaseSlowObserver.countDown()
            first.get(5, TimeUnit.SECONDS)

            assertEquals(listOf(1L, 2L), slowObserved.toList())
            assertEquals(listOf(1L, 2L), fastObserved.toList())
            assertEquals(2L, fastLatest.get().state.lastAssignedSequence)
        } finally {
            releaseSlowObserver.countDown()
            slowSubscription.close()
            fastSubscription.close()
            executor.shutdownNow()
        }
    }

    private fun remoteSong(nativeId: String, title: String = nativeId): PlaybackHistorySong {
        val canonical = remoteRef(RemoteCatalogEntityKind.Song, nativeId).canonicalId()
        val binding = KugouRemoteBinding(
            provenance = KugouBackendProvenance.UnknownLegacy,
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, nativeId),
        )
        return PlaybackHistorySong(
            key = playbackHistoryQualifiedRemoteKey(binding),
            identityKind = PlaybackHistorySongIdentityKind.REMOTE_CATALOG,
            canonicalSongId = canonical,
            remoteAuthority = PlaybackHistoryRemoteAuthority.from(binding),
            title = title,
            artist = "Artist $nativeId",
            album = "Album $nativeId",
            artworkUrl = null,
            durationMs = 180_000L,
            quality = AudioQuality.HighQuality,
            hash = "hash-$nativeId",
            artistRefId = null,
            artistRefName = null,
            lastPlayedSequence = 0L,
        )
    }

    private fun localSong(key: MediaStoreAssetKey): PlaybackHistorySong = PlaybackHistorySong(
        key = canonicalLocalSongId(key),
        identityKind = PlaybackHistorySongIdentityKind.LOCAL_MEDIASTORE,
        localVolumeName = key.volumeName,
        localMediaStoreId = key.mediaStoreId,
        title = "Local ${key.mediaStoreId}",
        artist = "Local Artist",
        album = "Local Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Unknown,
        hash = null,
        artistRefId = null,
        artistRefName = null,
        lastPlayedSequence = 0L,
    )

    private fun remotePlaylist(nativeId: String, title: String = nativeId): PlaybackHistoryPlaylist = PlaybackHistoryPlaylist(
        key = remoteRef(RemoteCatalogEntityKind.Playlist, nativeId).canonicalId(),
        title = title,
        creator = "Creator",
        songCount = 10,
        artworkUrl = null,
        lastPlayedSequence = 0L,
    )

    private fun remoteAlbum(nativeId: String, title: String = nativeId): PlaybackHistoryAlbum = PlaybackHistoryAlbum(
        key = remoteRef(RemoteCatalogEntityKind.Album, nativeId).canonicalId(),
        routeKind = PlaybackHistoryAlbumRouteKind.REMOTE_CATALOG,
        title = title,
        artist = "Album Artist",
        songCount = 10,
        artworkUrl = null,
        lastPlayedSequence = 0L,
    )

    private fun localAlbum(key: String, routeKind: PlaybackHistoryAlbumRouteKind): PlaybackHistoryAlbum = PlaybackHistoryAlbum(
        key = key,
        routeKind = routeKind,
        title = key,
        artist = "Local Album Artist",
        songCount = 3,
        artworkUrl = null,
        lastPlayedSequence = 0L,
    )

    private fun remoteVideo(nativeVideoId: String, nativeSongId: String, title: String = nativeVideoId): PlaybackHistoryVideo = PlaybackHistoryVideo(
        key = remoteRef(RemoteCatalogEntityKind.Video, nativeVideoId).canonicalId(),
        relationSongKey = remoteRef(RemoteCatalogEntityKind.Song, nativeSongId).canonicalId(),
        title = title,
        artistDisplayName = "Video Artist",
        artworkUrl = null,
        durationMs = 200_000L,
        lastPlayedSequence = 0L,
    )

    private fun remoteRef(kind: RemoteCatalogEntityKind, nativeId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, kind, nativeId)
}

private class MemoryHistoryStateFile(initial: String? = null) : PlaybackHistoryStateFile {
    var committed: String? = initial
    var failWrites: Boolean = false

    override fun read(): String? = committed

    override fun write(payload: String) {
        if (failWrites) throw IOException("synthetic write failure")
        committed = payload
    }
}

private class ObservingHistoryStateFile : PlaybackHistoryStateFile {
    @Volatile
    private var committed: String? = null
    private val activeWrites = AtomicInteger(0)
    val maxConcurrentWrites = AtomicInteger(0)

    override fun read(): String? = committed

    override fun write(payload: String) {
        val active = activeWrites.incrementAndGet()
        maxConcurrentWrites.updateAndGet { previous -> maxOf(previous, active) }
        try {
            Thread.sleep(2)
            committed = payload
        } finally {
            activeWrites.decrementAndGet()
        }
    }
}

private class GateableHistoryStateFile(initial: String? = null) : PlaybackHistoryStateFile {
    @Volatile
    private var committed: String? = initial

    @Volatile
    var failWrites: Boolean = false

    override fun read(): String? = committed

    override fun write(payload: String) {
        if (failWrites) throw IOException("synthetic write failure")
        committed = payload
    }
}
