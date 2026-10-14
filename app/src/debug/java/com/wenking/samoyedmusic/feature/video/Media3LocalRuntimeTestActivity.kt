package com.wenking.samoyedmusic.feature.video

import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

internal const val MEDIA3_LOCAL_RUNTIME_LOG_TAG = "VIDEO1_R1_MEDIA3"

internal object Media3LocalRuntimeProbeRegistry {
    val engineCreateCount = AtomicInteger()
    val prepareCount = AtomicInteger()
    val playCount = AtomicInteger()
    val pauseCount = AtomicInteger()
    val clearCount = AtomicInteger()
    val attachCount = AtomicInteger()
    val detachCount = AtomicInteger()
    val releaseCount = AtomicInteger()
    val playerErrorCount = AtomicInteger()
    val firstFrameGenerations = CopyOnWriteArrayList<VideoPlaybackMediaGeneration>()
    val preparedGenerations = CopyOnWriteArrayList<VideoPlaybackMediaGeneration>()
    @Volatile private var engine: ProbedMedia3VideoPlaybackEngine? = null

    fun reset() {
        engineCreateCount.set(0)
        prepareCount.set(0)
        playCount.set(0)
        pauseCount.set(0)
        clearCount.set(0)
        attachCount.set(0)
        detachCount.set(0)
        releaseCount.set(0)
        playerErrorCount.set(0)
        firstFrameGenerations.clear()
        preparedGenerations.clear()
        engine = null
    }

    fun bind(engine: ProbedMedia3VideoPlaybackEngine) {
        this.engine = engine
        engineCreateCount.incrementAndGet()
    }

    fun emitOldestPreparedGenerationAsStaleCallback(positionMs: Long) {
        val stale = preparedGenerations.firstOrNull() ?: error("No prepared generation recorded.")
        engine?.emitStalePlaybackChanged(stale, positionMs)
            ?: error("No active probed engine.")
    }
}

internal class ProbedMedia3VideoPlaybackEngine(
    context: android.content.Context,
) : VideoPlaybackEngine {
    private val delegate = Media3VideoPlaybackEngine(context)
    private var listener: VideoPlaybackEngineListener? = null

    init {
        Media3LocalRuntimeProbeRegistry.bind(this)
        Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "ENGINE_CREATED")
    }

    override val currentPositionMs: Long get() = delegate.currentPositionMs

    override fun prepare(
        source: VideoPlaybackPreparedSource,
        startPositionMs: Long,
        mediaGeneration: VideoPlaybackMediaGeneration,
    ) {
        Media3LocalRuntimeProbeRegistry.prepareCount.incrementAndGet()
        Media3LocalRuntimeProbeRegistry.preparedGenerations += mediaGeneration
        Log.i(
            MEDIA3_LOCAL_RUNTIME_LOG_TAG,
            "PREPARE generation=${mediaGeneration.sequence} source=${source.videoRef.nativeId}",
        )
        delegate.prepare(source, startPositionMs, mediaGeneration)
    }

    override fun play() {
        Media3LocalRuntimeProbeRegistry.playCount.incrementAndGet()
        Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "PLAY")
        delegate.play()
    }

    override fun pause() {
        Media3LocalRuntimeProbeRegistry.pauseCount.incrementAndGet()
        Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "PAUSE position=$currentPositionMs")
        delegate.pause()
    }

    override fun seekTo(positionMs: Long) = delegate.seekTo(positionMs)

    override fun clear() {
        Media3LocalRuntimeProbeRegistry.clearCount.incrementAndGet()
        Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "CLEAR")
        delegate.clear()
    }

    override fun attachVideoSurface(surfaceView: SurfaceView) {
        Media3LocalRuntimeProbeRegistry.attachCount.incrementAndGet()
        Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "SURFACE_ATTACH")
        delegate.attachVideoSurface(surfaceView)
    }

    override fun detachVideoSurface(surfaceView: SurfaceView) {
        Media3LocalRuntimeProbeRegistry.detachCount.incrementAndGet()
        Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "SURFACE_DETACH")
        delegate.detachVideoSurface(surfaceView)
    }

    override fun release() {
        Media3LocalRuntimeProbeRegistry.releaseCount.incrementAndGet()
        Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "ENGINE_RELEASE")
        delegate.release()
    }

    override fun setListener(listener: VideoPlaybackEngineListener) {
        this.listener = listener
        delegate.setListener(object : VideoPlaybackEngineListener {
            override fun onPlaybackChanged(
                mediaGeneration: VideoPlaybackMediaGeneration,
                isPlaying: Boolean,
                positionMs: Long,
            ) {
                listener.onPlaybackChanged(mediaGeneration, isPlaying, positionMs)
            }

            override fun onPlaybackStateChanged(
                mediaGeneration: VideoPlaybackMediaGeneration,
                isPlaying: Boolean,
                isBuffering: Boolean,
                positionMs: Long,
                isEnded: Boolean,
            ) {
                if (isEnded) {
                    Log.i(
                        MEDIA3_LOCAL_RUNTIME_LOG_TAG,
                        "EOS generation=${mediaGeneration.sequence} position=$positionMs",
                    )
                }
                listener.onPlaybackStateChanged(
                    mediaGeneration,
                    isPlaying,
                    isBuffering,
                    positionMs,
                    isEnded,
                )
            }

            override fun onPlayerError(
                mediaGeneration: VideoPlaybackMediaGeneration,
                message: String?,
                positionMs: Long,
            ) {
                Media3LocalRuntimeProbeRegistry.playerErrorCount.incrementAndGet()
                Log.i(
                    MEDIA3_LOCAL_RUNTIME_LOG_TAG,
                    "PLAYER_ERROR generation=${mediaGeneration.sequence} message=${message.orEmpty()}",
                )
                listener.onPlayerError(mediaGeneration, message, positionMs)
            }

            override fun onRenderedFirstFrame(mediaGeneration: VideoPlaybackMediaGeneration) {
                Media3LocalRuntimeProbeRegistry.firstFrameGenerations += mediaGeneration
                Log.i(
                    MEDIA3_LOCAL_RUNTIME_LOG_TAG,
                    "FIRST_FRAME generation=${mediaGeneration.sequence}",
                )
                listener.onRenderedFirstFrame(mediaGeneration)
            }
        })
    }

    fun emitStalePlaybackChanged(
        mediaGeneration: VideoPlaybackMediaGeneration,
        positionMs: Long,
    ) {
        Log.i(
            MEDIA3_LOCAL_RUNTIME_LOG_TAG,
            "STALE_CALLBACK_INJECT generation=${mediaGeneration.sequence}",
        )
        listener?.onPlaybackChanged(mediaGeneration, isPlaying = true, positionMs = positionMs)
    }
}

