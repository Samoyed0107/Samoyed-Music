package com.wenking.samoyedmusic.feature.video

import android.content.Context
import android.view.SurfaceView
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryRepository
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryVideo
import com.wenking.samoyedmusic.feature.recent.ProductionPlaybackHistoryRepositoryProvider
import com.wenking.samoyedmusic.feature.video.download.AtomicFileVideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.data.mediastore.MediaStoreVideoDownloadAssetInspector
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class VideoPresentation { Single, Fullscreen }
enum class VideoPlaybackPhase { Idle, ResolvingSource, Ready, Buffering, Playing, Paused, Ended, Error }

sealed interface VideoPlaybackFailure {
    data class SourceResolution(val reason: VideoSourceResolutionFailure) : VideoPlaybackFailure
    data class PlayerFailure(val message: String?) : VideoPlaybackFailure
    data class Downloaded(val reason: DownloadedVideoPlaybackFailure) : VideoPlaybackFailure
    data object NoSupportedRendition : VideoPlaybackFailure
    data object TransportPolicyRejected : VideoPlaybackFailure
}

data class VideoPlaybackMediaGeneration(
    val sequence: Long,
    val videoRef: RemoteCatalogRef,
)

private class VideoRecentAdmissionSession(
    var admitted: Boolean = false,
)

data class VideoPlaybackSessionState(
    val video: Video? = null,
    val downloadedOperationId: com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId? = null,
    val downloadedVideo: DownloadedVideoPlaybackPresentation? = null,
    val availableRenditions: List<VideoRendition> = emptyList(),
    val selectedRendition: VideoRendition? = null,
    val preparedSource: VideoPlaybackPreparedSource? = null,
    val positionMs: Long = 0L,
    val userPlayIntent: Boolean = false,
    val presentation: VideoPresentation = VideoPresentation.Single,
    val phase: VideoPlaybackPhase = VideoPlaybackPhase.Idle,
    val failure: VideoPlaybackFailure? = null,
)

internal const val VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS = 350L

interface VideoPlaybackEngineListener {
    fun onPlaybackChanged(mediaGeneration: VideoPlaybackMediaGeneration, isPlaying: Boolean, positionMs: Long) = Unit
    fun onPlaybackStateChanged(
        mediaGeneration: VideoPlaybackMediaGeneration,
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        isEnded: Boolean = false,
    ) = Unit
    fun onPlayerError(mediaGeneration: VideoPlaybackMediaGeneration, message: String?, positionMs: Long) = Unit
    fun onRenderedFirstFrame(mediaGeneration: VideoPlaybackMediaGeneration) = Unit
}

interface VideoPlaybackEngine {
    val currentPositionMs: Long
    fun prepare(source: VideoPlaybackPreparedSource, startPositionMs: Long, mediaGeneration: VideoPlaybackMediaGeneration)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun clear() = Unit
    fun attachVideoSurface(surfaceView: SurfaceView) = Unit
    fun detachVideoSurface(surfaceView: SurfaceView) = Unit
    fun release()
    fun setListener(listener: VideoPlaybackEngineListener) = Unit
}

internal enum class VideoPlaybackDataSourceKind {
    RemoteHttpFailover,
    RemoteHttpFailoverLiteZeroRedirect,
    LocalContent,
}

internal data class VideoPlaybackMediaSourcePlan(
    val mediaItem: MediaItem,
    val dataSourceKind: VideoPlaybackDataSourceKind,
    val remoteSource: ResolvedVideoSource? = null,
)

internal fun buildVideoPlaybackMediaSourcePlan(
    source: VideoPlaybackPreparedSource,
    mediaGeneration: VideoPlaybackMediaGeneration,
): VideoPlaybackMediaSourcePlan {
    require(mediaGeneration.videoRef == source.videoRef) {
        "Playback media generation must belong to the prepared Video."
    }
    return when (source) {
        is VideoPlaybackPreparedSource.Remote -> {
            val remote = source.resolvedSource
            val approvedUrls = VideoTransportPolicy.approvedUrls(remote)
            require(approvedUrls.isNotEmpty()) { "Video transport source was not admitted by policy." }
            VideoPlaybackMediaSourcePlan(
                mediaItem = MediaItem.Builder()
                    .setMediaId(remote.videoRef.canonicalId())
                    .setUri(approvedUrls.first())
                    .setTag(mediaGeneration)
                    .build(),
                dataSourceKind = when (remote.remoteTransportPolicy) {
                    VideoRemoteTransportPolicy.SharedDefault -> VideoPlaybackDataSourceKind.RemoteHttpFailover
                    VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials ->
                        VideoPlaybackDataSourceKind.RemoteHttpFailoverLiteZeroRedirect
                },
                remoteSource = remote,
            )
        }
        is VideoPlaybackPreparedSource.Downloaded -> {
            val builder = MediaItem.Builder()
                .setMediaId(source.operationId.value)
                .setUri(source.contentUri)
                .setTag(mediaGeneration)
            source.mimeType?.let { builder.setMimeType(it) }
            VideoPlaybackMediaSourcePlan(
                mediaItem = builder.build(),
                dataSourceKind = VideoPlaybackDataSourceKind.LocalContent,
            )
        }
    }
}

