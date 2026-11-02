package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal sealed interface CloudPlaybackSourceFailure {
    data object StaleSession : CloudPlaybackSourceFailure
    data object AuthRequired : CloudPlaybackSourceFailure
    data object Network : CloudPlaybackSourceFailure
    data object Timeout : CloudPlaybackSourceFailure
    data object RateLimited : CloudPlaybackSourceFailure
    data object SourceMissing : CloudPlaybackSourceFailure
    data object InvalidResponse : CloudPlaybackSourceFailure
    data object MediaSourceFailed : CloudPlaybackSourceFailure
    data class ProviderFailure(val code: Int?) : CloudPlaybackSourceFailure
}

internal sealed interface CloudPlaybackSourceResult {
    data class Success(val source: RemotePlayableSource) : CloudPlaybackSourceResult
    data class Failure(val failure: CloudPlaybackSourceFailure) : CloudPlaybackSourceResult
}

internal fun interface CloudPlaybackSourceRepository {
    suspend fun resolve(context: AuthenticatedRequestContext, source: PlaybackSourceContext.PrivateMusicCloudResolution): CloudPlaybackSourceResult
}

internal sealed interface CloudPlaybackSourceState {
    data object Unresolved : CloudPlaybackSourceState
    data class Resolving(val attemptId: Long) : CloudPlaybackSourceState
    data class Resolved(val source: RemotePlayableSource) : CloudPlaybackSourceState
    data class Failed(val failure: CloudPlaybackSourceFailure) : CloudPlaybackSourceState
}

