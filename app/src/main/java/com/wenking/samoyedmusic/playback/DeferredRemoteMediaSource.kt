package com.wenking.samoyedmusic.playback

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.ForwardingMediaSourceFactory
import androidx.media3.exoplayer.source.MaskingMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TimelineWithUpdatedMediaItem
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttemptRegistry
import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap

private const val DEFERRED_REMOTE_MARKER =
    "com.wenking.samoyedmusic.playback.DEFERRED_REMOTE_SOURCE"
private const val DEFERRED_REMOTE_GENERATION =
    "com.wenking.samoyedmusic.playback.DEFERRED_REMOTE_GENERATION"
private const val INITIAL_GENERATION = 0L

internal enum class DeferredGuardRetireReason {
    MEDIA_SOURCE_RELEASE,
    QUEUE_OCCURRENCE_RETIRED,
    GENERATION_REPLACED,
    SOURCE_REPLACED,
    EXPLICIT_INVALIDATION,
    UNKNOWN,
}

internal fun MediaItem.Builder.markAsDeferredRemote(generation: Long = 0L): MediaItem.Builder =
    setRequestMetadata(
        MediaItem.RequestMetadata.Builder()
            .setExtras(Bundle().apply {
                putBoolean(DEFERRED_REMOTE_MARKER, true)
                putLong(DEFERRED_REMOTE_GENERATION, generation)
            })
            .build(),
    )

internal fun MediaItem.isDeferredRemote(): Boolean =
    requestMetadata.extras?.getBoolean(DEFERRED_REMOTE_MARKER, false) == true

internal fun MediaItem.deferredRemoteGeneration(): Long =
    requestMetadata.extras?.getLong(DEFERRED_REMOTE_GENERATION, 0L) ?: 0L

internal interface DeferredRemoteMediaSourceHandle {
    val occurrenceId: PlaybackQueueEntryId
    val generation: Long get() = 0L
    val isAttached: Boolean get() = false

    fun materialize(source: RemotePlayableSource): Boolean

    fun materialize(source: RemotePlayableSource, sourceAttemptId: Long?): Boolean =
        materialize(source)

    fun invalidate()
}

/**
 * Occurrence-keyed delivery plumbing only. Queue ordering, membership and traversal remain owned by
 * [ServicePlaybackCoordinator].
 */
internal class DeferredRemoteMediaSourceRegistry {
    private data class AcceptedDelivery(
        val generation: Long,
        val sourceAttemptId: Long?,
        val source: RemotePlayableSource,
        val catalogTransport: Boolean,
    )
    private data class InvalidatedHandle(
        val handle: DeferredRemoteMediaSourceHandle,
        val reason: DeferredGuardRetireReason,
    )

    private val lock = Any()
    private val activeOccurrences = mutableSetOf<PlaybackQueueEntryId>()
    private val activeGenerations = mutableMapOf<PlaybackQueueEntryId, Long>()
    private val handles = mutableMapOf<PlaybackQueueEntryId, DeferredRemoteMediaSourceHandle>()
    private val pendingHandles = mutableMapOf<PlaybackQueueEntryId, DeferredRemoteMediaSourceHandle>()
    private val retiredOccurrences = mutableSetOf<PlaybackQueueEntryId>()
    private val acceptedDeliveries = mutableMapOf<PlaybackQueueEntryId, AcceptedDelivery>()
    private var sourceOpenFailureObserver: ((RemoteSourceOpenFailureEvent) -> Unit)? = null
    private var released = false

