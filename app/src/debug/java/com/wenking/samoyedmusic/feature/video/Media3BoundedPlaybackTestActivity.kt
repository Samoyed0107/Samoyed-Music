package com.wenking.samoyedmusic.feature.video

import android.os.Bundle
import android.util.Log
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

private const val BOUNDED_PLAYBACK_LOG_TAG = "VIDEO1_R4_BOUNDED"

/**
 * Debug-only host for the durable bounded-live androidTest harness.
 *
 * The release variant does not contain this activity, registry, meter, or injected network client.
 */
internal object BoundedPlaybackRuntimeRegistry {
    private const val UNCONFIGURED = "Bounded playback runtime was not configured by androidTest."

    @Volatile
    private var dataSourceFactory: LiteZeroRedirectHttpDataSourceFactory? = null

    @Volatile
    private var sourceRepository: VideoSourceRepository? = null

    val engineCreateCount = AtomicInteger()
    val engineReleaseCount = AtomicInteger()
    val firstFrameCount = AtomicInteger()
    val playerErrorCount = AtomicInteger()
    val diagnostics = CopyOnWriteArrayList<Media3FailureDiagnostic>()

    fun configure(
        dataSourceFactory: LiteZeroRedirectHttpDataSourceFactory,
        sourceRepository: VideoSourceRepository,
        transportOnly: Boolean = false,
    ) {
        require(transportOnly || sourceRepository is LiteForegroundVideoSourceRepository) {
            "LITE_OWNER_SOURCE_REPOSITORY_REQUIRED_BEFORE_DISPATCH"
        }
        this.dataSourceFactory = dataSourceFactory
        this.sourceRepository = sourceRepository
        engineCreateCount.set(0)
        engineReleaseCount.set(0)
        firstFrameCount.set(0)
        playerErrorCount.set(0)
        diagnostics.clear()
    }

    fun reset() {
        dataSourceFactory = null
        sourceRepository = null
        engineCreateCount.set(0)
        engineReleaseCount.set(0)
        firstFrameCount.set(0)
        playerErrorCount.set(0)
        diagnostics.clear()
    }

    fun createEngine(context: android.content.Context): VideoPlaybackEngine {
        val factory = dataSourceFactory ?: error(UNCONFIGURED)
        engineCreateCount.incrementAndGet()
        return BoundedProbedMedia3VideoPlaybackEngine(
            delegate = Media3VideoPlaybackEngine(
                context = context,
                diagnosticObserver = { diagnostic ->
                    diagnostics += diagnostic
                    Log.i(
                        BOUNDED_PLAYBACK_LOG_TAG,
                        "DIAGNOSTIC classification=${diagnostic.classification} " +
                            "invariant=${diagnostic.invariant} status=${diagnostic.httpResponseCode}",
                    )
                },
                liteZeroRedirectDataSourceFactory = factory,
            ),
        )
    }

    fun requireSourceRepository(): VideoSourceRepository =
        sourceRepository ?: error(UNCONFIGURED)
}

private class BoundedProbedMedia3VideoPlaybackEngine(
    private val delegate: VideoPlaybackEngine,
) : VideoPlaybackEngine by delegate {
    override fun setListener(listener: VideoPlaybackEngineListener) {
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
                BoundedPlaybackRuntimeRegistry.playerErrorCount.incrementAndGet()
                Log.i(BOUNDED_PLAYBACK_LOG_TAG, "ENGINE_PLAYER_ERROR generation=${mediaGeneration.sequence}")
                listener.onPlayerError(mediaGeneration, message, positionMs)
            }

            override fun onRenderedFirstFrame(mediaGeneration: VideoPlaybackMediaGeneration) {
                BoundedPlaybackRuntimeRegistry.firstFrameCount.incrementAndGet()
                listener.onRenderedFirstFrame(mediaGeneration)
            }
        })
    }

    override fun release() {
        BoundedPlaybackRuntimeRegistry.engineReleaseCount.incrementAndGet()
        delegate.release()
    }
}

class Media3BoundedPlaybackTestActivity : ComponentActivity() {
    lateinit var owner: VideoPlaybackSessionOwner
        private set

    private lateinit var surfaceView: SurfaceView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        surfaceView = SurfaceView(this)
        setContentView(
            FrameLayout(this).also { root ->
                root.addView(
                    surfaceView,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
            },
        )

        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(VideoPlaybackSessionOwner::class.java))
                return VideoPlaybackSessionOwner(
                    engine = BoundedPlaybackRuntimeRegistry.createEngine(applicationContext),
                    sourceRepository = BoundedPlaybackRuntimeRegistry.requireSourceRepository(),
                    pauseCanonicalAudio = {},
                ) as T
            }
        }
        owner = ViewModelProvider(this, factory)[VideoPlaybackSessionOwner::class.java]
        owner.attachVideoSurface(surfaceView)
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
        super.onDestroy()
    }
}
