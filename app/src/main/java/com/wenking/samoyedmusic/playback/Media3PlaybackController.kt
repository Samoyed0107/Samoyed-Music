package com.wenking.samoyedmusic.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song

private enum class PlaybackConnectionStatus { Disconnected, Connecting, Connected, Failed, Released }

internal fun interface PlaybackSessionCommandTransport {
    fun send(action: String, args: Bundle, onResult: (Boolean) -> Unit): Boolean
}

@Stable
class Media3PlaybackController private constructor(
    context: Context,
    samplingIntervalMs: Long,
    connectImmediately: Boolean,
    private val sessionCommandTransport: PlaybackSessionCommandTransport?,
) : PlayerController, AutoCloseable {
    constructor(
        context: Context,
        samplingIntervalMs: Long = DEFAULT_SAMPLING_INTERVAL_MS,
        connectImmediately: Boolean = true,
    ) : this(context, samplingIntervalMs, connectImmediately, null)

    internal constructor(
        context: Context,
        sessionCommandTransport: PlaybackSessionCommandTransport,
    ) : this(context, DEFAULT_SAMPLING_INTERVAL_MS, false, sessionCommandTransport)

    private val applicationContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = ContextCompat.getMainExecutor(applicationContext)
    private var connectionStatus = PlaybackConnectionStatus.Disconnected
    private var connectionGeneration = 0L
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var playerListener: Player.Listener? = null
    private var structuralSnapshot: PlaybackStructuralSnapshot? = null
    private var timing = PlaybackControllerTiming()
    private var facadeError: PlaybackError? = null

    override var state by mutableStateOf(emptyPlaybackControllerState())
        private set

    // Published on the player thread; deletion's IO lane must not call MediaController off-thread.
    @Volatile
    private var destructiveProjection: PlayerUiState? = null
    override val destructiveActionState: PlayerUiState?
        get() = destructiveProjection?.takeIf(PlaybackServiceOccurrenceAuthority::verifies)

    private val samplingScheduler = PlaybackSamplingScheduler { delayMs, block ->
        val runnable = Runnable(block)
        mainHandler.postDelayed(runnable, delayMs)
        PlaybackSamplingHandle { mainHandler.removeCallbacks(runnable) }
    }
    private val positionSampler = PlaybackPositionSampler(
        intervalMs = samplingIntervalMs,
        scheduler = samplingScheduler,
        shouldSample = {
            connectionStatus == PlaybackConnectionStatus.Connected &&
                structuralSnapshot?.currentOccurrenceId != null &&
                timing.isPlaying
        },
        sample = ::refreshTimingFromController,
    )
    private val commandSurface = object : PlaybackControllerCommandSurface {
        override fun play(): Boolean = withControllerCommand(Player.COMMAND_PLAY_PAUSE) { controller ->
            if (controller.playbackState == Player.STATE_IDLE && controller.isCommandAvailable(Player.COMMAND_PREPARE)) {
                controller.prepare()
            }
            controller.play()
        }

        override fun pause(): Boolean = withControllerCommand(Player.COMMAND_PLAY_PAUSE, MediaController::pause)

        override fun seekTo(positionMs: Long): Boolean =
            withControllerCommand(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) { controller -> controller.seekTo(positionMs) }

        override fun next(): Boolean =
            withControllerCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, MediaController::seekToNextMediaItem)

        override fun previous(): Boolean =
            withControllerCommand(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, MediaController::seekToPreviousMediaItem)

        override fun sendDomainCommand(
            command: PlaybackControllerDomainCommand,
            onResult: (Boolean) -> Unit,
        ): Boolean = sendDomainCommandToSession(command, onResult)
    }
    private val commandRouter = PlaybackControllerCommandRouter(
        stateProvider = { state },
        surface = commandSurface,
        onRejected = ::onCommandRejected,
        shouldPauseOnToggle = {
            state.isPlaying || (state.currentOccurrence?.requiresRemoteSourceResolution() == true &&
                mediaController?.let { it.playWhenReady && it.playbackState == Player.STATE_BUFFERING } == true)
        },
    )

    init {
        if (connectImmediately) connect()
    }

    fun connect() = onMainThread(::connectOnMainThread)

    fun disconnect() = onMainThread {
        disconnectOnMainThread(markUnavailable = false)
    }

    fun release() = onMainThread {
        if (connectionStatus == PlaybackConnectionStatus.Released) return@onMainThread
        disconnectOnMainThread(markUnavailable = false)
        connectionStatus = PlaybackConnectionStatus.Released
        positionSampler.stop()
    }

    override fun close() = release()

    override fun play() = onMainThread(commandRouter::play)
    override fun pause() = onMainThread(commandRouter::pause)
    override fun togglePlayPause() = onMainThread(commandRouter::togglePlayPause)
    override fun playQueue(songs: List<Song>, startIndex: Int) =
        onMainThread { commandRouter.playQueue(songs, startIndex) }

    override fun playQueue(
        songs: List<Song>,
        startIndex: Int,
        diagnosticSource: PlaybackQueueDiagnosticSource,
    ) = onMainThread { commandRouter.playQueue(songs, startIndex, diagnosticSource) }

    override fun playQueueFromSource(songs: List<Song>, startIndex: Int, source: PlaybackQueueSource) =
        onMainThread { commandRouter.playQueueFromSource(songs, startIndex, source) }

    override fun playQueueEntries(entries: List<PlaybackQueueEntry>, startIndex: Int) =
        onMainThread { commandRouter.playQueueEntries(entries, startIndex) }

    override fun playQueueEntries(
        entries: List<PlaybackQueueEntry>,
        startIndex: Int,
        diagnosticSource: PlaybackQueueDiagnosticSource,
    ) = onMainThread { commandRouter.playQueueEntries(entries, startIndex, diagnosticSource) }

    override fun enqueueNext(songs: List<Song>) = onMainThread { commandRouter.enqueueNext(songs) }
    override fun enqueueNextFromSource(songs: List<Song>, source: PlaybackQueueSource) =
        onMainThread { commandRouter.enqueueNextFromSource(songs, source) }

    override fun enqueueNextEntries(entries: List<PlaybackQueueEntry>) =
        onMainThread { commandRouter.enqueueNextEntries(entries) }

    override fun playQueueIndex(index: Int) = onMainThread { commandRouter.playQueueIndex(index) }
    override fun playQueueOccurrence(occurrenceId: PlaybackQueueEntryId) =
        onMainThread { commandRouter.playQueueOccurrence(occurrenceId) }

    override fun removeQueueItem(index: Int) = onMainThread { commandRouter.removeQueueItem(index) }
    override fun clearQueue() = onMainThread(commandRouter::clearQueue)
    override fun moveQueueItem(fromIndex: Int, toIndex: Int) =
        onMainThread { commandRouter.moveQueueItem(fromIndex, toIndex) }

    override fun seekTo(positionMs: Long) = onMainThread { commandRouter.seekTo(positionMs) }
    override fun playPrevious() = onMainThread(commandRouter::previous)
    override fun playNext() = onMainThread(commandRouter::next)
    override fun onCurrentItemEnded() = onMainThread(commandRouter::onCurrentItemEnded)
    override fun setPlaybackMode(mode: PlaybackMode) = onMainThread { commandRouter.setPlaybackMode(mode) }
    override fun cyclePlaybackMode() = onMainThread(commandRouter::cyclePlaybackMode)
    override fun requestPlaybackQuality(occurrenceId: PlaybackQueueEntryId, requestedQuality: AudioQuality) =
        onMainThread { commandRouter.requestPlaybackQuality(occurrenceId, requestedQuality) }

    private fun connectOnMainThread() {
        if (connectionStatus == PlaybackConnectionStatus.Released || controllerFuture != null || mediaController != null) return
        connectionStatus = PlaybackConnectionStatus.Connecting
        facadeError = null
        connectionGeneration += 1
        val generation = connectionGeneration
        val sessionListener = createSessionListener(generation)
        val token = SessionToken(applicationContext, ComponentName(applicationContext, PlaybackService::class.java))
        val future = MediaController.Builder(applicationContext, token)
            .setListener(sessionListener)
            .buildAsync()
        controllerFuture = future
        Futures.addCallback(
            future,
            object : FutureCallback<MediaController> {
                override fun onSuccess(result: MediaController) {
                    if (generation != connectionGeneration || connectionStatus == PlaybackConnectionStatus.Released) {
                        result.release()
                        return
                    }
                    mediaController = result
                    connectionStatus = PlaybackConnectionStatus.Connected
                    facadeError = null
                    val listener = createPlayerListener(generation)
                    playerListener = listener
                    result.addListener(listener)
                    val initialExtras = result.sessionExtras
                    if (!initialExtras.isEmpty) applyStructuralSnapshot(initialExtras, malformedIsError = true)
                    refreshTimingFromController()
                }

                override fun onFailure(t: Throwable) {
                    if (generation != connectionGeneration || connectionStatus == PlaybackConnectionStatus.Released) return
                    controllerFuture = null
                    mediaController = null
                    playerListener = null
                    connectionStatus = PlaybackConnectionStatus.Failed
                    timing = timing.copy(connected = false, isPlaying = false)
                    facadeError = PlaybackError.EngineFailure(
                        "PlaybackService connection failed: ${t.message.orEmpty()}".trim(),
                    )
                    positionSampler.stop()
                    projectState()
                }
            },
            mainExecutor,
        )
    }

    private fun disconnectOnMainThread(markUnavailable: Boolean) {
        connectionGeneration += 1
        positionSampler.stop()
        playerListener?.let { listener -> mediaController?.removeListener(listener) }
        playerListener = null
        mediaController = null
        val future = controllerFuture
        controllerFuture = null
        if (future != null) MediaController.releaseFuture(future)
        connectionStatus = PlaybackConnectionStatus.Disconnected
        timing = timing.copy(connected = false, isPlaying = false)
        facadeError = if (markUnavailable) PlaybackError.EngineFailure("PlaybackService connection unavailable") else null
        projectState()
    }

    private fun createSessionListener(generation: Long) = object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            if (!isCurrentConnection(generation, controller)) return
            applyStructuralSnapshot(extras, malformedIsError = true)
            refreshTimingFromController()
        }

        override fun onDisconnected(controller: MediaController) {
            if (!isCurrentConnection(generation, controller)) return
            mediaController = null
            controllerFuture = null
            playerListener = null
            connectionStatus = PlaybackConnectionStatus.Disconnected
            timing = timing.copy(connected = false, isPlaying = false)
            facadeError = PlaybackError.EngineFailure("PlaybackService connection unavailable")
            positionSampler.stop()
            projectState()
        }
    }

    private fun createPlayerListener(generation: Long) = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (generation == connectionGeneration) refreshTimingFromController()
        }
    }

    private fun applyStructuralSnapshot(extras: Bundle, malformedIsError: Boolean) {
        val decoded = PlaybackSessionBundleCodec.decodeSnapshot(extras)
        if (decoded == null) {
            if (malformedIsError) {
                facadeError = PlaybackError.EngineFailure("PlaybackService returned an invalid structural snapshot")
                projectState()
            }
            return
        }
        structuralSnapshot = decoded
        facadeError = null
    }

    private fun refreshTimingFromController() {
        val controller = mediaController
        if (controller == null || connectionStatus != PlaybackConnectionStatus.Connected) {
            timing = timing.copy(connected = false, isPlaying = false)
            projectState()
            positionSampler.sync()
            return
        }
        val playerError = controller.playerError
        timing = PlaybackControllerTiming(
            connected = true,
            isPlaying = controller.isPlaying,
            positionMs = controller.currentPosition.safeMediaTime(),
            durationMs = controller.duration.safeMediaTime(),
            bufferedPositionMs = controller.bufferedPosition.safeMediaTime(),
            phase = Media3PlaybackStateMapper.phase(controller.playbackState, playerError),
            error = playerError?.let(Media3PlaybackStateMapper::engineError),
            hasPrevious = controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM),
            hasNext = controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM),
        )
        projectState()
        positionSampler.sync()
    }

    private fun projectState() {
        state = mergePlaybackControllerState(
            structural = structuralSnapshot,
            timing = timing,
            previous = state,
            facadeError = facadeError,
        )
        destructiveProjection = state.takeIf { projected ->
            connectionStatus == PlaybackConnectionStatus.Connected && facadeError == null &&
                projected.currentOccurrence != null &&
                mediaController?.currentMediaItem?.mediaId == projected.currentOccurrence?.occurrenceId?.value
        }
    }

    private fun withControllerCommand(command: Int, action: (MediaController) -> Unit): Boolean {
        val controller = mediaController ?: return false
        if (connectionStatus != PlaybackConnectionStatus.Connected || !controller.isCommandAvailable(command)) return false
        action(controller)
        refreshTimingFromController()
        return true
    }

    private fun sendDomainCommandToSession(
        domainCommand: PlaybackControllerDomainCommand,
        onResult: (Boolean) -> Unit,
    ): Boolean {
        val (action, args) = when (domainCommand) {
            is PlaybackControllerDomainCommand.PlayQueue -> PlaybackSessionContract.PLAY_QUEUE to
                PlaybackSessionBundleCodec.encodePlayQueue(
                    entries = domainCommand.entries,
                    startIndex = domainCommand.startIndex,
                    diagnosticSource = domainCommand.diagnosticSource,
                )
            is PlaybackControllerDomainCommand.EnqueueNext -> PlaybackSessionContract.ENQUEUE_NEXT to
                PlaybackSessionBundleCodec.encodeEnqueueNext(domainCommand.entries)
            is PlaybackControllerDomainCommand.PlayOccurrence -> PlaybackSessionContract.PLAY_OCCURRENCE to
                PlaybackSessionBundleCodec.encodeOccurrence(domainCommand.occurrenceId)
            is PlaybackControllerDomainCommand.RemoveOccurrence -> PlaybackSessionContract.REMOVE_OCCURRENCE to
                PlaybackSessionBundleCodec.encodeOccurrence(domainCommand.occurrenceId)
            PlaybackControllerDomainCommand.ClearQueue -> PlaybackSessionContract.CLEAR_QUEUE to
                PlaybackSessionBundleCodec.encodeNoPayload()
            is PlaybackControllerDomainCommand.SetPlaybackMode -> PlaybackSessionContract.SET_PLAYBACK_MODE to
                PlaybackSessionBundleCodec.encodeMode(domainCommand.mode)
            is PlaybackControllerDomainCommand.RequestPlaybackQuality -> PlaybackSessionContract.REQUEST_PLAYBACK_QUALITY to
                PlaybackSessionBundleCodec.encodePlaybackQualityRequest(
                    domainCommand.occurrenceId,
                    domainCommand.requestedQuality,
                )
        }
        sessionCommandTransport?.let { return it.send(action, args, onResult) }
        val controller = mediaController ?: return false
        if (connectionStatus != PlaybackConnectionStatus.Connected) return false
        val generation = connectionGeneration
        val sessionCommand = SessionCommand(action, Bundle.EMPTY)
        if (!controller.isSessionCommandAvailable(sessionCommand)) return false
        val resultFuture = controller.sendCustomCommand(sessionCommand, args)
        Futures.addCallback(
            resultFuture,
            object : FutureCallback<SessionResult> {
                override fun onSuccess(result: SessionResult) {
                    if (!isCurrentConnection(generation, controller)) return
                    onResult(result.resultCode == SessionResult.RESULT_SUCCESS)
                }

                override fun onFailure(t: Throwable) {
                    if (!isCurrentConnection(generation, controller)) return
                    onResult(false)
                }
            },
            mainExecutor,
        )
        return true
    }

    private fun onCommandRejected(detail: String) {
        facadeError = PlaybackError.EngineFailure(detail)
        projectState()
    }

    private fun isCurrentConnection(generation: Long, controller: MediaController): Boolean =
        isPlaybackConnectionOriginCurrent(
            originatingGeneration = generation,
            originatingController = controller,
            currentGeneration = connectionGeneration,
            currentController = mediaController,
            released = connectionStatus == PlaybackConnectionStatus.Released,
        )

    private fun onMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun Long.safeMediaTime(): Long = takeUnless { it == C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L

    companion object {
        const val DEFAULT_SAMPLING_INTERVAL_MS = 350L
    }
}