    fun reconcile(entries: List<PlaybackQueueEntry>) {
        val nextActive = entries
            .asSequence()
            .filter(PlaybackQueueEntry::requiresDeferredSourceMaterialization)
            .map(PlaybackQueueEntry::occurrenceId)
            .toSet()
        val invalidatedHandles = mutableListOf<InvalidatedHandle>()
        val deliveries = mutableListOf<Pair<DeferredRemoteMediaSourceHandle, AcceptedDelivery>>()
        synchronized(lock) {
            if (released) return
            retiredOccurrences += activeOccurrences - nextActive
            activeOccurrences.clear()
            activeOccurrences += nextActive
            activeGenerations.keys.retainAll(nextActive)
            nextActive.forEach { occurrenceId -> activeGenerations.putIfAbsent(occurrenceId, 0L) }
            acceptedDeliveries.keys.retainAll(nextActive)
            val activeIterator = handles.entries.iterator()
            while (activeIterator.hasNext()) {
                val (occurrenceId, handle) = activeIterator.next()
                if (occurrenceId !in nextActive || activeGenerations[occurrenceId] != handle.generation) {
                    invalidatedHandles += InvalidatedHandle(
                        handle,
                        if (occurrenceId !in nextActive) {
                            DeferredGuardRetireReason.QUEUE_OCCURRENCE_RETIRED
                        } else {
                            DeferredGuardRetireReason.GENERATION_REPLACED
                        },
                    )
                    activeIterator.remove()
                }
            }
            val pendingIterator = pendingHandles.entries.iterator()
            while (pendingIterator.hasNext()) {
                val (occurrenceId, handle) = pendingIterator.next()
                val authoritativeGeneration = activeGenerations[occurrenceId]
                if (occurrenceId in nextActive && authoritativeGeneration == handle.generation) {
                    pendingIterator.remove()
                    handles.put(occurrenceId, handle)
                        ?.takeUnless { it === handle }
                        ?.let {
                            invalidatedHandles += InvalidatedHandle(
                                it,
                                DeferredGuardRetireReason.SOURCE_REPLACED,
                            )
                        }
                } else {
                    if (occurrenceId !in nextActive) retiredOccurrences += occurrenceId
                    invalidatedHandles += InvalidatedHandle(
                        handle,
                        if (occurrenceId !in nextActive) {
                            DeferredGuardRetireReason.QUEUE_OCCURRENCE_RETIRED
                        } else {
                            DeferredGuardRetireReason.GENERATION_REPLACED
                        },
                    )
                    pendingIterator.remove()
                }
            }
            nextActive.forEach { occurrenceId ->
                val handle = handles[occurrenceId]
                val accepted = acceptedDeliveries[occurrenceId]
                if (handle != null && accepted != null && handle.generation == accepted.generation) {
                    deliveries += handle to accepted
                }
            }
        }
        invalidatedHandles.forEach { it.handle.invalidateWithReason(it.reason) }
        deliveries.forEach { (handle, accepted) ->
            handle.materialize(accepted.source, accepted.sourceAttemptId)
        }
    }

    fun register(handle: DeferredRemoteMediaSourceHandle) {
        var replaced: InvalidatedHandle? = null
        var accepted: AcceptedDelivery? = null
        synchronized(lock) {
            if (released) {
                replaced = InvalidatedHandle(handle, DeferredGuardRetireReason.EXPLICIT_INVALIDATION)
                return@synchronized
            }
            if (handle.occurrenceId in retiredOccurrences) {
                replaced = InvalidatedHandle(handle, DeferredGuardRetireReason.QUEUE_OCCURRENCE_RETIRED)
                return@synchronized
            }
            val activeGeneration = activeGenerations[handle.occurrenceId]
            if (handle.occurrenceId in activeOccurrences) {
                if (activeGeneration != handle.generation) {
                    replaced = InvalidatedHandle(handle, DeferredGuardRetireReason.GENERATION_REPLACED)
                    return@synchronized
                }
                replaced = handles.put(handle.occurrenceId, handle)
                    ?.takeUnless { it === handle }
                    ?.let { InvalidatedHandle(it, DeferredGuardRetireReason.SOURCE_REPLACED) }
                accepted = acceptedDeliveries[handle.occurrenceId]
                    ?.takeIf { it.generation == handle.generation }
                return@synchronized
            }
            if (activeGeneration == null && handle.generation == INITIAL_GENERATION) {
                replaced = pendingHandles.put(handle.occurrenceId, handle)
                    ?.takeUnless { it === handle }
                    ?.let { InvalidatedHandle(it, DeferredGuardRetireReason.SOURCE_REPLACED) }
                return@synchronized
            }
            replaced = InvalidatedHandle(handle, DeferredGuardRetireReason.EXPLICIT_INVALIDATION)
        }
        replaced?.let { it.handle.invalidateWithReason(it.reason) }
        accepted?.let { handle.materialize(it.source, it.sourceAttemptId) }
    }