internal class VideoSurfaceAttachmentGate<T : Any> {
    var current: T? = null
        private set

    fun attach(surface: T, attach: (T) -> Unit) {
        current = surface
        attach(surface)
    }

    fun detach(surface: T, detach: (T) -> Unit) {
        if (current !== surface) return
        detach(surface)
        current = null
    }
}

@UnstableApi
internal class Media3VideoPlaybackEngine(
    context: Context,
    private val diagnosticObserver: (Media3FailureDiagnostic) -> Unit = {},
    private val liteZeroRedirectDataSourceFactory: LiteZeroRedirectHttpDataSourceFactory =
        LiteZeroRedirectHttpDataSourceFactory(),
) : VideoPlaybackEngine {
    private val appContext = context.applicationContext
    private val player = ExoPlayer.Builder(appContext).build()
    private val httpDataSourceFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(false)
    private val localContentDataSourceFactory = object : DataSource.Factory {
        override fun createDataSource(): DataSource = ContentDataSource(appContext)
    }
    private val surfaceGate = VideoSurfaceAttachmentGate<SurfaceView>()
    private var listener: VideoPlaybackEngineListener? = null
    private var released = false
    private var preparedMediaGeneration: VideoPlaybackMediaGeneration? = null
    private val analyticsListener = object : AnalyticsListener {
        override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) {
            val mediaGeneration = eventTime.mediaGenerationOrNull() ?: return
            listener?.onPlaybackChanged(
                mediaGeneration,
                isPlaying,
                eventTime.eventPlaybackPositionMs.coerceAtLeast(0L),
            )
        }

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
            val mediaGeneration = eventTime.mediaGenerationOrNull() ?: return
            listener?.onPlaybackStateChanged(
                mediaGeneration,
                isPlaying = player.isPlaying,
                isBuffering = state == Player.STATE_BUFFERING,
                positionMs = if (state == Player.STATE_ENDED) player.currentPosition.coerceAtLeast(0L)
                    else eventTime.eventPlaybackPositionMs.coerceAtLeast(0L),
                isEnded = state == Player.STATE_ENDED,
            )
        }

        override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
            runCatching { diagnosticObserver(classifyMedia3Failure(error)) }
            val mediaGeneration = eventTime.mediaGenerationOrNull() ?: preparedMediaGeneration ?: return
            listener?.onPlayerError(
                mediaGeneration,
                error.message,
                eventTime.eventPlaybackPositionMs.coerceAtLeast(0L),
            )
        }

        override fun onRenderedFirstFrame(
            eventTime: AnalyticsListener.EventTime,
            output: Any,
            renderTimeMs: Long,
        ) {
            val mediaGeneration = eventTime.mediaGenerationOrNull() ?: return
            listener?.onRenderedFirstFrame(mediaGeneration)
        }
    }

    init {
        player.addAnalyticsListener(analyticsListener)
    }

    override val currentPositionMs: Long
        get() = player.currentPosition.coerceAtLeast(0L)

    override fun prepare(
        source: VideoPlaybackPreparedSource,
        startPositionMs: Long,
        mediaGeneration: VideoPlaybackMediaGeneration,
    ) {
        check(!released) { "Released Video playback engine cannot prepare media." }
        val plan = buildVideoPlaybackMediaSourcePlan(source, mediaGeneration)
        preparedMediaGeneration = mediaGeneration
        val dataSourceFactory = when (plan.dataSourceKind) {
            VideoPlaybackDataSourceKind.RemoteHttpFailover -> videoFailoverDataSourceFactory(
                requireNotNull(plan.remoteSource),
                httpDataSourceFactory,
            )
            VideoPlaybackDataSourceKind.RemoteHttpFailoverLiteZeroRedirect -> videoFailoverDataSourceFactory(
                requireNotNull(plan.remoteSource),
                liteZeroRedirectDataSourceFactory,
            )
            VideoPlaybackDataSourceKind.LocalContent -> localContentDataSourceFactory
        }
        val mediaSourceFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
        if (plan.dataSourceKind == VideoPlaybackDataSourceKind.RemoteHttpFailoverLiteZeroRedirect) {
            mediaSourceFactory.setLoadErrorHandlingPolicy(
                object : DefaultLoadErrorHandlingPolicy(0) {
                    override fun getRetryDelayMsFor(
                        loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo,
                    ): Long = androidx.media3.common.C.TIME_UNSET
                },
            )
        }
        val mediaSource = mediaSourceFactory.createMediaSource(plan.mediaItem)
        player.setMediaSource(mediaSource, startPositionMs.coerceAtLeast(0L))
        player.prepare()
    }

    override fun play() = player.play()
    override fun pause() = player.pause()
    override fun seekTo(positionMs: Long) = player.seekTo(positionMs.coerceAtLeast(0L))
    override fun clear() {
        if (!released) {
            preparedMediaGeneration = null
            player.clearMediaItems()
        }
    }
    override fun attachVideoSurface(surfaceView: SurfaceView) {
        if (released) return
        surfaceGate.attach(surfaceView, player::setVideoSurfaceView)
    }
    override fun detachVideoSurface(surfaceView: SurfaceView) {
        if (released) return
        surfaceGate.detach(surfaceView, player::clearVideoSurfaceView)
    }
    override fun release() {
        if (released) return
        released = true
        preparedMediaGeneration = null
        listener = null
        player.removeAnalyticsListener(analyticsListener)
        player.release()
    }
    override fun setListener(listener: VideoPlaybackEngineListener) { this.listener = listener }
}

