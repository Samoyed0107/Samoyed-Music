package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttemptRegistry
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticSourceKind
import com.wenking.samoyedmusic.diagnostics.PlaybackHashAlias
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.RankPlaybackDiagnosticRegistry
import com.wenking.samoyedmusic.diagnostics.classifyHash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface RemotePlaybackSourceState {
    data object Unresolved : RemotePlaybackSourceState
    data class Resolving(val attemptId: Long) : RemotePlaybackSourceState
    data class Resolved(val source: RemotePlayableSource) : RemotePlaybackSourceState
    data class Failed(
        val failure: RemotePlaybackSourceFailure,
        val permitsNetworkRecovery: Boolean = failure is RemotePlaybackSourceFailure.Transport && failure.automaticRecoveryAllowed &&
            failure.error in setOf(com.wenking.samoyedmusic.core.remote.RemoteDataError.Network,
                com.wenking.samoyedmusic.core.remote.RemoteDataError.Timeout),
    ) : RemotePlaybackSourceState
}

internal data class OccurrencePlaybackQualityOverride(
    val occurrenceId: PlaybackQueueEntryId,
    val requestedQuality: AudioQuality,
) {
    init {
        require(requestedQuality in AudioQuality.providerRequestable) {
            "Occurrence playback quality override must be provider-requestable"
        }
    }
}

internal data class RemotePlaybackQualitySwitchCandidate(
    val occurrenceId: PlaybackQueueEntryId,
    val attemptId: Long,
    val requestedQuality: AudioQuality,
    val source: RemotePlayableSource,
)