    fun unregister(handle: DeferredRemoteMediaSourceHandle) {
        synchronized(lock) {
            if (handles[handle.occurrenceId] === handle) {
                handles.remove(handle.occurrenceId)
            }
            if (pendingHandles[handle.occurrenceId] === handle) {
                pendingHandles.remove(handle.occurrenceId)
            }
        }
    }

    fun materialize(occurrenceId: PlaybackQueueEntryId, source: RemotePlayableSource): Boolean {
        val generation = synchronized(lock) { activeGenerations[occurrenceId] } ?: return false
        return materialize(occurrenceId, generation, null, source)
    }

    fun materialize(
        occurrenceId: PlaybackQueueEntryId,
        generation: Long,
        source: RemotePlayableSource,
    ): Boolean = materialize(occurrenceId, generation, null, source)

    fun materialize(
        occurrenceId: PlaybackQueueEntryId,
        generation: Long,
        sourceAttemptId: Long?,
        source: RemotePlayableSource,
        catalogTransport: Boolean = false,
    ): Boolean {
        val handle: DeferredRemoteMediaSourceHandle?
        synchronized(lock) {
            if (
                released ||
                occurrenceId in retiredOccurrences ||
                occurrenceId !in activeOccurrences ||
                activeGenerations[occurrenceId] != generation
            ) {
                CloudABTrace.emit("REGISTRY_REJECT_GENERATION", occurrenceId,
                    attempt = sourceAttemptId, generation = generation)
                return false
            }
            val existing = acceptedDeliveries[occurrenceId]
            if (
                existing != null &&
                (existing.generation != generation || existing.sourceAttemptId != sourceAttemptId ||
                    existing.source != source || existing.catalogTransport != catalogTransport)
            ) {
                CloudABTrace.emit("REGISTRY_REJECT_DELIVERY", occurrenceId,
                    attempt = sourceAttemptId, generation = generation)
                return false
            }
            if (existing == null) {
                acceptedDeliveries[occurrenceId] = AcceptedDelivery(generation, sourceAttemptId, source, catalogTransport)
            }
            handle = handles[occurrenceId]?.takeIf { it.generation == generation }
        }
        if (source.guard != null) {
            LiteAudioPlaybackDiagnostics.emitSourceRelation(
                PlaybackDiagnosticAttemptRegistry.find(occurrenceId.value),
                occurrenceId.value,
                source.uri,
            )
        }
        handle?.materialize(source, sourceAttemptId)
        return true
    }

    fun setSourceOpenFailureObserver(observer: ((RemoteSourceOpenFailureEvent) -> Unit)?) {
        synchronized(lock) {
            if (released) return
            sourceOpenFailureObserver = observer
        }
    }

    fun reportSourceOpenFailure(event: RemoteSourceOpenFailureEvent) {
        val observer = synchronized(lock) {
            if (released) return
            val context = event.context
            if (
                context.occurrenceId in retiredOccurrences ||
                context.occurrenceId !in activeOccurrences ||
                activeGenerations[context.occurrenceId] != context.deferredGeneration
            ) return
            val accepted = acceptedDeliveries[context.occurrenceId] ?: return
            if (
                accepted.generation != context.deferredGeneration ||
                accepted.sourceAttemptId != context.sourceAttemptId
            ) return
            sourceOpenFailureObserver
        }
        observer?.invoke(event)
    }

