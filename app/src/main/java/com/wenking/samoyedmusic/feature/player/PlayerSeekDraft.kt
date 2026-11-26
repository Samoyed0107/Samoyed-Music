package com.wenking.samoyedmusic.feature.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Local preview for one progress control; never issues a player seek itself. */
internal class PlayerSeekDraft {
    private var occurrence: PlaybackQueueEntryId? = null
    private var durationMs: Long = 0L
    private var suppressUntilRelease = false
    var isDragging by mutableStateOf(false)
        private set
    var previewPositionMs by mutableLongStateOf(0L)
        private set
    var pendingPositionMs by mutableStateOf<Long?>(null)
        private set

    fun start(state: PlayerUiState, fraction: Float) {
        val current = state.currentOccurrence?.occurrenceId ?: return
        if (state.durationMs <= 0L || suppressUntilRelease) return
        occurrence = current
        durationMs = state.durationMs
        pendingPositionMs = null
        isDragging = true
        update(fraction)
    }

    fun preview(state: PlayerUiState, fraction: Float) {
        if (!isDragging && !suppressUntilRelease) start(state, fraction)
        else if (isDragging) {
            if (validFor(state)) update(fraction) else invalidateGesture()
        }
    }

    fun dragBy(state: PlayerUiState, fractionDelta: Float) {
        if (!isDragging) return
        if (!validFor(state)) {
            invalidateGesture()
            return
        }
        update(previewPositionMs.toFloat() / durationMs + fractionDelta)
    }

    fun finish(state: PlayerUiState): Long? {
        if (!isDragging) {
            suppressUntilRelease = false
            return null
        }
        val target = if (isDragging && validFor(state)) previewPositionMs else null
        isDragging = false
        suppressUntilRelease = false
        pendingPositionMs = target
        occurrence = if (target == null) null else state.currentOccurrence?.occurrenceId
        durationMs = if (target == null) 0L else state.durationMs
        return target
    }

    fun cancel() {
        isDragging = false
        suppressUntilRelease = false
        pendingPositionMs = null
        occurrence = null
    }

    fun reconcile(state: PlayerUiState) {
        if (isDragging && !validFor(state)) invalidateGesture()
        val pending = pendingPositionMs ?: return
        if (!validFor(state) || abs(state.currentPositionMs - pending) <= 1000L) {
            pendingPositionMs = null
        }
    }

    fun clearPendingIf(target: Long) {
        if (!isDragging && pendingPositionMs == target) pendingPositionMs = null
    }

    fun displayedPositionMs(state: PlayerUiState): Long =
        (if (isDragging) previewPositionMs else pendingPositionMs ?: state.currentPositionMs)
            .coerceIn(0L, state.durationMs.coerceAtLeast(0L))

    private fun validFor(state: PlayerUiState): Boolean =
        occurrence != null && occurrence == state.currentOccurrence?.occurrenceId &&
            durationMs > 0L && durationMs == state.durationMs

    private fun update(fraction: Float) {
        if (fraction.isFinite()) {
            previewPositionMs = (fraction.coerceIn(0f, 1f) * durationMs).toLong()
        }
    }

    private fun invalidateGesture() {
        isDragging = false
        pendingPositionMs = null
        occurrence = null
        suppressUntilRelease = true
    }
}

@Composable
internal fun rememberPlayerSeekDraft(state: PlayerUiState): PlayerSeekDraft {
    val draft = remember { PlayerSeekDraft() }
    SideEffect { draft.reconcile(state) }
    val pending = draft.pendingPositionMs
    LaunchedEffect(pending) {
        if (pending != null) {
            delay(1800L)
            draft.clearPendingIf(pending)
        }
    }
    return draft
}