internal class RemotePlaybackSourceStateMachine(
    private val scope: CoroutineScope,
    private val repository: RemotePlaybackSourceRepository,
    private val requestedQualityProvider: () -> AudioQuality = { AudioQuality.Standard },
) {
    private data class SourceSlot(
        var state: RemotePlaybackSourceState = RemotePlaybackSourceState.Unresolved,
        var lastAttemptId: Long = 0L,
        var favoriteWriteMetadataFenced: Boolean = false,
        var automaticFreshSourceRetryCount: Int = 0,
        var pendingFreshSourceRetryFromAttemptId: Long? = null,
        var lastRequest: RemotePlaybackSourceRequest? = null,
    )

    private data class ActiveJob(
        val attemptId: Long,
        val runtimeAttemptToken: Long,
        val authorityBinding: KugouRemoteBinding?,
        val job: Job,
    )

    private data class PendingQualitySwitch(
        val attemptId: Long,
        val runtimeAttemptToken: Long,
        val requestedQuality: AudioQuality,
        var candidate: RemotePlaybackQualitySwitchCandidate? = null,
    )

    private val sourceSlots = mutableMapOf<PlaybackQueueEntryId, SourceSlot>()
    private val activeJobs = mutableMapOf<PlaybackQueueEntryId, ActiveJob>()
    private val occurrenceOverrides = mutableMapOf<PlaybackQueueEntryId, OccurrencePlaybackQualityOverride>()
    private val pendingQualitySwitches = mutableMapOf<PlaybackQueueEntryId, PendingQualitySwitch>()
    private val retiredSourceOccurrences = mutableSetOf<PlaybackQueueEntryId>()
    private var queueByOccurrence = emptyMap<PlaybackQueueEntryId, PlaybackQueueEntry>()
    private var currentOccurrenceId: PlaybackQueueEntryId? = null
    private var stateObserver: (() -> Unit)? = null
    private var nextRuntimeAttemptToken: Long = 0L

    fun setStateObserver(observer: (() -> Unit)?) {
        stateObserver = observer
    }

    fun reconcile(entries: List<PlaybackQueueEntry>, currentOccurrenceId: PlaybackQueueEntryId?) {
        val nextQueue = entries.associateBy(PlaybackQueueEntry::occurrenceId)
        val nextCurrent = currentOccurrenceId?.takeIf(nextQueue::containsKey)
        val previousCurrent = this.currentOccurrenceId
        val authorityChanged = nextQueue.keys.filterTo(mutableSetOf()) { occurrenceId ->
            val previous = queueByOccurrence[occurrenceId] ?: return@filterTo false
            previous.remoteExecutionAuthorityDiffersFrom(nextQueue.getValue(occurrenceId))
        }

        authorityChanged.forEach(::removeSlot)

        sourceSlots.keys.toList().forEach { occurrenceId ->
            val entry = nextQueue[occurrenceId]
            if (entry == null || !entry.requiresRemoteSourceResolution()) {
                removeSlot(occurrenceId)
            }
        }

        if (previousCurrent != null && previousCurrent != nextCurrent) {
            clearOccurrenceOverrideAndPendingSwitch(previousCurrent)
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
            if ((previousCurrent != nextCurrent || nextCurrent in authorityChanged) && slot.state.isRetryable()) {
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
        if (slot.state is RemotePlaybackSourceState.Failed) {
            // A user Play is a new manual recovery cycle. Automatic attempts never reset this budget.
            slot.automaticFreshSourceRetryCount = 0
            slot.pendingFreshSourceRetryFromAttemptId = null
        }
        return if (slot.state.isRetryable()) startResolution(entry.occurrenceId, slot) else false
    }

    fun onMediaRetryRequested(occurrenceId: PlaybackQueueEntryId, refreshSource: Boolean, manual: Boolean = true): Boolean {
        if (occurrenceId != currentOccurrenceId) return false
        val slot = sourceSlots[occurrenceId] ?: return false
        val state = slot.state
        if (state !is RemotePlaybackSourceState.Resolved && state !is RemotePlaybackSourceState.Failed) return false
        pendingQualitySwitches[occurrenceId]?.let { rollbackQualitySwitch(occurrenceId, it.attemptId) }
        if (!refreshSource) return true

        if (manual && state is RemotePlaybackSourceState.Failed) {
            slot.automaticFreshSourceRetryCount = 0
            slot.pendingFreshSourceRetryFromAttemptId = null
        }
        val previousRequest = slot.lastRequest?.let { request ->
            val playingQuality = (state as? RemotePlaybackSourceState.Resolved)?.source?.resolvedQuality
                ?.takeIf { it in AudioQuality.providerRequestable }
            if (playingQuality == null) request else request.copy(requestedQuality = playingQuality)
        }
        slot.state = RemotePlaybackSourceState.Unresolved
        return startResolution(occurrenceId, slot, previousRequest = previousRequest)
    }

    fun admitFreshSourceOpenFailure(
        occurrenceId: PlaybackQueueEntryId,
        expectedAttemptId: Long,
        failureKind: RemoteSourceOpenFailureKind,
    ): FreshSourceRecoveryAdmission {
        if (failureKind != RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF) {
            return FreshSourceRecoveryAdmission.Rejected
        }
        if (occurrenceId != currentOccurrenceId) return FreshSourceRecoveryAdmission.Rejected
        val entry = queueByOccurrence[occurrenceId]
            ?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution)
            ?: return FreshSourceRecoveryAdmission.Rejected
        if (entry.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) {
            return FreshSourceRecoveryAdmission.Rejected
        }
        val slot = sourceSlots[occurrenceId] ?: return FreshSourceRecoveryAdmission.Rejected
        if (slot.state !is RemotePlaybackSourceState.Resolved) return FreshSourceRecoveryAdmission.Rejected
        if (
            slot.lastAttemptId != expectedAttemptId ||
            pendingQualitySwitches.containsKey(occurrenceId) ||
            slot.pendingFreshSourceRetryFromAttemptId != null
        ) {
            return FreshSourceRecoveryAdmission.Rejected
        }
        // The DataSource tags Header EOF only while its guard is current. Media3 owns its period
        // until a terminal error is relevant to playback; the registry then fences generation and
        // attempt on the application thread. Native error handling may already have released the
        // source and retired its guard, which must not revoke this correctly attributed failure.
        slot.favoriteWriteMetadataFenced = true
        if (slot.automaticFreshSourceRetryCount >= MAX_AUTOMATIC_FRESH_SOURCE_RETRIES) {
            slot.pendingFreshSourceRetryFromAttemptId = null
            slot.state = RemotePlaybackSourceState.Failed(
                RemotePlaybackSourceFailure.Unavailable("Remote source terminated before an HTTP response."),
                permitsNetworkRecovery = true, // Proven typed Header EOF, never arbitrary Unavailable.
            )
            retiredSourceOccurrences += occurrenceId
            stateObserver?.invoke()
            return FreshSourceRecoveryAdmission.Exhausted
        }
        slot.automaticFreshSourceRetryCount += 1
        slot.pendingFreshSourceRetryFromAttemptId = expectedAttemptId
        return FreshSourceRecoveryAdmission.Accepted(occurrenceId, expectedAttemptId)
    }

    fun startAdmittedFreshSourceRetry(
        occurrenceId: PlaybackQueueEntryId,
        failedAttemptId: Long,
    ): Boolean {
        if (occurrenceId != currentOccurrenceId) return false
        val entry = queueByOccurrence[occurrenceId]
            ?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution)
            ?: return false
        val slot = sourceSlots[occurrenceId] ?: return false
        val previousState = slot.state as? RemotePlaybackSourceState.Resolved ?: return false
        if (
            slot.pendingFreshSourceRetryFromAttemptId != failedAttemptId ||
            slot.lastAttemptId != failedAttemptId ||
            pendingQualitySwitches.containsKey(occurrenceId) ||
            entry.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)
        ) {
            return false
        }
        slot.pendingFreshSourceRetryFromAttemptId = null
        slot.state = RemotePlaybackSourceState.Unresolved
        val started = startResolution(occurrenceId, slot)
        if (!started) {
            slot.state = previousState
            slot.pendingFreshSourceRetryFromAttemptId = failedAttemptId
        }
        return started
    }

    fun automaticFreshSourceRetryCountFor(occurrenceId: PlaybackQueueEntryId): Int =
        sourceSlots[occurrenceId]?.automaticFreshSourceRetryCount ?: 0

    /** A new budget follows proven playback of the recovered source, never just resolve/READY. */
    fun confirmFreshSourceRecovery(occurrenceId: PlaybackQueueEntryId, expectedAttemptId: Long) {
        if (occurrenceId != currentOccurrenceId) return
        val slot = sourceSlots[occurrenceId] ?: return
        val source = (slot.state as? RemotePlaybackSourceState.Resolved)?.source ?: return
        if (slot.lastAttemptId != expectedAttemptId || slot.pendingFreshSourceRetryFromAttemptId != null ||
            source.guard?.isCurrent() == false
        ) return
        slot.automaticFreshSourceRetryCount = 0
    }

    fun expireInvalidSources(shouldInspect: (PlaybackQueueEntryId) -> Boolean = { true }) {
        var changed = false
        sourceSlots.forEach { (id, slot) ->
            val resolved = slot.state as? RemotePlaybackSourceState.Resolved
            if (resolved?.source?.guard?.isCurrent() == false && shouldInspect(id)) {
                slot.state = RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.AccessDenied)
                slot.favoriteWriteMetadataFenced = true
                retiredSourceOccurrences += id
                changed = true
            }
        }
        if (changed) stateObserver?.invoke()
    }

    fun takeRetiredSourceOccurrences(): Set<PlaybackQueueEntryId> =
        retiredSourceOccurrences.toSet().also { retiredSourceOccurrences.clear() }

    fun stateFor(occurrenceId: PlaybackQueueEntryId): RemotePlaybackSourceState? = sourceSlots[occurrenceId]?.state

    fun favoriteWriteMetadataFor(occurrenceId: PlaybackQueueEntryId): RemoteFavoriteWriteMetadata? {
        if (occurrenceId != currentOccurrenceId) return null
        val slot = sourceSlots[occurrenceId]?.takeUnless { it.favoriteWriteMetadataFenced } ?: return null
        return (slot.state as? RemotePlaybackSourceState.Resolved)?.source
            ?.takeUnless { it.guard?.isCurrent() == false }
            ?.favoriteWriteMetadata
    }

    fun attemptIdFor(occurrenceId: PlaybackQueueEntryId): Long? = sourceSlots[occurrenceId]?.lastAttemptId

    fun overrideFor(occurrenceId: PlaybackQueueEntryId): OccurrencePlaybackQualityOverride? =
        occurrenceOverrides[occurrenceId]

    fun effectiveRequestedQualityFor(occurrenceId: PlaybackQueueEntryId): AudioQuality =
        negotiatePlaybackQuality(
            occurrenceOverrides[occurrenceId]?.requestedQuality ?: requestedQualityProvider(),
            queueByOccurrence[occurrenceId]?.remoteBinding?.provenance,
        )

    fun pendingQualitySwitchCandidateFor(
        occurrenceId: PlaybackQueueEntryId,
    ): RemotePlaybackQualitySwitchCandidate? = pendingQualitySwitches[occurrenceId]?.candidate

    fun requestQualitySwitch(occurrenceId: PlaybackQueueEntryId, requestedQuality: AudioQuality): Boolean {
        if (requestedQuality !in AudioQuality.providerRequestable || occurrenceId != currentOccurrenceId) return false
        val entry = queueByOccurrence[occurrenceId]
            ?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution)
            ?: return false
        if (!entry.isEligibleForCurrentRemoteQualitySwitch()) return false
        val slot = sourceSlots[occurrenceId] ?: return false
        if (slot.state !is RemotePlaybackSourceState.Resolved) return false
        val request = requestFor(entry, requestedQuality, RemotePlaybackQualityIntent.EXACT_MANUAL) ?: return false

        val attemptId = slot.lastAttemptId + 1L
        slot.lastAttemptId = attemptId
        val runtimeAttemptToken = newRuntimeAttemptToken()
        activeJobs.remove(occurrenceId)?.job?.cancel()
        pendingQualitySwitches[occurrenceId] =
            PendingQualitySwitch(attemptId, runtimeAttemptToken, requestedQuality)
        slot.favoriteWriteMetadataFenced = true
        stateObserver?.invoke()
        val diagnosticAttempt = beginDiagnosticAttempt(occurrenceId, entry, request)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                withContext(diagnosticAttempt) { repository.resolve(request) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.Unknown())
            }
            acceptQualitySwitchResult(occurrenceId, attemptId, runtimeAttemptToken, result)
            val active = activeJobs[occurrenceId]
            if (active?.runtimeAttemptToken == runtimeAttemptToken) activeJobs.remove(occurrenceId)
        }
        activeJobs[occurrenceId] = ActiveJob(attemptId, runtimeAttemptToken, entry.remoteBinding, job)
        job.start()
        return true
    }

    fun commitQualitySwitch(occurrenceId: PlaybackQueueEntryId, attemptId: Long): Boolean {
        if (occurrenceId != currentOccurrenceId) return false
        val entry = queueByOccurrence[occurrenceId]
            ?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution)
            ?: return false
        val slot = sourceSlots[entry.occurrenceId] ?: return false
        if (slot.state !is RemotePlaybackSourceState.Resolved) return false
        val pending = pendingQualitySwitches[occurrenceId]?.takeIf { it.attemptId == attemptId } ?: return false
        val candidate = pending.candidate ?: return false
        if ((entry.remoteBinding?.provenance == KugouBackendProvenance.Known(KugouBackend.LITE) &&
                candidate.source.resolvedQuality != pending.requestedQuality) ||
            candidate.source.guard?.let { it.exactUri != candidate.source.uri || !it.isCurrent() } == true
        ) {
            rollbackQualitySwitch(occurrenceId, attemptId)
            return false
        }
        slot.state = RemotePlaybackSourceState.Resolved(candidate.source)
        slot.lastRequest = requestFor(entry, pending.requestedQuality, RemotePlaybackQualityIntent.EXACT_MANUAL)
        slot.favoriteWriteMetadataFenced = false
        occurrenceOverrides[occurrenceId] = OccurrencePlaybackQualityOverride(occurrenceId, pending.requestedQuality)
        pendingQualitySwitches.remove(occurrenceId)
        return true
    }

    fun rollbackQualitySwitch(occurrenceId: PlaybackQueueEntryId, attemptId: Long): Boolean {
        val pending = pendingQualitySwitches[occurrenceId]?.takeIf { it.attemptId == attemptId } ?: return false
        pendingQualitySwitches.remove(occurrenceId)
        if (queueByOccurrence[occurrenceId]?.remoteBinding?.provenance ==
            KugouBackendProvenance.Known(KugouBackend.LITE)
        ) {
            sourceSlots[occurrenceId]?.takeIf { it.state is RemotePlaybackSourceState.Resolved }
                ?.favoriteWriteMetadataFenced = false
        }
        activeJobs[occurrenceId]?.takeIf {
            it.attemptId == pending.attemptId &&
                it.runtimeAttemptToken == pending.runtimeAttemptToken
        }?.let { active ->
            activeJobs.remove(occurrenceId)
            active.job.cancel()
        }
        return true
    }

    fun release() {
        retiredSourceOccurrences.clear()
        activeJobs.values.forEach { it.job.cancel() }
        activeJobs.clear()
        sourceSlots.clear()
        occurrenceOverrides.clear()
        pendingQualitySwitches.clear()
        queueByOccurrence.keys.forEach {
            PlaybackDiagnosticAttemptRegistry.remove(it.value)
            RankPlaybackDiagnosticRegistry.removeOccurrence(it.value)
        }
        queueByOccurrence = emptyMap()
        currentOccurrenceId = null
        stateObserver = null
    }

    private fun startResolution(
        occurrenceId: PlaybackQueueEntryId,
        slot: SourceSlot,
        previousRequest: RemotePlaybackSourceRequest? = null,
    ): Boolean {
        if (slot.state is RemotePlaybackSourceState.Resolving || slot.state is RemotePlaybackSourceState.Resolved) return false
        val entry = queueByOccurrence[occurrenceId]
            ?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution)
            ?: return false
        if (currentOccurrenceId != occurrenceId) return false
        if (entry.remoteBinding == null) {
            slot.state = RemotePlaybackSourceState.Failed(
                RemotePlaybackSourceFailure.Unavailable("Playback backend is unavailable."),
            )
            slot.favoriteWriteMetadataFenced = true
            stateObserver?.invoke()
            return true
        }

        val attemptId = slot.lastAttemptId + 1L
        slot.lastAttemptId = attemptId
        val runtimeAttemptToken = newRuntimeAttemptToken()
        slot.favoriteWriteMetadataFenced = true
        val qualityOverride = occurrenceOverrides[occurrenceId]
        val preferredQuality = qualityOverride?.requestedQuality ?: requestedQualityProvider()
        val effectiveQuality = qualityOverride?.requestedQuality ?: effectiveRequestedQualityFor(occurrenceId)
        val qualityIntent = if (qualityOverride != null) {
            RemotePlaybackQualityIntent.EXACT_MANUAL
        } else {
            RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK
        }
        val request = previousRequest ?: requestFor(entry, effectiveQuality, qualityIntent)
        slot.lastRequest = request
        val diagnosticAttempt = beginDiagnosticAttempt(occurrenceId, entry, request)
        if (entry.remoteBinding?.provenance == KugouBackendProvenance.Known(KugouBackend.LITE)) {
            LiteAudioPlaybackDiagnostics.emitQualityNegotiation(
                diagnosticAttempt,
                preferredQuality,
                request?.requestedQuality ?: effectiveQuality,
            )
        }
        if (request == null) {
            slot.state = RemotePlaybackSourceState.Failed(
                RemotePlaybackSourceFailure.InvalidSource("Malformed canonical remote song identity."),
            )
            return true
        }
        slot.state = RemotePlaybackSourceState.Resolving(attemptId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                withContext(diagnosticAttempt) { repository.resolve(request) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.Unknown())
            }
            acceptResult(occurrenceId, attemptId, runtimeAttemptToken, result)
            val active = activeJobs[occurrenceId]
            if (active?.runtimeAttemptToken == runtimeAttemptToken) activeJobs.remove(occurrenceId)
        }
        activeJobs[occurrenceId] = ActiveJob(attemptId, runtimeAttemptToken, entry.remoteBinding, job)
        job.start()
        return true
    }

    private fun acceptResult(
        occurrenceId: PlaybackQueueEntryId,
        attemptId: Long,
        runtimeAttemptToken: Long,
        result: RemotePlaybackSourceResult,
    ) {
        val entry = queueByOccurrence[occurrenceId] ?: return
        val slot = sourceSlots[occurrenceId] ?: return
        val resolving = slot.state as? RemotePlaybackSourceState.Resolving ?: return
        val active = activeJobs[occurrenceId]
        if (
            !entry.requiresRemoteSourceResolution() ||
            currentOccurrenceId != occurrenceId ||
            resolving.attemptId != attemptId ||
            active?.attemptId != attemptId ||
            active.runtimeAttemptToken != runtimeAttemptToken ||
            active.authorityBinding != entry.remoteBinding
        ) return

        slot.state = when (result) {
            is RemotePlaybackSourceResult.Success -> if (
                (entry.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE) || result.source.guard != null) &&
                result.source.guard?.isCurrent() != false
            ) RemotePlaybackSourceState.Resolved(result.source)
            else RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.AccessDenied)
            is RemotePlaybackSourceResult.Failure -> RemotePlaybackSourceState.Failed(result.failure)
        }
        slot.favoriteWriteMetadataFenced = result !is RemotePlaybackSourceResult.Success
        stateObserver?.invoke()
    }

    private fun acceptQualitySwitchResult(
        occurrenceId: PlaybackQueueEntryId,
        attemptId: Long,
        runtimeAttemptToken: Long,
        result: RemotePlaybackSourceResult,
    ) {
        val entry = queueByOccurrence[occurrenceId] ?: return
        val slot = sourceSlots[occurrenceId] ?: return
        val pending = pendingQualitySwitches[occurrenceId] ?: return
        val active = activeJobs[occurrenceId]
        if (
            !entry.requiresRemoteSourceResolution() ||
            currentOccurrenceId != occurrenceId ||
            slot.state !is RemotePlaybackSourceState.Resolved ||
            pending.attemptId != attemptId ||
            pending.runtimeAttemptToken != runtimeAttemptToken ||
            slot.lastAttemptId != attemptId ||
            active?.attemptId != attemptId ||
            active.runtimeAttemptToken != runtimeAttemptToken ||
            active.authorityBinding != entry.remoteBinding
        ) return

        when (result) {
            is RemotePlaybackSourceResult.Success -> if (
                (entry.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE) ||
                    result.source.resolvedQuality == pending.requestedQuality) &&
                (entry.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE) ||
                    result.source.guard != null) &&
                result.source.guard?.let { it.exactUri == result.source.uri && it.isCurrent() } != false
            ) {
                pending.candidate = RemotePlaybackQualitySwitchCandidate(
                    occurrenceId = occurrenceId,
                    attemptId = attemptId,
                    requestedQuality = pending.requestedQuality,
                    source = result.source,
                )
            } else {
                pendingQualitySwitches.remove(occurrenceId)
                if (entry.remoteBinding?.provenance == KugouBackendProvenance.Known(KugouBackend.LITE)) {
                    slot.favoriteWriteMetadataFenced = false
                }
            }
            is RemotePlaybackSourceResult.Failure -> {
                pendingQualitySwitches.remove(occurrenceId)
                if (entry.remoteBinding?.provenance == KugouBackendProvenance.Known(KugouBackend.LITE)) {
                    slot.favoriteWriteMetadataFenced = false
                }
            }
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
        occurrenceOverrides.remove(occurrenceId)
        pendingQualitySwitches.remove(occurrenceId)
        PlaybackDiagnosticAttemptRegistry.remove(occurrenceId.value)
        RankPlaybackDiagnosticRegistry.removeOccurrence(occurrenceId.value)
    }

    private companion object {
        const val MAX_AUTOMATIC_FRESH_SOURCE_RETRIES = 1
    }

    private fun clearOccurrenceOverrideAndPendingSwitch(occurrenceId: PlaybackQueueEntryId) {
        occurrenceOverrides.remove(occurrenceId)
        val pending = pendingQualitySwitches.remove(occurrenceId) ?: return
        activeJobs[occurrenceId]?.takeIf {
            it.attemptId == pending.attemptId &&
                it.runtimeAttemptToken == pending.runtimeAttemptToken
        }?.let { active ->
            activeJobs.remove(occurrenceId)
            active.job.cancel()
        }
    }

    private fun newRuntimeAttemptToken(): Long {
        nextRuntimeAttemptToken += 1L
        return nextRuntimeAttemptToken
    }

    private fun requestFor(
        entry: PlaybackQueueEntry,
        requestedQuality: AudioQuality,
        qualityIntent: RemotePlaybackQualityIntent = RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK,
    ): RemotePlaybackSourceRequest? {
        if (entry.requiresProviderNativeRemoteResolution()) {
            val context = entry.sourceContext as? PlaybackSourceContext.KugouProviderNativeResolution ?: return null
            return RemotePlaybackSourceRequest(
                identity = RemotePlaybackSourceIdentity.KugouProviderNative(
                    albumAudioId = context.providerAlbumAudioId,
                    albumId = context.providerAlbumId,
                ),
                fileHash = context.providerHash,
                playbackAccess = entry.presentation.playbackAccess,
                requestedQuality = requestedQuality,
                qualityIntent = qualityIntent,
                remoteBinding = entry.remoteBinding,
            )
        }
        val song = entry.song ?: return null
        val catalogRef = RemoteCatalogRef.parseCanonicalId(song.id)
            ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Song }
            ?: return null
        return RemotePlaybackSourceRequest(
            catalogRef = catalogRef,
            fileHash = song.hash,
            playbackAccess = song.playbackAccess,
            requestedQuality = requestedQuality,
            qualityIntent = qualityIntent,
            albumAudioId = song.providerAlbumAudioId,
            albumId = song.providerAlbumId,
            remoteBinding = entry.remoteBinding,
        )
    }

    private fun beginDiagnosticAttempt(
        occurrenceId: PlaybackQueueEntryId,
        entry: PlaybackQueueEntry,
        request: RemotePlaybackSourceRequest?,
    ): PlaybackDiagnosticAttempt {
        val rank = RankPlaybackDiagnosticRegistry.containsOccurrence(occurrenceId.value)
        val attempt = PlaybackDiagnosticAttemptRegistry.newAttempt(
            sourceKind = PlaybackDiagnosticSourceKind.RANK.takeIf { rank },
        )
        PlaybackDiagnosticAttemptRegistry.register(occurrenceId.value, attempt)
        if (entry.remoteBinding?.provenance == KugouBackendProvenance.Known(KugouBackend.LITE)) {
            val origin = when {
                entry.recentContext?.collection?.playlist != null -> "PLAYLIST"
                entry.recentContext?.collection?.album != null -> "ALBUM"
                rank -> "OTHER"
                else -> "UNKNOWN"
            }
            LiteAudioPlaybackDiagnostics.emit(attempt, if (request == null) LiteAudioPlaybackDiagnostics.Stage.QUEUE_REJECTED else LiteAudioPlaybackDiagnostics.Stage.QUEUE_ACCEPTED, origin)
        }
        PlaybackVipRankDiagnostics.emit(PlaybackDiagnosticRecords.resolveStart(attempt))
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecords.hash(
                attempt = attempt,
                present = !request?.fileHash.isNullOrBlank(),
                format = classifyHash(request?.fileHash),
                alias = when {
                    request?.fileHash.isNullOrBlank() -> PlaybackHashAlias.NONE
                    rank -> PlaybackHashAlias.RANK_HASH
                    else -> PlaybackHashAlias.SONG_HASH
                },
            ),
        )
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecords.albumAudioId(attempt, !request?.albumAudioId.isNullOrBlank()),
        )
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecords.albumId(attempt, !request?.albumId.isNullOrBlank()),
        )
        return attempt
    }
}