    fun resetGeneration(occurrenceId: PlaybackQueueEntryId, generation: Long): Long? {
        require(generation >= 0L) { "Deferred remote generation must be non-negative" }
        val invalidated = mutableListOf<DeferredRemoteMediaSourceHandle>()
        var previousGeneration: Long? = null
        synchronized(lock) {
            if (released || occurrenceId !in activeOccurrences) return null
            previousGeneration = activeGenerations[occurrenceId] ?: 0L
            activeGenerations[occurrenceId] = generation
            acceptedDeliveries.remove(occurrenceId)
            handles.remove(occurrenceId)?.let(invalidated::add)
            pendingHandles.remove(occurrenceId)?.let(invalidated::add)
        }
        invalidated.forEach { it.invalidateWithReason(DeferredGuardRetireReason.GENERATION_REPLACED) }
        return previousGeneration
    }

    fun generationFor(occurrenceId: PlaybackQueueEntryId): Long? =
        synchronized(lock) { activeGenerations[occurrenceId] }

    fun isAttached(occurrenceId: PlaybackQueueEntryId): Boolean =
        synchronized(lock) { handles[occurrenceId]?.isAttached == true }

    fun hasActiveHandle(occurrenceId: PlaybackQueueEntryId): Boolean =
        synchronized(lock) { handles.containsKey(occurrenceId) }

    fun usesCatalogTransport(occurrenceId: PlaybackQueueEntryId, generation: Long): Boolean =
        synchronized(lock) {
            acceptedDeliveries[occurrenceId]?.let { it.generation == generation && it.catalogTransport } == true
        }

    fun release() {
        val invalidatedHandles: List<DeferredRemoteMediaSourceHandle>
        synchronized(lock) {
            if (released) return
            released = true
            invalidatedHandles = handles.values.toList() + pendingHandles.values.toList()
            handles.clear()
            pendingHandles.clear()
            retiredOccurrences.clear()
            acceptedDeliveries.clear()
            activeOccurrences.clear()
            activeGenerations.clear()
            sourceOpenFailureObserver = null
        }
        invalidatedHandles.forEach { it.invalidateWithReason(DeferredGuardRetireReason.EXPLICIT_INVALIDATION) }
    }

    internal fun activeHandleCount(): Int = synchronized(lock) { handles.size }

    internal fun acceptedDeliveryCount(): Int = synchronized(lock) { acceptedDeliveries.size }

    internal fun acceptedSourceAttemptIdFor(occurrenceId: PlaybackQueueEntryId): Long? =
        synchronized(lock) { acceptedDeliveries[occurrenceId]?.sourceAttemptId }

    internal fun hasSourceOpenFailureObserver(): Boolean =
        synchronized(lock) { sourceOpenFailureObserver != null }
}

private fun DeferredRemoteMediaSourceHandle.invalidateWithReason(reason: DeferredGuardRetireReason) {
    if (this is DeferredRemoteMediaSource) invalidate(reason) else invalidate()
}

@UnstableApi
internal class DeferredRemoteMediaSourceFactory(
    private val delegate: MediaSource.Factory,
    private val registry: DeferredRemoteMediaSourceRegistry,
    private val catalogChildFactory: MediaSource.Factory = delegate,
    private val cloudChildFactory: MediaSource.Factory = delegate,
) : ForwardingMediaSourceFactory(delegate) {
    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        if (!mediaItem.isDeferredRemote()) {
            require(mediaItem.localConfiguration != null) {
                "URI-less MediaItem is not a deferred remote occurrence: ${mediaItem.mediaId}"
            }
            return super.createMediaSource(mediaItem)
        }
        require(mediaItem.localConfiguration == null) {
            "Deferred remote MediaItem must not carry a playable URI"
        }
        val occurrenceId = PlaybackQueueEntryId(mediaItem.mediaId)
        return DeferredRemoteMediaSource(
            occurrenceId = occurrenceId,
            generation = mediaItem.deferredRemoteGeneration(),
            originalMediaItem = mediaItem,
            childFactory = delegate,
            registry = registry,
            catalogChildFactory = catalogChildFactory,
            cloudChildFactory = cloudChildFactory,
        )
    }
}

