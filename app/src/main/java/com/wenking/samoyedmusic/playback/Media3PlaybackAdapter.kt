package com.wenking.samoyedmusic.playback

import android.os.Handler
import android.os.Looper

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttemptRegistry
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticMediaState
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackMedia3ErrorClass
import com.wenking.samoyedmusic.diagnostics.PlaybackMedia3ErrorCode
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.diagnostics.RankPlaybackDiagnosticRegistry
import java.io.File
import java.net.URI

internal sealed interface MediaItemDescriptorSource {
    data class Uri(val value: String) : MediaItemDescriptorSource
    data object DeferredRemote : MediaItemDescriptorSource
}

internal data class MediaItemDescriptor(
    val occurrenceId: PlaybackQueueEntryId,
    val source: MediaItemDescriptorSource,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val artworkUrl: String? = null,
    val deferredGeneration: Long = 0L,
) {
    val uri: String?
        get() = (source as? MediaItemDescriptorSource.Uri)?.value
}

internal sealed interface MediaItemAdaptation {
    data class Available(val descriptor: MediaItemDescriptor) : MediaItemAdaptation
    data class Unavailable(val error: PlaybackError) : MediaItemAdaptation
}

internal class Media3PlaybackSourceAdapter(
    private val sourceResolver: PlaybackSourceResolver = ContextPlaybackSourceResolver,
) {
    fun describe(entry: PlaybackQueueEntry): MediaItemAdaptation {
        if (entry.requiresDeferredSourceMaterialization()) {
            return MediaItemAdaptation.Available(entry.descriptor(MediaItemDescriptorSource.DeferredRemote))
        }
        return when (val resolution = sourceResolver.resolve(entry)) {
            is PlaybackSourceResolution.Unavailable -> MediaItemAdaptation.Unavailable(resolution.error)
            is PlaybackSourceResolution.Resolved -> when (val source = resolution.source) {
                is ResolvedPlaybackSource.LocalMedia -> if (source.location.isSupportedLocalLocation()) {
                    MediaItemAdaptation.Available(entry.descriptor(MediaItemDescriptorSource.Uri(source.location)))
                } else {
                    MediaItemAdaptation.Unavailable(
                        PlaybackError.UnsupportedSource(
                            "Local source must be a content URI, file URI, or absolute filesystem path",
                        ),
                    )
                }
                is ResolvedPlaybackSource.DeterministicDemo -> MediaItemAdaptation.Available(
                    entry.descriptor(MediaItemDescriptorSource.Uri("asset:///${source.assetKey}")),
                )
            }
        }
    }

    fun describeDeferredRemote(entry: PlaybackQueueEntry, generation: Long): MediaItemDescriptor {
        require(entry.requiresDeferredSourceMaterialization()) { "Deferred remote descriptor requires remote-resolution authority" }
        require(generation >= 0L) { "Deferred remote generation must be non-negative" }
        return entry.descriptor(MediaItemDescriptorSource.DeferredRemote, generation)
    }

    private fun PlaybackQueueEntry.descriptor(
        source: MediaItemDescriptorSource,
        deferredGeneration: Long = 0L,
    ) = MediaItemDescriptor(
        occurrenceId = occurrenceId,
        source = source,
        title = presentation.title,
        artist = presentation.artist,
        album = presentation.album,
        durationMs = presentation.durationMs,
        artworkUrl = presentation.artworkUrl,
        deferredGeneration = deferredGeneration,
    )
}

private fun String.isSupportedLocalLocation(): Boolean {
    if (startsWith('/')) return true
    val parsed = runCatching { URI(this) }.getOrNull() ?: return false
    return when (parsed.scheme?.lowercase()) {
        "content" -> !parsed.authority.isNullOrBlank()
        "file" -> parsed.isAbsolute && !parsed.path.isNullOrBlank()
        null -> parsed.path?.startsWith('/') == true || File(this).isAbsolute
        else -> false
    }
}

internal fun MediaItemDescriptor.toMediaItem(): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setDurationMs(durationMs)
        .apply {
            // Android standard media-card artwork; native ColorOS lyricInfo shares this item.
            artworkUrl?.takeIf(String::isNotBlank)?.let { url ->
                runCatching { android.net.Uri.parse(url) }.getOrNull()
                    ?.takeIf { it.scheme == "https" || it.scheme == "http" || it.scheme == "content" }
                    ?.let(::setArtworkUri)
            }
        }
        .build()
    val builder = MediaItem.Builder()
        .setMediaId(occurrenceId.value)
        .setMediaMetadata(metadata)
    when (val descriptorSource = source) {
        is MediaItemDescriptorSource.Uri -> builder.setUri(descriptorSource.value)
        MediaItemDescriptorSource.DeferredRemote -> builder.markAsDeferredRemote(deferredGeneration)
    }
    return builder.build()
}

internal data class PlaybackEngineSnapshot(
    val queueEntries: List<PlaybackQueueEntry> = emptyList(),
    val currentQueueIndex: Int = -1,
    val resolvedPlaybackQuality: AudioQuality? = null,
    val hasResolvedRemoteSourceAuthority: Boolean = false,
    val favoriteWriteMetadata: RemoteFavoriteWriteMetadata? = null,
    val qualitySwitchAvailable: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val playbackMode: PlaybackMode = PlaybackMode.Sequential,
    val phase: PlaybackPhase = PlaybackPhase.Idle,
    val error: PlaybackError? = null,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
) {
    val currentOccurrence: PlaybackQueueEntry? get() = queueEntries.getOrNull(currentQueueIndex)
}

internal sealed interface EngineOccurrenceResolution {
    data class Known(
        val occurrenceId: PlaybackQueueEntryId,
        val queueIndex: Int,
    ) : EngineOccurrenceResolution

    data class Invalid(val detail: String) : EngineOccurrenceResolution
}

internal fun resolveEngineOccurrence(
    mediaId: String?,
    queueEntries: List<PlaybackQueueEntry>,
): EngineOccurrenceResolution {
    val occurrenceId = mediaId
        ?.takeIf(String::isNotBlank)
        ?.let { value -> runCatching { PlaybackQueueEntryId(value) }.getOrNull() }
        ?: return EngineOccurrenceResolution.Invalid("Engine current mediaId is missing or invalid")
    val queueIndex = queueEntries.indexOfFirst { it.occurrenceId == occurrenceId }
    return if (queueIndex >= 0) {
        EngineOccurrenceResolution.Known(occurrenceId, queueIndex)
    } else {
        EngineOccurrenceResolution.Invalid("Engine current mediaId does not map to an authoritative queue occurrence: ${occurrenceId.value}")
    }
}

internal object Media3PlaybackStateMapper {
    fun phase(playbackState: Int, error: PlaybackException?): PlaybackPhase = when {
        error != null -> PlaybackPhase.Error
        playbackState == Player.STATE_IDLE -> PlaybackPhase.Idle
        playbackState == Player.STATE_BUFFERING -> PlaybackPhase.Buffering
        playbackState == Player.STATE_READY -> PlaybackPhase.Ready
        playbackState == Player.STATE_ENDED -> PlaybackPhase.Ended
        else -> PlaybackPhase.Error
    }

    fun engineError(error: PlaybackException): PlaybackError.EngineFailure =
        PlaybackError.EngineFailure("${error.errorCodeName}: ${error.message.orEmpty()}".trim())
}

internal data class Media3TimelinePolicy(
    val repeatMode: Int,
    val shuffleEnabled: Boolean,
    val shuffleIndices: List<Int>,
)

internal fun media3TimelinePolicy(
    mode: PlaybackMode,
    queueEntries: List<PlaybackQueueEntry>,
    traversalSession: PlaybackTraversalSession,
): Media3TimelinePolicy = Media3TimelinePolicy(
    repeatMode = if (mode == PlaybackMode.SingleRepeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF,
    shuffleEnabled = mode == PlaybackMode.Shuffle,
    shuffleIndices = traversalSession.shuffleOrder.map { occurrenceId ->
        queueEntries.indexOfFirst { it.occurrenceId == occurrenceId }
    },
)

internal interface PlaybackEngine {
    val currentMediaItemIndex: Int
    val currentMediaId: String?
    val isPlaying: Boolean
    val playWhenReady: Boolean get() = isPlaying
    val positionMs: Long
    val durationMs: Long
    val bufferedPositionMs: Long
    val phase: PlaybackPhase
    val error: PlaybackError.EngineFailure?
    /** Identity captured when the currently reported engine error was raised. */
    val errorMediaId: String? get() = currentMediaId.takeIf { error != null }
    /** Deferred generation captured with [errorMediaId], when the engine can attribute it exactly. */
    val errorDeferredGeneration: Long? get() = null
    val remoteMediaLoadFailure: RemoteMediaLoadFailure? get() = null
    val sourceOpenFailure: RemoteSourceOpenFailureEvent? get() = null
    val diagnosticErrorCodeName: String? get() = null
    /** Incremented by the native engine on a position discontinuity (seek, skip, timeline change). */
    val diagnosticDiscontinuityGeneration: Long get() = 0L

    fun setObserver(observer: (() -> Unit)?)
    fun setSeekObserver(observer: ((mediaId: String, positionMs: Long) -> Unit)?) = Unit
    fun executeOnApplicationThread(action: () -> Unit) {
        action()
    }
    fun afterTimelineUpdate(action: () -> Unit) = action()
    fun applyPlayWhenReady(playWhenReady: Boolean) = Unit
    fun preflightItems(items: List<MediaItemDescriptor>)
    fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int)
    fun addItems(index: Int, items: List<MediaItemDescriptor>)
    fun removeItem(index: Int)
    fun replaceItem(index: Int, item: MediaItemDescriptor) {
        error("Current-item replacement is not supported by this PlaybackEngine")
    }
    fun clearItems()
    fun applyTimelinePolicy(policy: Media3TimelinePolicy)
    fun prepare(playWhenReady: Boolean)
    fun seekToItem(index: Int, playWhenReady: Boolean)
    fun seekToItem(index: Int, positionMs: Long, playWhenReady: Boolean) {
        seekToItem(index, playWhenReady)
    }
}

@UnstableApi
internal class Media3PlaybackEngine(private val player: ExoPlayer) : PlaybackEngine, Player.Listener {
    private var observer: (() -> Unit)? = null
    private var seekObserver: ((String, Long) -> Unit)? = null
    private var discontinuityGeneration = 0L
    private var playbackSettingsGeneration = 0L
    private var failedMediaId: String? = null
    private var failedDeferredGeneration: Long? = null
    private var failedRemoteMediaLoad: RemoteMediaLoadFailure? = null
    private var failedSourceOpenFailure: RemoteSourceOpenFailureEvent? = null
    private val applicationHandler = Handler(player.applicationLooper)
    private val playbackHandler by lazy(LazyThreadSafetyMode.NONE) { Handler(player.playbackLooper) }
    override val diagnosticDiscontinuityGeneration: Long get() = discontinuityGeneration

    override val currentMediaItemIndex: Int get() = player.currentMediaItemIndex
    override val currentMediaId: String? get() = player.currentMediaItem?.mediaId
    override val isPlaying: Boolean get() = player.isPlaying
    override val playWhenReady: Boolean get() = player.playWhenReady
    override val positionMs: Long get() = player.currentPosition
    override val durationMs: Long get() = player.duration
    override val bufferedPositionMs: Long get() = player.bufferedPosition
    override val phase: PlaybackPhase get() = Media3PlaybackStateMapper.phase(player.playbackState, player.playerError)
    override val error: PlaybackError.EngineFailure?
        get() = player.playerError?.let { error ->
            val httpStatus = error.remoteMediaHttpStatus().takeIf { failedDeferredGeneration != null }
            if (httpStatus == null) Media3PlaybackStateMapper.engineError(error)
            else PlaybackError.EngineFailure("${error.errorCodeName}: Remote audio HTTP $httpStatus")
        }
    override val errorMediaId: String?
        get() = failedMediaId.takeIf { player.playerError != null }
    override val errorDeferredGeneration: Long?
        get() = failedDeferredGeneration.takeIf { player.playerError != null }
    override val remoteMediaLoadFailure: RemoteMediaLoadFailure?
        get() = failedRemoteMediaLoad.takeIf { player.playerError != null }
    override val sourceOpenFailure: RemoteSourceOpenFailureEvent?
        get() = failedSourceOpenFailure.takeIf { player.playerError != null }
    override val diagnosticErrorCodeName: String?
        get() = player.playerError?.errorCodeName

    override fun setObserver(observer: (() -> Unit)?) {
        if (this.observer == null && observer != null) player.addListener(this)
        if (this.observer != null && observer == null) player.removeListener(this)
        this.observer = observer
    }

    override fun setSeekObserver(observer: ((String, Long) -> Unit)?) {
        seekObserver = observer
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        val mediaId = newPosition.mediaItem?.mediaId ?: return
        if (reason == Player.DISCONTINUITY_REASON_SEEK && oldPosition.mediaItem?.mediaId == mediaId) {
            seekObserver?.invoke(mediaId, newPosition.positionMs)
        }
    }

    override fun executeOnApplicationThread(action: () -> Unit) {
        if (Looper.myLooper() == player.applicationLooper) {
            action()
        } else {
            applicationHandler.postAtFrontOfQueue(action)
        }
    }

    override fun afterTimelineUpdate(action: () -> Unit) {
        val timelineGeneration = discontinuityGeneration
        val settingsGeneration = playbackSettingsGeneration
        // ExoPlayer posts acknowledgements for preceding operations before this callback.
        // An intervening seek or play/pause can leave a newer acknowledgement outstanding.
        playbackHandler.post {
            applicationHandler.post {
                if (timelineGeneration != discontinuityGeneration || settingsGeneration != playbackSettingsGeneration) {
                    afterTimelineUpdate(action)
                } else {
                    action()
                }
            }
        }
    }

