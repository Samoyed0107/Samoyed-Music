package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSeekDraftTest {
    @Test fun previewDoesNotCommitUntilReleaseAndCommitsOnlyOnce() {
        val state = state()
        val draft = PlayerSeekDraft()
        draft.preview(state, 0.2f)
        draft.preview(state, 0.8f)
        assertTrue(draft.isDragging)
        assertEquals(144_000L, draft.displayedPositionMs(state))
        assertNull(draft.pendingPositionMs)
        assertEquals(144_000L, draft.finish(state))
        assertNull(draft.finish(state))
        assertEquals(144_000L, draft.displayedPositionMs(state))
        draft.reconcile(state.copy(positionMs = 144_000L))
        assertNull(draft.pendingPositionMs)
    }

    @Test fun dragByClampsToBothEndsAndCancelDoesNotCommit() {
        val state = state()
        val draft = PlayerSeekDraft()
        draft.start(state, 0.5f)
        draft.dragBy(state, -1f)
        assertEquals(0L, draft.displayedPositionMs(state))
        draft.dragBy(state, 2f)
        assertEquals(180_000L, draft.displayedPositionMs(state))
        draft.cancel()
        assertNull(draft.finish(state))
        assertEquals(1_000L, draft.displayedPositionMs(state))
    }

    @Test fun occurrenceChangeAbortsOldDragAndCannotSeekNewSong() {
        val state = state()
        val changed = state("next")
        val draft = PlayerSeekDraft()
        draft.preview(state, 0.75f)
        draft.reconcile(changed)
        draft.preview(changed, 0.8f)
        assertFalse(draft.isDragging)
        assertNull(draft.finish(changed))
        draft.preview(changed, 0.25f)
        assertEquals(45_000L, draft.finish(changed))
    }

    @Test fun durationChangeAbortsDragAndPendingCannotStickAfterTrackChange() {
        val state = state()
        val draft = PlayerSeekDraft()
        draft.preview(state, 0.8f)
        assertNull(draft.finish(state.copy(durationMs = 90_000L)))
        draft.preview(state, 0.5f)
        assertEquals(90_000L, draft.finish(state))
        draft.reconcile(state("next"))
        assertNull(draft.pendingPositionMs)
    }

    @Test fun rapidRepeatedSeekKeepsNewestPendingTargetUntilPlayerAcks() {
        val state = state()
        val draft = PlayerSeekDraft()
        draft.preview(state, 0.7f)
        draft.finish(state)
        draft.reconcile(state.copy(positionMs = 1_300L))
        assertEquals(126_000L, draft.pendingPositionMs)
        draft.preview(state, 0.3f)
        assertEquals(54_000L, draft.finish(state))
        draft.clearPendingIf(126_000L)
        assertEquals(54_000L, draft.pendingPositionMs)
        draft.clearPendingIf(54_000L)
        assertNull(draft.pendingPositionMs)
    }

    private fun state(occurrence: String = "current"): PlayerUiState {
        val song = Song(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "22",
            ).canonicalId(),
            hash = "0123456789abcdef0123456789abcdef",
            title = "Seek test", artist = "Artist", album = null, artworkUrl = null,
            durationMs = 180_000L, quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Unresolved, providerAlbumAudioId = "22",
        )
        return PlayerUiState(
            queueEntries = listOf(PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId(occurrence),
                song = song,
                source = PlaybackQueueSource.RemoteCatalog,
            )),
            currentQueueIndex = 0,
            isPlaying = true,
            positionMs = 1_000L,
            durationMs = 180_000L,
            bufferedPositionMs = 2_000L,
            playbackMode = PlaybackMode.Sequential,
            playbackPhase = PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = false,
            hasNext = false,
            qualityInfo = null,
        )
    }
}
