package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.asAccountPlaylistPlaybackEntries
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.feature.comments.CommentSongLocator
import com.wenking.samoyedmusic.feature.comments.resolveCommentsTarget
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouAlbumSongsResponseParser
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistSongsResponseParser
import com.wenking.samoyedmusic.playback.AudioPlaybackAlbumContext
import com.wenking.samoyedmusic.playback.AudioPlaybackCollectionContext
import com.wenking.samoyedmusic.playback.PlaybackEngineSnapshot
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackRecentContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseAAlbumAudioRecentPersistenceTest {
    @Test
    fun artistSingleAndPlayAllKeepAlbumAudioRoleThroughHistoryReplay() {
        val parsed = KugouArtistSongsResponseParser().parse(artistBody(), 100)
            as com.wenking.samoyedmusic.core.remote.RemoteDataResult.Success
        val songs = parsed.value.songs.map { it.song }
        val entries = songs.asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD)

        assertEquals(2, entries.size)
        entries.forEach { entry ->
            assertEquals(KugouNativeIdentityRole.ALBUM_AUDIO_ID, entry.remoteBinding?.nativeIdentity?.role)
            val replay = persistAndReplay(entry)
            assertEquals(KugouNativeIdentityRole.ALBUM_AUDIO_ID, replay.remoteBinding?.nativeIdentity?.role)
            assertTrue(resolveCommentsTarget(replay)?.locator is CommentSongLocator.AlbumAudioId)
        }
    }

    @Test
    fun standardAlbumCollectionSurvivesCodecProjectionReplayAndCommentsTarget() {
        val parsed = KugouAlbumSongsResponseParser().parse(albumBody(), 20)
            as com.wenking.samoyedmusic.core.remote.RemoteDataResult.Success
        val albumRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "77")
        val entry = parsed.value.songs.single().song
            .let(::listOf)
            .asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD)
            .single()
            .copy(
                recentContext = PlaybackRecentContext(
                    collection = AudioPlaybackCollectionContext(
                        album = AudioPlaybackAlbumContext(
                            albumRef = albumRef,
                            title = "Album",
                            artist = "Artist",
                            songCount = 1,
                        ),
                    ),
                ),
            )

        val replay = persistAndReplay(entry)

        assertEquals(
            KugouBackendProvenance.Known(KugouBackend.STANDARD),
            replay.remoteBinding?.provenance,
        )
        assertEquals(KugouNativeIdentityRole.ALBUM_AUDIO_ID, replay.remoteBinding?.nativeIdentity?.role)
        assertEquals("123", replay.song?.providerAlbumAudioId)
        assertEquals(albumRef, replay.recentContext?.collection?.album?.albumRef)
        assertEquals(CommentSongLocator.AlbumAudioId("123"), resolveCommentsTarget(replay)?.locator)
    }

    @Test
    fun canonicalMixAndSameNumericDifferentRoleAndBackendRemainDistinct() {
        val mixEntry = listOf(song("123", providerAlbumAudioId = null))
            .asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD)
            .single()
        val standardAlbumEntry = listOf(song("123", providerAlbumAudioId = "123"))
            .asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD)
            .single()
        val liteAlbumEntry = listOf(song("123", providerAlbumAudioId = "123"))
            .asAccountPlaylistPlaybackEntries(KugouBackend.LITE)
            .single()
        val file = MemoryFile()
        val repository = AtomicFilePlaybackHistoryRepository(file)

        listOf(mixEntry, standardAlbumEntry, liteAlbumEntry).forEach { entry ->
            val result = repository.recordAudio(requireNotNull(entry.toPlaybackHistoryCommandOrNull()))
            assertFalse(result is PlaybackHistoryWriteResult.Rejected)
        }

        val reopened = AtomicFilePlaybackHistoryRepository(file)
        val rows = reopened.snapshot().state.songsByKey.values
        assertEquals(3, rows.size)
        assertEquals(
            setOf(KugouNativeIdentityRole.MIX_SONG_ID, KugouNativeIdentityRole.ALBUM_AUDIO_ID),
            rows.mapNotNull { it.remoteAuthority?.nativeIdentity?.role }.toSet(),
        )
        assertEquals(
            setOf(KugouBackend.STANDARD, KugouBackend.LITE),
            rows.mapNotNull { (it.remoteAuthority?.provenance as? KugouBackendProvenance.Known)?.backend }.toSet(),
        )
    }

    @Test
    fun albumAudioWithoutMatchingPersistedEvidenceFailsClosed() {
        val entry = listOf(song("123", providerAlbumAudioId = "123"))
            .asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD)
            .single()
        val command = requireNotNull(entry.toPlaybackHistoryCommandOrNull())
            as PlaybackHistoryAudioCommand.SongOnly
        val illegal = command.copy(song = command.song.copy(metadataEvidence = null))

        val result = AtomicFilePlaybackHistoryRepository(MemoryFile()).recordAudio(illegal)

        assertTrue(result is PlaybackHistoryWriteResult.Rejected)
    }

    private fun persistAndReplay(entry: PlaybackQueueEntry): PlaybackQueueEntry {
        val file = MemoryFile()
        val repository = AtomicFilePlaybackHistoryRepository(file)
        AudioRecentPlaybackRecorder(repository).onSnapshot(
            PlaybackEngineSnapshot(
                queueEntries = listOf(entry),
                currentQueueIndex = 0,
                isPlaying = true,
                phase = PlaybackPhase.Ready,
            ),
        )
        assertNotNull(file.payload)
        val reopened = AtomicFilePlaybackHistoryRepository(file)
        val projected = reopened.snapshot().toProductionRecentPlaybackProjection().songs.single()
        return requireNotNull(projected.toPlaybackQueueEntryOrNull { null })
    }

    private fun song(nativeId: String, providerAlbumAudioId: String?): Song = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = "Track",
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
        providerAlbumAudioId = providerAlbumAudioId,
    )

    private fun artistBody(): String = """
        {"status":1,"error_code":0,"data":{"total":2,"songs":[
          {"album_audio_id":960833630,"audio_id":650833611,"audio_name":"Track 1","author_name":"Artist","author_id":6539,"album_id":194920827,"authors":[{"base":{"author_id":6539,"author_name":"Artist"}}],"audio_info":{"hash":"0123456789abcdef0123456789abcdef","timelength":20000}},
          {"album_audio_id":960833631,"audio_id":650833612,"audio_name":"Track 2","author_name":"Artist","author_id":6539,"album_id":194920827,"authors":[{"base":{"author_id":6539,"author_name":"Artist"}}],"audio_info":{"hash":"1123456789abcdef0123456789abcdef","timelength":21000}}
        ]}}
    """.trimIndent()

    private fun albumBody(): String = """
        {"status":1,"error_code":0,"data":{"total":1,"data":[
          {"base":{"album_audio_id":"123","audio_name":"Track","author_name":"Artist"},"audio_info":{"hash":"0123456789abcdef0123456789abcdef","duration":180000}}
        ]}}
    """.trimIndent()

    private class MemoryFile : PlaybackHistoryStateFile {
        var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) {
            this.payload = payload
        }
    }
}