/** Catalog authority only: privilege, rendition, quality and Favorite remain here. */
internal fun PlaybackQueueEntry.requiresRemoteSourceResolution(): Boolean =
    requiresRemoteCatalogResolution() || requiresProviderNativeRemoteResolution()

internal fun PlaybackQueueEntry.isEligibleForCurrentStandardResolver(): Boolean =
    when (val provenance = remoteBinding?.provenance) {
        KugouBackendProvenance.UnknownLegacy -> true
        is KugouBackendProvenance.Known -> provenance.backend == KugouBackend.STANDARD
        null -> false
    }

/** Shared remote player: both qualified Standard and Lite occurrences can switch quality. */
internal fun PlaybackQueueEntry.isEligibleForCurrentRemoteQualitySwitch(): Boolean =
    when (val provenance = remoteBinding?.provenance) {
        KugouBackendProvenance.UnknownLegacy -> true
        is KugouBackendProvenance.Known ->
            provenance.backend == KugouBackend.STANDARD || provenance.backend == KugouBackend.LITE
        null -> false
    }

private fun PlaybackQueueEntry.remoteExecutionAuthorityDiffersFrom(other: PlaybackQueueEntry): Boolean =
    source != other.source ||
        sourceContext != other.sourceContext ||
        remoteBinding != other.remoteBinding ||
        song != other.song ||
        presentation != other.presentation ||
        rankIdentityKey != other.rankIdentityKey

