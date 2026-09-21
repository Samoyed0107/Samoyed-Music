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
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryRepository
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryVideo
import com.wenking.samoyedmusic.feature.recent.ProductionPlaybackHistoryRepositoryProvider
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

enum class VideoPresentation { Single, Fullscreen }
enum class VideoPlaybackPhase { Idle, ResolvingSource, Ready, Playing, Paused, Error }

sealed interface VideoPlaybackFailure {
    data class SourceResolution(val reason: VideoSourceResolutionFailure) : VideoPlaybackFailure
    data class PlayerFailure(val message: String?) : VideoPlaybackFailure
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
    val availableRenditions: List<VideoRendition> = emptyList(),
    val selectedRendition: VideoRendition? = null,
    val preparedSource: ResolvedVideoSource? = null,
    val positionMs: Long = 0L,
    val userPlayIntent: Boolean = false,
    val presentation: VideoPresentation = VideoPresentation.Single,
    val phase: VideoPlaybackPhase = VideoPlaybackPhase.Idle,
    val failure: VideoPlaybackFailure? = null,
)

interface VideoPlaybackEngineListener {
    fun onPlaybackChanged(mediaGeneration: VideoPlaybackMediaGeneration, isPlaying: Boolean, positionMs: Long) = Unit
    fun onPlayerError(mediaGeneration: VideoPlaybackMediaGeneration, message: String?, positionMs: Long) = Unit
}

interface VideoPlaybackEngine {
    val currentPositionMs: Long
    fun prepare(source: ResolvedVideoSource, startPositionMs: Long, mediaGeneration: VideoPlaybackMediaGeneration)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun clear() = Unit
    fun attachVideoSurface(surfaceView: SurfaceView) = Unit
    fun detachVideoSurface(surfaceView: SurfaceView) = Unit
    fun release()
    fun setListener(listener: VideoPlaybackEngineListener) = Unit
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
internal class Media3VideoPlaybackEngine(context: Context) : VideoPlaybackEngine {
    private val player = ExoPlayer.Builder(context.applicationContext).build()
    private val httpDataSourceFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(false)
    private val surfaceGate = VideoSurfaceAttachmentGate<SurfaceView>()
    private var listener: VideoPlaybackEngineListener? = null
    private var released = false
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
            listener?.onPlaybackChanged(
                mediaGeneration,
                player.isPlaying,
                eventTime.eventPlaybackPositionMs.coerceAtLeast(0L),
            )
        }