/** Current occurrence only. No rendition/privilege/Favorite authority, no durable URL cache. */
internal class CloudPlaybackSourceStateMachine(
    private val scope: CoroutineScope,
    private val repository: CloudPlaybackSourceRepository,
    private val contextProvider: () -> AuthenticatedRequestContext?,
    private val sourceContextProvider: ((PlaybackSourceContext.PrivateMusicCloudResolution) -> AuthenticatedRequestContext?)? = null,
) {
    private var queue = emptyMap<PlaybackQueueEntryId, PlaybackQueueEntry>()
    private var reconciledCurrent: PlaybackQueueEntryId? = null
    private var current: PlaybackQueueEntryId? = null
    private var ephemeralAlternate: Pair<PlaybackQueueEntryId, PlaybackSourceContext.PrivateMusicCloudResolution>? = null
    private var boundContext: AuthenticatedRequestContext? = null
    private var state: CloudPlaybackSourceState? = null
    private var attemptId = 0L
    private val generations = mutableMapOf<PlaybackQueueEntryId, Long>()
    private var job: Job? = null
    private var observer: (() -> Unit)? = null

    fun setStateObserver(observer: (() -> Unit)?) { this.observer = observer }
    fun stateFor(id: PlaybackQueueEntryId): CloudPlaybackSourceState? = state.takeIf { id == current }
    fun attemptIdFor(id: PlaybackQueueEntryId): Long? = attemptId.takeIf { id == current }
    fun generationFor(id: PlaybackQueueEntryId): Long? = generations[id]
    fun hasEphemeralAlternate(id: PlaybackQueueEntryId): Boolean = ephemeralAlternate?.first == id

    fun bindEphemeralAlternate(
        id: PlaybackQueueEntryId,
        source: PlaybackSourceContext.PrivateMusicCloudResolution,
    ): Boolean {
        val entry = queue[id]?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution) ?: return false
        if (reconciledCurrent != id || entry.occurrenceId != id) return false
        if (ephemeralAlternate == id to source && current == id) return true
        ephemeralAlternate = id to source
        invalidate()
        current = id
        state = CloudPlaybackSourceState.Unresolved
        generations.putIfAbsent(id, 0L)
        startResolution()
        observer?.invoke()
        return true
    }

    fun clearEphemeralAlternate(id: PlaybackQueueEntryId): Boolean {
        if (ephemeralAlternate?.first != id) return false
        ephemeralAlternate = null
        if (current == id && queue[id]?.requiresPrivateMusicCloudResolution() != true) {
            invalidate()
            current = null
            state = null
            generations.remove(id)
        }
        observer?.invoke()
        return true
    }

    fun reconcile(entries: List<PlaybackQueueEntry>, currentOccurrenceId: PlaybackQueueEntryId?) {
        val next = entries.associateBy(PlaybackQueueEntry::occurrenceId)
        val authoritativeCurrent = currentOccurrenceId?.takeIf(next::containsKey)
        if (
            ephemeralAlternate?.first != authoritativeCurrent ||
            ephemeralAlternate?.first?.let { next[it]?.requiresRemoteSourceResolution() != true } == true
        ) {
            ephemeralAlternate = null
        }
        val selected = authoritativeCurrent?.takeIf {
            next[it]?.requiresPrivateMusicCloudResolution() == true || ephemeralAlternate?.first == it
        }
        val oldSource = selectedSource()
        queue = next
        reconciledCurrent = authoritativeCurrent
        val newSource = selected?.let { id ->
            (next[id]?.sourceContext as? PlaybackSourceContext.PrivateMusicCloudResolution)
                ?: ephemeralAlternate?.takeIf { it.first == id }?.second
        }
        val changed = selected != current || newSource != oldSource
        if (changed) current?.let { generations[it] = ++attemptId }
        val cloudIds = entries.filter(PlaybackQueueEntry::requiresPrivateMusicCloudResolution).map { it.occurrenceId }.toMutableSet()
        ephemeralAlternate?.first?.let(cloudIds::add)
        generations.keys.retainAll(cloudIds)
        cloudIds.forEach { generations.putIfAbsent(it, 0L) }
        if (changed) {
            invalidate()
            current = selected
            state = selected?.let { CloudPlaybackSourceState.Unresolved }
        }
        onAuthChanged()
        if (state == CloudPlaybackSourceState.Unresolved) startResolution()
        if (changed) observer?.invoke()
    }

    fun onAuthChanged() {
        val context = selectedSource()?.let(::contextForSource) ?: if (current == null) contextProvider() else null
        if (!sameAuthority(context, boundContext)) {
            invalidate()
            generations.keys.toList().forEach { generations[it] = ++attemptId }
            boundContext = context
            state = current?.let { CloudPlaybackSourceState.Unresolved }
            if (current != null) startResolution()
            else observer?.invoke()
        }
    }

    fun onReselected(id: PlaybackQueueEntryId): Boolean = id == current && onPlayRequested()
    fun onPlayRequested(): Boolean = when (state) {
        CloudPlaybackSourceState.Unresolved, is CloudPlaybackSourceState.Failed -> startResolution()
        else -> false
    }

    fun onMediaSourceFailure(id: PlaybackQueueEntryId, expectedAttemptId: Long): Boolean {
        if (id != current || attemptId != expectedAttemptId || state !is CloudPlaybackSourceState.Resolved) return false
        job?.cancel()
        job = null
        state = CloudPlaybackSourceState.Failed(CloudPlaybackSourceFailure.MediaSourceFailed)
        observer?.invoke()
        return true
    }

    private fun startResolution(): Boolean {
        val id = current ?: return false
        val source = selectedSource() ?: return false
        val context = contextForSource(source)
        boundContext = context
        val attempt = ++attemptId
        generations[id] = attempt
        job?.cancel()
        if (
            context == null ||
            context.accountIdentity != source.membershipId.accountIdentity ||
            context.sessionNamespace != source.membershipId.sessionNamespace ||
            context.sessionGeneration.namespace != source.membershipId.sessionNamespace
        ) {
            state = CloudPlaybackSourceState.Failed(CloudPlaybackSourceFailure.AuthRequired)
            observer?.invoke()
            return true
        }
        state = CloudPlaybackSourceState.Resolving(attempt)
        observer?.invoke()
        val nextJob = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                repository.resolve(context, source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CloudPlaybackSourceResult.Failure(CloudPlaybackSourceFailure.Network)
            }
            if (current != id || attemptId != attempt || selectedSource() != source) return@launch
            if (!sameAuthority(contextForSource(source), context)) {
                state = CloudPlaybackSourceState.Failed(CloudPlaybackSourceFailure.StaleSession)
            } else {
                state = when (result) {
                    is CloudPlaybackSourceResult.Failure -> CloudPlaybackSourceState.Failed(result.failure)
                    is CloudPlaybackSourceResult.Success -> CloudPlaybackSourceState.Resolved(
                        // A sibling resolver never grants catalog metadata authority.
                        result.source.copy(resolvedQuality = null, favoriteWriteMetadata = null),
                    )
                }
            }
            observer?.invoke()
        }
        job = nextJob
        nextJob.start()
        return true
    }

    private fun selectedSource(): PlaybackSourceContext.PrivateMusicCloudResolution? =
        current?.let { id ->
            (queue[id]?.sourceContext as? PlaybackSourceContext.PrivateMusicCloudResolution)
                ?: ephemeralAlternate?.takeIf { it.first == id }?.second
        }

    private fun contextForSource(source: PlaybackSourceContext.PrivateMusicCloudResolution): AuthenticatedRequestContext? =
        sourceContextProvider?.invoke(source) ?: if (sourceContextProvider == null) contextProvider() else null

    private fun invalidate() {
        ++attemptId
        job?.cancel()
        job = null
        state = null
    }

    fun release() {
        invalidate()
        queue = emptyMap()
        reconciledCurrent = null
        ephemeralAlternate = null
        generations.clear()
        current = null
        boundContext = null
        observer = null
    }

    private fun sameAuthority(a: AuthenticatedRequestContext?, b: AuthenticatedRequestContext?): Boolean =
        a?.accountIdentity == b?.accountIdentity &&
            a?.sessionGeneration == b?.sessionGeneration &&
            a?.sessionNamespace == b?.sessionNamespace
}

internal fun CloudPlaybackSourceState?.cloudPlaybackErrorOrNull(): PlaybackError? =
    (this as? CloudPlaybackSourceState.Failed)?.let { PlaybackError.SourceUnavailable("Cloud source: ${it.failure::class.simpleName}") }