/**
 * Stable one-window/one-period parent. Media3's MaskingMediaSource owns the placeholder UID and
 * pending MaskingMediaPeriod; the inner source attaches the real child without touching Player.
 */
@UnstableApi
internal class DeferredRemoteMediaSource private constructor(
    override val occurrenceId: PlaybackQueueEntryId,
    override val generation: Long,
    private val registry: DeferredRemoteMediaSourceRegistry,
    private val deferredChild: DeferredChildMediaSource,
    private val maskingSource: MaskingMediaSource = MaskingMediaSource(deferredChild, false),
) : WrappingMediaSource(maskingSource), DeferredRemoteMediaSourceHandle {
    private val unresolvedPeriods = Collections.newSetFromMap(IdentityHashMap<MediaPeriod, Boolean>())

    constructor(
        occurrenceId: PlaybackQueueEntryId,
        generation: Long = 0L,
        originalMediaItem: MediaItem,
        childFactory: MediaSource.Factory,
        registry: DeferredRemoteMediaSourceRegistry,
        catalogChildFactory: MediaSource.Factory = childFactory,
        cloudChildFactory: MediaSource.Factory = childFactory,
    ) : this(
        occurrenceId = occurrenceId,
        generation = generation,
        registry = registry,
        deferredChild = DeferredChildMediaSource(
            occurrenceId = occurrenceId,
            generation = generation,
            originalMediaItem = originalMediaItem,
            catalogChildFactory = catalogChildFactory,
            cloudChildFactory = cloudChildFactory,
            usesCatalogTransport = { registry.usesCatalogTransport(occurrenceId, generation) },
            sourceOpenFailureReporter = registry::reportSourceOpenFailure,
        ),
    )

    override fun getInitialTimeline(): Timeline = maskingSource.timeline

    override val isAttached: Boolean
        get() = deferredChild.isAttached

    override fun prepareSourceInternal() {
        registry.register(this)
        super.prepareSourceInternal()
    }

    override fun createPeriod(
        id: MediaSource.MediaPeriodId,
        allocator: Allocator,
        startPositionUs: Long,
    ): MediaPeriod {
        check(deferredChild.hasPublishedTimeline || unresolvedPeriods.isEmpty()) {
            "A single-period unknown-duration placeholder cannot own multiple pending periods"
        }
        return super.createPeriod(id, allocator, startPositionUs).also { period ->
            if (!deferredChild.hasPublishedTimeline) unresolvedPeriods += period
        }
    }

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        unresolvedPeriods -= mediaPeriod
        super.releasePeriod(mediaPeriod)
    }

    override fun releaseSourceInternal() {
        registry.unregister(this)
        deferredChild.invalidate(DeferredGuardRetireReason.MEDIA_SOURCE_RELEASE)
        unresolvedPeriods.clear()
        super.releaseSourceInternal()
    }

    override fun materialize(source: RemotePlayableSource): Boolean =
        deferredChild.requestMaterialization(source, null)

    override fun materialize(source: RemotePlayableSource, sourceAttemptId: Long?): Boolean =
        deferredChild.requestMaterialization(source, sourceAttemptId)

    override fun invalidate() {
        deferredChild.invalidate(DeferredGuardRetireReason.EXPLICIT_INVALIDATION)
    }

    internal fun invalidate(reason: DeferredGuardRetireReason) {
        deferredChild.invalidate(reason)
    }
}