        override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
            val mediaGeneration = eventTime.mediaGenerationOrNull() ?: return
            listener?.onPlayerError(
                mediaGeneration,
                error.message,
                eventTime.eventPlaybackPositionMs.coerceAtLeast(0L),
            )
        }
    }

    init {
        player.addAnalyticsListener(analyticsListener)
    }

    override val currentPositionMs: Long
        get() = player.currentPosition.coerceAtLeast(0L)

    override fun prepare(
        source: ResolvedVideoSource,
        startPositionMs: Long,
        mediaGeneration: VideoPlaybackMediaGeneration,
    ) {
        check(!released) { "Released Video playback engine cannot prepare media." }
        require(mediaGeneration.videoRef == source.videoRef) {
            "Playback media generation must belong to the prepared Video."
        }
        val approvedUrls = VideoTransportPolicy.approvedUrls(source)
        require(approvedUrls.isNotEmpty()) { "Video transport source was not admitted by policy." }
        val mediaItem = MediaItem.Builder()
            .setMediaId(source.videoRef.canonicalId())
            .setUri(approvedUrls.first())
            .setTag(mediaGeneration)
            .build()
        val mediaSource = ProgressiveMediaSource.Factory(
            videoFailoverDataSourceFactory(source, httpDataSourceFactory),
        ).createMediaSource(mediaItem)
        player.setMediaSource(mediaSource, startPositionMs.coerceAtLeast(0L))
        player.prepare()
    }

    override fun play() = player.play()
    override fun pause() = player.pause()
    override fun seekTo(positionMs: Long) = player.seekTo(positionMs.coerceAtLeast(0L))
    override fun clear() {
        if (!released) player.clearMediaItems()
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
    private val historyRepository: PlaybackHistoryRepository? = null,
) : ViewModel() {
    private val requestGeneration = AtomicLong(0L)
    private val playbackGenerationSequence = AtomicLong(0L)
    private val scope: CoroutineScope get() = requestScope ?: viewModelScope
    private var activeMediaGeneration: VideoPlaybackMediaGeneration? = null
    private var activeRelationSongRef: RemoteCatalogRef? = null
    private var activeHistoryVideo: PlaybackHistoryVideo? = null
    private var activeRecentAdmissionSession: VideoRecentAdmissionSession? = null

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
                if (
                    current.video?.remoteRef != mediaGeneration.videoRef ||
                    current.preparedSource == null ||
                    current.phase == VideoPlaybackPhase.ResolvingSource
                ) return
                val recentAdmissionSession = activeRecentAdmissionSession
                if (isPlaying && recentAdmissionSession != null && !recentAdmissionSession.admitted) {
                    recentAdmissionSession.admitted = true
                    activeHistoryVideo?.let { historyRepository?.recordVideo(it) }
                }
                state = current.copy(
                    positionMs = positionMs,
                    phase = when {
                        isPlaying -> VideoPlaybackPhase.Playing
                        current.userPlayIntent -> VideoPlaybackPhase.Ready
                        else -> VideoPlaybackPhase.Paused
                    },
                )
            }

            override fun onPlayerError(
                mediaGeneration: VideoPlaybackMediaGeneration,
                message: String?,
                positionMs: Long,
            ) {
                if (mediaGeneration != activeMediaGeneration) return
                if (state.video?.remoteRef != mediaGeneration.videoRef || state.preparedSource == null) return
                state = state.copy(
                    positionMs = positionMs,
                    userPlayIntent = false,
                    phase = VideoPlaybackPhase.Error,
                    failure = VideoPlaybackFailure.PlayerFailure(message),
                )
            }
        })
    }

    fun open(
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
        if (current.video?.remoteRef == video.remoteRef && current.selectedRendition == selected && current.preparedSource != null) {
            state = current.copy(video = video, availableRenditions = available, presentation = VideoPresentation.Single)
            if (autoPlay) play()
            return
        }

        if (current.video?.remoteRef != video.remoteRef || activeRecentAdmissionSession == null) {
            activeRecentAdmissionSession = VideoRecentAdmissionSession()
        }

        requestGeneration.incrementAndGet()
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

    fun selectRendition(rendition: VideoRendition) {
        val video = state.video ?: return
        if (rendition.videoRef != video.remoteRef || rendition !in state.availableRenditions) return
        if (!isCurrentlyAcceptedPlayableRendition(rendition)) return
        if (rendition == state.selectedRendition) return
        val position = engine.currentPositionMs
        val intent = state.userPlayIntent
        requestGeneration.incrementAndGet()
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
        if (state.video == null) return
        if (state.preparedSource == null) {
            state = state.copy(userPlayIntent = true)
            return
        }
        if (state.userPlayIntent && state.phase == VideoPlaybackPhase.Playing) return
        pauseCanonicalAudio()
        engine.play()
        state = state.copy(userPlayIntent = true, phase = VideoPlaybackPhase.Playing, failure = null)
    }

    fun pause() {
        if (state.video == null) return
        engine.pause()
        state = state.copy(
            positionMs = engine.currentPositionMs,
            userPlayIntent = false,
            phase = if (state.preparedSource != null) VideoPlaybackPhase.Paused else state.phase,
        )
    }

    fun seekTo(positionMs: Long) {
        if (state.preparedSource == null) return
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
        if (state.video == null) return
        state = state.copy(positionMs = engine.currentPositionMs, presentation = VideoPresentation.Fullscreen)
    }

    fun enterSingle() {
        if (state.video == null) return
        state = state.copy(positionMs = engine.currentPositionMs, presentation = VideoPresentation.Single)
    }

    /** Ends the feature-local Video session only; canonical audio is never resumed implicitly. */
    fun leaveVideoRouteFamily() {
        requestGeneration.incrementAndGet()
        activeMediaGeneration = null
        activeRelationSongRef = null
        activeHistoryVideo = null
        activeRecentAdmissionSession = null
        engine.pause()
        engine.clear()
        state = VideoPlaybackSessionState()
    }

    private fun resolveAndPrepare(rendition: VideoRendition, positionMs: Long) {
        val generation = requestGeneration.incrementAndGet()
        scope.launch {
            when (val result = sourceRepository.resolve(rendition)) {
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
                    if (VideoTransportPolicy.approvedUrls(result.source).isEmpty()) {
                        state = state.copy(
                            userPlayIntent = false,
                            phase = VideoPlaybackPhase.Error,
                            failure = VideoPlaybackFailure.TransportPolicyRejected,
                        )
                        return@launch
                    }
                    val shouldPlay = state.userPlayIntent
                    val mediaGeneration = VideoPlaybackMediaGeneration(
                        sequence = playbackGenerationSequence.incrementAndGet(),
                        videoRef = rendition.videoRef,
                    )
                    activeMediaGeneration = mediaGeneration
                    activeHistoryVideo = state.video?.toPlaybackHistoryVideoOrNull(activeRelationSongRef)
                    state = state.copy(
                        preparedSource = result.source,
                        positionMs = positionMs,
                        phase = VideoPlaybackPhase.Ready,
                        failure = null,
                    )
                    engine.prepare(result.source, positionMs, mediaGeneration)
                    if (shouldPlay) {
                        pauseCanonicalAudio()
                        engine.play()
                        state = state.copy(userPlayIntent = true, phase = VideoPlaybackPhase.Playing)
                    }
                }
            }
        }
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
        ): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(VideoPlaybackSessionOwner::class.java))
                    return VideoPlaybackSessionOwner(
                        engine = Media3VideoPlaybackEngine(appContext),
                        sourceRepository = defaultVideoSourceRepository(),
                        pauseCanonicalAudio = pauseCanonicalAudio,
                        historyRepository = ProductionPlaybackHistoryRepositoryProvider.get(appContext),
                    ) as T
                }
            }
        }
    }
}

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
