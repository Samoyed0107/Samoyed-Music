package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun RemotePlaybackSourceFailure.isAutomaticCloudFallbackEligibleR1(): Boolean =
    this == RemotePlaybackSourceFailure.SourceMissing ||
        this == RemotePlaybackSourceFailure.CatalogRestricted

internal sealed interface CloudFallbackCandidateResult {
    data class Matched(
        val source: PlaybackSourceContext.PrivateMusicCloudResolution,
    ) : CloudFallbackCandidateResult

    data object NoMatch : CloudFallbackCandidateResult
    data object Ambiguous : CloudFallbackCandidateResult
    data object Stale : CloudFallbackCandidateResult
    data class Unavailable(val failure: CloudReadFailure) : CloudFallbackCandidateResult
}

internal data class RetiredCloudFallbackSource(
    val occurrenceId: PlaybackQueueEntryId,
    val generation: Long,
)

internal fun interface CloudFallbackCandidateRepository {
    suspend fun find(
        context: AuthenticatedRequestContext,
        entry: PlaybackQueueEntry,
    ): CloudFallbackCandidateResult
}

/**
 * Narrow sibling resolver: observes a completed Remote attempt and may attach one ephemeral Cloud
 * physical source to that same queue occurrence. It never changes queue identity or catalog rights.
 */