@UnstableApi
private class DeferredChildMediaSource(
    private val occurrenceId: PlaybackQueueEntryId,
    private val generation: Long,
    private val originalMediaItem: MediaItem,
    private val catalogChildFactory: MediaSource.Factory,
    private val cloudChildFactory: MediaSource.Factory,
    private val usesCatalogTransport: () -> Boolean,
    private val sourceOpenFailureReporter: (RemoteSourceOpenFailureEvent) -> Unit,
) : CompositeMediaSource<Unit>() {
    private val stateLock = Any()
    private var playbackHandler: Handler? = null
    private var requestedSource: RemotePlayableSource? = null
    private var requestedSourceAttemptId: Long? = null
    private var childSource: MediaSource? = null
    private var attachmentStarted = false
    private var invalidated = false
    private var sourceInfoError: IOException? = null
    private var diagnosticAttempt: PlaybackDiagnosticAttempt? = null

    @Volatile
    var hasPublishedTimeline: Boolean = false
        private set

    val isAttached: Boolean
        get() = synchronized(stateLock) { childSource != null }

    override fun getMediaItem(): MediaItem = originalMediaItem

    override fun getInitialTimeline(): Timeline? = null

    override fun isSingleWindow(): Boolean = true

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        CloudABTrace.emit("DEFERRED_PREPARE", occurrenceId, generation = generation)
        val looper = checkNotNull(Looper.myLooper()) { "MediaSource preparation requires a playback Looper" }
        val sourceToAttach: RemotePlayableSource?
        val sourceAttemptId: Long?
        synchronized(stateLock) {
            if (invalidated) return
            playbackHandler = Handler(looper)
            sourceToAttach = requestedSource
            sourceAttemptId = requestedSourceAttemptId
        }
        if (sourceToAttach != null) attachOnPlaybackLooper(sourceToAttach, sourceAttemptId)
    }

    fun requestMaterialization(source: RemotePlayableSource, sourceAttemptId: Long?): Boolean {
        val handler: Handler?
        val attempt = PlaybackDiagnosticAttemptRegistry.find(originalMediaItem.mediaId)
        synchronized(stateLock) {
            if (invalidated || requestedSource != null || attachmentStarted || childSource != null) return false
            requestedSource = source
            requestedSourceAttemptId = sourceAttemptId
            diagnosticAttempt = attempt
            handler = playbackHandler
        }
        CloudABTrace.emit("DEFERRED_REQUEST", occurrenceId, attempt = sourceAttemptId,
            generation = generation, state = if (handler == null) "before_prepare" else "looper_available")
        if (source.guard != null) {
            LiteAudioPlaybackDiagnostics.emit(attempt, LiteAudioPlaybackDiagnostics.Stage.GUARD_CREATED)
            LiteAudioPlaybackDiagnostics.emitSourceUriStructure(attempt, source.uri)
        }
        if (handler == null) return true
        if (Looper.myLooper() == handler.looper) {
            attachOnPlaybackLooper(source, sourceAttemptId)
        } else {
            handler.post { attachOnPlaybackLooper(source, sourceAttemptId) }
        }
        return true
    }

    fun invalidate(reason: DeferredGuardRetireReason = DeferredGuardRetireReason.EXPLICIT_INVALIDATION) {
        val guard: RemotePlaybackSourceGuard?
        val attempt: PlaybackDiagnosticAttempt?
        synchronized(stateLock) {
            if (invalidated) return
            invalidated = true
            guard = requestedSource?.guard
            attempt = diagnosticAttempt ?: PlaybackDiagnosticAttemptRegistry.find(originalMediaItem.mediaId)
            requestedSource = null
            requestedSourceAttemptId = null
        }
        if (guard != null) {
            LiteAudioPlaybackDiagnostics.emit(
                attempt,
                LiteAudioPlaybackDiagnostics.Stage.GUARD_RETIRED,
                reason.name,
            )
        }
        guard?.retire()
    }

    private fun attachOnPlaybackLooper(source: RemotePlayableSource, sourceAttemptId: Long?) {
        synchronized(stateLock) {
            if (invalidated || attachmentStarted || requestedSource != source) return
            attachmentStarted = true
        }
        CloudABTrace.emit("DEFERRED_ATTACH_BEGIN", occurrenceId, attempt = sourceAttemptId, generation = generation)
        val resolvedItem = originalMediaItem.buildUpon().setUri(source.uri).build()
        val guard = source.guard
        val attempt = diagnosticAttempt ?: PlaybackDiagnosticAttemptRegistry.find(originalMediaItem.mediaId)
        if (guard != null) {
            LiteAudioPlaybackDiagnostics.emit(attempt, LiteAudioPlaybackDiagnostics.Stage.GUARD_ACTIVATE_START)
            if (guard.exactUri != source.uri || !guard.activateForPlayback()) {
                LiteAudioPlaybackDiagnostics.emit(attempt, LiteAudioPlaybackDiagnostics.Stage.GUARD_ACTIVATE_REJECTED)
                sourceInfoError = RemoteMediaLoadException(
                    RemoteMediaLoadFailure.StaleGuard,
                    "Remote source authority expired before attachment",
                )
                return
            }
            LiteAudioPlaybackDiagnostics.emit(attempt, LiteAudioPlaybackDiagnostics.Stage.GUARD_ACTIVATE_SUCCESS)
        }
        val createdChild = if (guard == null) {
            val factory = if (usesCatalogTransport()) catalogChildFactory else cloudChildFactory
            factory.createMediaSource(resolvedItem)
        } else androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory {
            val failureContext = sourceAttemptId?.let {
                RemoteSourceOpenAttemptContext(
                    occurrenceId = occurrenceId,
                    sourceAttemptId = it,
                    deferredGeneration = generation,
                )
            }
            LiteAudioMediaDataSource(
                guard = guard,
                diagnosticAttempt = attempt,
                sourceOpenFailureContext = failureContext,
                sourceOpenFailureReporter = { event ->
                    val handler = synchronized(stateLock) { playbackHandler }
                    if (handler == null) {
                        sourceOpenFailureReporter(event)
                    } else {
                        handler.post { sourceOpenFailureReporter(event) }
                    }
                },
            )
        }.setLoadErrorHandlingPolicy(object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(1) {
            private var retriedLoadTaskId: Long? = null

            override fun getRetryDelayMsFor(loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                val loadTaskId = loadErrorInfo.loadEventInfo.loadTaskId
                if (retriedLoadTaskId == loadTaskId || !guard.isCurrent() ||
                    classifyRemoteMediaLoadFailure(loadErrorInfo.exception)?.isTransient != true
                ) return androidx.media3.common.C.TIME_UNSET

                retriedLoadTaskId = loadTaskId
                return 500L
            }
        }).createMediaSource(resolvedItem)
        synchronized(stateLock) {
            if (invalidated) {
                guard?.retire()
                return
            }
            childSource = createdChild
        }
        prepareChildSource(Unit, createdChild)
        CloudABTrace.emit("DEFERRED_CHILD_ATTACHED", occurrenceId,
            attempt = sourceAttemptId, generation = generation)
    }

    override fun onChildSourceInfoRefreshed(
        id: Unit,
        mediaSource: MediaSource,
        timeline: Timeline,
    ) {
        if (mediaSource !== childSource) return
        if (timeline.windowCount != 1 || timeline.periodCount != 1) {
            synchronized(stateLock) {
                if (!invalidated && sourceInfoError == null) {
                    sourceInfoError = IOException(
                        "Deferred remote child timeline must contain exactly one window and one period; " +
                            "was ${timeline.windowCount} window(s) and ${timeline.periodCount} period(s)",
                    )
                }
            }
            return
        }
        hasPublishedTimeline = true
        CloudABTrace.emit("DEFERRED_TIMELINE", occurrenceId, generation = generation,
            state = "one_window_one_period")
        refreshSourceInfo(TimelineWithUpdatedMediaItem.create(timeline, originalMediaItem))
    }

    override fun maybeThrowSourceInfoRefreshError() {
        synchronized(stateLock) { sourceInfoError }?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun createPeriod(
        id: MediaSource.MediaPeriodId,
        allocator: Allocator,
        startPositionUs: Long,
    ): MediaPeriod = checkNotNull(childSource) { "Resolved child is not attached" }
        .createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        childSource?.releasePeriod(mediaPeriod)
    }

    override fun releaseSourceInternal() {
        invalidate()
        playbackHandler = null
        super.releaseSourceInternal()
    }
}
