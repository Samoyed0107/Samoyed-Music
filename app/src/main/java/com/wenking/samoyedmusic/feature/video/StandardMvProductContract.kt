package com.wenking.samoyedmusic.feature.video

import android.app.Application
import android.content.Context
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvDecision
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeClient
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeGateway
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeResult
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
            rendition.codecFamily in STANDARD_MV_ACCEPTED_CODECS &&
            rendition.providerTier?.trim()?.lowercase(Locale.ROOT) == role.providerTier
    }
    if (matching.isEmpty()) return StandardMvRoleResolution.Absent(role)

    val preferredCodecPool = matching.filter { it.codecFamily == "AVC_H264" }.ifEmpty { matching }
    val normalized = preferredCodecPool.mapNotNull { rendition ->
        val hash = rendition.providerHash?.trim()?.lowercase(Locale.ROOT)
        hash?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }?.let {
            rendition.copy(providerHash = it, providerTier = role.providerTier, backend = KugouBackend.STANDARD)
        }
    }
    if (normalized.size != preferredCodecPool.size || normalized.isEmpty()) return StandardMvRoleResolution.Invalid(role)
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
    if (rendition.backend != KugouBackend.STANDARD || rendition.codecFamily !in STANDARD_MV_ACCEPTED_CODECS) {
        return null
    }
    val tier = rendition.providerTier?.trim()?.lowercase(Locale.ROOT) ?: return null
    return StandardMvProductRole.entries.singleOrNull { it.providerTier == tier }
}

private val STANDARD_MV_ACCEPTED_CODECS = setOf("AVC_H264", "HEVC_H265")

/**
 * Returns null only when no Standard-native tier evidence is present and the caller should preserve
 * the legacy presentation path. Preserve ambiguous native-role evidence so the owner can distinguish
 * UNKNOWN from affirmative absence; only independently resolved exact roles may become playable.
 */
internal fun projectStandardMvPlaybackRenditions(
    videoRef: RemoteCatalogRef,
    candidates: Iterable<VideoRendition>,
): List<VideoRendition>? {
    val observed = candidates.toList()
    val hasStandardNativeTierEvidence = observed.any { rendition ->
        rendition.videoRef == videoRef &&
            rendition.backend == KugouBackend.STANDARD &&
            !rendition.providerTier.isNullOrBlank()
    }
    if (!hasStandardNativeTierEvidence) return null

    return StandardMvProductRole.entries.flatMap { role ->
        when (val resolved = resolveStandardMvRole(videoRef, role, observed)) {
            is StandardMvRoleResolution.Present -> listOf(resolved.rendition)
            is StandardMvRoleResolution.Absent -> emptyList()
            is StandardMvRoleResolution.Invalid -> observed.filter {
                it.videoRef == videoRef && standardMvRoleFor(it) == role
            }
        }
    }
}

internal fun productionStandardMvSourceRepository(
    context: Context,
    behavior: StandardMvBehavior,
): VideoSourceRepository {
    val application = context.applicationContext as? Application
        ?: error("Standard MV source resolution requires Application context.")
    return StandardMvAuthorizedSourceRepository(
        privileges = StandardMvPrivilegeClient(ProductionAuthRuntime.production(application)),
        behavior = behavior,
        delegate = StandardMvSessionSourceRepository(ProductionAuthRuntime.production(application)),
    )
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
    private val resolvedAuthorities = ConcurrentHashMap<String, StandardMvPrivilegeResult>()

    internal val authorizedBehavior: StandardMvBehavior get() = behavior

    internal suspend fun checkAuthority(rendition: VideoRendition): StandardMvPrivilegeResult? {
        val role = standardMvRoleFor(rendition) ?: return null
        val hash = normalizedStandardMvHash(rendition) ?: return null
        return privileges.check(rendition.videoRef.nativeId, role.level, hash, behavior)
    }

    internal fun isCurrentAuthority(result: StandardMvPrivilegeResult): Boolean =
        privileges.isCurrent(result)

    internal fun revalidateCurrentAuthority(rendition: VideoRendition): Boolean {
        val hash = normalizedStandardMvHash(rendition) ?: return false
        val authority = resolvedAuthorities[authorityKey(rendition, hash)] ?: return false
        return privileges.isCurrent(authority)
    }

    override fun isCurrentSourceAuthority(rendition: VideoRendition): Boolean =
        revalidateCurrentAuthority(rendition)

    override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
        val role = standardMvRoleFor(rendition)
            ?: return VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
        val hash = normalizedStandardMvHash(rendition)
            ?: return VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
        val videoId = rendition.videoRef.nativeId
        val authority = privileges.check(videoId, role.level, hash, behavior)
        if (authority.decision != StandardMvDecision.GRANTED) {
            resolvedAuthorities.remove(authorityKey(rendition, hash))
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
            if (source.videoRef != canonical.videoRef || sourceHash != hash ||
                source.rendition.backend != canonical.backend ||
                source.rendition.providerFamily != canonical.providerFamily ||
                source.rendition.codecFamily != canonical.codecFamily ||
                standardMvRoleFor(source.rendition) != role
            ) {
                return VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
            }
            resolvedAuthorities[authorityKey(canonical, hash)] = authority
            val delegateAuthority = source.isCurrentAuthority
            return VideoSourceResolutionResult.Success(source.copy(
                isCurrentAuthority = { privileges.isCurrent(authority) && delegateAuthority() },
            ))
        }
        return resolved
    }

    private fun authorityKey(rendition: VideoRendition, hash: String): String =
        "${behavior.wireValue}:${rendition.videoRef.canonicalId()}:${standardMvRoleFor(rendition)?.level}:$hash"
}

private fun normalizedStandardMvHash(rendition: VideoRendition): String? =
    rendition.providerHash?.trim()?.lowercase(Locale.ROOT)
        ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }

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