internal fun PlaybackQueueEntry.requiresRemoteCatalogResolution(): Boolean =
    source == PlaybackQueueSource.RemoteCatalog && sourceContext == PlaybackSourceContext.RemoteResolution

internal fun PlaybackQueueEntry.requiresProviderNativeRemoteResolution(): Boolean =
    source == PlaybackQueueSource.ProviderNativeRemote && sourceContext is PlaybackSourceContext.KugouProviderNativeResolution

internal fun PlaybackQueueEntry.requiresPrivateMusicCloudResolution(): Boolean =
    source == PlaybackQueueSource.PrivateMusicCloud && sourceContext is PlaybackSourceContext.PrivateMusicCloudResolution

internal fun PlaybackQueueEntry.requiresDeferredSourceMaterialization(): Boolean =
    requiresRemoteSourceResolution() || requiresPrivateMusicCloudResolution()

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
    RemotePlaybackSourceFailure.CatalogRestricted -> PlaybackError.SourceUnavailable("Remote catalog source is restricted.")
    is RemotePlaybackSourceFailure.Unavailable -> PlaybackError.SourceUnavailable("Remote playback source is unavailable.")
    RemotePlaybackSourceFailure.SourceMissing -> PlaybackError.SourceUnavailable("Remote playback source is unavailable.")
    RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired ->
        PlaybackError.SourceUnavailable("Remote playback source requires authenticated per-song authorization.")
    RemotePlaybackSourceFailure.ResourceRedirect -> PlaybackError.SourceUnavailable("Remote playback source requires resource re-resolution.")
    RemotePlaybackSourceFailure.InvalidResponse -> PlaybackError.SourceUnavailable("Remote playback source returned an invalid response.")
    is RemotePlaybackSourceFailure.ProtocolFailure -> PlaybackError.SourceUnavailable("Remote playback source protocol failed.")
    is RemotePlaybackSourceFailure.Unknown -> PlaybackError.SourceUnavailable("Remote playback source is unavailable.")
}

internal fun negotiatePlaybackQuality(
    preferred: AudioQuality,
    provenance: KugouBackendProvenance?,
): AudioQuality = preferred
