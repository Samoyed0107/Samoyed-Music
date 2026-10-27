package com.wenking.samoyedmusic.feature.listeningrank

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry as ProviderRankEntry
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.playerMoreActionsFor
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderListeningRankIdentityTest {
    @Test
    fun providerOnlyRankEntryQueuesAndPresentsWithoutFakeSongOrRemoteCatalogRef() {
        val entry = providerEntry(ordinal = 2)
        val queue = providerListeningRankQueue(listOf(entry))
        val queued = queue.single()
        val context = queued.sourceContext as PlaybackSourceContext.KugouProviderNativeResolution

        assertNull(queued.song)
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, queued.source)
        assertEquals("222", context.providerAlbumAudioId)
        assertEquals("333", context.providerAudioId)
        assertEquals("444", context.providerAlbumId)
        assertEquals(HASH, context.providerHash)
        assertEquals(entry.providerListeningRankStableKey(), context.rankIdentityKey)
        assertEquals("Provider Only", queued.presentation.title)
        assertEquals("Artist", queued.presentation.artist)
        assertEquals(245_000L, queued.presentation.durationMs)

        val player = FakePlayerController(emptyList())
        player.playQueueEntries(queue, 0)
        assertNull(player.state.currentSong)
        assertEquals("Provider Only", player.state.currentPresentation?.title)
        assertTrue(entry.isCurrentListeningRankEntry(player.state))

        val more = requireNotNull(
            com.wenking.samoyedmusic.resolvePlayerMoreRequest(
                player.state,
                Stage1DownloadLibraryState(emptyList()),
                emptyList(),
                SongOverflowAnchor(0, 0, 1, 1),
            ),
        )
        val actions = playerMoreActionsFor(more)
        assertNull(more.song)
        assertEquals(player.state.currentOccurrence, more.playbackEntry)
        assertEquals("Provider Only", more.title)
        assertNull(more.capabilities.favoriteSong)
        assertNull(more.capabilities.playlistSong)
        assertFalse(more.capabilities.canAddToPlaylist)
        // This row defaults to Known(STANDARD): it cannot borrow Lite D1 Download authority.
        assertFalse(more.capabilities.canDownload)
        assertTrue(more.capabilities.canShare)
        assertTrue(more.capabilities.canShowInformation)
        assertEquals(
            listOf(SongActionId.Share, SongActionId.SongInfo),
            actions.map { it.id },
        )
        assertEquals("Provider Only", more.information.fields.first().value)
        assertNull(player.state.currentFavoriteWriteMetadata)
    }

    @Test
    fun stableProviderRowIdentityUsesProviderEvidenceAndOrdinalNotFakeSongId() {
        val first = providerEntry(ordinal = 1)
        val second = providerEntry(ordinal = 2)

        assertNull(first.canonicalSong)
        assertNull(first.canonicalMixSongId)
        assertFalse(first.providerListeningRankStableKey().contains("remote_kugou_song_"))
        assertFalse(first.providerListeningRankStableKey() == second.providerListeningRankStableKey())
    }

    @Test
    fun liteProviderOnlyRankEntryCarriesKnownLiteAlbumAudioAuthorityIntoQueueAndSharedActions() {
        val entry = providerEntry(ordinal = 1, backend = KugouBackend.LITE)
        val queued = providerListeningRankQueue(listOf(entry)).single()
        val binding = requireNotNull(queued.remoteBinding)
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/listeningrank/ListeningRankScreen.kt").readText()

        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), binding.provenance)
        assertEquals(KugouNativeIdentityRole.ALBUM_AUDIO_ID, binding.nativeIdentity.role)
        assertEquals("222", binding.nativeIdentity.value)
        assertTrue(source.contains("ProviderNativeSongActionRequest("))
        assertTrue(source.contains("providerNativeDownloadCandidate(playbackEntry)"))
        assertTrue(source.contains("onQueueNextEntries(listOf(it))"))
    }

    @Test
    fun realCanonicalMixSongRankEntryRetainsExistingCanonicalQueueBehavior() {
        val song = Song(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "111").canonicalId(),
            hash = HASH,
            title = "Canonical",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 120_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            providerAlbumAudioId = "222",
        )
        val entry = ProviderRankEntry(ordinal = 1, song = song)
        val queued = providerListeningRankQueue(listOf(entry)).single()

        assertEquals(song, entry.canonicalSong)
        assertEquals("111", entry.canonicalMixSongId)
        assertEquals(song, queued.song)
        assertEquals(PlaybackQueueSource.RemoteCatalog, queued.source)
        assertEquals(PlaybackSourceContext.RemoteResolution, queued.sourceContext)
    }

    @Test
    fun listeningRankScreenConsumesProviderArtworkUrlAtRenderBoundary() {
        val source = File(
            "src/main/java/com/wenking/samoyedmusic/feature/listeningrank/ListeningRankScreen.kt",
        ).readText()

        assertTrue(source.contains("ListeningRankArtwork(entry.providerListeningRankStableKey(), entry.artworkUrl)"))
        assertTrue(source.contains("AsyncImage("))
        assertEquals("https://example.com/provider.jpg", listeningRankArtworkModel("https://example.com/provider.jpg"))
        assertEquals("https://example.com/canonical.jpg", listeningRankArtworkModel(canonicalSong().artworkUrl))
        assertNull(listeningRankArtworkModel(null))
        assertNull(listeningRankArtworkModel("   "))
        assertNull(listeningRankArtworkModel("not a url"))
        assertNull(listeningRankArtworkModel("https://example.com/provider.jpg", loadFailed = true))
    }

    @Test
    fun duplicateCanonicalRankRowsCorrelateCurrentByOccurrenceInsteadOfSongId() {
        val song = canonicalSong()
        val first = ProviderRankEntry(ordinal = 1, song = song)
        val second = ProviderRankEntry(ordinal = 2, song = song)
        val queue = providerListeningRankQueue(listOf(first, second))
        val player = FakePlayerController(emptyList())

        player.playQueueEntries(queue, 0)

        assertEquals(2, player.state.queueEntries.map { it.occurrenceId }.distinct().size)
        assertEquals(first.providerListeningRankStableKey(), player.state.queueEntries[0].rankIdentityKey)
        assertEquals(second.providerListeningRankStableKey(), player.state.queueEntries[1].rankIdentityKey)
        assertTrue(first.isCurrentListeningRankEntry(player.state))
        assertFalse(second.isCurrentListeningRankEntry(player.state))
        player.playQueueIndex(1)
        assertFalse(first.isCurrentListeningRankEntry(player.state))
        assertTrue(second.isCurrentListeningRankEntry(player.state))
    }

    @Test
    fun duplicateCanonicalRowClickSelectsRequestedOccurrenceThenCurrentClickToggles() {
        val song = canonicalSong()
        val first = ProviderRankEntry(ordinal = 1, song = song)
        val second = ProviderRankEntry(ordinal = 2, song = song)
        val queue = providerListeningRankQueue(listOf(first, second))
        val player = FakePlayerController(emptyList())
        var queueSelections = 0
        var playPauseToggles = 0
        player.playQueueEntries(queue, 0)

        dispatchListeningRankRowPlayback(
            entry = second,
            queue = queue,
            index = 1,
            playerState = player.state,
            onPlayQueue = { entries, index, diagnosticSource ->
                assertEquals(com.wenking.samoyedmusic.playback.PlaybackQueueDiagnosticSource.RANK, diagnosticSource)
                queueSelections += 1
                player.playQueueEntries(entries, index)
            },
            onPlayPause = { playPauseToggles += 1 },
        )

        assertEquals(1, queueSelections)
        assertEquals(0, playPauseToggles)
        assertEquals(1, player.state.currentQueueIndex)
        assertFalse(first.isCurrentListeningRankEntry(player.state))
        assertTrue(second.isCurrentListeningRankEntry(player.state))

        dispatchListeningRankRowPlayback(
            entry = second,
            queue = queue,
            index = 1,
            playerState = player.state,
            onPlayQueue = { _, _, _ -> queueSelections += 1 },
            onPlayPause = { playPauseToggles += 1 },
        )
        assertEquals(1, queueSelections)
        assertEquals(1, playPauseToggles)
    }

    @Test
    fun providerNativeDuplicateOccurrenceCorrelationRemainsCorrect() {
        val first = providerEntry(ordinal = 1)
        val second = providerEntry(ordinal = 2)
        val queue = providerListeningRankQueue(listOf(first, second))
        val player = FakePlayerController(emptyList())

        player.playQueueEntries(queue, 0)
        assertTrue(first.isCurrentListeningRankEntry(player.state))
        assertFalse(second.isCurrentListeningRankEntry(player.state))
        player.playQueueIndex(1)
        assertFalse(first.isCurrentListeningRankEntry(player.state))
        assertTrue(second.isCurrentListeningRankEntry(player.state))
    }

    @Test
    fun providerOnlyEntryWithArtworkStillHasRenderablePresentationWithoutSong() {
        val entry = providerEntry(ordinal = 1, artworkUrl = "https://example.com/provider.jpg")
        val queued = providerListeningRankQueue(listOf(entry)).single()

        assertNull(queued.song)
        assertEquals("Provider Only", queued.presentation.title)
        assertEquals("https://example.com/provider.jpg", queued.presentation.artworkUrl)
        assertEquals("https://example.com/provider.jpg", listeningRankArtworkModel(queued.presentation.artworkUrl))
    }

    private fun canonicalSong() = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "111").canonicalId(),
        hash = HASH,
        title = "Canonical",
        artist = "Artist",
        album = "Album",
        artworkUrl = "https://example.com/canonical.jpg",
        durationMs = 120_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
        providerAlbumAudioId = "222",
    )

    private fun providerEntry(
        ordinal: Int,
        artworkUrl: String? = null,
        backend: KugouBackend = KugouBackend.STANDARD,
    ) = ProviderRankEntry(
        ordinal = ordinal,
        title = "Provider Only",
        artist = "Artist",
        album = "Album",
        durationMs = 245_000L,
        hash = HASH,
        quality = AudioQuality.Unknown,
        artworkUrl = artworkUrl,
        providerAlbumAudioId = "222",
        providerAudioId = "333",
        providerAlbumId = "444",
        canonicalSong = null,
        backend = backend,
    )

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
    }
}
