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
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLyricsPre5qBindingTest {
    @Test
    fun sameCanonicalSongDifferentBackendUsesDifferentPlaybackIdentityAndLiteNeverCallsStandardLyrics() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        var calls = 0
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                calls += 1
                suspendCoroutine { continuation -> pending += continuation }
            },
            requestScope = this,
        )
        val standard = entry("standard", KugouBackend.STANDARD)
        val lite = entry("lite", KugouBackend.LITE)

        owner.acceptCurrentPlayback(standard)
        runCurrent()
        val standardState = owner.state
        assertTrue(standardState is PlayerLyricsLoadState.Loading)
        assertEquals(1, calls)

        owner.acceptCurrentPlayback(lite)
        runCurrent()
        val liteState = owner.state
        assertTrue(liteState is PlayerLyricsLoadState.Unavailable)
        assertEquals(1, calls)
        assertNotEquals(standardState.songId, liteState.songId)

        pending.single().resume(RemoteDataResult.Success(LyricsContent.PlainText(listOf("stale Standard"))))
        runCurrent()
        assertEquals(liteState, owner.state)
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
}
