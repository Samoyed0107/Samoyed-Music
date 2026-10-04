package com.wenking.samoyedmusic.feature.listeningrank

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry as ProviderRankEntry
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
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

        val more = com.wenking.samoyedmusic.resolvePlayerMoreRequest(
            player.state,
            Stage1DownloadLibraryState(emptyList()),
            emptyList(),
            SongOverflowAnchor(0, 0, 1, 1),
        )
        assertNull(more)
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

    private fun providerEntry(ordinal: Int) = ProviderRankEntry(
        ordinal = ordinal,
        title = "Provider Only",
        artist = "Artist",
        album = "Album",
        durationMs = 245_000L,
        hash = HASH,
        quality = AudioQuality.Unknown,
        artworkUrl = null,
        providerAlbumAudioId = "222",
        providerAudioId = "333",
        providerAlbumId = "444",
        canonicalSong = null,
    )

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
    }
}
