package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoForegroundMediaLease
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMediaAdmissionContext

/**
 * Narrow bridge from an accepted current Lite foreground lease to the existing shared player.
 *
 * The adapter stores the lease and a live context supplier, never a Provider URL. Every extraction
 * asks for the current context again. Once authority becomes invalid this adapter is permanently
 * fenced and invokes cancellation once, so replaying an old snapshot cannot revive playback.
 */
internal class LiteVideoForegroundSharedSourceAdapter(
    private val lease: LiteVideoForegroundMediaLease,
    private val currentContext: () -> LiteVideoMediaAdmissionContext?,
    private val cancelPreparedPlayback: () -> Unit,
) {
    private var invalidated = false

    fun currentResolvedSource(
        videoRef: RemoteCatalogRef,
        rendition: VideoRendition,
        expectedFileSize: Long?,
        containerFamily: String?,
    ): ResolvedVideoSource? {
        if (invalidated) return null
        if (lease.acceptedRedirectCount != 0 || lease.forwardedRequestHeaders.isNotEmpty()) {
            invalidate()
            return null
        }
        val urls = lease.currentUrls(currentContext())
        if (urls.isEmpty()) {
            invalidate()
            return null
        }
        return ResolvedVideoSource(
            videoRef = videoRef,
            rendition = rendition,
            primaryUrl = urls.first().uri.toASCIIString(),
            backupUrls = urls.drop(1).map { it.uri.toASCIIString() },
            expectedFileSize = expectedFileSize,
            containerFamily = containerFamily,
            remoteTransportPolicy = VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials,
        )
    }

    fun revalidateCurrentAuthority(): Boolean {
        if (invalidated) return false
        if (!isCurrentAuthority()) {
            invalidate()
            return false
        }
        return true
    }

    fun isCurrentAuthority(): Boolean =
        !invalidated && lease.isCurrent(currentContext())

    private fun invalidate() {
        if (invalidated) return
        invalidated = true
        cancelPreparedPlayback()
    }
}