    override fun applyPlayWhenReady(playWhenReady: Boolean) {
        player.playWhenReady = playWhenReady
    }

    override fun preflightItems(items: List<MediaItemDescriptor>) {
        items.forEach { it.toMediaItem() }
    }

    override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
        player.setMediaItems(items.map(MediaItemDescriptor::toMediaItem), startIndex, 0L)
    }

    override fun addItems(index: Int, items: List<MediaItemDescriptor>) {
        player.addMediaItems(index, items.map(MediaItemDescriptor::toMediaItem))
    }

    override fun removeItem(index: Int) = player.removeMediaItem(index)

    override fun replaceItem(index: Int, item: MediaItemDescriptor) =
        player.replaceMediaItem(index, item.toMediaItem())

    override fun clearItems() = player.clearMediaItems()

    override fun applyTimelinePolicy(policy: Media3TimelinePolicy) {
        playbackSettingsGeneration++
        player.repeatMode = policy.repeatMode
        player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(policy.shuffleIndices.toIntArray(), 0L))
        player.shuffleModeEnabled = policy.shuffleEnabled
    }

    override fun prepare(playWhenReady: Boolean) {
        FourIssuePadDiagnostics.media3Prepare(playWhenReady)
        player.prepare()
        player.playWhenReady = playWhenReady
    }

    override fun seekToItem(index: Int, playWhenReady: Boolean) {
        player.seekTo(index, C.TIME_UNSET)
        player.playWhenReady = playWhenReady
    }

    override fun seekToItem(index: Int, positionMs: Long, playWhenReady: Boolean) {
        player.seekTo(index, positionMs.coerceAtLeast(0L))
        player.playWhenReady = playWhenReady
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) ||
            events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
            events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
            events.contains(Player.EVENT_PLAYER_ERROR)) {
            val id = player.currentMediaItem?.mediaId?.let {
                runCatching { PlaybackQueueEntryId(it) }.getOrNull()
            }
            CloudABTrace.emit("MEDIA3_EVENT", id,
                state = when (player.playbackState) {
                    Player.STATE_BUFFERING -> "BUFFERING"
                    Player.STATE_READY -> "READY"
                    Player.STATE_ENDED -> "ENDED"
                    Player.STATE_IDLE -> "IDLE"
                    else -> "OTHER"
                },
                playWhenReady = player.playWhenReady, positionMs = player.currentPosition)
        }
        if (player.playerError == null) {
            failedMediaId = null
            failedDeferredGeneration = null
            failedRemoteMediaLoad = null
            failedSourceOpenFailure = null
        }
        if (events.contains(Player.EVENT_POSITION_DISCONTINUITY) ||
            events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
            events.contains(Player.EVENT_TIMELINE_CHANGED)) discontinuityGeneration++
        if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
            events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) playbackSettingsGeneration++
        observer?.invoke()
    }

    override fun onPlayerError(error: PlaybackException) {
        // Another listener may have synchronously prepared a new source before this callback.
        if (player.playerError !== error) return
        CloudABTrace.emit("MEDIA3_ERROR",
            occurrenceId = player.currentMediaItem?.mediaId?.let {
                runCatching { PlaybackQueueEntryId(it) }.getOrNull()
            }, state = error.errorCodeName, playWhenReady = player.playWhenReady)
        val failedItem = player.currentMediaItem
        failedMediaId = failedItem?.mediaId
        failedDeferredGeneration = failedItem
            ?.takeIf(MediaItem::isDeferredRemote)
            ?.deferredRemoteGeneration()
        val failedPeriod = (error as? ExoPlaybackException)?.mediaPeriodId
        val periodIndex = player.currentPeriodIndex
        val timeline = player.currentTimeline
        // Media3 1.10.1 only surfaces a progressive period's prepare/stream error when playback
        // needs that period. In repeat-one, periodUid alone is shared across distinct sequences.
        // Preserve the native sequence, and let Media3 own playing/future/released lifecycle.
        failedSourceOpenFailure = error.remoteSourceOpenFailure()?.takeIf { event ->
            failedPeriod != null && event.context.occurrenceId.value == failedMediaId &&
                event.context.deferredGeneration == failedDeferredGeneration &&
                periodIndex in 0 until timeline.periodCount &&
                timeline.getUidOfPeriod(periodIndex) == failedPeriod.periodUid
        }?.copy(nativeWindowSequenceNumber = failedPeriod?.windowSequenceNumber)
        failedRemoteMediaLoad = if (failedPeriod == null || periodIndex !in 0 until timeline.periodCount ||
            timeline.getUidOfPeriod(periodIndex) == failedPeriod.periodUid
        ) error.remoteMediaLoadFailure() else null
        observer?.invoke()
    }
}

