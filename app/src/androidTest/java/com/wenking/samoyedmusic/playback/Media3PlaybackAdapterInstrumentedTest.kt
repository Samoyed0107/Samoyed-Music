package com.wenking.samoyedmusic.playback

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Media3PlaybackAdapterInstrumentedTest {
    @Test
    fun duplicateSongsUseOccurrenceIdsAsMediaItemIds() {
        val adapter = Media3PlaybackSourceAdapter()
        val first = entry("occurrence-1")
        val second = entry("occurrence-2")

        val firstItem = (adapter.describe(first) as MediaItemAdaptation.Available).descriptor.toMediaItem()
        val secondItem = (adapter.describe(second) as MediaItemAdaptation.Available).descriptor.toMediaItem()

        assertEquals("occurrence-1", firstItem.mediaId)
        assertEquals("occurrence-2", secondItem.mediaId)
        assertNotEquals(firstItem.mediaId, secondItem.mediaId)
        assertEquals("asset:///stage2/sample.mp3", firstItem.localConfiguration?.uri.toString())
    }

    @Test
    fun queueCommandBundleRoundTripsWithoutTransportingOccurrenceIdentity() {
        val seed = PlaybackQueueSeed.from(
            entry("incoming-id").copy(
                song = entry("incoming-id").song.copy(playbackAccess = PlaybackAccess.Unresolved),
            ),
        )
        val encoded = PlaybackSessionBundleCodec.encodePlayQueue(listOf(seed, seed), startIndex = 1)

        val decoded = PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, encoded)
            as PlaybackDomainCommandPayload.PlayQueue

        assertEquals(1, decoded.startIndex)
        assertEquals(listOf("same-song", "same-song"), decoded.entries.map { it.song.id })
        assertTrue(decoded.entries.all { it.song.playbackAccess is PlaybackAccess.Unresolved })
        val generated = decoded.entries.map(PlaybackQueueSeed::newOccurrence)
        assertNotEquals(generated[0].occurrenceId, generated[1].occurrenceId)
        assertNotEquals("incoming-id", generated[0].occurrenceId.value)
    }

    @Test
    fun malformedOrWrongVersionBundleIsRejected() {
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, Bundle()))
        assertNull(
            PlaybackSessionBundleCodec.decodeCommand(
                PlaybackSessionContract.PLAY_QUEUE,
                PlaybackSessionBundleCodec.encodeNoPayload(),
            ),
        )
        val negativeDuration = PlaybackQueueSeed.from(entry("bad-duration")).copy(
            song = entry("bad-duration").song.copy(durationMs = -1L),
        )
        assertNull(
            PlaybackSessionBundleCodec.decodeCommand(
                PlaybackSessionContract.PLAY_QUEUE,
                PlaybackSessionBundleCodec.encodePlayQueue(listOf(negativeDuration), 0),
            ),
        )
    }

    @Test
    fun structuralSnapshotRoundTripsQueueIdentityProvenanceModeAndErrorWithoutPosition() {
        val entry = entry("occurrence-1")
        val original = PlaybackEngineSnapshot(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            favoriteWriteMetadata = favoriteMetadata(),
            playbackMode = PlaybackMode.Shuffle,
            phase = PlaybackPhase.Error,
            error = PlaybackError.SourceUnavailable("not ready"),
        )

        val decoded = PlaybackSessionBundleCodec.decodeSnapshot(
            PlaybackSessionBundleCodec.encodeSnapshot(original),
        )

        assertEquals(entry, decoded?.queueEntries?.single())
        assertEquals(entry.occurrenceId, decoded?.currentOccurrenceId)
        assertEquals(favoriteMetadata(), decoded?.favoriteWriteMetadata)
        assertEquals(PlaybackMode.Shuffle, decoded?.playbackMode)
        assertTrue(decoded?.error is PlaybackError.SourceUnavailable)
    }

    @Test
    fun favoriteWriteMetadataFailsClosedWhenTupleIsIncompleteOrOccurrenceBindingIsWrong() {
        val entry = entry("occurrence-1")
        val original = PlaybackEngineSnapshot(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            favoriteWriteMetadata = favoriteMetadata(),
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
        )

        listOf(
            "favorite_hash",
            "favorite_timelen_ms",
            "favorite_size_bytes",
            "favorite_bitrate",
        ).forEach { key ->
            val incomplete = PlaybackSessionBundleCodec.encodeSnapshot(original).apply { remove(key) }
            assertNull(PlaybackSessionBundleCodec.decodeSnapshot(incomplete))
        }

        val wrongOccurrence = PlaybackSessionBundleCodec.encodeSnapshot(original).apply {
            putString("favorite_occurrence_id", "different-occurrence")
        }
        assertNull(PlaybackSessionBundleCodec.decodeSnapshot(wrongOccurrence))
    }

    @Test
    fun malformedStructuralSnapshotIsRejectedAtomically() {
        val original = PlaybackEngineSnapshot(
            queueEntries = listOf(entry("occurrence-1")),
            currentQueueIndex = 0,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
        )
        val malformed = PlaybackSessionBundleCodec.encodeSnapshot(original).apply {
            remove("mode")
        }

        assertNull(PlaybackSessionBundleCodec.decodeSnapshot(malformed))
    }

    @Test
    fun structuralSnapshotVersionMismatchIsRejected() {
        val original = PlaybackEngineSnapshot(
            queueEntries = listOf(entry("occurrence-1")),
            currentQueueIndex = 0,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
        )
        val wrongVersion = PlaybackSessionBundleCodec.encodeSnapshot(original).apply {
            putInt("schema_version", PlaybackSessionContract.SCHEMA_VERSION + 1)
        }

        assertNull(PlaybackSessionBundleCodec.decodeSnapshot(wrongVersion))
    }

    private fun entry(occurrenceId: String): PlaybackQueueEntry = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrenceId),
        song = Song(
            id = "same-song",
            hash = null,
            title = "Stage 2",
            artist = "Samoyed",
            album = null,
            artworkUrl = null,
            durationMs = 1_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Free,
        ),
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.DeterministicDemo("stage2/sample.mp3"),
    )

    private fun favoriteMetadata() = RemoteFavoriteWriteMetadata(
        providerHash = "provider-hash",
        timelenMs = 60_000L,
        sizeBytes = 1_234_567L,
        providerBitrate = 320_000,
    )
}
