package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal sealed interface RemotePlaybackSourceState {
    data object Unresolved : RemotePlaybackSourceState
    data class Resolving(val attemptId: Long) : RemotePlaybackSourceState
    data class Resolved(val source: RemotePlayableSource) : RemotePlaybackSourceState
    data class Failed(val failure: RemotePlaybackSourceFailure) : RemotePlaybackSourceState
}

internal class RemotePlaybackSourceStateMachine(
    private val scope: CoroutineScope,
    private val repository: RemotePlaybackSourceRepository,
    private val requestedQualityProvider: () -> AudioQuality = { AudioQuality.Standard },
) {
    private data class SourceSlot(
        var state: RemotePlaybackSourceState = RemotePlaybackSourceState.Unresolved,
        var lastAttemptId: Long = 0L,
    )

    private data class ActiveJob(
        val attemptId: Long,
        val job: Job,
    )

    private val sourceSlots = mutableMapOf<PlaybackQueueEntryId, SourceSlot>()
    private val activeJobs = mutableMapOf<PlaybackQueueEntryId, ActiveJob>()
    private var queueByOccurrence = emptyMap<PlaybackQueueEntryId, PlaybackQueueEntry>()
    private var currentOccurrenceId: PlaybackQueueEntryId? = null
    private var stateObserver: (() -> Unit)? = null

    fun setStateObserver(observer: (() -> Unit)?) {
        stateObserver = observer
    }

    fun reconcile(entries: List<PlaybackQueueEntry>, currentOccurrenceId: PlaybackQueueEntryId?) {
        val nextQueue = entries.associateBy(PlaybackQueueEntry::occurrenceId)
        val nextCurrent = currentOccurrenceId?.takeIf(nextQueue::containsKey)
        val previousCurrent = this.currentOccurrenceId

        sourceSlots.keys.toList().forEach { occurrenceId ->
            val entry = nextQueue[occurrenceId]
            if (entry == null || !entry.requiresRemoteSourceResolution()) {
                removeSlot(occurrenceId)
            }
        }

        if (previousCurrent != null && previousCurrent != nextCurrent) {
            val previousEntry = nextQueue[previousCurrent]
            if (previousEntry != null && previousEntry.requiresRemoteSourceResolution()) {
                abandonResolving(previousCurrent)
            }
        }

        queueByOccurrence = nextQueue
        this.currentOccurrenceId = nextCurrent

        val currentEntry = nextCurrent?.let(nextQueue::get)
        if (currentEntry != null && currentEntry.requiresRemoteSourceResolution()) {
            val slot = sourceSlots.getOrPut(nextCurrent) { SourceSlot() }
            if (previousCurrent != nextCurrent && slot.state.isRetryable()) {
                startResolution(nextCurrent, slot)
            }
        }
    }

    fun onReselected(occurrenceId: PlaybackQueueEntryId): Boolean {
        if (occurrenceId != currentOccurrenceId) return false
        val entry = queueByOccurrence[occurrenceId]?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution) ?: return false
        val slot = sourceSlots.getOrPut(entry.occurrenceId) { SourceSlot() }
        return if (slot.state.isRetryable()) startResolution(entry.occurrenceId, slot) else false
    }

    fun onPlayRequested(): Boolean {
        val occurrenceId = currentOccurrenceId ?: return false
        val entry = queueByOccurrence[occurrenceId]?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution) ?: return false
        val slot = sourceSlots.getOrPut(entry.occurrenceId) { SourceSlot() }
        return if (slot.state.isRetryable()) startResolution(entry.occurrenceId, slot) else false
    }

    fun stateFor(occurrenceId: PlaybackQueueEntryId): RemotePlaybackSourceState? = sourceSlots[occurrenceId]?.state

    fun attemptIdFor(occurrenceId: PlaybackQueueEntryId): Long? = sourceSlots[occurrenceId]?.lastAttemptId

    fun release() {
        activeJobs.values.forEach { it.job.cancel() }
        activeJobs.clear()
        sourceSlots.clear()
        queueByOccurrence = emptyMap()
        currentOccurrenceId = null
        stateObserver = null
    }

    private fun startResolution(occurrenceId: PlaybackQueueEntryId, slot: SourceSlot): Boolean {
        if (slot.state is RemotePlaybackSourceState.Resolving || slot.state is RemotePlaybackSourceState.Resolved) return false
        val entry = queueByOccurrence[occurrenceId]
            ?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution)
            ?: return false
        if (currentOccurrenceId != occurrenceId) return false

        val attemptId = slot.lastAttemptId + 1L
        slot.lastAttemptId = attemptId
        val catalogRef = RemoteCatalogRef.parseCanonicalId(entry.song.id)
            ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Song }
        if (catalogRef == null) {
            slot.state = RemotePlaybackSourceState.Failed(
                RemotePlaybackSourceFailure.InvalidSource("Malformed canonical remote song identity."),
            )
            return true
        }

        val request = RemotePlaybackSourceRequest(
            catalogRef = catalogRef,
            fileHash = entry.song.hash,
            playbackAccess = entry.song.playbackAccess,
            requestedQuality = requestedQualityProvider(),
        )
        slot.state = RemotePlaybackSourceState.Resolving(attemptId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                repository.resolve(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.Unknown())
            }
            acceptResult(occurrenceId, attemptId, result)
            val active = activeJobs[occurrenceId]
            if (active?.attemptId == attemptId) activeJobs.remove(occurrenceId)
        }
        activeJobs[occurrenceId] = ActiveJob(attemptId, job)
        job.start()
        return true
    }

    private fun acceptResult(
        occurrenceId: PlaybackQueueEntryId,
        attemptId: Long,
        result: RemotePlaybackSourceResult,
    ) {
        val entry = queueByOccurrence[occurrenceId] ?: return
        val slot = sourceSlots[occurrenceId] ?: return
        val resolving = slot.state as? RemotePlaybackSourceState.Resolving ?: return
        if (!entry.requiresRemoteSourceResolution() || currentOccurrenceId != occurrenceId || resolving.attemptId != attemptId) return

        slot.state = when (result) {
            is RemotePlaybackSourceResult.Success -> RemotePlaybackSourceState.Resolved(result.source)
            is RemotePlaybackSourceResult.Failure -> RemotePlaybackSourceState.Failed(result.failure)
        }
        stateObserver?.invoke()
    }

    private fun abandonResolving(occurrenceId: PlaybackQueueEntryId) {
        val slot = sourceSlots[occurrenceId] ?: return
        if (slot.state !is RemotePlaybackSourceState.Resolving) return
        activeJobs.remove(occurrenceId)?.job?.cancel()
        slot.state = RemotePlaybackSourceState.Unresolved
    }

    private fun removeSlot(occurrenceId: PlaybackQueueEntryId) {
        activeJobs.remove(occurrenceId)?.job?.cancel()
        sourceSlots.remove(occurrenceId)
    }
}

