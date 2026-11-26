package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import org.junit.Assert.*
import org.junit.Test

class LiteAlbumArtworkPropagationTest {
    private fun detail(cover: String?, sized: String?) = LiteAlbumDetail(
        LiteAlbumId.of(99), "Album", null, cover, sized, null, null, null, null,
        null, "Artist", null, null, null, null,
    )
    private fun member(id: Long) = LiteAlbumSongMember(
        id + 100, id, "Song $id", "Artist", null, 90_000,
        LiteAlbumAudioHashes("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", null, null, null, null, null),
        null, null, null, null, com.google.gson.JsonObject(),
    )

    @Test fun exactParentArtworkReachesNativeQueueAndDownloadWithoutInventingMixSong() {
        val detail = detail("http://imge.kugou.com/album/{size}.jpg", "invalid")
        val entries = liteAlbumPlaybackQueue(detail, listOf(member(1), member(2)))
        assertEquals(listOf("Song 1", "Song 2"), entries.map { it.presentation.title })
        entries.forEachIndexed { index, entry ->
            assertNull(entry.song)
            assertEquals(PlaybackQueueSource.ProviderNativeRemote, entry.source)
            assertEquals("https://imge.kugou.com/album/400.jpg", entry.presentation.artworkUrl)
            val source = entry.sourceContext as PlaybackSourceContext.KugouProviderNativeResolution
            assertEquals((index + 1).toString(), source.providerAlbumAudioId)
            assertEquals("99", source.providerAlbumId)
            val candidate = requireNotNull(liteAlbumDownloadCandidate(detail, member(index.toLong() + 1)))
            assertEquals(entry.presentation.artworkUrl, candidate.presentation.artworkUrl)
        }
    }

    @Test fun missingParentArtworkKeepsAllValidNativeMembersAndDownloads() {
        val detail = detail(null, null)
        val members = listOf(member(1), member(2))
        assertEquals(2, liteAlbumPlaybackQueue(detail, members).size)
        assertTrue(liteAlbumPlaybackQueue(detail, members).all { it.presentation.artworkUrl == null })
        assertTrue(members.all { liteAlbumDownloadCandidate(detail, it) != null })
    }
}