internal class RemoteCloudFallbackOrchestrator(
    private val scope: CoroutineScope,
    private val candidateRepository: CloudFallbackCandidateRepository,
    private val contextProvider: (PlaybackQueueEntry) -> AuthenticatedRequestContext?,
    private val cloudSourceStateMachine: CloudPlaybackSourceStateMachine,
) {
    private data class AttemptKey(
        val occurrenceId: PlaybackQueueEntryId,
        val remoteAttemptId: Long,
    )

    private sealed interface State {
        data object Idle : State
        data class LookingUp(val key: AttemptKey) : State
        data class Bound(val key: AttemptKey) : State
        data class Finished(val key: AttemptKey) : State
    }

    private var queueByOccurrence = emptyMap<PlaybackQueueEntryId, PlaybackQueueEntry>()
    private var currentOccurrenceId: PlaybackQueueEntryId? = null
    private var currentRemoteAttemptId: Long? = null
    private val attempted = mutableSetOf<AttemptKey>()
    private var state: State = State.Idle
    private var lookupJob: Job? = null
    private var observer: (() -> Unit)? = null
    private val retiredSources = mutableListOf<RetiredCloudFallbackSource>()

    fun setStateObserver(observer: (() -> Unit)?) {
        this.observer = observer
    }

    fun takeRetiredSources(): List<RetiredCloudFallbackSource> {
        if (retiredSources.isEmpty()) return emptyList()
        return retiredSources.toList().also { retiredSources.clear() }
    }

    fun reconcile(
        entries: List<PlaybackQueueEntry>,
        currentOccurrenceId: PlaybackQueueEntryId?,
        remoteState: RemotePlaybackSourceState?,
        remoteAttemptId: Long?,
    ) {
        val nextQueue = entries.associateBy(PlaybackQueueEntry::occurrenceId)
        val nextCurrent = currentOccurrenceId?.takeIf(nextQueue::containsKey)
        val previousCurrent = this.currentOccurrenceId
        val previousAttempt = currentRemoteAttemptId
        queueByOccurrence = nextQueue
        this.currentOccurrenceId = nextCurrent
        currentRemoteAttemptId = remoteAttemptId
        attempted.retainAll { it.occurrenceId in nextQueue }

        if (previousCurrent != nextCurrent || previousAttempt != remoteAttemptId) {
            cancelLookupAndAlternate()
            state = State.Idle
        }

        val id = nextCurrent ?: return
        val entry = nextQueue[id]?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution) ?: return
        val failure = (remoteState as? RemotePlaybackSourceState.Failed)?.failure
        if (failure?.isAutomaticCloudFallbackEligibleR1() != true || remoteAttemptId == null) {
            return
        }

        val key = AttemptKey(id, remoteAttemptId)
        if (key in attempted) return
        attempted += key
        val context = contextProvider(entry)
        if (context == null) {
            state = State.Finished(key)
            observer?.invoke()
            return
        }

        lookupJob?.cancel()
        state = State.LookingUp(key)
        observer?.invoke()
        lookupJob = scope.launch {
            val result = try {
                candidateRepository.find(context, entry)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CloudFallbackCandidateResult.Unavailable(CloudReadFailure.Network)
            }
            if (!isStillCurrent(key, entry, context)) return@launch
            when (result) {
                is CloudFallbackCandidateResult.Matched -> {
                    state = if (cloudSourceStateMachine.bindEphemeralAlternate(id, result.source)) {
                        State.Bound(key)
                    } else {
                        State.Finished(key)
                    }
                }
                CloudFallbackCandidateResult.NoMatch,
                CloudFallbackCandidateResult.Ambiguous,
                CloudFallbackCandidateResult.Stale,
                is CloudFallbackCandidateResult.Unavailable,
                -> state = State.Finished(key)
            }
            observer?.invoke()
        }
    }

    fun onAuthorityChanged() {
        cancelLookupAndAlternate()
        state = (state as? State.LookingUp)?.let { State.Finished(it.key) }
            ?: (state as? State.Bound)?.let { State.Finished(it.key) }
            ?: state
        observer?.invoke()
    }

    fun isFallbackAttemptActive(id: PlaybackQueueEntryId): Boolean = when (val current = state) {
        is State.LookingUp -> current.key.occurrenceId == id
        is State.Bound -> current.key.occurrenceId == id &&
            when (cloudSourceStateMachine.stateFor(id)) {
                CloudPlaybackSourceState.Unresolved,
                is CloudPlaybackSourceState.Resolving,
                is CloudPlaybackSourceState.Resolved,
                -> true
                is CloudPlaybackSourceState.Failed, null -> false
            }
        State.Idle, is State.Finished -> false
    }

    fun isCloudPhysicalSource(id: PlaybackQueueEntryId): Boolean =
        (state as? State.Bound)?.key?.occurrenceId == id &&
            cloudSourceStateMachine.hasEphemeralAlternate(id) &&
            cloudSourceStateMachine.stateFor(id) is CloudPlaybackSourceState.Resolved

    fun release() {
        cancelLookupAndAlternate()
        queueByOccurrence = emptyMap()
        currentOccurrenceId = null
        currentRemoteAttemptId = null
        attempted.clear()
        retiredSources.clear()
        state = State.Idle
        observer = null
    }

    private fun isStillCurrent(
        key: AttemptKey,
        entry: PlaybackQueueEntry,
        originalContext: AuthenticatedRequestContext,
    ): Boolean =
        currentOccurrenceId == key.occurrenceId &&
            currentRemoteAttemptId == key.remoteAttemptId &&
            queueByOccurrence[key.occurrenceId] == entry &&
            sameAuthority(contextProvider(entry), originalContext)

    private fun cancelLookupAndAlternate() {
        lookupJob?.cancel()
        lookupJob = null
        val boundId = when (val current = state) {
            is State.Bound -> current.key.occurrenceId
            is State.LookingUp -> current.key.occurrenceId
            is State.Finished -> current.key.occurrenceId
            State.Idle -> null
        }
        if (boundId != null && cloudSourceStateMachine.hasEphemeralAlternate(boundId)) {
            cloudSourceStateMachine.generationFor(boundId)?.let { generation ->
                retiredSources += RetiredCloudFallbackSource(boundId, generation)
            }
            cloudSourceStateMachine.clearEphemeralAlternate(boundId)
        }
    }

    private fun sameAuthority(
        current: AuthenticatedRequestContext?,
        expected: AuthenticatedRequestContext,
    ): Boolean =
        current?.accountIdentity == expected.accountIdentity &&
            current.sessionNamespace == expected.sessionNamespace &&
            current.sessionGeneration == expected.sessionGeneration
}