@UnstableApi
private fun AnalyticsListener.EventTime.mediaGenerationOrNull(): VideoPlaybackMediaGeneration? {
    return eventMediaGeneration(timeline, windowIndex)
}

internal fun eventMediaGeneration(
    timeline: Timeline,
    windowIndex: Int,
): VideoPlaybackMediaGeneration? {
    if (timeline.isEmpty || windowIndex !in 0 until timeline.windowCount) return null
    val mediaItem = timeline.getWindow(windowIndex, Timeline.Window()).mediaItem
    return mediaItem.localConfiguration?.tag as? VideoPlaybackMediaGeneration
}

@Stable
class VideoPlaybackSessionOwner internal constructor(
    private val engine: VideoPlaybackEngine,
    private val sourceRepository: VideoSourceRepository,
    private val pauseCanonicalAudio: () -> Unit,
    private val requestScope: CoroutineScope? = null,
    private val positionProjectionScope: CoroutineScope? = null,
    private val historyRepository: PlaybackHistoryRepository? = null,
    private val downloadedResolver: DownloadedVideoPlaybackResolver? = null,
) : ViewModel() {
    private val requestGeneration = AtomicLong(0L)
    private val playbackGenerationSequence = AtomicLong(0L)
    private val scope: CoroutineScope get() = requestScope ?: viewModelScope
    private val projectionScope: CoroutineScope get() = positionProjectionScope ?: viewModelScope
    private var activeMediaGeneration: VideoPlaybackMediaGeneration? = null
    private var activeRelationSongRef: RemoteCatalogRef? = null
    private var activeHistoryVideo: PlaybackHistoryVideo? = null
    private var activeRecentAdmissionSession: VideoRecentAdmissionSession? = null
    private var engineReportedPlaying = false
    private var lifecycleSuspended = false
    private var positionProjectionJob: Job? = null
    private var positionProjectionGeneration: VideoPlaybackMediaGeneration? = null

    var state: VideoPlaybackSessionState by mutableStateOf(VideoPlaybackSessionState())
        private set

    init {
        engine.setListener(object : VideoPlaybackEngineListener {
            override fun onPlaybackChanged(
                mediaGeneration: VideoPlaybackMediaGeneration,
                isPlaying: Boolean,
                positionMs: Long,
            ) {
                if (mediaGeneration != activeMediaGeneration) return
                val current = state
                val prepared = current.preparedSource ?: return
                if (
                    prepared.videoRef != mediaGeneration.videoRef ||
                    current.phase == VideoPlaybackPhase.ResolvingSource ||
                    current.phase == VideoPlaybackPhase.Ended ||
                    current.phase == VideoPlaybackPhase.Error
                ) return
                val recentAdmissionSession = activeRecentAdmissionSession
                if (
                    prepared is VideoPlaybackPreparedSource.Remote &&
                    isPlaying && recentAdmissionSession != null && !recentAdmissionSession.admitted
                ) {
                    recentAdmissionSession.admitted = true
                    activeHistoryVideo?.let { historyRepository?.recordVideo(it) }
                }
                state = current.copy(
                    positionMs = positionMs,
                    phase = when {
                        isPlaying && !lifecycleSuspended -> VideoPlaybackPhase.Playing
                        current.phase == VideoPlaybackPhase.Buffering && current.userPlayIntent -> VideoPlaybackPhase.Buffering
                        current.userPlayIntent -> VideoPlaybackPhase.Ready
                        else -> VideoPlaybackPhase.Paused
                    },
                )
                engineReportedPlaying = isPlaying && !lifecycleSuspended
                syncPositionProjection()
            }

            override fun onPlaybackStateChanged(
                mediaGeneration: VideoPlaybackMediaGeneration,
                isPlaying: Boolean,
                isBuffering: Boolean,
                positionMs: Long,
                isEnded: Boolean,
            ) {
                if (mediaGeneration != activeMediaGeneration) return
                val current = state
                val prepared = current.preparedSource ?: return
                if (
                    prepared.videoRef != mediaGeneration.videoRef ||
                    current.phase == VideoPlaybackPhase.ResolvingSource ||
                    current.phase == VideoPlaybackPhase.Ended ||
                    current.phase == VideoPlaybackPhase.Error
                ) return
                if (isEnded) {
                    engineReportedPlaying = false
                    stopPositionProjection()
                    state = current.copy(
                        positionMs = positionMs,
                        userPlayIntent = false,
                        phase = VideoPlaybackPhase.Ended,
                    )
                    return
                }
                state = current.copy(
                    positionMs = positionMs,
                    phase = when {
                        isBuffering -> VideoPlaybackPhase.Buffering
                        isPlaying && !lifecycleSuspended -> VideoPlaybackPhase.Playing
                        current.userPlayIntent -> VideoPlaybackPhase.Ready
                        else -> VideoPlaybackPhase.Paused
                    },
                )
                engineReportedPlaying = isPlaying && !isBuffering && !lifecycleSuspended
                syncPositionProjection()
            }

            override fun onPlayerError(
                mediaGeneration: VideoPlaybackMediaGeneration,
                message: String?,
                positionMs: Long,
            ) {
                if (mediaGeneration != activeMediaGeneration) return
                val prepared = state.preparedSource ?: return
                if (prepared.videoRef != mediaGeneration.videoRef) return
                if (!ensureCurrentLitePreparedAuthority()) return
                engineReportedPlaying = false
                stopPositionProjection()
                state = state.copy(
                    positionMs = positionMs,
                    userPlayIntent = false,
                    phase = VideoPlaybackPhase.Error,
                    failure = when (prepared) {
                        is VideoPlaybackPreparedSource.Remote -> VideoPlaybackFailure.PlayerFailure(message)
                        is VideoPlaybackPreparedSource.Downloaded -> VideoPlaybackFailure.Downloaded(
                            DownloadedVideoPlaybackFailure.PlayerFailure(message),
                        )
                    },
                )
            }
        })
    }

    fun open(
        video: Video,
        renditions: List<VideoRendition>,
        autoPlay: Boolean = false,
        relationSongRef: RemoteCatalogRef? = null,
    ) = openRemote(video, renditions, autoPlay, relationSongRef)

    fun openRemote(
        video: Video,
        renditions: List<VideoRendition>,
        autoPlay: Boolean = false,
        relationSongRef: RemoteCatalogRef? = null,
    ) {
        require(renditions.all { it.videoRef == video.remoteRef }) { "All Video renditions must belong to the opened Video." }
        require(relationSongRef == null || relationSongRef.entityKind == com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Song)
        activeRelationSongRef = relationSongRef
        val available = renditions.filter { !it.providerHash.isNullOrBlank() }
        val selected = selectInitialRendition(available)
        val current = state
        if (
            current.video?.remoteRef == video.remoteRef &&
            current.selectedRendition == selected &&
            current.preparedSource is VideoPlaybackPreparedSource.Remote
        ) {
            state = current.copy(video = video, availableRenditions = available, presentation = VideoPresentation.Single)
            if (autoPlay) play()
            return
        }

        if (current.video?.remoteRef != video.remoteRef || activeRecentAdmissionSession == null) {
            activeRecentAdmissionSession = VideoRecentAdmissionSession()
        }

        requestGeneration.incrementAndGet()
        engineReportedPlaying = false
        stopPositionProjection()
        activeMediaGeneration = null
        activeHistoryVideo = null
        engine.pause()
        state = VideoPlaybackSessionState(
            video = video,
            availableRenditions = available,
            selectedRendition = selected,
            positionMs = if (current.video?.remoteRef == video.remoteRef) engine.currentPositionMs else 0L,
            userPlayIntent = autoPlay,
            presentation = VideoPresentation.Single,
            phase = if (selected == null) VideoPlaybackPhase.Error else VideoPlaybackPhase.ResolvingSource,
            failure = if (selected == null) VideoPlaybackFailure.NoSupportedRendition else null,
        )
        if (selected != null) resolveAndPrepare(selected, state.positionMs)
    }

    fun openDownloaded(
        request: DownloadedVideoPlaybackRequest,
        autoPlay: Boolean = false,
    ) {
        val current = state
        val sameOperation = current.downloadedOperationId == request.operationId
        if (
            sameOperation &&
            (current.preparedSource is VideoPlaybackPreparedSource.Downloaded || current.phase == VideoPlaybackPhase.ResolvingSource)
        ) {
            state = current.copy(
                presentation = VideoPresentation.Single,
                userPlayIntent = current.userPlayIntent || autoPlay,
            )
            if (autoPlay && current.preparedSource != null) play()
            return
        }

        activeRelationSongRef = null
        activeHistoryVideo = null
        activeRecentAdmissionSession = null
        requestGeneration.incrementAndGet()
        engineReportedPlaying = false
        stopPositionProjection()
        activeMediaGeneration = null
        engine.pause()
        state = VideoPlaybackSessionState(
            downloadedOperationId = request.operationId,
            positionMs = if (sameOperation) engine.currentPositionMs else 0L,
            userPlayIntent = autoPlay,
            presentation = VideoPresentation.Single,
            phase = VideoPlaybackPhase.ResolvingSource,
        )
        resolveDownloadedAndPrepare(request, state.positionMs)
    }

    fun selectRendition(rendition: VideoRendition) {
        val video = state.video ?: return
        if (rendition.videoRef != video.remoteRef || rendition !in state.availableRenditions) return
        if (!isCurrentlyAcceptedPlayableRendition(rendition)) return
        if (rendition == state.selectedRendition) return
        val position = engine.currentPositionMs
        val intent = state.userPlayIntent
        requestGeneration.incrementAndGet()
        engineReportedPlaying = false
        stopPositionProjection()
        activeMediaGeneration = null
        activeHistoryVideo = null
        engine.pause()
        state = state.copy(
            selectedRendition = rendition,
            preparedSource = null,
            positionMs = position,
            phase = VideoPlaybackPhase.ResolvingSource,
            failure = null,
            userPlayIntent = intent,
        )
        resolveAndPrepare(rendition, position)
    }

    fun play() {
        if (!state.hasPlaybackIdentity()) return
        if (state.video != null && (state.phase == VideoPlaybackPhase.Ended || state.failure != null)) return
        if (lifecycleSuspended) {
            state = state.copy(userPlayIntent = true)
            return
        }
        if (state.preparedSource == null) {
            state = state.copy(userPlayIntent = true)
            return
        }
        if (!ensureCurrentLitePreparedAuthority()) return
        if (state.userPlayIntent && state.phase == VideoPlaybackPhase.Playing) return
        pauseCanonicalAudio()
        engine.play()
        state = state.copy(userPlayIntent = true, phase = VideoPlaybackPhase.Playing, failure = null)
        syncPositionProjection()
    }

    fun pause() {
        if (!state.hasPlaybackIdentity()) return
        engineReportedPlaying = false
        stopPositionProjection()
        engine.pause()
        state = state.copy(
            positionMs = engine.currentPositionMs,
            userPlayIntent = false,
            phase = if (state.preparedSource != null) VideoPlaybackPhase.Paused else state.phase,
        )
    }

    fun suspendForLifecycle() {
        if (!state.hasPlaybackIdentity() || lifecycleSuspended || !state.userPlayIntent ||
            state.failure != null || state.phase == VideoPlaybackPhase.Ended
        ) return
        lifecycleSuspended = true
        engineReportedPlaying = false
        stopPositionProjection()
        state = state.copy(
            positionMs = if (state.preparedSource != null) engine.currentPositionMs else state.positionMs,
            phase = if (state.preparedSource != null) VideoPlaybackPhase.Ready else state.phase,
        )
        if (state.preparedSource != null) engine.pause()
    }

    fun resumeFromLifecycle() {
        if (!lifecycleSuspended) return
        lifecycleSuspended = false
        if (!state.hasPlaybackIdentity() || !state.userPlayIntent || state.failure != null ||
            state.phase == VideoPlaybackPhase.Ended || state.preparedSource == null
        ) return
        if (!ensureCurrentLitePreparedAuthority()) return
        pauseCanonicalAudio()
        engine.play()
        state = state.copy(phase = VideoPlaybackPhase.Playing)
        syncPositionProjection()
    }

    fun seekTo(positionMs: Long) {
        if (state.preparedSource == null) return
        if (!ensureCurrentLitePreparedAuthority()) return
        val target = positionMs.coerceAtLeast(0L)
        engine.seekTo(target)
        state = state.copy(positionMs = target)
    }

    fun attachVideoSurface(surfaceView: SurfaceView) {
        engine.attachVideoSurface(surfaceView)
    }

    fun detachVideoSurface(surfaceView: SurfaceView) {
        engine.detachVideoSurface(surfaceView)
    }

    fun enterFullscreen() {
        if (!state.hasPlaybackIdentity()) return
        state = state.copy(positionMs = engine.currentPositionMs, presentation = VideoPresentation.Fullscreen)
    }

    fun enterSingle() {
        if (!state.hasPlaybackIdentity()) return
        state = state.copy(positionMs = engine.currentPositionMs, presentation = VideoPresentation.Single)
    }

    /** Ends the feature-local Video session only; canonical audio is never resumed implicitly. */
    fun leaveVideoRouteFamily() {
        requestGeneration.incrementAndGet()
        lifecycleSuspended = false
        engineReportedPlaying = false
        stopPositionProjection()
        activeMediaGeneration = null
        activeRelationSongRef = null
        activeHistoryVideo = null
        activeRecentAdmissionSession = null
        engine.pause()
        engine.clear()
        state = VideoPlaybackSessionState()
    }

    internal fun retireInvalidLitePreparedSource() {
        val prepared = state.preparedSource as? VideoPlaybackPreparedSource.Remote ?: return
        if (prepared.resolvedSource.remoteTransportPolicy !=
            VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials
        ) return
        requestGeneration.incrementAndGet()
        lifecycleSuspended = false
        engineReportedPlaying = false
        stopPositionProjection()
        activeMediaGeneration = null
        activeHistoryVideo = null
        activeRecentAdmissionSession = null
        engine.pause()
        engine.clear()
        state = state.copy(
            preparedSource = null,
            userPlayIntent = false,
            phase = VideoPlaybackPhase.Error,
            failure = VideoPlaybackFailure.TransportPolicyRejected,
        )
    }

    private fun resolveDownloadedAndPrepare(
        request: DownloadedVideoPlaybackRequest,
        positionMs: Long,
    ) {
        val generation = requestGeneration.incrementAndGet()
        scope.launch {
            val result = try {
                val resolver = downloadedResolver ?: return@launch applyDownloadedFailure(
                    request,
                    generation,
                    DownloadedVideoPlaybackFailure.CompletedRecordFailure(
                        "Downloaded Video playback runtime is not configured for this route owner.",
                    ),
                )
                resolver.resolve(request)
            } catch (failure: Throwable) {
                if (failure is Error) throw failure
                DownloadedVideoPlaybackResolution.Failure(
                    DownloadedVideoPlaybackFailure.CompletedRecordFailure(
                        failure.message?.takeIf(String::isNotBlank) ?: failure.javaClass.simpleName,
                    ),
                )
            }
            if (requestGeneration.get() != generation || state.downloadedOperationId != request.operationId) return@launch
            when (result) {
                is DownloadedVideoPlaybackResolution.Failure -> applyDownloadedFailure(request, generation, result.reason)
                is DownloadedVideoPlaybackResolution.Ready -> {
                    val source = result.source
                    if (source.operationId != request.operationId) {
                        applyDownloadedFailure(
                            request,
                            generation,
                            DownloadedVideoPlaybackFailure.CompletedRecordFailure(
                                "Downloaded playback resolution returned a different operation identity.",
                            ),
                        )
                        return@launch
                    }
                    val shouldPlay = state.userPlayIntent
                    val mediaGeneration = VideoPlaybackMediaGeneration(
                        sequence = playbackGenerationSequence.incrementAndGet(),
                        videoRef = source.videoRef,
                    )
                    activeMediaGeneration = mediaGeneration
                    activeHistoryVideo = null
                    activeRecentAdmissionSession = null
                    state = state.copy(
                        downloadedVideo = source.presentation,
                        preparedSource = source,
                        positionMs = positionMs,
                        phase = VideoPlaybackPhase.Ready,
                        failure = null,
                    )
                    try {
                        engine.prepare(source, positionMs, mediaGeneration)
                    } catch (failure: Throwable) {
                        if (failure is Error) throw failure
                        if (activeMediaGeneration != mediaGeneration || state.downloadedOperationId != request.operationId) return@launch
                        activeMediaGeneration = null
                        state = state.copy(
                            userPlayIntent = false,
                            phase = VideoPlaybackPhase.Error,
                            failure = VideoPlaybackFailure.Downloaded(
                                DownloadedVideoPlaybackFailure.PlayerFailure(failure.message),
                            ),
                        )
                        return@launch
                    }
                    if (shouldPlay) {
                        pauseCanonicalAudio()
                        engine.play()
                        state = state.copy(userPlayIntent = true, phase = VideoPlaybackPhase.Playing)
                    }
                }
            }
        }
    }

    private fun applyDownloadedFailure(
        request: DownloadedVideoPlaybackRequest,
        generation: Long,
        failure: DownloadedVideoPlaybackFailure,
    ) {
        if (requestGeneration.get() != generation || state.downloadedOperationId != request.operationId) return
        activeMediaGeneration = null
        state = state.copy(
            userPlayIntent = false,
            phase = VideoPlaybackPhase.Error,
            failure = VideoPlaybackFailure.Downloaded(failure),
        )
    }

    private fun resolveAndPrepare(rendition: VideoRendition, positionMs: Long) {
        val generation = requestGeneration.incrementAndGet()
        scope.launch {
            val resolved = try {
                sourceRepository.resolve(rendition)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
            }
            when (val result = resolved) {
                is VideoSourceResolutionResult.Failure -> {
                    if (requestGeneration.get() != generation || state.selectedRendition != rendition) return@launch
                    state = state.copy(
                        userPlayIntent = false,
                        phase = VideoPlaybackPhase.Error,
                        failure = VideoPlaybackFailure.SourceResolution(result.reason),
                    )
                }
                is VideoSourceResolutionResult.Success -> {
                    if (requestGeneration.get() != generation || state.selectedRendition != rendition) return@launch
                    if (sourceRepository is LiteForegroundVideoSourceRepository &&
                        (result.source.remoteTransportPolicy !=
                            VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials ||
                            !sourceRepository.revalidateCurrentAuthority())
                    ) {
                        state = state.copy(
                            userPlayIntent = false,
                            phase = VideoPlaybackPhase.Error,
                            failure = VideoPlaybackFailure.TransportPolicyRejected,
                        )
                        return@launch
                    }
                    if (VideoTransportPolicy.approvedUrls(result.source).isEmpty()) {
                        state = state.copy(
                            userPlayIntent = false,
                            phase = VideoPlaybackPhase.Error,
                            failure = VideoPlaybackFailure.TransportPolicyRejected,
                        )
                        return@launch
                    }
                    val mediaGeneration = VideoPlaybackMediaGeneration(
                        sequence = playbackGenerationSequence.incrementAndGet(),
                        videoRef = rendition.videoRef,
                    )
                    activeMediaGeneration = mediaGeneration
                    activeHistoryVideo = state.video?.toPlaybackHistoryVideoOrNull(activeRelationSongRef)
                    val preparedSource = VideoPlaybackPreparedSource.Remote(result.source)
                    val authoritativeRendition =
                        if (sourceRepository is LiteForegroundVideoSourceRepository) {
                            result.source.rendition
                        } else {
                            rendition
                        }
                    state = state.copy(
                        selectedRendition = authoritativeRendition,
                        availableRenditions = if (sourceRepository is LiteForegroundVideoSourceRepository) {
                            listOf(authoritativeRendition)
                        } else {
                            state.availableRenditions
                        },
                        preparedSource = preparedSource,
                        positionMs = positionMs,
                        phase = VideoPlaybackPhase.Ready,
                        failure = null,
                    )
                    try {
                        engine.prepare(preparedSource, positionMs, mediaGeneration)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (requestGeneration.get() != generation ||
                            state.selectedRendition != rendition
                        ) return@launch
                        activeMediaGeneration = null
                        state = state.copy(
                            userPlayIntent = false,
                            phase = VideoPlaybackPhase.Error,
                            failure = VideoPlaybackFailure.PlayerFailure(failure.message),
                        )
                        return@launch
                    }
                    if (state.userPlayIntent && !lifecycleSuspended && state.failure == null &&
                        state.phase != VideoPlaybackPhase.Ended
                    ) {
                        pauseCanonicalAudio()
                        engine.play()
                        state = state.copy(userPlayIntent = true, phase = VideoPlaybackPhase.Playing)
                    }
                }
            }
        }
    }

    private fun syncPositionProjection() {
        val mediaGeneration = activeMediaGeneration
        val prepared = state.preparedSource
        val shouldProject =
            engineReportedPlaying &&
                !lifecycleSuspended &&
                state.phase == VideoPlaybackPhase.Playing &&
                state.userPlayIntent &&
                mediaGeneration != null &&
                prepared?.videoRef == mediaGeneration.videoRef
        if (!shouldProject) {
            stopPositionProjection()
            return
        }
        if (positionProjectionJob?.isActive == true && positionProjectionGeneration == mediaGeneration) return

        stopPositionProjection()
        positionProjectionGeneration = mediaGeneration
        positionProjectionJob = projectionScope.launch {
            while (isActive) {
                delay(VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS)
                if (
                    positionProjectionGeneration != mediaGeneration ||
                    activeMediaGeneration != mediaGeneration ||
                    !engineReportedPlaying ||
                    lifecycleSuspended ||
                    state.phase != VideoPlaybackPhase.Playing ||
                    !state.userPlayIntent ||
                    state.preparedSource?.videoRef != mediaGeneration.videoRef
                ) {
                    break
                }
                if (!ensureCurrentLitePreparedAuthority()) break
                state = state.copy(positionMs = engine.currentPositionMs)
            }
        }
    }

    private fun ensureCurrentLitePreparedAuthority(): Boolean {
        val repository = sourceRepository as? LiteForegroundVideoSourceRepository ?: return true
        val prepared = state.preparedSource as? VideoPlaybackPreparedSource.Remote ?: return true
        if (prepared.resolvedSource.remoteTransportPolicy !=
            VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials
        ) return true
        val current = runCatching(repository::revalidateCurrentAuthority).getOrDefault(false)
        if (current) return true
        if (state.preparedSource == prepared) retireInvalidLitePreparedSource()
        return false
    }

    private fun stopPositionProjection() {
        positionProjectionJob?.cancel()
        positionProjectionJob = null
        positionProjectionGeneration = null
    }

    private fun selectInitialRendition(renditions: List<VideoRendition>): VideoRendition? {
        val accepted = renditions.filter(::isCurrentlyAcceptedPlayableRendition)
        return accepted.maxWithOrNull(
            compareBy<VideoRendition> { it.height ?: -1 }
                .thenBy { it.width ?: -1 }
                .thenBy { it.bitrate ?: -1L },
        )
    }

    private fun isCurrentlyAcceptedPlayableRendition(rendition: VideoRendition): Boolean =
        rendition.codecFamily == "AVC_H264" && !rendition.providerHash.isNullOrBlank()

    override fun onCleared() {
        leaveVideoRouteFamily()
        engine.release()
        super.onCleared()
    }

    companion object {
        fun productionFactory(
            context: Context,
            pauseCanonicalAudio: () -> Unit,
            sourceRepository: VideoSourceRepository = defaultVideoSourceRepository(),
        ): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(VideoPlaybackSessionOwner::class.java))
                    val liteRepository = sourceRepository as? LiteForegroundVideoSourceRepository
                    return VideoPlaybackSessionOwner(
                        engine = Media3VideoPlaybackEngine(
                            context = appContext,
                            liteZeroRedirectDataSourceFactory = LiteZeroRedirectHttpDataSourceFactory(
                                currentAuthority = { liteRepository?.isCurrentAuthority() ?: true },
                            ),
                        ),
                        sourceRepository = sourceRepository,
                        pauseCanonicalAudio = pauseCanonicalAudio,
                        historyRepository = ProductionPlaybackHistoryRepositoryProvider.get(appContext),
                    ) as T
                }
            }
        }

        fun downloadedProductionFactory(
            context: Context,
            pauseCanonicalAudio: () -> Unit,
        ): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(VideoPlaybackSessionOwner::class.java))
                    val downloadedRuntime = DownloadedVideoPlaybackRuntime(
                        repository = AtomicFileVideoDownloadRepository(appContext),
                        assetInspector = MediaStoreVideoDownloadAssetInspector(appContext),
                    )
                    return VideoPlaybackSessionOwner(
                        engine = Media3VideoPlaybackEngine(appContext),
                        sourceRepository = VideoSourceRepository {
                            error("Downloaded Video route must never invoke provider source resolution.")
                        },
                        pauseCanonicalAudio = pauseCanonicalAudio,
                        downloadedResolver = downloadedRuntime,
                    ) as T
                }
            }
        }
    }
}

private fun VideoPlaybackSessionState.hasPlaybackIdentity(): Boolean =
    video != null || downloadedOperationId != null

private fun Video.toPlaybackHistoryVideoOrNull(relationSongRef: RemoteCatalogRef?): PlaybackHistoryVideo? {
    val relation = relationSongRef ?: return null
    if (relation.provider != remoteRef.provider) return null
    val artistName = artistDisplayNames.filter(String::isNotBlank).joinToString(" / ")
        .ifBlank { artistRefs.map { it.name }.filter(String::isNotBlank).joinToString(" / ") }
        .takeIf(String::isNotBlank)
        ?: return null
    return PlaybackHistoryVideo(
        key = remoteRef.canonicalId(),
        relationSongKey = relation.canonicalId(),
        title = title,
        artistDisplayName = artistName,
        durationMs = durationMs,
        artworkUrl = null,
        lastPlayedSequence = 0L,
    )
}
