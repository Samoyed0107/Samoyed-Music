package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.playback.AudioPlaybackAlbumContext
import com.wenking.samoyedmusic.playback.AudioPlaybackCollectionContext
import com.wenking.samoyedmusic.playback.AudioPlaybackPlaylistContext
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Offline review counterexamples: exercise the actual production collection queue factory. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLyricsR2IndependentReviewTest {
    @Test
    fun freshStandardPublicPlaylistMustReachSharedLyricsRepository() = runTest {
        val collection = AudioPlaybackCollectionContext(
            playlist = AudioPlaybackPlaylistContext(ref(RemoteCatalogEntityKind.Playlist, "101"), "Public list"),
        )
        val entry = productionCollectionQueue(collection).single()
        var calls = 0
        val owner = PlayerLyrics(PlayerLyricsRepository {
            calls += 1
            RemoteDataResult.Success(LyricsContent.PlainText(listOf("Current lyrics")))
        }, this)

        owner.acceptCurrentPlayback(entry)
        runCurrent()

        assertEquals("Actual production entry authority=${entry.remoteBinding}; state=${owner.state}", 1, calls)
    }

    @Test
    fun freshStandardPublicAlbumMustReachSharedLyricsRepository() = runTest {
        val collection = AudioPlaybackCollectionContext(
            album = AudioPlaybackAlbumContext(ref(RemoteCatalogEntityKind.Album, "102"), "Public album"),
        )
        val entry = productionCollectionQueue(collection).single()
        var calls = 0
        val owner = PlayerLyrics(PlayerLyricsRepository {
            calls += 1
            RemoteDataResult.Success(LyricsContent.PlainText(listOf("Current lyrics")))
        }, this)

        owner.acceptCurrentPlayback(entry)
        runCurrent()

        assertEquals("Actual production entry authority=${entry.remoteBinding}; state=${owner.state}", 1, calls)
    }

    @Suppress("UNCHECKED_CAST")
    private fun productionCollectionQueue(collection: AudioPlaybackCollectionContext): List<PlaybackQueueEntry> {
        val method = Class.forName("com.wenking.samoyedmusic.core.navigation.KcpNavHostKt")
            .getDeclaredMethod("asRemotePlaybackEntries", List::class.java, AudioPlaybackCollectionContext::class.java)
        method.isAccessible = true
        return method.invoke(null, listOf(song()), collection) as List<PlaybackQueueEntry>
    }

    private fun ref(kind: RemoteCatalogEntityKind, nativeId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, kind, nativeId)

    private fun song() = Song(
        id = ref(RemoteCatalogEntityKind.Song, "103").canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = "Same song",
        artist = "Same artist",
        album = null,
        artworkUrl = null,
        durationMs = 120_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
        providerAlbumAudioId = "104",
    )
}