class Media3LocalRuntimeTestActivity : ComponentActivity() {
    lateinit var owner: VideoPlaybackSessionOwner
        private set
    private lateinit var surfaceView: SurfaceView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Debug-only runtime probe may execute while the owned device is securely locked.
        // These flags show this probe over keyguard and turn the display on; they do not unlock it.
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val root = FrameLayout(this)
        surfaceView = SurfaceView(this)
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)

        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val engine = ProbedMedia3VideoPlaybackEngine(applicationContext)
                return VideoPlaybackSessionOwner(
                    engine = engine,
                    sourceRepository = VideoSourceRepository {
                        error("Local Media3 runtime probe must never resolve a Provider source.")
                    },
                    pauseCanonicalAudio = {},
                    downloadedResolver = DownloadedVideoPlaybackResolver { request ->
                        DownloadedVideoPlaybackResolution.Ready(localFixtureSource(request.operationId))
                    },
                ) as T
            }
        }
        owner = ViewModelProvider(this, factory)[VideoPlaybackSessionOwner::class.java]
        owner.attachVideoSurface(surfaceView)
        Log.i(
            MEDIA3_LOCAL_RUNTIME_LOG_TAG,
            "ACTIVITY_CREATE presentation=${owner.state.presentation}",
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (owner.state.presentation == VideoPresentation.Fullscreen) {
                    owner.enterSingle()
                    Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "BACK_FULLSCREEN_TO_SINGLE")
                    return
                }
                owner.leaveVideoRouteFamily()
                Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "BACK_LEAVE_ROUTE_FAMILY")
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    override fun onStart() {
        super.onStart()
        owner.resumeFromLifecycle()
    }

    override fun onStop() {
        owner.suspendForLifecycle()
        super.onStop()
    }

    override fun onDestroy() {
        owner.detachVideoSurface(surfaceView)
        Log.i(
            MEDIA3_LOCAL_RUNTIME_LOG_TAG,
            "ACTIVITY_DESTROY changingConfig=$isChangingConfigurations",
        )
        super.onDestroy()
    }

    private fun localFixtureSource(
        operationId: VideoDownloadOperationId,
    ): VideoPlaybackPreparedSource.Downloaded {
        val fixture = when (operationId) {
            B_OPERATION -> "b"
            MISSING_OPERATION -> "missing"
            else -> "a"
        }
        val videoRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            "local-${operationId.value}",
        )
        return VideoPlaybackPreparedSource.Downloaded(
            operationId = operationId,
            videoRef = videoRef,
            contentUri = Uri.Builder()
                .scheme("content")
                .authority("$packageName.media3.localruntime")
                .appendPath(fixture)
                .build()
                .toString(),
            mimeType = "video/mp4",
            presentation = DownloadedVideoPlaybackPresentation(
                operationId = operationId,
                videoRef = videoRef,
                title = "Local Media3 fixture $fixture",
                durationMs = if (fixture == "b") 1_800L else 3_500L,
                rendition = VideoDownloadRenditionIdentity(
                    providerFamily = RemoteCatalogProvider.Kugou,
                    codecFamily = "AVC_H264",
                    providerTier = "local-fixture",
                    width = if (fixture == "b") 160 else 320,
                    height = if (fixture == "b") 120 else 240,
                    bitrate = null,
                    declaredFileSize = null,
                    providerHash = null,
                    containerFamily = "mp4",
                ),
            ),
        )
    }

    companion object {
        val A_OPERATION = VideoDownloadOperationId("vdo_media3_local_a")
        val B_OPERATION = VideoDownloadOperationId("vdo_media3_local_b")
        val MISSING_OPERATION = VideoDownloadOperationId("vdo_media3_local_missing")
    }
}