/** Owns the domain queue and projects it one-to-one into the single service ExoPlayer timeline. */
internal class ServicePlaybackCoordinator(
    private val engine: PlaybackEngine,
    private val sourceAdapter: Media3PlaybackSourceAdapter = Media3PlaybackSourceAdapter(),
    private val shuffleOrderGenerator: ShuffleOrderGenerator = RandomShuffleOrderGenerator,
    private val remoteSourceStateMachine: RemotePlaybackSourceStateMachine? = null,
    private val remoteMaterializationRegistry: DeferredRemoteMediaSourceRegistry? = null,
    private val cloudSourceStateMachine: CloudPlaybackSourceStateMachine? = null,
    private val remoteCloudFallbackOrchestrator: RemoteCloudFallbackOrchestrator? = null,
    private val publishDestructiveAuthority: (PlaybackEngineSnapshot?) -> Unit = {},
    private val postRemoteRecovery: (() -> Unit) -> Unit = {},
    private val hasValidatedNetwork: () -> Boolean = { false },
    private val modePreferenceStore: PlaybackModePreferenceStore? = null,
    private val sessionPersistence: AudioSessionPersistence? = null,
    private val recoveryNowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val diagnosticPlayerInstanceId = FourIssuePadDiagnostics.nextPlayerInstanceId()
    private sealed interface DescriptorPreparation {
        data class Ready(val items: List<MediaItemDescriptor>) : DescriptorPreparation
        data class Failed(val error: PlaybackError) : DescriptorPreparation
    }

    private data class ReplacementPreparation(
        val entries: List<PlaybackQueueEntry>,
        val items: List<MediaItemDescriptor>,
        val startIndex: Int,
        val traversalSession: PlaybackTraversalSession,
        val timelinePolicy: Media3TimelinePolicy,
    )

    private data class CoordinatorRestorePoint(
        val entries: List<PlaybackQueueEntry>,
        val items: List<MediaItemDescriptor>,
        val currentOccurrenceId: PlaybackQueueEntryId?,
        val traversalSession: PlaybackTraversalSession,
        val playbackMode: PlaybackMode,
        val timelinePolicy: Media3TimelinePolicy,
        val playWhenReady: Boolean,
        val awaitingRestoredPlay: Boolean,
        val positionMs: Long,
    )

    private data class PendingPositionRestore(
        val occurrenceId: PlaybackQueueEntryId,
        val generation: Long,
        val targetPositionMs: Long,
    )

    private data class RemotePlaybackPosition(
        val occurrenceId: PlaybackQueueEntryId,
        val positionMs: Long,
    )

    private data class RemoteMediaInterruption(
        val occurrenceId: PlaybackQueueEntryId,
        var failedGeneration: Long,
        var sourceAttemptId: Long,
        var positionMs: Long,
        var automaticAttempts: Int = 0,
        var intendedPlayWhenReady: Boolean,
        var waiting: Boolean = true,
        var retryAtMs: Long,
        var lastAttemptMs: Long? = null,
        var reopenedGeneration: Long? = null,
    )

    private data class PendingFreshSourceRecovery(
        val occurrenceId: PlaybackQueueEntryId,
        val generation: Long,
        val sourceAttemptId: Long,
        var playWhenReady: Boolean,
        var deliveryScheduled: Boolean = false,
        var waitingForPlay: Boolean = false,
        var recreateAfterStop: Boolean = false,
    )

    private data class FreshRecoveryProgress(
        val occurrenceId: PlaybackQueueEntryId,
        val generation: Long,
        val attemptId: Long,
        val discontinuity: Long,
        val positionMs: Long,
    )

    private data class PendingCloudSourceRecovery(
        val occurrenceId: PlaybackQueueEntryId,
        val generation: Long,
        val sourceAttemptId: Long,
        val playWhenReady: Boolean,
    )

    private data class CloudRecoveryIntent(
        val occurrenceId: PlaybackQueueEntryId,
        val sourceContext: PlaybackSourceContext.PrivateMusicCloudResolution,
        val playWhenReady: Boolean,
    )

    private var traversalSession = PlaybackTraversalSession.Empty
    private var queueEntries: List<PlaybackQueueEntry> = emptyList()
    private var currentOccurrenceId: PlaybackQueueEntryId? = null
    private var playbackMode: PlaybackMode = modePreferenceStore?.read() ?: PlaybackMode.Sequential
    private var hasSessionAuthority = false
    private var awaitingRestoredPlay = false
    private var stableError: PlaybackError? = null
    private var snapshotObserver: ((PlaybackEngineSnapshot) -> Unit)? = null
    private var coordinatorMutationInProgress = false
        set(value) {
            field = value
            if (value) publishDestructiveAuthority(null)
        }
    private var pendingPositionRestore: PendingPositionRestore? = null
    private var pendingFreshSourceRecovery: PendingFreshSourceRecovery? = null
    private var freshRecoveryProgress: FreshRecoveryProgress? = null
    private var remotePlaybackPosition: RemotePlaybackPosition? = null
    private var remoteMediaInterruption: RemoteMediaInterruption? = null
    private var pendingCloudSourceRecovery: PendingCloudSourceRecovery? = null
    private var cloudRecoveryIntent: CloudRecoveryIntent? = null
    private var lastObservedPlayWhenReady = engine.playWhenReady
    private val installedCloudGenerations = mutableMapOf<PlaybackQueueEntryId, Long>()

    var snapshot: PlaybackEngineSnapshot = PlaybackEngineSnapshot()
        private set

    init {
        engine.applyTimelinePolicy(media3TimelinePolicy(playbackMode, queueEntries, traversalSession))
        engine.setObserver(::onEngineChanged)
        engine.setSeekObserver(::recordRemoteSeek)
        remoteMaterializationRegistry?.setSourceOpenFailureObserver { event ->
            engine.executeOnApplicationThread {
                onRemoteSourceOpenFailure(event)
            }
        }
        remoteSourceStateMachine?.setStateObserver {
            recordTransientSourceFailure()
            retireFailedLiteSource()
            installAcceptedQualitySwitch()
            reconcileRemoteCloudFallback()
            deliverAcceptedRemoteSource()
            if (!coordinatorMutationInProgress) publishSnapshot()
        }
        cloudSourceStateMachine?.setStateObserver {
            retireRevokedCloudFallbackSources()
            deliverAcceptedCloudSource()
            if (!coordinatorMutationInProgress) publishSnapshot()
        }
        remoteCloudFallbackOrchestrator?.setStateObserver {
            retireRevokedCloudFallbackSources()
            if (!coordinatorMutationInProgress) publishSnapshot()
        }
        publishSnapshot()
    }

    fun setSnapshotObserver(observer: ((PlaybackEngineSnapshot) -> Unit)?) {
        snapshotObserver = observer
        observer?.invoke(snapshot)
    }

    /** Only service creation calls this; reconnecting controllers observe the existing live timeline. */
    fun restoreSessionIfEmpty(session: DurableAudioSession): Boolean {
        if (hasSessionAuthority || queueEntries.isNotEmpty() || engine.currentMediaId != null || session.entries.isEmpty()) return false
        if (session.entries.map { it.occurrenceId }.toSet().size != session.entries.size) return false
        val index = session.entries.indexOfFirst { it.occurrenceId == session.currentOccurrenceId }.takeIf { it >= 0 } ?: 0
        val ids = session.entries.map { it.occurrenceId }
        val order = session.shuffleOrder.takeIf { it.size == ids.size && it.toSet() == ids.toSet() } ?: ids
        val items = when (val prepared = prepareDescriptors(session.entries)) {
            is DescriptorPreparation.Ready -> prepared.items
            is DescriptorPreparation.Failed -> return false
        }
        val restorePoint = prepareRestorePoint() ?: return false
        return executeCoherentMutation("restore audio session", restorePoint) {
            awaitingRestoredPlay = true
            engine.applyPlayWhenReady(false)
            engine.setQueue(items, index)
            queueEntries = session.entries
            traversalSession = PlaybackTraversalSession(order)
            currentOccurrenceId = session.entries[index].occurrenceId
            engine.applyTimelinePolicy(media3TimelinePolicy(playbackMode, queueEntries, traversalSession))
            val duration = session.entries[index].presentation.durationMs ?: C.TIME_UNSET
            val position = if (session.currentOccurrenceId == currentOccurrenceId) session.positionMs.clampToKnownDuration(duration) else 0L
            engine.seekToItem(index, position, playWhenReady = false)
            requireKnownEngineOccurrence(queueEntries)
            remotePlaybackPosition = RemotePlaybackPosition(requireNotNull(currentOccurrenceId), position)
            stableError = null
            // No prepare, audio focus or source lookup. Media3 owns the metadata and real idle cursor.
            reconcileRemoteSources()
        }
    }

    fun replaceQueue(
        entries: List<PlaybackQueueEntry>,
        startIndex: Int,
        playWhenReady: Boolean,
        diagnosticSource: PlaybackQueueDiagnosticSource = PlaybackQueueDiagnosticSource.NONE,
    ): Boolean {
        if (entries.isEmpty()) {
            return clearQueue()
        }
        if (startIndex !in entries.indices) return false

        FourIssuePadDiagnostics.queueReplacementRequest(
            playerInstance = diagnosticPlayerInstanceId,
            oldQueueSize = queueEntries.size,
            oldIndex = currentQueueIndex(),
            oldOccurrenceId = currentOccurrenceId?.value,
            newQueueSize = entries.size,
            newIndex = startIndex,
            playWhenReady = playWhenReady,
            positionMs = engine.positionMs,
        )

        val prepared = prepareReplacement(entries, startIndex) ?: return false
        val restorePoint = prepareRestorePoint() ?: return false
        val rankOccurrenceIds = if (diagnosticSource == PlaybackQueueDiagnosticSource.RANK) {
            prepared.entries.map { it.occurrenceId.value }
        } else {
            emptyList()
        }
        val replaced = executeCoherentMutation("replace queue", restorePoint) {
            awaitingRestoredPlay = false
            engine.setQueue(prepared.items, prepared.startIndex)
            engine.applyTimelinePolicy(prepared.timelinePolicy)
            engine.prepare(playWhenReady)
            val engineOccurrence = requireKnownEngineOccurrence(prepared.entries)
            val expectedOccurrence = prepared.entries[prepared.startIndex].occurrenceId
            check(engineOccurrence.occurrenceId == expectedOccurrence) {
                "Engine selected ${engineOccurrence.occurrenceId.value} instead of replacement start ${expectedOccurrence.value}"
            }

            queueEntries = prepared.entries
            traversalSession = prepared.traversalSession
            currentOccurrenceId = engineOccurrence.occurrenceId
            stableError = null
            rankOccurrenceIds.forEach(RankPlaybackDiagnosticRegistry::markOccurrence)
            reconcileRemoteSources()
        }
        if (!replaced) rankOccurrenceIds.forEach(RankPlaybackDiagnosticRegistry::removeOccurrence)
        FourIssuePadDiagnostics.queueReplacementResult(
            playerInstance = diagnosticPlayerInstanceId,
            success = replaced,
            queueSize = queueEntries.size,
            currentIndex = currentQueueIndex(),
            occurrenceId = currentOccurrenceId?.value,
            playWhenReady = engine.playWhenReady,
            positionMs = engine.positionMs,
        )
        return replaced
    }

    fun enqueueNext(entries: List<PlaybackQueueEntry>): Boolean {
        if (entries.isEmpty()) return true
        if (queueEntries.isEmpty()) return replaceQueue(entries, 0, playWhenReady = true)
        val additions = entries.map(PlaybackQueueEntry::asNewOccurrence)
        val resolvedItems = when (val preparation = prepareDescriptors(additions)) {
            is DescriptorPreparation.Ready -> preparation.items
            is DescriptorPreparation.Failed -> {
                stableError = preparation.error
                publishSnapshot()
                return false
            }
        }
        val insertAt = (currentQueueIndex() + 1).coerceIn(0, queueEntries.size)
        val previousOccurrenceId = currentOccurrenceId
        val candidateEntries = queueEntries.toMutableList().apply { addAll(insertAt, additions) }
        val candidateTraversal = traversalSession.enqueueNext(
            currentOccurrenceId = previousOccurrenceId,
            additions = additions.map(PlaybackQueueEntry::occurrenceId),
        )
        val candidatePolicy = media3TimelinePolicy(playbackMode, candidateEntries, candidateTraversal)
        val restorePoint = prepareRestorePoint() ?: return false
        return executeCoherentMutation("enqueue next", restorePoint) {
            engine.addItems(insertAt, resolvedItems)
            engine.applyTimelinePolicy(candidatePolicy)
            val engineOccurrence = requireKnownEngineOccurrence(candidateEntries)
            check(engineOccurrence.occurrenceId == previousOccurrenceId) {
                "Enqueue changed the current occurrence from ${previousOccurrenceId?.value} to ${engineOccurrence.occurrenceId.value}"
            }

            queueEntries = candidateEntries
            traversalSession = candidateTraversal
            currentOccurrenceId = engineOccurrence.occurrenceId
            stableError = null
            reconcileRemoteSources()
        }
    }

    fun playOccurrence(occurrenceId: PlaybackQueueEntryId): Boolean {
        val index = queueEntries.indexOfFirst { it.occurrenceId == occurrenceId }
        if (index < 0) return false
        val wasCurrent = occurrenceId == currentOccurrenceId
        if (wasCurrent &&
            (shouldDeferNativePrepare() || isCloudRecoveryRetryCandidate(occurrenceId))
        ) {
            onPlayRequested()
            return true
        }
        val restorePoint = prepareRestorePoint() ?: return false
        return executeCoherentMutation("play occurrence", restorePoint) {
            awaitingRestoredPlay = false
            engine.seekToItem(index, playWhenReady = true)
            if (engine.phase == PlaybackPhase.Idle || engine.error != null) {
                engine.prepare(playWhenReady = true)
            }
            val engineOccurrence = requireKnownEngineOccurrence(queueEntries)
            check(engineOccurrence.occurrenceId == occurrenceId) {
                "Engine seek resolved to ${engineOccurrence.occurrenceId.value} instead of ${occurrenceId.value}"
            }
            currentOccurrenceId = engineOccurrence.occurrenceId
            stableError = null
            reconcileRemoteSources()
            if (wasCurrent) {
                remoteSourceStateMachine?.onReselected(occurrenceId)
                cloudSourceStateMachine?.onReselected(occurrenceId)
            }
        }
    }

    fun requestPlaybackQuality(occurrenceId: PlaybackQueueEntryId, requestedQuality: AudioQuality): Boolean {
        if (occurrenceId != currentOccurrenceId || requestedQuality !in AudioQuality.providerRequestable) return false
        if (freshRemoteRecoveryOccurrenceId() != null) return false
        val stateMachine = remoteSourceStateMachine ?: return false
        val entry = queueEntries.getOrNull(currentQueueIndex())
            ?.takeIf { it.occurrenceId == occurrenceId && it.requiresRemoteSourceResolution() }
            ?: return false
        if (stateMachine.stateFor(entry.occurrenceId) !is RemotePlaybackSourceState.Resolved) return false
        val started = stateMachine.requestQualitySwitch(occurrenceId, requestedQuality)
        if (started) cancelOrdinaryRecovery()
        return started
    }

    fun removeOccurrence(occurrenceId: PlaybackQueueEntryId): Boolean {
        val removeIndex = queueEntries.indexOfFirst { it.occurrenceId == occurrenceId }
        if (removeIndex < 0) return false
        val previousOccurrenceId = currentOccurrenceId
        val wasCurrent = previousOccurrenceId == occurrenceId
        val wasPlaying = snapshot.isPlaying
        val nextId = if (wasCurrent) traversalTarget(PlaybackTraversalCommand.ExplicitNext, wrapManual = false) else null
        val previousId = if (wasCurrent && nextId == null) {
            traversalTarget(PlaybackTraversalCommand.ExplicitPrevious, wrapManual = false)
        } else null
        val targetId = nextId ?: previousId
        val candidateEntries = queueEntries.toMutableList().apply { removeAt(removeIndex) }
        val candidateTraversal = traversalSession.remove(occurrenceId)
        val candidatePolicy = media3TimelinePolicy(playbackMode, candidateEntries, candidateTraversal)
        val restorePoint = prepareRestorePoint() ?: return false

        return executeCoherentMutation("remove occurrence", restorePoint) {
            engine.removeItem(removeIndex)
            if (candidateEntries.isEmpty()) {
                check(engine.currentMediaId == null) { "Engine retained a current mediaId after removing the final occurrence" }
                queueEntries = emptyList()
                traversalSession = PlaybackTraversalSession.Empty
                currentOccurrenceId = null
                stableError = null
                reconcileRemoteSources()
                return@executeCoherentMutation
            }

            engine.applyTimelinePolicy(candidatePolicy)
            if (wasCurrent && targetId != null && engine.currentMediaId != targetId.value) {
                val targetIndex = candidateEntries.indexOfFirst { it.occurrenceId == targetId }
                check(targetIndex >= 0) { "Traversal target ${targetId.value} disappeared during removal" }
                engine.seekToItem(targetIndex, wasPlaying)
            }
            val engineOccurrence = requireKnownEngineOccurrence(candidateEntries)
            val expectedOccurrence = if (wasCurrent) targetId else previousOccurrenceId
            check(engineOccurrence.occurrenceId == expectedOccurrence) {
                "Remove resolved current occurrence to ${engineOccurrence.occurrenceId.value} instead of ${expectedOccurrence?.value}"
            }

            queueEntries = candidateEntries
            traversalSession = candidateTraversal
            currentOccurrenceId = engineOccurrence.occurrenceId
            stableError = null
            reconcileRemoteSources()
        }
    }

    /** Standard App/session/media-key transport. Automatic transitions remain native Media3. */
    fun navigateManually(command: PlaybackTraversalCommand): Boolean {
        if (command == PlaybackTraversalCommand.AutomaticCompletion) return false
        val target = traversalTarget(command) ?: return false
        val index = queueEntries.indexOfFirst { it.occurrenceId == target }
        if (index < 0) return false
        val restorePoint = prepareRestorePoint() ?: return false
        return executeCoherentMutation("manual navigation", restorePoint) {
            engine.seekToItem(index, playWhenReady = restorePoint.playWhenReady)
            val occurrence = requireKnownEngineOccurrence(queueEntries)
            check(occurrence.occurrenceId == target) { "Manual seek selected a different occurrence" }
            currentOccurrenceId = target
            stableError = null
            reconcileRemoteSources()
        }
    }

    fun setPlaybackMode(mode: PlaybackMode): Boolean {
        if (mode == playbackMode) return true
        val candidatePolicy = media3TimelinePolicy(mode, queueEntries, traversalSession)
        val restorePoint = prepareRestorePoint() ?: return false
        return executeCoherentMutation("set playback mode", restorePoint,
            rollbackEngine = { engine.applyTimelinePolicy(restorePoint.timelinePolicy) },
        ) {
            engine.applyTimelinePolicy(candidatePolicy)
            if (queueEntries.isNotEmpty()) {
                val engineOccurrence = requireKnownEngineOccurrence(queueEntries)
                check(engineOccurrence.occurrenceId == currentOccurrenceId) {
                    "Mode change moved current occurrence from ${currentOccurrenceId?.value} to ${engineOccurrence.occurrenceId.value}"
                }
            }
            check(modePreferenceStore?.write(mode) != false) { "Unable to persist playback mode" }
            playbackMode = mode
            stableError = null
        }
    }

    fun clearQueue(): Boolean {
        if (queueEntries.isEmpty() && engine.currentMediaId == null) {
            hasSessionAuthority = true
            awaitingRestoredPlay = false
            stableError = null
            reconcileRemoteSources()
            publishSnapshot()
            persistSession(force = true)
            return true
        }
        val restorePoint = prepareRestorePoint() ?: return false
        return executeCoherentMutation("clear queue", restorePoint) {
            engine.clearItems()
            check(engine.currentMediaId == null) { "Engine retained a current mediaId after clear" }
            queueEntries = emptyList()
            awaitingRestoredPlay = false
            traversalSession = PlaybackTraversalSession.Empty
            currentOccurrenceId = null
            stableError = null
            reconcileRemoteSources()
        }
    }

    fun onPlayRequested() {
        // Explicit Play can restore the matching episode while either resolver is running.
        // It joins that request and retains its budget; a network signal cannot do this.
        remoteMediaInterruption?.takeIf {
            currentOrdinaryRemoteEntry()?.occurrenceId == it.occurrenceId &&
                remoteMaterializationRegistry?.generationFor(it.occurrenceId) == it.failedGeneration &&
                remoteSourceStateMachine?.attemptIdFor(it.occurrenceId) == it.sourceAttemptId
        }?.intendedPlayWhenReady = true
        if (awaitingRestoredPlay) {
            val restoredId = currentOccurrenceId
            val restoredPosition = engine.positionMs.nonNegativeTime()
            coordinatorMutationInProgress = true
            try {
                awaitingRestoredPlay = false
                engine.applyPlayWhenReady(true)
                reconcileRemoteSources()
                if (restoredId != null && queueEntries.getOrNull(currentQueueIndex())?.requiresDeferredSourceMaterialization() == true) {
                    remoteMaterializationRegistry?.generationFor(restoredId)?.let { generation ->
                        // Cloud may replace its deferred generation while resolution starts. Reuse
                        // the native-duration restore fence and retain its checkpoint until attached.
                        pendingPositionRestore = PendingPositionRestore(restoredId, generation, restoredPosition)
                    }
                }
                engine.prepare(playWhenReady = true)
            } finally {
                coordinatorMutationInProgress = false
            }
            publishSnapshot()
            persistSession(force = true)
            return
        }
        discardStalePendingFreshSourceRecovery()
        val pending = currentFreshRemoteRecovery()
        if (pending != null && remoteSourceStateMachine?.stateFor(pending.occurrenceId) !is RemotePlaybackSourceState.Failed) {
            val wasStopped = pending.waitingForPlay
            pending.waitingForPlay = false
            pending.playWhenReady = true
            engine.applyPlayWhenReady(true)
            deliverAcceptedRemoteSource()
            if (wasStopped) publishSnapshot()
            return
        }
        val cloudRoute = currentOccurrenceId?.let(::cloudSourceContextFor) != null
        if (!cloudRoute && retryCurrentRemoteMedia(manual = true)) return

        val remoteOwner = remoteSourceStateMachine
        val remoteId = currentOccurrenceId
        val cloudOwner = cloudSourceStateMachine
        val cloudId = currentOccurrenceId
        val cloudState = cloudId?.let { cloudOwner?.stateFor(it) }
        if (cloudRoute) {
            CloudABTrace.emit("COORDINATOR_PLAY_REQUEST", cloudId,
                state = cloudState?.javaClass?.simpleName,
                playWhenReady = engine.playWhenReady, positionMs = engine.positionMs)
        }
        val continuingCloudRecovery = cloudId != null && cloudRecoveryIntentMatches(cloudId)
        if (continuingCloudRecovery) cloudRecoveryIntent = cloudRecoveryIntent?.copy(playWhenReady = true)
        val manualCloudRetry = cloudId != null &&
            cloudState is CloudPlaybackSourceState.Failed &&
            (cloudState.failure == CloudPlaybackSourceFailure.MediaSourceFailed || continuingCloudRecovery)
        if (manualCloudRetry && !continuingCloudRecovery) beginCloudRecoveryIntent(checkNotNull(cloudId))
        val cloudPrepared = if (manualCloudRetry) {
            prepareFreshCloudGenerationForManualRetry(checkNotNull(cloudId), checkNotNull(cloudOwner))
        } else {
            false
        }
        if (manualCloudRetry) {
            CloudABTrace.emit("COORDINATOR_MANUAL_RECOVERY", cloudId,
                state = if (cloudPrepared) "fresh_prepared" else "prepare_failed")
        }
        val catalogStarted = !cloudRoute && remoteOwner?.onPlayRequested() == true
        val cloudStarted = if (!cloudRoute || (manualCloudRetry && !cloudPrepared)) {
            false
        } else {
            cloudOwner?.onPlayRequested() == true
        }
        if (cloudStarted && manualCloudRetry && cloudPrepared) stableError = null
        if (manualCloudRetry) discardStalePendingCloudSourceRecovery()
        if (catalogStarted || cloudStarted) publishSnapshot()
    }

    fun onPauseRequested() {
        cancelOrdinaryRecovery()
        freshRecoveryProgress = null
        pendingFreshSourceRecovery?.playWhenReady = false
        pendingCloudSourceRecovery = pendingCloudSourceRecovery?.copy(playWhenReady = false)
        cloudRecoveryIntent = cloudRecoveryIntent?.copy(playWhenReady = false)
        persistSession(force = true)
    }

    fun onStopRequested() {
        cancelOrdinaryRecovery()
        val pending = currentFreshRemoteRecovery() ?: return
        pending.waitingForPlay = true
        pending.recreateAfterStop = true
        publishSnapshot()
    }

    fun isOrdinaryRemotePlayback(): Boolean = currentOrdinaryRemoteEntry() != null

    fun freshRemoteRecoveryOccurrenceId(): PlaybackQueueEntryId? = currentFreshRemoteRecovery()?.occurrenceId

    /** Presentation-only command capability; the native idle/buffering cursor remains authoritative. */
    fun deferredSeekOccurrenceId(): PlaybackQueueEntryId? = currentOccurrenceId?.takeIf { id ->
        awaitingRestoredPlay || pendingPositionRestore?.let {
            it.occurrenceId == id && remoteMaterializationRegistry?.generationFor(id) == it.generation
        } == true
    }

    fun isFreshRemoteRecoveryInProgress(): Boolean {
        val pending = currentFreshRemoteRecovery() ?: return false
        return !pending.waitingForPlay &&
            remoteSourceStateMachine?.stateFor(pending.occurrenceId) !is RemotePlaybackSourceState.Failed
    }

    private fun currentFreshRemoteRecovery(): PendingFreshSourceRecovery? {
        val pending = pendingFreshSourceRecovery ?: return null
        val id = pending.occurrenceId
        val owner = remoteSourceStateMachine ?: return null
        if (currentOrdinaryRemoteEntry()?.occurrenceId != id ||
            remoteMaterializationRegistry?.generationFor(id) != pending.generation ||
            owner.attemptIdFor(id) != pending.sourceAttemptId
        ) return null
        return pending
    }

    fun shouldDeferNativePrepare(): Boolean {
        if (awaitingRestoredPlay) return true
        val id = currentOccurrenceId
        if (id != null && (isCloudRecoveryRetryCandidate(id) || cloudRecoveryIntentMatches(id))) return true
        val entry = currentOrdinaryRemoteEntry() ?: return false
        val sourceState = remoteSourceStateMachine?.stateFor(entry.occurrenceId)
        return isCurrentRemoteEngineError(entry.occurrenceId) ||
            sourceState is RemotePlaybackSourceState.Failed ||
            freshRemoteRecoveryOccurrenceId() != null ||
            (engine.phase == PlaybackPhase.Idle && sourceState is RemotePlaybackSourceState.Resolved)
    }

    fun onValidatedNetworkAvailable() = wakeRemoteRecovery("NETWORK")

    private fun wakeRemoteRecovery(trigger: String) {
        val interruption = remoteMediaInterruption ?: return
        if (interruption.waiting) {
            // A callback accelerates the same finite opportunity; it never replenishes it.
            val earliest = interruption.lastAttemptMs?.plus(1_500L) ?: recoveryNowMs()
            interruption.retryAtMs = minOf(interruption.retryAtMs, earliest)
        }
        retryCurrentRemoteMedia(manual = false, trigger = trigger)
    }

    fun sampleAndExpireRemoteSources() {
        persistSession()
        sampleRemotePlaybackPosition()
        val currentRemoteId = currentOrdinaryRemoteEntry()?.occurrenceId
        remoteSourceStateMachine?.expireInvalidSources { id ->
            // Media3 releases a failed source before posting onPlayerError. Let the error
            // keep its generation and play intent when that release retired its guard.
            id != currentRemoteId || engine.phase == PlaybackPhase.Idle ||
                remoteMaterializationRegistry?.hasActiveHandle(id) != false
        }
        recordTransientSourceFailure()
        retryCurrentRemoteMedia(manual = false)
    }

    private fun currentOrdinaryRemoteEntry(): PlaybackQueueEntry? {
        val id = currentOccurrenceId ?: return null
        if (engine.currentMediaId != id.value ||
            cloudSourceStateMachine?.hasEphemeralAlternate(id) == true ||
            remoteCloudFallbackOrchestrator?.isFallbackAttemptActive(id) == true ||
            remoteCloudFallbackOrchestrator?.isCloudPhysicalSource(id) == true
        ) return null
        return queueEntries.getOrNull(currentQueueIndex())?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution)
    }

    private fun isCurrentRemoteEngineError(id: PlaybackQueueEntryId): Boolean {
        val generation = remoteMaterializationRegistry?.generationFor(id) ?: return false
        return engine.error != null && engine.errorMediaId == id.value && engine.errorDeferredGeneration == generation
    }

    private fun sampleRemotePlaybackPosition() {
        val previousProgress = freshRecoveryProgress
        freshRecoveryProgress = null
        val entry = currentCheckpointEntry() ?: return
        val id = entry.occurrenceId
        if (engine.phase != PlaybackPhase.Ready || engine.error != null) return
        if (pendingFreshSourceRecovery?.occurrenceId == id) return
        if (cloudSourceContextFor(id) != null) {
            if (cloudRecoveryIntentMatches(id) || cloudSourceStateMachine?.stateFor(id) !is CloudPlaybackSourceState.Resolved) return
        } else if (remoteSourceStateMachine?.stateFor(id) !is RemotePlaybackSourceState.Resolved) return
        val positionMs = engine.positionMs
        if (positionMs < 0L) return
        val durationMs = engine.durationMs.takeUnless { it.isUnknownMediaDuration() }
            ?: entry.presentation.durationMs ?: C.TIME_UNSET
        val clamped = positionMs.clampToKnownDuration(durationMs)
        remotePlaybackPosition = RemotePlaybackPosition(id, clamped)
        val interruption = remoteMediaInterruption
        val owner = remoteSourceStateMachine ?: return
        val registry = remoteMaterializationRegistry ?: return
        if (!engine.isPlaying || (interruption?.occurrenceId != id &&
                owner.automaticFreshSourceRetryCountFor(id) == 0) || !registry.isAttached(id)) return
        val generation = registry.generationFor(id) ?: return
        val attemptId = registry.acceptedSourceAttemptIdFor(id) ?: return
        val discontinuity = engine.diagnosticDiscontinuityGeneration
        val progress = previousProgress?.takeIf {
            it.occurrenceId == id && it.generation == generation && it.attemptId == attemptId &&
                it.discontinuity == discontinuity && clamped >= it.positionMs
        } ?: FreshRecoveryProgress(id, generation, attemptId, discontinuity, clamped)
        if (clamped - progress.positionMs >= 1_000L) {
            owner.confirmFreshSourceRecovery(id, attemptId)
            if (remoteMediaInterruption?.occurrenceId == id) {
                recoveryDiagnostic("RECOVERY_SUCCESS", "PROGRESS")
                remoteMediaInterruption = null
            }
        } else {
            freshRecoveryProgress = progress
        }
    }

    private fun recordRemoteSeek(mediaId: String, positionMs: Long) {
        freshRecoveryProgress = null
        if (coordinatorMutationInProgress || positionMs < 0L) return
        val id = currentCheckpointEntry()?.occurrenceId?.takeIf { it.value == mediaId }
        if (id != null) {
            val target = positionMs.clampToKnownDuration(engine.durationMs)
            remotePlaybackPosition = RemotePlaybackPosition(id, target)
            remoteMediaInterruption?.takeIf { it.occurrenceId == id }?.positionMs = target
            pendingPositionRestore?.takeIf { it.occurrenceId == id }?.let {
                pendingPositionRestore = it.copy(targetPositionMs = target)
            }
        }
        if (mediaId == currentOccurrenceId?.value) persistSession(force = true)
    }

    private fun currentCheckpointEntry(): PlaybackQueueEntry? {
        val id = currentOccurrenceId ?: return null
        if (engine.currentMediaId != id.value) return null
        return if (cloudSourceContextFor(id) != null) queueEntries.getOrNull(currentQueueIndex())
        else currentOrdinaryRemoteEntry()
    }

    private fun remoteCheckpoint(id: PlaybackQueueEntryId): Long =
        remotePlaybackPosition?.takeIf { it.occurrenceId == id }?.positionMs ?: 0L

    private fun cancelOrdinaryRecovery() {
        remoteMediaInterruption?.let {
            if (it.intendedPlayWhenReady) recoveryDiagnostic("RECOVERY_CANCELLED", "INTENT")
            it.intendedPlayWhenReady = false
            it.waiting = false
        }
    }

    private fun recoveryDiagnostic(event: String, trigger: String) {
        val interruption = remoteMediaInterruption ?: return
        val failed = remoteSourceStateMachine?.stateFor(interruption.occurrenceId) as? RemotePlaybackSourceState.Failed
        val transport = (failed?.failure as? com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.Transport)?.error
        val category = engine.remoteMediaLoadFailure?.name ?: when {
            transport == com.wenking.samoyedmusic.core.remote.RemoteDataError.Network -> "Network"
            transport == com.wenking.samoyedmusic.core.remote.RemoteDataError.Timeout -> "Timeout"
            failed?.permitsNetworkRecovery == true -> "HeaderEof"
            failed != null -> "Permanent"
            else -> "None"
        }
        LiteAudioPlaybackDiagnostics.recovery(event, trigger, category, interruption.failedGeneration,
            interruption.sourceAttemptId, interruption.automaticAttempts,
            interruption.intendedPlayWhenReady, interruption.positionMs)
    }

    private fun waitForRemoteRecovery(id: PlaybackQueueEntryId, generation: Long, attempt: Long,
        intendedPlayWhenReady: Boolean = engine.playWhenReady) {
        val previous = remoteMediaInterruption?.takeIf { it.occurrenceId == id }
        if (previous?.failedGeneration == generation && previous.sourceAttemptId == attempt &&
            (previous.waiting || previous.retryAtMs == Long.MAX_VALUE || !previous.intendedPlayWhenReady)) return
        val interruption = previous ?: RemoteMediaInterruption(id, generation, attempt,
            remoteCheckpoint(id), intendedPlayWhenReady = intendedPlayWhenReady,
            retryAtMs = recoveryNowMs() + 1_500L)
        interruption.failedGeneration = generation
        interruption.sourceAttemptId = attempt
        interruption.positionMs = remoteCheckpoint(id)
        interruption.waiting = interruption.intendedPlayWhenReady
        interruption.retryAtMs = recoveryNowMs() + if (interruption.automaticAttempts == 0) 1_500L else 3_000L
        remoteMediaInterruption = interruption
        if (interruption.automaticAttempts >= 2) {
            interruption.waiting = false
            interruption.retryAtMs = Long.MAX_VALUE
            recoveryDiagnostic("RECOVERY_EXHAUSTED", "TERMINAL")
        } else if (interruption.waiting) recoveryDiagnostic("RECOVERY_WAITING", "TERMINAL")
    }

    private fun recordTransientSourceFailure() {
        val id = currentOrdinaryRemoteEntry()?.occurrenceId ?: return
        val owner = remoteSourceStateMachine ?: return
        val failed = owner.stateFor(id) as? RemotePlaybackSourceState.Failed ?: return
        // Resolution has terminated; this delivery can no longer finish. Keep its latest
        // intent, but release the pending slot so remaining ordinary admissions are usable.
        val pending = currentFreshRemoteRecovery()
        if (pending != null) pendingFreshSourceRecovery = null
        if (!failed.permitsNetworkRecovery) {
            cancelOrdinaryRecovery()
            return
        }
        val generation = remoteMaterializationRegistry?.generationFor(id) ?: return
        val attempt = owner.attemptIdFor(id) ?: return
        waitForRemoteRecovery(id, generation, attempt,
            intendedPlayWhenReady = pending?.let { it.playWhenReady && !it.waitingForPlay } ?: engine.playWhenReady)
    }

    private fun recordRemoteMediaInterruption() {
        val id = currentOrdinaryRemoteEntry()?.occurrenceId ?: return
        if (pendingFreshSourceRecovery?.occurrenceId == id || !isCurrentRemoteEngineError(id)) return
        val failure = engine.remoteMediaLoadFailure ?: return
        val generation = checkNotNull(engine.errorDeferredGeneration)
        val previous = remoteMediaInterruption?.takeIf { it.occurrenceId == id }
        val expiredAfterReopen = failure == RemoteMediaLoadFailure.ExpiredUrl && previous?.reopenedGeneration == generation
        if (!failure.isTransient && !expiredAfterReopen) return
        val attempt = remoteSourceStateMachine?.attemptIdFor(id) ?: return
        if (previous?.failedGeneration == generation && previous.sourceAttemptId == attempt &&
            (previous.waiting || previous.retryAtMs == Long.MAX_VALUE || !previous.intendedPlayWhenReady)) return
        waitForRemoteRecovery(id, generation, attempt)
        val interruption = remoteMediaInterruption ?: return
        if (!interruption.waiting) return
        postRemoteRecovery {
            if (remoteMediaInterruption !== interruption) return@postRemoteRecovery
            if (expiredAfterReopen) wakeRemoteRecovery("EXPIRED_REOPEN")
            else if (hasValidatedNetwork()) wakeRemoteRecovery("ERROR_RECHECK")
        }
    }

    private fun retryCurrentRemoteMedia(manual: Boolean, trigger: String = "TIMER"): Boolean {
        val entry = currentOrdinaryRemoteEntry() ?: return false
        val id = entry.occurrenceId
        val owner = remoteSourceStateMachine ?: return false
        val registry = remoteMaterializationRegistry ?: return false
        val generation = registry.generationFor(id) ?: return false
        val state = owner.stateFor(id)
        val resolved = state as? RemotePlaybackSourceState.Resolved
        val failure = engine.remoteMediaLoadFailure?.takeIf { isCurrentRemoteEngineError(id) }
        var interruption = remoteMediaInterruption?.takeIf { it.occurrenceId == id }
        val stoppedWithResolvedSource = engine.phase == PlaybackPhase.Idle && resolved != null
        if (manual) {
            if (state !is RemotePlaybackSourceState.Failed &&
                !stoppedWithResolvedSource && (resolved == null || failure == null)
            ) return false
            interruption = RemoteMediaInterruption(id, generation, owner.attemptIdFor(id) ?: return false,
                interruption?.positionMs ?: remoteCheckpoint(id), intendedPlayWhenReady = true,
                waiting = false, retryAtMs = recoveryNowMs())
            remoteMediaInterruption = interruption
        } else {
            if (interruption == null || !interruption.waiting || !interruption.intendedPlayWhenReady ||
                interruption.failedGeneration != generation || interruption.sourceAttemptId != owner.attemptIdFor(id) ||
                pendingFreshSourceRecovery != null || owner.pendingQualitySwitchCandidateFor(id) != null ||
                interruption.automaticAttempts >= 2 || recoveryNowMs() < interruption.retryAtMs
            ) return false
            val transientFailed = (state as? RemotePlaybackSourceState.Failed)?.permitsNetworkRecovery == true
            val expiredReopen = failure == RemoteMediaLoadFailure.ExpiredUrl && interruption.reopenedGeneration == generation
            if (!transientFailed && (resolved == null || (failure?.isTransient != true && !expiredReopen))) return false
            interruption.automaticAttempts++
            interruption.lastAttemptMs = recoveryNowMs()
            interruption.waiting = false // Single flight, including synchronous resolver callbacks.
            recoveryDiagnostic("RECOVERY_ATTEMPT", trigger)
        }

        val recovery = checkNotNull(interruption)
        val refreshSource = resolved == null || resolved.source.guard != null || failure?.isTransient == false
        val positionMs = recovery.positionMs
        val index = currentQueueIndex()
        val wasMutating = coordinatorMutationInProgress
        coordinatorMutationInProgress = true
        try {
            val nextGeneration = Math.addExact(generation, 1L)
            replaceOrdinaryRemoteItem(registry, entry, index, generation, nextGeneration)
            pendingFreshSourceRecovery = null
            recovery.failedGeneration = nextGeneration
            // The owner may complete synchronously. Publish the expected authority first.
            recovery.sourceAttemptId = checkNotNull(owner.attemptIdFor(id)) + if (refreshSource) 1L else 0L
            recovery.reopenedGeneration = nextGeneration.takeUnless { refreshSource }
            check(owner.onMediaRetryRequested(id, refreshSource, manual = manual))
            deliverAcceptedRemoteSource()
            resumeOrdinaryRemoteItem(index, positionMs, playWhenReady = recovery.intendedPlayWhenReady)
        } catch (_: Exception) {
            recovery.waiting = false
            stableError = PlaybackError.EngineFailure("Remote audio recovery preparation failed")
        } finally {
            coordinatorMutationInProgress = wasMutating
        }
        // Reconcile a synchronous transient resolver failure after preparing its placeholder.
        recordTransientSourceFailure()
        publishSnapshot()
        return true
    }

    private fun replaceOrdinaryRemoteItem(
        registry: DeferredRemoteMediaSourceRegistry,
        entry: PlaybackQueueEntry,
        index: Int,
        generation: Long,
        nextGeneration: Long,
    ) {
        val descriptor = sourceAdapter.describeDeferredRemote(entry, nextGeneration)
        engine.preflightItems(listOf(descriptor))
        check(registry.resetGeneration(entry.occurrenceId, nextGeneration) == generation)
        engine.replaceItem(index, descriptor)
        engine.applyTimelinePolicy(media3TimelinePolicy(playbackMode, queueEntries, traversalSession))
    }

    private fun resumeOrdinaryRemoteItem(index: Int, positionMs: Long, playWhenReady: Boolean) {
        pendingPositionRestore = null
        // Seek re-enters buffering from ENDED. Prepare handles IDLE, including a late error
        // from the replaced source. The replacement timeline can still have unknown duration.
        engine.seekToItem(index, positionMs, playWhenReady)
        engine.prepare(playWhenReady)
        stableError = null
    }

    private fun isCloudRecoveryRetryCandidate(occurrenceId: PlaybackQueueEntryId): Boolean {
        if (cloudSourceContextFor(occurrenceId) == null) return false
        val failed = cloudSourceStateMachine?.stateFor(occurrenceId) as? CloudPlaybackSourceState.Failed ?: return false
        return failed.failure == CloudPlaybackSourceFailure.MediaSourceFailed || cloudRecoveryIntentMatches(occurrenceId)
    }

    private fun beginCloudRecoveryIntent(occurrenceId: PlaybackQueueEntryId): Boolean {
        val source = cloudSourceContextFor(occurrenceId) ?: return false
        cloudRecoveryIntent = CloudRecoveryIntent(
            occurrenceId = occurrenceId,
            sourceContext = source,
            playWhenReady = true,
        )
        return true
    }

    private fun cloudSourceContextFor(
        occurrenceId: PlaybackQueueEntryId,
    ): PlaybackSourceContext.PrivateMusicCloudResolution? =
        (queueEntries.firstOrNull { it.occurrenceId == occurrenceId }
            ?.sourceContext as? PlaybackSourceContext.PrivateMusicCloudResolution)
            ?: cloudSourceStateMachine?.sourceContextFor(occurrenceId)

    private fun cloudRecoveryIntentMatches(occurrenceId: PlaybackQueueEntryId): Boolean {
        val intent = cloudRecoveryIntent ?: return false
        return intent.occurrenceId == occurrenceId &&
            cloudSourceContextFor(occurrenceId) == intent.sourceContext
    }

    private fun clearCloudRecoveryIntent() {
        pendingCloudSourceRecovery = null
        cloudRecoveryIntent = null
    }

    private fun replaceCloudDeferredItem(
        registry: DeferredRemoteMediaSourceRegistry,
        entry: PlaybackQueueEntry,
        index: Int,
        generation: Long,
        restoreActivePlayback: Boolean,
        restorePositionMs: Long = 0L,
    ): Boolean {
        val id = entry.occurrenceId
        val isCurrent = id == currentOccurrenceId
        val wasPlayWhenReady = engine.playWhenReady
        val wasActive = engine.phase != PlaybackPhase.Idle &&
            engine.phase != PlaybackPhase.Ended &&
            engine.error == null
        val wasMutating = coordinatorMutationInProgress
        coordinatorMutationInProgress = true
        return try {
            registry.resetGeneration(id, generation) ?: return false
            engine.replaceItem(index, sourceAdapter.describeDeferredRemote(entry, generation))
            engine.applyTimelinePolicy(media3TimelinePolicy(playbackMode, queueEntries, traversalSession))
            if (isCurrent) {
                val lostCurrentSelection = engine.currentMediaId != id.value
                val endedDuringReplacement = restoreActivePlayback && wasActive && engine.phase == PlaybackPhase.Ended
                if (lostCurrentSelection || endedDuringReplacement) {
                    val targetPlayWhenReady = if (restoreActivePlayback) wasPlayWhenReady else engine.playWhenReady
                    engine.seekToItem(index, restorePositionMs, targetPlayWhenReady)
                    if (restoreActivePlayback && wasActive && engine.phase == PlaybackPhase.Idle) {
                        engine.prepare(targetPlayWhenReady)
                    }
                }
            }
            true
        } finally {
            coordinatorMutationInProgress = wasMutating
        }
    }

    private fun prepareFreshCloudGenerationForManualRetry(
        occurrenceId: PlaybackQueueEntryId,
        owner: CloudPlaybackSourceStateMachine,
    ): Boolean {
        val registry = remoteMaterializationRegistry ?: return false
        val index = queueEntries.indexOfFirst { it.occurrenceId == occurrenceId }
        val entry = queueEntries.getOrNull(index)
            ?.takeIf { cloudSourceContextFor(it.occurrenceId) != null }
            ?: return false
        val currentAttempt = owner.attemptIdFor(occurrenceId) ?: return false
        if (currentAttempt == Long.MAX_VALUE) {
            stableError = PlaybackError.EngineFailure("Cloud source attempt id exhausted")
            return false
        }
        val nextAttempt = currentAttempt + 1L
        val generation = registry.generationFor(occurrenceId) ?: return false
        val wasMutating = coordinatorMutationInProgress
        coordinatorMutationInProgress = true
        return try {
            check(registry.generationFor(occurrenceId) == generation) {
                "Cloud source generation changed during manual recovery"
            }
            check(
                replaceCloudDeferredItem(
                    registry = registry,
                    entry = entry,
                    index = index,
                    generation = nextAttempt,
                    restoreActivePlayback = false,
                    restorePositionMs = remoteCheckpoint(occurrenceId),
                ),
            ) { "Cloud source generation changed during manual recovery" }
            installedCloudGenerations[occurrenceId] = nextAttempt
            pendingCloudSourceRecovery = PendingCloudSourceRecovery(
                occurrenceId = occurrenceId,
                generation = nextAttempt,
                sourceAttemptId = nextAttempt,
                playWhenReady = true,
            )
            true
        } catch (_: Exception) {
            pendingCloudSourceRecovery = null
            stableError = PlaybackError.EngineFailure("Manual Cloud source recovery preparation failed")
            false
        } finally {
            coordinatorMutationInProgress = wasMutating
        }
    }

    fun release() {
        persistSession(force = true)
        publishDestructiveAuthority(null)
        remoteMediaInterruption = null
        pendingFreshSourceRecovery = null
        snapshotObserver = null
        remoteSourceStateMachine?.setStateObserver(null)
        cloudSourceStateMachine?.setStateObserver(null)
        remoteCloudFallbackOrchestrator?.setStateObserver(null)
        remoteCloudFallbackOrchestrator?.release()
        remoteMaterializationRegistry?.setSourceOpenFailureObserver(null)
        remoteMaterializationRegistry?.release()
        queueEntries.forEach { RankPlaybackDiagnosticRegistry.removeOccurrence(it.occurrenceId.value) }
        engine.setSeekObserver(null)
        engine.setObserver(null)
    }

    private fun prepareDescriptors(
        entries: List<PlaybackQueueEntry>,
        describeEntry: (PlaybackQueueEntry) -> MediaItemAdaptation = sourceAdapter::describe,
    ): DescriptorPreparation {
        val items = ArrayList<MediaItemDescriptor>(entries.size)
        for (entry in entries) {
            when (val result = describeEntry(entry)) {
                is MediaItemAdaptation.Available -> items += result.descriptor
                is MediaItemAdaptation.Unavailable -> return DescriptorPreparation.Failed(result.error)
            }
        }
        val mediaItemFailure = runCatching { engine.preflightItems(items) }.exceptionOrNull()
        if (mediaItemFailure != null) {
            return DescriptorPreparation.Failed(
                PlaybackError.EngineFailure("MediaItem preparation failed: ${mediaItemFailure.message.orEmpty()}"),
            )
        }
        return DescriptorPreparation.Ready(items)
    }

    private fun describeRestoreEntry(entry: PlaybackQueueEntry): MediaItemAdaptation {
        if (!entry.requiresDeferredSourceMaterialization()) return sourceAdapter.describe(entry)
        val generation = remoteMaterializationRegistry?.generationFor(entry.occurrenceId)
            ?: return sourceAdapter.describe(entry)
        return MediaItemAdaptation.Available(sourceAdapter.describeDeferredRemote(entry, generation))
    }

    private fun prepareReplacement(
        entries: List<PlaybackQueueEntry>,
        startIndex: Int,
    ): ReplacementPreparation? {
        val replacements = entries.map(PlaybackQueueEntry::asNewOccurrence)
        val items = when (val preparation = prepareDescriptors(replacements)) {
            is DescriptorPreparation.Ready -> preparation.items
            is DescriptorPreparation.Failed -> {
                stableError = preparation.error
                publishSnapshot()
                return null
            }
        }
        val candidateTraversal = runCatching {
            PlaybackTraversalSession.create(
                entries = replacements,
                startOccurrenceId = replacements[startIndex].occurrenceId,
                generator = shuffleOrderGenerator,
            )
        }.getOrElse { failure ->
            stableError = PlaybackError.EngineFailure("Traversal preparation failed: ${failure.message.orEmpty()}")
            publishSnapshot()
            return null
        }
        return ReplacementPreparation(
            entries = replacements,
            items = items,
            startIndex = startIndex,
            traversalSession = candidateTraversal,
            timelinePolicy = media3TimelinePolicy(playbackMode, replacements, candidateTraversal),
        )
    }

    private fun traversalTarget(command: PlaybackTraversalCommand, wrapManual: Boolean = true): PlaybackQueueEntryId? =
        (traversalSession.decide(
            command = command,
            mode = playbackMode,
            entries = queueEntries,
            currentOccurrenceId = currentOccurrenceId,
            wrapManual = wrapManual,
        ) as? PlaybackTraversalDecision.Play)?.occurrenceId

    private fun prepareRestorePoint(): CoordinatorRestorePoint? {
        val items = when (val preparation = prepareDescriptors(queueEntries, ::describeRestoreEntry)) {
            is DescriptorPreparation.Ready -> preparation.items
            is DescriptorPreparation.Failed -> {
                stableError = PlaybackError.EngineFailure(
                    "Cannot prepare rollback for authoritative queue: ${preparation.error.detail.orEmpty()}",
                )
                publishSnapshot()
                return null
            }
        }
        return CoordinatorRestorePoint(
            entries = queueEntries,
            items = items,
            currentOccurrenceId = currentOccurrenceId,
            traversalSession = traversalSession,
            playbackMode = playbackMode,
            timelinePolicy = media3TimelinePolicy(playbackMode, queueEntries, traversalSession),
            playWhenReady = engine.playWhenReady,
            awaitingRestoredPlay = awaitingRestoredPlay,
            positionMs = engine.positionMs.nonNegativeTime(),
        )
    }

    private inline fun executeCoherentMutation(
        operation: String,
        restorePoint: CoordinatorRestorePoint,
        rollbackEngine: () -> Unit = { restoreEngine(restorePoint) },
        mutation: () -> Unit,
    ): Boolean {
        check(!coordinatorMutationInProgress) { "Nested coordinator mutation is not supported" }
        coordinatorMutationInProgress = true
        var failure: Exception? = null
        var rollbackFailure: Exception? = null
        try {
            mutation()
        } catch (caught: Exception) {
            failure = caught
            try {
                rollbackEngine()
            } catch (rollback: Exception) {
                rollbackFailure = rollback
            }
            queueEntries = restorePoint.entries
            currentOccurrenceId = restorePoint.currentOccurrenceId
            traversalSession = restorePoint.traversalSession
            playbackMode = restorePoint.playbackMode
            awaitingRestoredPlay = restorePoint.awaitingRestoredPlay
        } finally {
            coordinatorMutationInProgress = false
        }

        if (failure != null) {
            val rollbackDetail = rollbackFailure?.let { "; rollback failed: ${it.message.orEmpty()}" }.orEmpty()
            stableError = PlaybackError.EngineFailure(
                "$operation failed: ${failure.message.orEmpty()}$rollbackDetail",
            )
            publishSnapshot()
            return false
        }

        hasSessionAuthority = hasSessionAuthority || queueEntries.isNotEmpty()
        publishSnapshot()
        persistSession(force = true)
        return true
    }

    private fun restoreEngine(restorePoint: CoordinatorRestorePoint) {
        if (restorePoint.items.isEmpty()) {
            engine.clearItems()
            return
        }
        val restoreIndex = restorePoint.currentOccurrenceId
            ?.let { occurrenceId -> restorePoint.entries.indexOfFirst { it.occurrenceId == occurrenceId } }
            ?.takeIf { it >= 0 }
            ?: 0
        engine.setQueue(restorePoint.items, restoreIndex)
        engine.applyTimelinePolicy(restorePoint.timelinePolicy)
        if (restorePoint.awaitingRestoredPlay) {
            engine.applyPlayWhenReady(false)
            engine.seekToItem(restoreIndex, restorePoint.positionMs, playWhenReady = false)
        } else engine.prepare(restorePoint.playWhenReady)
    }

    private fun requireKnownEngineOccurrence(entries: List<PlaybackQueueEntry>): EngineOccurrenceResolution.Known =
        when (val resolution = resolveEngineOccurrence(engine.currentMediaId, entries)) {
            is EngineOccurrenceResolution.Known -> resolution
            is EngineOccurrenceResolution.Invalid -> error(resolution.detail)
        }

    private fun installAcceptedQualitySwitch() {
        if (coordinatorMutationInProgress) return
        val occurrenceId = currentOccurrenceId ?: return
        val stateMachine = remoteSourceStateMachine ?: return
        val candidate = stateMachine.pendingQualitySwitchCandidateFor(occurrenceId) ?: return
        val registry = remoteMaterializationRegistry
        if (registry == null) {
            stateMachine.rollbackQualitySwitch(occurrenceId, candidate.attemptId)
            return
        }
        val index = currentQueueIndex().takeIf { it >= 0 } ?: run {
            stateMachine.rollbackQualitySwitch(occurrenceId, candidate.attemptId)
            return
        }
        val entry = queueEntries[index]
        if (entry.occurrenceId != occurrenceId || !entry.requiresRemoteSourceResolution()) {
            stateMachine.rollbackQualitySwitch(occurrenceId, candidate.attemptId)
            return
        }
        val previousResolved = stateMachine.stateFor(occurrenceId) as? RemotePlaybackSourceState.Resolved ?: run {
            stateMachine.rollbackQualitySwitch(occurrenceId, candidate.attemptId)
            return
        }
        val previousGeneration = registry.generationFor(occurrenceId) ?: run {
            stateMachine.rollbackQualitySwitch(occurrenceId, candidate.attemptId)
            return
        }
        val previousSourceAttemptId = registry.acceptedSourceAttemptIdFor(occurrenceId)
        val candidateGeneration = maxOf(candidate.attemptId, Math.addExact(previousGeneration, 1L))
        val candidateDescriptor = sourceAdapter.describeDeferredRemote(entry, candidateGeneration)
        try {
            engine.preflightItems(listOf(candidateDescriptor))
        } catch (_: Exception) {
            stateMachine.rollbackQualitySwitch(occurrenceId, candidate.attemptId)
            return
        }

        val latestPositionMs = engine.positionMs.nonNegativeTime()
        val previousDurationMs = engine.durationMs
        val intendedPlayWhenReady = engine.playWhenReady && engine.phase != PlaybackPhase.Ended
        val previousStableError = stableError
        var mutationFailure: Exception? = null
        var rollbackFailure: Exception? = null

        coordinatorMutationInProgress = true
        try {
            check(registry.resetGeneration(occurrenceId, candidateGeneration) != null) {
                "Remote deferred generation is no longer active"
            }
            engine.replaceItem(index, candidateDescriptor)
            val replacedOccurrence = requireKnownEngineOccurrence(queueEntries)
            check(replacedOccurrence.occurrenceId == occurrenceId) {
                "Quality replacement changed occurrence identity"
            }
            check(registry.materialize(occurrenceId, candidateGeneration, candidate.attemptId, candidate.source, catalogTransport = true)) {
                "Candidate remote source was rejected by deferred generation fencing"
            }

            val candidateDurationMs = engine.durationMs
            val targetPositionMs = latestPositionMs.clampToKnownDuration(candidateDurationMs)
            engine.seekToItem(index, targetPositionMs, intendedPlayWhenReady)
            val restoredOccurrence = requireKnownEngineOccurrence(queueEntries)
            check(restoredOccurrence.occurrenceId == occurrenceId) {
                "Quality replacement seek changed occurrence identity"
            }
            check(stateMachine.commitQualitySwitch(occurrenceId, candidate.attemptId)) {
                "Quality switch candidate became stale before commit"
            }
            pendingPositionRestore = if (candidateDurationMs.isUnknownMediaDuration()) {
                PendingPositionRestore(
                    occurrenceId = occurrenceId,
                    generation = candidateGeneration,
                    targetPositionMs = latestPositionMs,
                )
            } else {
                null
            }
            stableError = null
        } catch (failure: Exception) {
            mutationFailure = failure
            stateMachine.rollbackQualitySwitch(occurrenceId, candidate.attemptId)
            pendingPositionRestore = null
            try {
                check(registry.resetGeneration(occurrenceId, previousGeneration) != null) {
                    "Previous deferred generation is no longer active"
                }
                val rollbackDescriptor = sourceAdapter.describeDeferredRemote(entry, previousGeneration)
                engine.replaceItem(index, rollbackDescriptor)
                check(
                    registry.materialize(
                        occurrenceId,
                        previousGeneration,
                        previousSourceAttemptId,
                        previousResolved.source,
                        catalogTransport = true,
                    ),
                ) {
                    "Previous resolved source could not be restored"
                }
                val rollbackPositionMs = latestPositionMs.clampToKnownDuration(previousDurationMs)
                engine.seekToItem(index, rollbackPositionMs, intendedPlayWhenReady)
                val restoredOccurrence = requireKnownEngineOccurrence(queueEntries)
                check(restoredOccurrence.occurrenceId == occurrenceId) {
                    "Rollback changed occurrence identity"
                }
                stableError = previousStableError
            } catch (rollback: Exception) {
                rollbackFailure = rollback
            }
        } finally {
            coordinatorMutationInProgress = false
        }

        val installFailure = mutationFailure
        val restoreFailure = rollbackFailure
        if (installFailure != null && restoreFailure != null) {
            stableError = PlaybackError.EngineFailure(
                "quality switch install failed: ${installFailure.message.orEmpty()}; " +
                    "rollback failed: ${restoreFailure.message.orEmpty()}",
            )
        }
    }

    private fun settlePendingPositionRestore() {
        val pending = pendingPositionRestore ?: return
        if (currentOccurrenceId != pending.occurrenceId) {
            pendingPositionRestore = null
            return
        }
        if (remoteMaterializationRegistry?.generationFor(pending.occurrenceId) != pending.generation) {
            pendingPositionRestore = null
            return
        }
        val durationMs = engine.durationMs
        if (durationMs.isUnknownMediaDuration()) return
        val index = currentQueueIndex().takeIf { it >= 0 } ?: run {
            pendingPositionRestore = null
            return
        }
        pendingPositionRestore = null
        coordinatorMutationInProgress = true
        try {
            engine.seekToItem(
                index = index,
                positionMs = pending.targetPositionMs.clampToKnownDuration(durationMs),
                playWhenReady = engine.playWhenReady,
            )
        } finally {
            coordinatorMutationInProgress = false
        }
    }

    private fun onEngineChanged() {
        if (coordinatorMutationInProgress) return
        publishDestructiveAuthority(null)

        if (queueEntries.isEmpty()) {
            if (engine.currentMediaId != null) {
                stableError = PlaybackError.EngineFailure(
                    "Engine reports mediaId ${engine.currentMediaId} while authoritative queue is empty",
                )
            } else {
                currentOccurrenceId = null
            }
        } else {
            when (val resolution = resolveEngineOccurrence(engine.currentMediaId, queueEntries)) {
                is EngineOccurrenceResolution.Known -> currentOccurrenceId = resolution.occurrenceId
                is EngineOccurrenceResolution.Invalid -> stableError = PlaybackError.EngineFailure(resolution.detail)
            }
        }
        engine.sourceOpenFailure?.let { remoteMaterializationRegistry?.reportSourceOpenFailure(it) }
        if (engine.phase == PlaybackPhase.Ended && engine.error == null && pendingFreshSourceRecovery == null &&
            currentOccurrenceId?.let { remoteMaterializationRegistry?.isAttached(it) } == true) {
            cancelOrdinaryRecovery()
        }
        recordRemoteMediaInterruption()
        sampleRemotePlaybackPosition()
        invalidateCloudSourceAfterEngineFailure()
        settlePendingPositionRestore()
        reconcileRemoteSources()
        publishSnapshot()
        persistSession()
    }

    private fun invalidateCloudSourceAfterEngineFailure() {
        if (engine.error == null) return
        val occurrenceId = currentOccurrenceId ?: return
        engine.errorMediaId?.let { failedMediaId ->
            if (failedMediaId != occurrenceId.value) return
        }
        val index = currentQueueIndex()
        queueEntries.getOrNull(index)
            ?.takeIf {
                it.occurrenceId == occurrenceId &&
                    (it.requiresPrivateMusicCloudResolution() || cloudSourceStateMachine?.hasEphemeralAlternate(occurrenceId) == true)
            }
            ?: return
        val registry = remoteMaterializationRegistry ?: return
        val sourceAttemptId = engine.errorDeferredGeneration
            ?: registry.acceptedSourceAttemptIdFor(occurrenceId)
            ?: return
        cloudSourceStateMachine?.onMediaSourceFailure(occurrenceId, sourceAttemptId)
    }

    private fun reconcileRemoteSources() {
        if (awaitingRestoredPlay) {
            remoteMaterializationRegistry?.reconcile(queueEntries)
            return
        }
        if (remotePlaybackPosition?.occurrenceId != currentOccurrenceId) remotePlaybackPosition = null
        remoteMediaInterruption?.let {
            if (it.occurrenceId != currentOccurrenceId ||
                it.failedGeneration != remoteMaterializationRegistry?.generationFor(it.occurrenceId) ||
                it.sourceAttemptId != remoteSourceStateMachine?.attemptIdFor(it.occurrenceId)) {
                recoveryDiagnostic("RECOVERY_CANCELLED", "AUTHORITY")
                remoteMediaInterruption = null
            }
        }
        RankPlaybackDiagnosticRegistry.retainOccurrences(queueEntries.mapTo(mutableSetOf()) { it.occurrenceId.value })
        val playWhenReady = engine.playWhenReady
        // Keep the target and fresh source delivery when Pause arrives during recovery.
        if (lastObservedPlayWhenReady && !playWhenReady) onPauseRequested()
        lastObservedPlayWhenReady = playWhenReady
        cloudSourceStateMachine?.onPlaybackIntentChanged(playWhenReady)
        cloudSourceStateMachine?.reconcile(queueEntries, currentOccurrenceId)
        remoteMaterializationRegistry?.reconcile(queueEntries)
        remoteSourceStateMachine?.reconcile(queueEntries, currentOccurrenceId)
        reconcileRemoteCloudFallback()
        discardStalePendingFreshSourceRecovery()
        discardStalePendingCloudSourceRecovery()
        deliverAcceptedRemoteSource()
        deliverAcceptedCloudSource()
    }

    private fun reconcileRemoteCloudFallback() {
        val id = currentOccurrenceId
        remoteCloudFallbackOrchestrator?.reconcile(
            entries = queueEntries,
            currentOccurrenceId = id,
            remoteState = id?.let { remoteSourceStateMachine?.stateFor(it) },
            remoteAttemptId = id?.let { remoteSourceStateMachine?.attemptIdFor(it) },
        )
    }

    private fun discardStalePendingFreshSourceRecovery() {
        val pending = pendingFreshSourceRecovery ?: return
        val registry = remoteMaterializationRegistry
        if (
            pending.occurrenceId != currentOccurrenceId ||
            registry?.generationFor(pending.occurrenceId) != pending.generation ||
            remoteSourceStateMachine?.attemptIdFor(pending.occurrenceId) != pending.sourceAttemptId
        ) {
            pendingFreshSourceRecovery = null
        }
    }

    private fun discardStalePendingCloudSourceRecovery() {
        val pending = pendingCloudSourceRecovery ?: return
        val owner = cloudSourceStateMachine
        val state = owner?.stateFor(pending.occurrenceId)
        if (
            pending.occurrenceId != currentOccurrenceId ||
            owner?.attemptIdFor(pending.occurrenceId) != pending.sourceAttemptId ||
            remoteMaterializationRegistry?.generationFor(pending.occurrenceId) != pending.generation ||
            (state !is CloudPlaybackSourceState.Resolving && state !is CloudPlaybackSourceState.Resolved)
        ) {
            pendingCloudSourceRecovery = null
        }
    }

    private fun reconcileCloudRecoveryIntent(owner: CloudPlaybackSourceStateMachine) {
        val intent = cloudRecoveryIntent ?: return
        if (!cloudRecoveryIntentMatches(intent.occurrenceId) || intent.occurrenceId != currentOccurrenceId) {
            clearCloudRecoveryIntent()
            return
        }
        val state = owner.stateFor(intent.occurrenceId)
        if ((state as? CloudPlaybackSourceState.Failed)?.failure == CloudPlaybackSourceFailure.AuthRequired) {
            clearCloudRecoveryIntent()
        }
    }

    private fun bindCloudRecoveryToCurrentAttempt(
        owner: CloudPlaybackSourceStateMachine,
        registry: DeferredRemoteMediaSourceRegistry,
    ) {
        val intent = cloudRecoveryIntent ?: return
        val id = intent.occurrenceId
        if (id != currentOccurrenceId || !cloudRecoveryIntentMatches(id)) {
            clearCloudRecoveryIntent()
            return
        }
        val state = owner.stateFor(id)
        if (state !is CloudPlaybackSourceState.Resolving && state !is CloudPlaybackSourceState.Resolved) return
        val generation = owner.generationFor(id) ?: return
        val attempt = owner.attemptIdFor(id) ?: return
        if (registry.generationFor(id) != generation) return
        pendingCloudSourceRecovery = PendingCloudSourceRecovery(
            occurrenceId = id,
            generation = generation,
            sourceAttemptId = attempt,
            playWhenReady = intent.playWhenReady,
        )
    }

    private fun deliverAcceptedRemoteSource() {
        val occurrenceId = currentOccurrenceId ?: return
        val owner = remoteSourceStateMachine ?: return
        val registry = remoteMaterializationRegistry ?: return
        val resolved = owner.stateFor(occurrenceId) as? RemotePlaybackSourceState.Resolved ?: return
        val attemptId = owner.attemptIdFor(occurrenceId) ?: return
        val generation = registry.generationFor(occurrenceId) ?: return
        val pending = pendingFreshSourceRecovery
            ?.takeIf {
                it.occurrenceId == occurrenceId &&
                    engine.currentMediaId == occurrenceId.value &&
                    it.generation == generation &&
                    it.sourceAttemptId == attemptId
            }
        if (pending == null) {
            registry.materialize(occurrenceId, generation, attemptId, resolved.source, catalogTransport = true)
        } else if (!pending.deliveryScheduled && !pending.waitingForPlay) {
            pending.deliveryScheduled = true
            engine.afterTimelineUpdate { finishFreshSourceRecovery(pending) }
        }
    }

    private fun finishFreshSourceRecovery(pending: PendingFreshSourceRecovery) {
        val id = pending.occurrenceId
        val owner = remoteSourceStateMachine ?: return
        val registry = remoteMaterializationRegistry ?: return
        if (currentFreshRemoteRecovery() !== pending) return
        pending.deliveryScheduled = false
        if (pending.waitingForPlay) return
        val resolved = owner.stateFor(id) as? RemotePlaybackSourceState.Resolved ?: return
        pendingFreshSourceRecovery = null
        val wasMutating = coordinatorMutationInProgress
        coordinatorMutationInProgress = true
        try {
            val index = currentQueueIndex()
            if (pending.recreateAfterStop) {
                // Media3 can reuse a stopped MediaSource instance that has already been released.
                val entry = queueEntries[index]
                replaceOrdinaryRemoteItem(registry, entry, index, pending.generation, pending.generation)
            }
            check(registry.materialize(id, pending.generation, pending.sourceAttemptId, resolved.source, catalogTransport = true))
            resumeOrdinaryRemoteItem(
                index,
                remoteCheckpoint(id),
                playWhenReady = pending.playWhenReady && engine.playWhenReady,
            )
        } catch (_: Exception) {
            stableError = PlaybackError.EngineFailure("Fresh remote source re-prepare failed")
        } finally {
            coordinatorMutationInProgress = wasMutating
        }
        if (!wasMutating) publishSnapshot()
    }

    private fun onRemoteSourceOpenFailure(event: RemoteSourceOpenFailureEvent) {
        val owner = remoteSourceStateMachine ?: return
        val registry = remoteMaterializationRegistry ?: return
        val context = event.context
        if (context.occurrenceId != currentOccurrenceId) return
        if (registry.generationFor(context.occurrenceId) != context.deferredGeneration) return
        val entry = currentOrdinaryRemoteEntry() ?: return
        val index = currentQueueIndex()
        sampleRemotePlaybackPosition()
        if (event.nativeWindowSequenceNumber != null && engine.sourceOpenFailure == event &&
            isCurrentRemoteEngineError(context.occurrenceId)
        ) {
            // An occurrence is reused across repeat-one periods. At a native terminal error the
            // position belongs to that failing period, not the last sampled end of its predecessor.
            remotePlaybackPosition = RemotePlaybackPosition(
                context.occurrenceId, engine.positionMs.clampToKnownDuration(engine.durationMs),
            )
        }
        val intendedPlayWhenReady = engine.playWhenReady
        val failedAttempt = PlaybackDiagnosticAttemptRegistry.find(context.occurrenceId.value)
        val admission = owner.admitFreshSourceOpenFailure(
            occurrenceId = context.occurrenceId,
            expectedAttemptId = context.sourceAttemptId,
            failureKind = event.kind,
        )
        when (admission) {
            FreshSourceRecoveryAdmission.Rejected -> return
            FreshSourceRecoveryAdmission.Exhausted -> {
                LiteAudioPlaybackDiagnostics.emit(
                    failedAttempt,
                    LiteAudioPlaybackDiagnostics.Stage.AUTO_FRESH_SOURCE_RETRY_EXHAUSTED,
                )
                return
            }
            is FreshSourceRecoveryAdmission.Accepted -> Unit
        }
        if (context.deferredGeneration == Long.MAX_VALUE) {
            stableError = PlaybackError.EngineFailure("Deferred remote generation exhausted")
            publishSnapshot()
            return
        }
        val nextGeneration = context.deferredGeneration + 1L
        val wasMutating = coordinatorMutationInProgress
        coordinatorMutationInProgress = true
        try {
            val retryAttemptId = Math.addExact(context.sourceAttemptId, 1L)
            replaceOrdinaryRemoteItem(registry, entry, index, context.deferredGeneration, nextGeneration)
            if (engine.currentMediaId != context.occurrenceId.value) {
                // Removing the current Media3 period can select another window before the resolver returns.
                engine.seekToItem(index, remoteCheckpoint(context.occurrenceId), intendedPlayWhenReady)
            }
            pendingFreshSourceRecovery = PendingFreshSourceRecovery(
                occurrenceId = context.occurrenceId,
                generation = nextGeneration,
                sourceAttemptId = retryAttemptId,
                playWhenReady = intendedPlayWhenReady,
            )
            remoteMediaInterruption?.takeIf { it.occurrenceId == context.occurrenceId }?.let {
                it.failedGeneration = nextGeneration
                it.sourceAttemptId = retryAttemptId
                it.waiting = false
            }
            check(owner.startAdmittedFreshSourceRetry(context.occurrenceId, context.sourceAttemptId)) {
                "Fresh remote source recovery lost authority"
            }
            check(owner.attemptIdFor(context.occurrenceId) == retryAttemptId) {
                "Fresh remote source retry attempt changed during recovery"
            }
            stableError = null
            LiteAudioPlaybackDiagnostics.emit(
                failedAttempt,
                LiteAudioPlaybackDiagnostics.Stage.AUTO_FRESH_SOURCE_RETRY,
            )
        } catch (_: Exception) {
            pendingFreshSourceRecovery = null
            stableError = PlaybackError.EngineFailure("Fresh remote source recovery failed")
        } finally {
            coordinatorMutationInProgress = wasMutating
        }
        publishSnapshot()
    }

    private fun retireFailedLiteSource() {
        val retired = remoteSourceStateMachine?.takeRetiredSourceOccurrences().orEmpty()
        val registry = remoteMaterializationRegistry ?: return
        val wasMutating = coordinatorMutationInProgress
        coordinatorMutationInProgress = true
        try {
            retired.forEach { id ->
                val index = queueEntries.indexOfFirst { it.occurrenceId == id }
                val entry = queueEntries.getOrNull(index) ?: return@forEach
                val generation = registry.generationFor(id) ?: return@forEach
                registry.resetGeneration(id, generation + 1)
                remoteMediaInterruption?.takeIf { it.occurrenceId == id }?.failedGeneration = generation + 1
                pendingFreshSourceRecovery?.takeIf { it.occurrenceId == id }?.let { pendingFreshSourceRecovery = null }
                engine.replaceItem(index, sourceAdapter.describeDeferredRemote(entry, generation + 1))
                if (id == currentOccurrenceId) {
                    if (engine.currentMediaId != id.value) engine.seekToItem(index, remoteCheckpoint(id), false)
                    engine.prepare(false)
                    // This PWR change was internal retirement, not a user Pause.
                    lastObservedPlayWhenReady = engine.playWhenReady
                }
            }
        } finally {
            coordinatorMutationInProgress = wasMutating
        }
    }

    private fun retireRevokedCloudFallbackSources() {
        val retired = remoteCloudFallbackOrchestrator?.takeRetiredSources().orEmpty()
        if (retired.isEmpty()) return
        val registry = remoteMaterializationRegistry ?: return
        val wasMutating = coordinatorMutationInProgress
        coordinatorMutationInProgress = true
        try {
            retired.forEach { source ->
                val id = source.occurrenceId
                val index = queueEntries.indexOfFirst { it.occurrenceId == id }
                val entry = queueEntries.getOrNull(index)
                    ?.takeIf(PlaybackQueueEntry::requiresRemoteSourceResolution)
                    ?: return@forEach
                val activeGeneration = registry.generationFor(id) ?: return@forEach
                if (activeGeneration != source.generation) {
                    installedCloudGenerations.remove(id)
                    return@forEach
                }
                val nextGeneration = if (activeGeneration == Long.MAX_VALUE) 0L else activeGeneration + 1L
                val previousGeneration = registry.resetGeneration(id, nextGeneration) ?: return@forEach
                check(previousGeneration == activeGeneration) {
                    "Cloud fallback generation changed during retirement"
                }
                engine.replaceItem(index, sourceAdapter.describeDeferredRemote(entry, nextGeneration))
                engine.applyTimelinePolicy(media3TimelinePolicy(playbackMode, queueEntries, traversalSession))
                installedCloudGenerations.remove(id)
                if (pendingCloudSourceRecovery?.occurrenceId == id) pendingCloudSourceRecovery = null
                if (cloudRecoveryIntent?.occurrenceId == id) cloudRecoveryIntent = null
                if (id == currentOccurrenceId) {
                    if (engine.currentMediaId != id.value) engine.seekToItem(index, remoteCheckpoint(id), false)
                    engine.prepare(false)
                }
            }
        } catch (_: Exception) {
            stableError = PlaybackError.EngineFailure("Cloud fallback source retirement failed")
        } finally {
            coordinatorMutationInProgress = wasMutating
        }
    }

    private fun deliverAcceptedCloudSource() {
        val owner = cloudSourceStateMachine ?: return
        val registry = remoteMaterializationRegistry ?: return
        reconcileCloudRecoveryIntent(owner)
        discardStalePendingCloudSourceRecovery()
        val activeCloudRoutes = queueEntries
            .asSequence()
            .filter {
                it.requiresPrivateMusicCloudResolution() || owner.hasEphemeralAlternate(it.occurrenceId)
            }
            .map(PlaybackQueueEntry::occurrenceId)
            .toSet()
        installedCloudGenerations.keys.retainAll(activeCloudRoutes)
        queueEntries.forEachIndexed { index, entry ->
            if (
                !entry.requiresPrivateMusicCloudResolution() &&
                !owner.hasEphemeralAlternate(entry.occurrenceId)
            ) return@forEachIndexed
            val entryId = entry.occurrenceId
            val generation = owner.generationFor(entryId) ?: return@forEachIndexed
            val isCurrent = entryId == currentOccurrenceId
            val needsInstallOrRetire = isCurrent ||
                installedCloudGenerations.containsKey(entryId) ||
                registry.acceptedSourceAttemptIdFor(entryId) != null ||
                registry.hasActiveHandle(entryId)
            if (!needsInstallOrRetire || installedCloudGenerations[entryId] == generation) return@forEachIndexed
            try {
                val preservePlayback = isCurrent && !cloudRecoveryIntentMatches(entryId)
                val restorePositionMs = if (preservePlayback) {
                    engine.positionMs.nonNegativeTime().takeIf { it > 0L } ?: remoteCheckpoint(entryId)
                } else {
                    remoteCheckpoint(entryId)
                }
                if (
                    !replaceCloudDeferredItem(
                        registry = registry,
                        entry = entry,
                        index = index,
                        generation = generation,
                        restoreActivePlayback = preservePlayback,
                        restorePositionMs = restorePositionMs,
                    )
                ) return@forEachIndexed
                installedCloudGenerations[entryId] = generation
                CloudABTrace.emit("COORDINATOR_RESET_ITEM", entryId, generation = generation)
            } catch (_: Exception) {
                stableError = PlaybackError.EngineFailure("Cloud deferred source reset failed")
            }
        }
        bindCloudRecoveryToCurrentAttempt(owner, registry)
        val id = currentOccurrenceId ?: return
        val generation = owner.generationFor(id) ?: return
        val attempt = owner.attemptIdFor(id) ?: return
        val resolved = owner.stateFor(id) as? CloudPlaybackSourceState.Resolved ?: return
        if (!registry.materialize(id, generation, attempt, resolved.source)) {
            CloudABTrace.emit("COORDINATOR_MATERIALIZE_REJECT", id, attempt = attempt, generation = generation)
            return
        }
        val pending = pendingCloudSourceRecovery
            ?.takeIf {
                it.occurrenceId == id &&
                    it.generation == generation &&
                    it.sourceAttemptId == attempt
            }
            ?: return
        pendingCloudSourceRecovery = null
        val wasMutating = coordinatorMutationInProgress
        coordinatorMutationInProgress = true
        try {
            stableError = null
            engine.seekToItem(currentQueueIndex(), remoteCheckpoint(id), pending.playWhenReady)
            engine.prepare(pending.playWhenReady)
            CloudABTrace.emit("COORDINATOR_REPREPARE", id, attempt = attempt,
                generation = generation, playWhenReady = pending.playWhenReady)
            cloudRecoveryIntent = null
        } catch (_: Exception) {
            stableError = PlaybackError.EngineFailure("Fresh Cloud source re-prepare failed")
        } finally {
            coordinatorMutationInProgress = wasMutating
        }
    }

    private fun currentQueueIndex(): Int = currentOccurrenceId
        ?.let { occurrenceId -> queueEntries.indexOfFirst { it.occurrenceId == occurrenceId } }
        ?.takeIf { it >= 0 }
        ?: -1

    private fun publishSnapshot() {
        val index = currentQueueIndex()
        val currentId = currentOccurrenceId?.takeIf { index >= 0 }
        val remoteSourceState = currentId?.let { remoteSourceStateMachine?.stateFor(it) }
        val cloudSourceState = currentId?.let { cloudSourceStateMachine?.stateFor(it) }
        val fallbackAttemptActive = currentId?.let { remoteCloudFallbackOrchestrator?.isFallbackAttemptActive(it) } == true
        val fallbackPhysicalSource = currentId?.let { remoteCloudFallbackOrchestrator?.isCloudPhysicalSource(it) } == true
        val standaloneCloud = currentId != null &&
            queueEntries.getOrNull(index)?.requiresPrivateMusicCloudResolution() == true
        val resolvedRemote = (remoteSourceState as? RemotePlaybackSourceState.Resolved)?.source
        val hasRemoteAuthority = !fallbackPhysicalSource && resolvedRemote != null && resolvedRemote.guard?.isCurrent() != false
        val resolvedPlaybackQuality = if (fallbackPhysicalSource) {
            null
        } else {
            resolvedRemote?.resolvedQuality
        }
        val favoriteWriteMetadata = if (fallbackPhysicalSource) {
            null
        } else {
            currentId?.let { remoteSourceStateMachine?.favoriteWriteMetadataFor(it) }
        }
        val cloudPreparing = (standaloneCloud &&
            (cloudSourceState is CloudPlaybackSourceState.Unresolved || cloudSourceState is CloudPlaybackSourceState.Resolving)) ||
            (fallbackAttemptActive && cloudSourceState !is CloudPlaybackSourceState.Resolved)
        val baseRemoteError = remoteSourceState.remotePlaybackErrorOrNull()
        val remoteSourceError = if (fallbackAttemptActive) null else baseRemoteError
        val cloudSourceError = if (standaloneCloud) cloudSourceState.cloudPlaybackErrorOrNull() else null
        val sourceError = remoteSourceError ?: cloudSourceError
        val freshRecoveryPending = isFreshRemoteRecoveryInProgress()
        val effectiveError = stableError ?: sourceError ?: engine.error.takeUnless { freshRecoveryPending }
        val phase = when {
            effectiveError != null -> PlaybackPhase.Error
            awaitingRestoredPlay -> PlaybackPhase.Idle
            freshRecoveryPending || remoteSourceState.isRemoteSourcePreparing() || cloudPreparing -> PlaybackPhase.Preparing
            queueEntries.isNotEmpty() && engine.phase == PlaybackPhase.Idle -> PlaybackPhase.Preparing
            else -> engine.phase
        }
        snapshot = PlaybackEngineSnapshot(
            queueEntries = queueEntries,
            currentQueueIndex = index,
            resolvedPlaybackQuality = resolvedPlaybackQuality,
            hasResolvedRemoteSourceAuthority = hasRemoteAuthority,
            favoriteWriteMetadata = favoriteWriteMetadata,
            qualitySwitchAvailable = currentId != null &&
                freshRemoteRecoveryOccurrenceId() == null &&
                !fallbackPhysicalSource &&
                queueEntries.getOrNull(index)?.requiresRemoteSourceResolution() == true &&
                queueEntries.getOrNull(index)?.isEligibleForCurrentRemoteQualitySwitch() == true &&
                hasRemoteAuthority,
            isPlaying = !awaitingRestoredPlay && !freshRecoveryPending && !remoteSourceState.isRemoteSourcePreparing() &&
                !cloudPreparing && sourceError == null && engine.isPlaying,
            positionMs = engine.positionMs.nonNegativeTime(),
            durationMs = engine.durationMs.nonNegativeTime(),
            bufferedPositionMs = engine.bufferedPositionMs.nonNegativeTime(),
            playbackMode = playbackMode,
            phase = phase,
            error = effectiveError,
            hasPrevious = hasTraversalTarget(PlaybackTraversalCommand.ExplicitPrevious, currentId),
            hasNext = hasTraversalTarget(PlaybackTraversalCommand.ExplicitNext, currentId),
        )
        FourIssuePadDiagnostics.updateQueueSnapshot(
            playerInstance = diagnosticPlayerInstanceId,
            queueSize = queueEntries.size,
            currentIndex = index,
            occurrenceId = currentId?.value,
            playWhenReady = engine.playWhenReady,
            positionMs = engine.positionMs,
            phase = phase.name,
        )
        publishDestructiveAuthority(snapshot)
        emitMedia3Diagnostic(currentId, remoteSourceState, phase)
        snapshotObserver?.invoke(snapshot)
    }

    private fun persistSession(force: Boolean = false) {
        if (!hasSessionAuthority || coordinatorMutationInProgress) return
        val pendingCheckpoint = pendingPositionRestore?.takeIf {
            it.occurrenceId == currentOccurrenceId && remoteMaterializationRegistry?.generationFor(it.occurrenceId) == it.generation
        }?.targetPositionMs
        val position = pendingCheckpoint ?: if (engine.error != null || isFreshRemoteRecoveryInProgress()) {
            remotePlaybackPosition?.takeIf { it.occurrenceId == currentOccurrenceId }?.positionMs ?: engine.positionMs.nonNegativeTime()
        } else engine.positionMs.nonNegativeTime()
        sessionPersistence?.record(
            DurableAudioSession(queueEntries, traversalSession.shuffleOrder, currentOccurrenceId, position),
            engine.isPlaying, force,
        )
    }

    private fun emitMedia3Diagnostic(
        occurrenceId: PlaybackQueueEntryId?,
        remoteSourceState: RemotePlaybackSourceState?,
        phase: PlaybackPhase,
    ) {
        val id = occurrenceId ?: return
        val attempt = PlaybackDiagnosticAttemptRegistry.find(id.value) ?: return
        val isLite = queueEntries.getOrNull(currentQueueIndex())?.remoteBinding?.provenance ==
            KugouBackendProvenance.Known(KugouBackend.LITE)
        val attempted = remoteSourceState is RemotePlaybackSourceState.Resolved
        val attached = remoteMaterializationRegistry?.isAttached(id) == true
        val codeName = engine.diagnosticErrorCodeName
        val errorClass = if (engine.error != null) PlaybackMedia3ErrorClass.PLAYBACK_EXCEPTION else PlaybackMedia3ErrorClass.NONE
        val errorCode = codeName.toPlaybackMedia3ErrorCode()
        val state = phase.toPlaybackDiagnosticMediaState()
        val signature = "$attempted|$attached|${state.name}|${errorClass.name}|${codeName ?: errorCode.name}"
        val changed = attempt.shouldEmitMedia3(signature)
        if (isLite) {
            val stage = when (state) {
                PlaybackDiagnosticMediaState.PREPARING -> LiteAudioPlaybackDiagnostics.Stage.MEDIA_PREPARING
                PlaybackDiagnosticMediaState.BUFFERING -> LiteAudioPlaybackDiagnostics.Stage.MEDIA_BUFFERING
                PlaybackDiagnosticMediaState.READY -> LiteAudioPlaybackDiagnostics.Stage.MEDIA_READY
                PlaybackDiagnosticMediaState.ENDED -> LiteAudioPlaybackDiagnostics.Stage.MEDIA_ENDED
                PlaybackDiagnosticMediaState.ERROR -> LiteAudioPlaybackDiagnostics.Stage.MEDIA_ERROR
                else -> null
            }
            if (changed) stage?.let { LiteAudioPlaybackDiagnostics.emit(attempt, it) }
            if (attempt.observeLiteAudioProgress(
                    positionMs = snapshot.positionMs,
                    eligible = snapshot.isPlaying && phase == PlaybackPhase.Ready && attached,
                    discontinuityGeneration = engine.diagnosticDiscontinuityGeneration,
                )) {
                LiteAudioPlaybackDiagnostics.emit(attempt, LiteAudioPlaybackDiagnostics.Stage.PLAYBACK_PROGRESS)
            }
        }
        if (!changed) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecords.media3(
                attempt = attempt,
                attempted = attempted,
                attached = attached,
                playbackState = state,
                errorClass = errorClass,
                errorCode = errorCode,
                exactErrorCodeName = codeName,
            ),
        )
    }

    private fun hasTraversalTarget(command: PlaybackTraversalCommand, currentId: PlaybackQueueEntryId?): Boolean =
        traversalSession.decide(command, playbackMode, queueEntries, currentId) is PlaybackTraversalDecision.Play

    private fun Long.nonNegativeTime(): Long = takeUnless { it == C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L

    private fun Long.isUnknownMediaDuration(): Boolean = this == C.TIME_UNSET || this < 0L

    private fun Long.clampToKnownDuration(durationMs: Long): Long =
        coerceAtLeast(0L).let { position ->
            if (durationMs.isUnknownMediaDuration()) position else position.coerceAtMost(durationMs)
        }
}

