package com.wenking.samoyedmusic.feature.player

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
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLyricsPre5qBindingTest {
    @Test
    fun sameCanonicalSongDifferentBackendUsesDifferentPlaybackIdentityAndQualifiedLyricsBackend() = runTest {
        val calls = mutableListOf<com.wenking.samoyedmusic.core.model.LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val standard = entry("same-occurrence", KugouBackend.STANDARD)
        val lite = entry("same-occurrence", KugouBackend.LITE)
        assertEquals(standard.song?.id, lite.song?.id)
        assertEquals(standard.occurrenceId, lite.occurrenceId)
        assertNotEquals(
            standard.qualifiedLyricsNotificationIdentity(),
            lite.qualifiedLyricsNotificationIdentity(),
        )

        owner.acceptCurrentPlayback(standard)
        runCurrent()
        val standardState = owner.state
        assertTrue(standardState is PlayerLyricsLoadState.Content)
        assertEquals(listOf(KugouBackend.STANDARD), calls.map { it.backend })

        owner.acceptCurrentPlayback(lite)
        runCurrent()
        val liteState = owner.state
        assertTrue(liteState is PlayerLyricsLoadState.Content)
        assertEquals(listOf(KugouBackend.STANDARD, KugouBackend.LITE), calls.map { it.backend })
        assertNotEquals(standardState.songId, liteState.songId)
    }

    @Test
    fun identicalQualifiedPlaybackAuthorityDoesNotRestartLyricsRequest() = runTest {
        var calls = 0
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                calls += 1
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val standard = entry("stable-occurrence", KugouBackend.STANDARD)

        owner.acceptCurrentPlayback(standard)
        runCurrent()
        owner.acceptCurrentPlayback(standard.copy())
        runCurrent()

        assertEquals(1, calls)
        assertEquals(
            standard.qualifiedLyricsNotificationIdentity(),
            standard.copy().qualifiedLyricsNotificationIdentity(),
        )
    }

    @Test
    fun canonicalLocalLibraryRetainsHistoricalLyricsLookupWithoutRemotePlaybackAuthority() = runTest {
        val calls = mutableListOf<com.wenking.samoyedmusic.core.model.LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val local = canonicalLocalEntry("local-library", PlaybackQueueSource.LocalLibrary)

        owner.acceptCurrentPlayback(local)
        runCurrent()

        assertEquals(1, calls.size)
        assertEquals(local.song?.id, calls.single().canonicalSongRef?.canonicalId())
        assertNull(local.remoteBinding)
    }

    @Test
    fun canonicalManagedDownloadRetainsHistoricalLyricsLookupWithoutRemotePlaybackAuthority() = runTest {
        var calls = 0
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                calls += 1
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val local = canonicalLocalEntry("managed-download", PlaybackQueueSource.ManagedDownload)

        owner.acceptCurrentPlayback(local)
        runCurrent()

        assertEquals(1, calls)
        assertNull(local.remoteBinding)
    }

    @Test
    fun nonCanonicalLocalItemExtractsEvidenceWithoutFabricatingCanonicalOrRemoteBinding() = runTest {
        val calls = mutableListOf<com.wenking.samoyedmusic.core.model.LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val canonical = canonicalLocalEntry("local-only", PlaybackQueueSource.LocalLibrary)
        val local = canonical.copy(song = canonical.song?.copy(id = "local-only-id"))

        owner.acceptCurrentPlayback(local)
        runCurrent()

        assertNull(local.remoteBinding)
        val evidence = calls.single()
        assertNull(evidence.canonicalSongRef)
        assertEquals("HASH-local-only", evidence.hash)
        assertEquals("Artist - Local local-only", evidence.keyword)
        assertEquals("content://media/audio/local-only", evidence.localMediaLocation)
        assertEquals(KugouBackend.STANDARD, evidence.backend)
    }

    @Test
    fun emptyIdentityLocalItemReturnsNullEvidenceAndMakesZeroRepositoryCalls() = runTest {
        var calls = 0
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                calls += 1
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val emptySong = Song(
            id = "local-empty-id",
            hash = null,
            title = "未知歌曲",
            artist = "未知歌手",
            album = null,
            artworkUrl = null,
            durationMs = null,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Free,
        )
        val emptyEntry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("local-empty-occ"),
            song = emptySong,
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )

        assertNull(emptySong.lyricsLookupEvidence())
        assertNull(emptyEntry.lyricsLookupEvidence())
        assertNull(emptyEntry.remoteBinding)

        owner.acceptCurrentPlayback(emptyEntry)
        runCurrent()

        assertEquals(0, calls)
        assertEquals(LyricsContent.None, owner.content)
    }

    private fun entry(occurrence: String, backend: KugouBackend): PlaybackQueueEntry {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "same")
        val song = Song(
            id = ref.canonicalId(),
            hash = "HASH-SAME",
            title = "Same",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 120_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        return PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrence),
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = KugouRemoteBinding(
                provenance = KugouBackendProvenance.Known(backend),
                nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "same"),
            ),
        )
    }

    private fun canonicalLocalEntry(occurrence: String, source: PlaybackQueueSource): PlaybackQueueEntry {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "local-$occurrence")
        return PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrence),
            song = Song(
                id = ref.canonicalId(),
                hash = "HASH-$occurrence",
                title = "Local $occurrence",
                artist = "Artist",
                album = null,
                artworkUrl = null,
                durationMs = 120_000L,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Free,
            ),
            source = source,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/audio/$occurrence"),
        )
    }
}
