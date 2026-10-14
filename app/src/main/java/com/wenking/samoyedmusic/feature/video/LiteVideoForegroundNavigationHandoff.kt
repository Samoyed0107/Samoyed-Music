package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import java.util.concurrent.atomic.AtomicReference

/**
 * One-shot process-local bridge from the Search2 lifecycle owner into the shared RemoteVideoGraph.
 * The provisional rendition selects the shared player's remote path only. The Lite repository
 * replaces its Search hash with Detail/Source-authoritative MP4 SD evidence before Media3 prepare.
 */
internal data class LiteVideoForegroundNavigationHandoff(
    val video: Video,
    val relationSongRef: RemoteCatalogRef?,
    val provisionalRendition: VideoRendition,
    private val integration: LiteVideoSearch2OwnerIntegration,
) {
    init {
        require(provisionalRendition.videoRef == video.remoteRef)
    }

    fun sourceRepository(
        cancelPreparedPlayback: () -> Unit,
    ): LiteVideoForegroundSessionSourceRepository? =
        integration.currentForegroundSourceRepository(cancelPreparedPlayback)
}

internal object LiteVideoForegroundNavigationHandoffRegistry {
    private val pending = AtomicReference<LiteVideoForegroundNavigationHandoff?>(null)

    fun publish(handoff: LiteVideoForegroundNavigationHandoff) {
        pending.set(handoff)
    }

    fun consume(videoRef: RemoteCatalogRef): LiteVideoForegroundNavigationHandoff? {
        while (true) {
            val current = pending.get() ?: return null
            if (current.video.remoteRef != videoRef) return null
            if (pending.compareAndSet(current, null)) return current
        }
    }

    fun clear() {
        pending.set(null)
    }
}

internal fun failClosedLiteVideoSourceRepository(): VideoSourceRepository =
    VideoSourceRepository {
        VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
    }