private fun PlaybackPhase.toPlaybackDiagnosticMediaState(): PlaybackDiagnosticMediaState = when (this) {
    PlaybackPhase.Idle -> PlaybackDiagnosticMediaState.IDLE
    PlaybackPhase.Preparing -> PlaybackDiagnosticMediaState.PREPARING
    PlaybackPhase.Ready -> PlaybackDiagnosticMediaState.READY
    PlaybackPhase.Buffering -> PlaybackDiagnosticMediaState.BUFFERING
    PlaybackPhase.Ended -> PlaybackDiagnosticMediaState.ENDED
    PlaybackPhase.Error -> PlaybackDiagnosticMediaState.ERROR
}

private fun String?.toPlaybackMedia3ErrorCode(): PlaybackMedia3ErrorCode = when {
    this == null -> PlaybackMedia3ErrorCode.NONE
    contains("DECOD", ignoreCase = true) -> PlaybackMedia3ErrorCode.DECODING
    contains("AUDIO_TRACK", ignoreCase = true) -> PlaybackMedia3ErrorCode.AUDIO_TRACK
    contains("PARS", ignoreCase = true) -> PlaybackMedia3ErrorCode.PARSING
    contains("DRM", ignoreCase = true) -> PlaybackMedia3ErrorCode.DRM
    contains("TIMEOUT", ignoreCase = true) -> PlaybackMedia3ErrorCode.TIMEOUT
    contains("IO", ignoreCase = true) -> PlaybackMedia3ErrorCode.IO
    else -> PlaybackMedia3ErrorCode.OTHER
}
