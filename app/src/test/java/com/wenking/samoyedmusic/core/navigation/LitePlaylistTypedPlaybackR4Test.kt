package com.wenking.samoyedmusic.core.navigation

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository
import com.wenking.samoyedmusic.playback.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class LitePlaylistTypedPlaybackR4Test {
    private fun song(id: String): Song = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id).canonicalId(),
        hash = "A1B2C3D4E5F6",
        title = "Song $id",
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 180_000,
        quality = AudioQuality.Unknown,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    @Test
    fun playlistOrderClickedIndexAndKnownLiteMixSongSurviveTypedQueue() {
        val tracks = listOf(song("11"), song("22"), song("33"))
        val queue = tracks.asLitePlaylistPlaybackEntries()
        assertEquals(tracks, queue.map { it.song })
        val clickedIndex = 1
        assertEquals("22", queue[clickedIndex].remoteBinding!!.nativeIdentity.value)
        queue.forEachIndexed { index, entry ->
            assertEquals(tracks[index].hash, entry.song!!.hash)
            assertEquals(PlaybackQueueSource.RemoteCatalog, entry.source)
            assertEquals(PlaybackSourceContext.RemoteResolution, entry.sourceContext)
            assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), entry.remoteBinding!!.provenance)
            assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, entry.remoteBinding!!.nativeIdentity.role)
            assertEquals((index + 1L).toString() + (index + 1L), entry.remoteBinding!!.nativeIdentity.value)
        }
    }

    @Test
    fun nonSongOrUnqualifiedIdentityCannotProduceLiteEntry() {
        val fake = song("123").copy(id = "unqualified-song")
        assertTrue(listOf(fake).asLitePlaylistPlaybackEntries().isEmpty())
        val album = song("456").copy(id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456",
        ).canonicalId())
        assertTrue(listOf(album).asLitePlaylistPlaybackEntries().isEmpty())
    }

    @Test
    fun accountCollectionQueue_keepsBackendMixSongIdAndHashIntoExistingRemoteRequest() = runBlocking {
        val hash = "0123456789abcdef0123456789abcdef"
        val track = song("77").copy(
            hash = hash,
            title = "Decoded title",
            artist = "Decoded artist",
            artworkUrl = "https://example.invalid/decoded.jpg",
            quality = AudioQuality.Standard,
        )
        val entry = listOf(track).asAccountPlaylistPlaybackEntries(KugouBackend.LITE).single()
        var captured: RemotePlaybackSourceRequest? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val machine = RemotePlaybackSourceStateMachine(
            scope = scope,
            repository = RemotePlaybackSourceRepository { request ->
                captured = request
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
        )
        try {
            machine.reconcile(listOf(entry), entry.occurrenceId)
            yield()
            val request = requireNotNull(captured)
            assertEquals(hash, request.fileHash)
            assertEquals(AudioQuality.Standard, request.requestedQuality)
            assertEquals(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "77"),
                (request.identity as RemotePlaybackSourceIdentity.CanonicalCatalog).catalogRef,
            )
            assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), request.remoteBinding?.provenance)
            assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, request.remoteBinding?.nativeIdentity?.role)
            assertEquals("77", request.remoteBinding?.nativeIdentity?.value)
            assertEquals("Decoded title", entry.song?.title)
            assertEquals("Decoded artist", entry.song?.artist)
            assertEquals("https://example.invalid/decoded.jpg", entry.song?.artworkUrl)
        } finally {
            machine.release()
            scope.cancel()
        }
    }

    @Test
    fun accountCollectionQueue_backendProvenanceIsSelectedBackendNotHardcodedLite() {
        val track = song("88").copy(hash = "abcdefabcdefabcdefabcdefabcdefab")
        val standard = listOf(track).asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD).single()
        val lite = listOf(track).asAccountPlaylistPlaybackEntries(KugouBackend.LITE).single()
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), standard.remoteBinding?.provenance)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), lite.remoteBinding?.provenance)
    }

    @Test
    fun liteV3DecoderToQueueToRemoteRequest_preservesCanonicalIdentityAndFileHash() = runBlocking {
        val providerHash = "ABCDEF0123456789ABCDEF0123456789"
        val context = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            executor = AuthenticatedRequestExecutor {
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"listid":3003,"count":1,"list_ver":9,"info":[{"fileid":7001,"mixsongid":9001,"hash":"$providerHash","album_id":"55","songname":"Decoded Artist - Decoded Title","singername":"Decoded Artist","albuminfo":{"name":"Decoded Album"},"cover":"https://example.invalid/decoded.jpg","timelen":180000,"sort":1}]}}""",
                )
            },
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val snapshot = (
            KugouAccountReadRepository().readPlaylistMembership(context, "3003", 0)
                as AccountReadResult.Success
            ).value
        val projected = snapshot.presentations.single()
        val decodedSong = requireNotNull(projected.song)

        assertEquals("7001", projected.membership.providerFileId)
        assertEquals("9001", projected.membership.canonicalSong.nativeId)
        assertEquals("9001", RemoteCatalogRef.parseCanonicalId(decodedSong.id)?.nativeId)
        assertEquals(providerHash.lowercase(), decodedSong.hash)
        assertEquals("Decoded Title", decodedSong.title)
        assertEquals("Decoded Artist", decodedSong.artist)
        assertEquals("Decoded Album", decodedSong.album)
        assertEquals("https://example.invalid/decoded.jpg", decodedSong.artworkUrl)
        assertEquals("55", decodedSong.providerAlbumId)
        assertNull(decodedSong.providerAlbumAudioId)
        assertNull(decodedSong.providerAudioId)

        val entry = listOf(decodedSong).asAccountPlaylistPlaybackEntries(KugouBackend.LITE).single()
        var captured: RemotePlaybackSourceRequest? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val machine = RemotePlaybackSourceStateMachine(
            scope = scope,
            repository = RemotePlaybackSourceRepository { request ->
                captured = request
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
        )
        try {
            machine.reconcile(listOf(entry), entry.occurrenceId)
            yield()
            val request = requireNotNull(captured)
            assertEquals(providerHash.lowercase(), request.fileHash)
            assertEquals(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001"),
                (request.identity as RemotePlaybackSourceIdentity.CanonicalCatalog).catalogRef,
            )
            assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), request.remoteBinding?.provenance)
            assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, request.remoteBinding?.nativeIdentity?.role)
            assertEquals("9001", request.remoteBinding?.nativeIdentity?.value)
            assertFalse(request.remoteBinding?.nativeIdentity?.value == projected.membership.providerFileId)
        } finally {
            machine.release()
            scope.cancel()
        }
    }
}