internal fun PlaybackQueueEntry.requiresRemoteSourceResolution(): Boolean =
    source == PlaybackQueueSource.RemoteCatalog && sourceContext == PlaybackSourceContext.RemoteResolution

private fun RemotePlaybackSourceState.isRetryable(): Boolean =
    this is RemotePlaybackSourceState.Unresolved || this is RemotePlaybackSourceState.Failed

internal fun RemotePlaybackSourceState?.isRemoteSourcePreparing(): Boolean =
    this is RemotePlaybackSourceState.Unresolved || this is RemotePlaybackSourceState.Resolving

internal fun RemotePlaybackSourceState?.remotePlaybackErrorOrNull(): PlaybackError? =
    (this as? RemotePlaybackSourceState.Failed)?.failure?.toPlaybackError()

internal fun RemotePlaybackSourceFailure.toPlaybackError(): PlaybackError = when (this) {
    is RemotePlaybackSourceFailure.InvalidSource -> PlaybackError.UnsupportedSource("Remote playback source is unsupported.")
    is RemotePlaybackSourceFailure.Transport -> PlaybackError.SourceUnavailable("Remote playback source is unavailable.")
    RemotePlaybackSourceFailure.DeviceValidationRequired -> PlaybackError.SourceUnavailable("Remote playback source requires device validation.")
    RemotePlaybackSourceFailure.AuthRequired -> PlaybackError.SourceUnavailable("Remote playback source requires authentication.")
    RemotePlaybackSourceFailure.VipRequired -> PlaybackError.SourceUnavailable("Remote playback requires VIP access.")
    RemotePlaybackSourceFailure.AccessDenied -> PlaybackError.SourceUnavailable("Remote playback access was denied.")
    is RemotePlaybackSourceFailure.Unavailable -> PlaybackError.SourceUnavailable("Remote playback source is unavailable.")
    RemotePlaybackSourceFailure.SourceMissing -> PlaybackError.SourceUnavailable("Remote playback source is unavailable.")
    RemotePlaybackSourceFailure.InvalidResponse -> PlaybackError.SourceUnavailable("Remote playback source returned an invalid response.")
    is RemotePlaybackSourceFailure.ProtocolFailure -> PlaybackError.SourceUnavailable("Remote playback source protocol failed.")
    is RemotePlaybackSourceFailure.Unknown -> PlaybackError.SourceUnavailable("Remote playback source is unavailable.")
}
