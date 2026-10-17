package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvDecision
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeGateway
import java.util.Locale

/** Standard-native four-row product contract. Native role names are not Lite permission levels. */
internal enum class StandardMvProductRole(
    val productLabel: String,
    val nativeRole: String,
    val level: Int,
    val providerTier: String,
) {
    SD("标清", "SD", 2, "sd"),
    HD("高清", "HD", 3, "qhd"),
    SQ("超清", "SQ", 4, "hd"),
    RQ("蓝光", "RQ", 5, "fhd"),
}

internal sealed interface StandardMvRoleResolution {
    data class Present(
        val role: StandardMvProductRole,
        val rendition: VideoRendition,
    ) : StandardMvRoleResolution

    data class Absent(val role: StandardMvProductRole) : StandardMvRoleResolution
    data class Invalid(val role: StandardMvProductRole) : StandardMvRoleResolution
}

internal fun resolveStandardMvRole(
    videoRef: RemoteCatalogRef,
    role: StandardMvProductRole,
    candidates: Iterable<VideoRendition>,
): StandardMvRoleResolution {
    val matching = candidates.filter { rendition ->
        rendition.videoRef == videoRef &&
            rendition.backend == KugouBackend.STANDARD &&
            rendition.codecFamily == "AVC_H264" &&
            rendition.providerTier?.trim()?.lowercase(Locale.ROOT) == role.providerTier
    }
    if (matching.isEmpty()) return StandardMvRoleResolution.Absent(role)

    val normalized = matching.mapNotNull { rendition ->
        val hash = rendition.providerHash?.trim()?.lowercase(Locale.ROOT)
        hash?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }?.let {
            rendition.copy(providerHash = it, providerTier = role.providerTier, backend = KugouBackend.STANDARD)
        }
    }
    if (normalized.size != matching.size || normalized.isEmpty()) return StandardMvRoleResolution.Invalid(role)
    if (normalized.mapNotNull { it.providerHash }.distinct().size != 1) return StandardMvRoleResolution.Invalid(role)
    if (normalized.mapNotNull { it.width?.takeIf { value -> value > 0 } }.distinct().size > 1) {
        return StandardMvRoleResolution.Invalid(role)
    }
    if (normalized.mapNotNull { it.height?.takeIf { value -> value > 0 } }.distinct().size > 1) {
        return StandardMvRoleResolution.Invalid(role)
    }
    if (normalized.mapNotNull { it.containerFamily?.trim()?.lowercase(Locale.ROOT) }.distinct().size > 1) {
        return StandardMvRoleResolution.Invalid(role)
    }

    val selected = normalized.maxWithOrNull(
        compareBy<VideoRendition> { it.bitrate ?: -1L }
            .thenBy { it.filesize ?: -1L },
    ) ?: return StandardMvRoleResolution.Invalid(role)
    return StandardMvRoleResolution.Present(role, selected)
}

internal fun standardMvRoleFor(rendition: VideoRendition): StandardMvProductRole? {
    if (rendition.backend != KugouBackend.STANDARD || rendition.codecFamily != "AVC_H264") return null
    val tier = rendition.providerTier?.trim()?.lowercase(Locale.ROOT) ?: return null
    return StandardMvProductRole.entries.singleOrNull { it.providerTier == tier }
}

internal fun standardMvDisabledPlaceholder(
    videoRef: RemoteCatalogRef,
    role: StandardMvProductRole,
): VideoRendition = VideoRendition(
    videoRef = videoRef,
    providerFamily = videoRef.provider,
    codecFamily = "AVC_H264",
    providerTier = role.providerTier,
    backend = KugouBackend.STANDARD,
)

internal class StandardMvAuthorizedSourceRepository(
    private val privileges: StandardMvPrivilegeGateway,
    private val behavior: StandardMvBehavior,
    private val delegate: VideoSourceRepository,
) : VideoSourceRepository {
    override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
        val role = standardMvRoleFor(rendition)
            ?: return VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
        val hash = rendition.providerHash?.trim()?.lowercase(Locale.ROOT)
            ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
            ?: return VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
        val videoId = rendition.videoRef.nativeId
        val authority = privileges.check(videoId, role.level, hash, behavior)
        if (authority.decision != StandardMvDecision.GRANTED) {
            return VideoSourceResolutionResult.Failure(authority.toSourceFailure())
        }
        if (!privileges.isCurrent(authority)) {
            return VideoSourceResolutionResult.Failure(
                VideoSourceResolutionFailure.Transport(RemoteDataError.AuthRequired),
            )
        }

        val canonical = rendition.copy(providerHash = hash, providerTier = role.providerTier)
        val resolved = delegate.resolve(canonical)
        if (!privileges.isCurrent(authority)) {
            return VideoSourceResolutionResult.Failure(
                VideoSourceResolutionFailure.Transport(RemoteDataError.AuthRequired),
            )
        }
        if (resolved is VideoSourceResolutionResult.Success) {
            val source = resolved.source
            val sourceHash = source.rendition.providerHash?.trim()?.lowercase(Locale.ROOT)
            if (source.videoRef != canonical.videoRef || sourceHash != hash) {
                return VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
            }
        }
        return resolved
    }
}

private fun com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeResult.toSourceFailure():
    VideoSourceResolutionFailure = when (decision) {
    StandardMvDecision.DENIED,
    StandardMvDecision.DOWNGRADED,
    StandardMvDecision.PROVIDER_REJECTED,
    -> VideoSourceResolutionFailure.Transport(RemoteDataError.AccessDenied)
    StandardMvDecision.AUTH_REQUIRED,
    StandardMvDecision.STALE_SESSION,
    -> VideoSourceResolutionFailure.Transport(RemoteDataError.AuthRequired)
    StandardMvDecision.TRANSPORT_ERROR ->
        VideoSourceResolutionFailure.Transport(RemoteDataError.Network)
    StandardMvDecision.UNKNOWN,
    StandardMvDecision.INVALID_RESPONSE,
    StandardMvDecision.ROUTE_REJECTED,
    -> VideoSourceResolutionFailure.InvalidResponse
    StandardMvDecision.GRANTED -> error("Granted authority is not a failure.")
}
