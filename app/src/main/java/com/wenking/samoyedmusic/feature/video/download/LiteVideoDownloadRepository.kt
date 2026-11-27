package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.video.ResolvedVideoSource
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * R3 download-only admission into the shared durable Video Download runtime.
 * No foreground selection, playback permission, Standard identity or cached CDN URL is authority.
 * Every admission/resolution rehydrates Detail and independently requests behavior=download.
 */
internal class LiteVideoDownloadRepository(
    private val authorityProvider: LiteVideoRealPlaybackAuthorityProvider,
    private val http: LiteVideoProviderHttpExecutor = OkHttpLiteVideoProviderHttpExecutor(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : VideoSourceRepository {
    /** In-flight attempts have unique ownership, scoped to one exact rendition. */
    private data class ResolutionSlot(
        val attempt: Any,
        val publishedAuthority: LiteVideoRealPlaybackAuthority?,
    )
    private val resolvedAuthorities = ConcurrentHashMap<VideoRendition, ResolutionSlot>()

    suspend fun loadOptions(
        videoRef: RemoteCatalogRef,
        searchMvHash: String,
    ): RemoteDataResult<List<ExactRenditionOption>> = boundary {
        val detail = detail(videoRef, searchMvHash)
        val options = listOf(
            loadSupportedOption(detail, videoRef, searchMvHash, SD),
            loadSupportedOption(detail, videoRef, searchMvHash, QHD),
            loadSupportedOption(detail, videoRef, searchMvHash, HD),
            loadSupportedOption(detail, videoRef, searchMvHash, FHD),
        )
        // All four independently checked roles belong to the same Detail authority generation.
        // Invalidation after any later role must not publish an earlier enabled choice.
        ensureCurrent(detail.authority)
        options
    }

    /** Checked again at the actual UI submit boundary; displayed rights can be revoked. */
    suspend fun authorize(rendition: VideoRendition): RemoteDataResult<Unit> = boundary {
        admittedRendition(rendition)
        Unit
    }

    override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
        val attempt = Any()
        val identity = resolutionIdentity(rendition)
        // Only the most recently started attempt may publish or clean its slot.
        // A pending attempt does not invalidate the last successfully published authority.
        resolvedAuthorities.compute(identity) { _, previous ->
            ResolutionSlot(attempt, previous?.publishedAuthority)
        }
        return when (val result = boundary {
            val admitted = admittedRendition(rendition)
            val leaf = LiteVideoDirectSourceLeaf(clockSeconds)
            val sourceBody = exchange(admitted.detail.authority, leaf.downloadSource(
                admitted.detail.authority.deviceContext,
                LiteVideoQualifiedHash.Rendition(
                    LiteVideoBackend.LITE, requireNotNull(rendition.providerHash),
                    LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                    LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION,
                ),
            ))
            val source = LiteVideoRealSourceResponseParser().parse(
                sourceBody, admitted.detail.body, admitted.detail.id, admitted.detail.searchHash,
                admitted.role.role,
            ).required()
            val expected = requireNotNull(rendition.filesize)
            if (source.fileSizeBytes != expected ||
                (admitted.privilege.evidence.infoFileSizeBytes != null &&
                    admitted.privilege.evidence.infoFileSizeBytes != expected)
            ) reject(RemoteDataError.InvalidResponse)
            val urls = (listOfNotNull(source.primary) + source.backups)
                .distinctBy { it.uri }
                .filter { LiteVideoSourceTransportPolicy.classify(it.uri).accepted }
            if (urls.isEmpty()) reject(RemoteDataError.InvalidResponse)
            val responseAuthority = admitted.detail.authority
            ensureCurrent(responseAuthority)
            // Atomic publication: a stale completion cannot overwrite a newer owner's mapping.
            resolvedAuthorities.computeIfPresent(identity) { _, slot ->
                if (slot.attempt === attempt) slot.copy(publishedAuthority = responseAuthority)
                else slot
            }
            ResolvedVideoSource(
                videoRef = rendition.videoRef,
                rendition = rendition,
                primaryUrl = urls.first().uri.toASCIIString(),
                backupUrls = urls.drop(1).map { it.uri.toASCIIString() },
                expectedFileSize = expected,
                containerFamily = "mp4",
                isCurrentAuthority = { isCurrent(responseAuthority) },
            )
        }) {
            is RemoteDataResult.Success -> VideoSourceResolutionResult.Success(result.value)
            is RemoteDataResult.Failure -> {
                // A late failure never deletes a different attempt's successful entry,
                // including two concurrent resolutions under an identical authority.
                resolvedAuthorities.computeIfPresent(identity) { _, slot ->
                    when {
                        // A late failed attempt has no authority over a newer publication.
                        slot.attempt !== attempt -> slot
                        // A current attempt's explicit Provider denial fences any earlier
                        // cached descriptor, even if local authority removal is delayed.
                        result.error == RemoteDataError.AuthRequired ||
                            result.error == RemoteDataError.AccessDenied -> null
                        // Transient failures do not revoke an independently validated source.
                        slot.publishedAuthority?.let(::isCurrent) == true -> slot
                        else -> null
                    }
                }
                VideoSourceResolutionResult.Failure(
                    VideoSourceResolutionFailure.Transport(result.error),
                )
            }
        }
    }

    override fun isCurrentSourceAuthority(rendition: VideoRendition): Boolean {
        if (!isSupportedCurrentnessIdentity(rendition)) return false
        val resolvedAuthority = resolvedAuthorities[resolutionIdentity(rendition)]?.publishedAuthority ?: return false
        return isCurrent(resolvedAuthority)
    }

    // Display metadata is not part of the existing per-resource resolution ownership key.
    private fun resolutionIdentity(rendition: VideoRendition): VideoRendition =
        rendition.copy(width = null, height = null, bitrate = null)

    private fun isSupportedCurrentnessIdentity(rendition: VideoRendition): Boolean =
        rendition.backend == KugouBackend.LITE &&
            rendition.codecFamily == "AVC_H264" &&
            rendition.containerFamily == "mp4" &&
            supportedRole(rendition.providerTier) != null &&
            rendition.providerHash?.let(HASH::matches) == true &&
            rendition.liteSearchMvHash?.let(HASH::matches) == true &&
            rendition.filesize?.let { it > 0L } == true

    private fun admittedRendition(rendition: VideoRendition): AdmittedRendition {
        val role = supportedRole(rendition.providerTier) ?: reject(RemoteDataError.InvalidResponse)
        if (rendition.backend != KugouBackend.LITE ||
            rendition.codecFamily != "AVC_H264" || rendition.containerFamily != "mp4"
        ) reject(RemoteDataError.InvalidResponse)
        val searchHash = rendition.liteSearchMvHash ?: reject(RemoteDataError.InvalidResponse)
        val detail = detail(rendition.videoRef, searchHash)
        val exact = detail.evidence.rendition(role.role)
            ?.toRendition(rendition.videoRef, searchHash, role)
        if (exact == null || exact.videoRef != rendition.videoRef ||
            exact.backend != rendition.backend || exact.providerTier != rendition.providerTier ||
            !exact.providerHash.equals(rendition.providerHash, ignoreCase = true) ||
            exact.filesize != rendition.filesize
        ) reject(RemoteDataError.InvalidResponse)
        val privilege = downloadPrivilege(detail, rendition, role.role)
        if (privilege.disabledReason() != null) reject(RemoteDataError.AccessDenied)
        return AdmittedRendition(detail, privilege, role)
    }

    private fun detail(videoRef: RemoteCatalogRef, searchMvHash: String): QualifiedDetail {
        if (videoRef.entityKind != RemoteCatalogEntityKind.Video || !HASH.matches(searchMvHash)) {
            reject(RemoteDataError.InvalidResponse)
        }
        val id = try {
            LiteSearchMvId(LiteVideoBackend.LITE, LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF, videoRef.nativeId)
        } catch (_: IllegalArgumentException) { reject(RemoteDataError.InvalidResponse) }
        val authority = authorityProvider.current() ?: reject(RemoteDataError.AuthRequired)
        val searchHash = LiteSearchMvHash(LiteVideoBackend.LITE, searchMvHash)
        val body = exchange(authority, LiteVideoDirectSourceLeaf(clockSeconds).detail(
            authority.deviceContext, id, searchHash,
        ))
        val evidence = LiteVideoRealDetailResponseParser().parse(body, id, searchHash).required()
        return QualifiedDetail(authority, id, searchHash, body, evidence)
    }

    private fun downloadPrivilege(
        detail: QualifiedDetail,
        rendition: VideoRendition,
        role: LiteVideoRenditionRole,
    ): DownloadPrivilege {
        val body = exchange(detail.authority, LiteVideoDirectSourceLeaf(clockSeconds).downloadPrivilege(
            detail.authority.deviceContext,
            LiteVideoQualifiedHash.Privilege(
                LiteVideoBackend.LITE, requireNotNull(rendition.providerHash),
                LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION,
            ), detail.id,
        ))
        val evidence = LiteVideoRealPrivilegeResponseParser().parse(
            body, detail.body, detail.id, detail.searchHash, role,
        ).required()
        if (evidence.infoFileSizeBytes != null && evidence.infoFileSizeBytes != rendition.filesize) {
            reject(RemoteDataError.InvalidResponse)
        }
        return DownloadPrivilege(evidence)
    }

    /** Only a reply to the download-specific exchange can construct this consumer input. */
    private data class DownloadPrivilege(val evidence: LiteVideoProviderPrivilegeEvidence) {
        fun disabledReason(): String? = when {
            // Original R3 HD type=2 is below the SQ type=3 membership gate. Only the
            // evidenced free branch is admitted; no play status bit or VIP guess can widen it.
            evidence.resourceStatus == 1 && evidence.privilege == 0 -> null
            evidence.privilege > 0 && (evidence.privilege and (4 or 64 or 1024)) != 0 -> "版权限制，无法下载"
            else -> "当前下载权限不允许此清晰度"
        }
    }

    private data class QualifiedDetail(
        val authority: LiteVideoRealPlaybackAuthority,
        val id: LiteSearchMvId,
        val searchHash: LiteSearchMvHash,
        val body: String,
        val evidence: LiteVideoProviderDetailEvidence,
    )
    private data class SupportedRole(
        val role: LiteVideoRenditionRole,
        val label: String,
        val tier: String,
    )
    private data class AdmittedRendition(
        val detail: QualifiedDetail,
        val privilege: DownloadPrivilege,
        val role: SupportedRole,
    )

    private fun LiteVideoProviderRendition.toRendition(
        videoRef: RemoteCatalogRef,
        searchHash: String,
        role: SupportedRole,
    ): VideoRendition? {
        if (hash.role != role.role || hash.qualifiedMvId != videoRef.nativeId ||
            fileSizeBytes == null || fileSizeBytes <= 0L
        ) return null
        return VideoRendition(
            videoRef, videoRef.provider, "AVC_H264", role.tier, width, height, bitrate,
            fileSizeBytes, hash.value, "mp4", KugouBackend.LITE, searchHash,
        )
    }

    private fun loadSupportedOption(
        detail: QualifiedDetail,
        videoRef: RemoteCatalogRef,
        searchHash: String,
        role: SupportedRole,
    ): ExactRenditionOption {
        val provider = detail.evidence.rendition(role.role)
            ?: return disabled(
                videoRef,
                searchHash,
                role.label,
                role.tier,
                "该视频不提供此清晰度",
            )
        val rendition = provider.toRendition(videoRef, searchHash, role)
            ?: return disabled(
                videoRef,
                searchHash,
                role.label,
                role.tier,
                "Provider 返回的 ${role.label} 下载信息无效",
            )
        val reason = try {
            downloadPrivilege(detail, rendition, role.role).disabledReason()
        } catch (failure: DownloadRejection) {
            // AuthRequired from the *current* session is role-local. A replaced or
            // unregistered shared Detail session invalidates every choice in this batch.
            ensureCurrent(detail.authority)
            failure.error.optionDisabledReason()
        } catch (_: SocketTimeoutException) {
            ensureCurrent(detail.authority)
            "下载授权状态暂未验证"
        } catch (_: IOException) {
            ensureCurrent(detail.authority)
            "下载授权状态暂未验证"
        }
        return ExactRenditionOption(
            role.label,
            rendition,
            enabled = reason == null,
            disabledReason = reason,
        )
    }

    private fun RemoteDataError.optionDisabledReason(): String = when (this) {
        RemoteDataError.AuthRequired -> "下载授权已过期，请刷新后重试"
        RemoteDataError.AccessDenied -> "当前账户无此清晰度下载权限"
        else -> "下载授权状态暂未验证"
    }

    private fun supportedRole(providerTier: String?): SupportedRole? = when (providerTier) {
        SD.tier -> SD
        QHD.tier -> QHD
        HD.tier -> HD
        FHD.tier -> FHD
        else -> null
    }

    private fun disabled(ref: RemoteCatalogRef, searchHash: String, label: String, tier: String, reason: String) =
        ExactRenditionOption(label, VideoRendition(
            videoRef = ref, providerFamily = ref.provider, providerTier = tier,
            backend = KugouBackend.LITE, liteSearchMvHash = searchHash,
        ), enabled = false, disabledReason = reason)

    private fun exchange(authority: LiteVideoRealPlaybackAuthority, prepared: LiteVideoPreparedRequest): String {
        ensureCurrent(authority)
        if (!prepared.providerDispatchAllowed) reject(RemoteDataError.InvalidResponse)
        val response = http.execute(prepared.request)
        ensureCurrent(authority)
        when (response.statusCode) {
            in 200..299 -> return response.body
            401 -> reject(RemoteDataError.AuthRequired)
            403 -> reject(RemoteDataError.AccessDenied)
            429 -> reject(RemoteDataError.RateLimited)
            else -> reject(RemoteDataError.ProviderFailure(response.statusCode, null))
        }
    }

    private fun currentAuthorityOrNull(): LiteVideoRealPlaybackAuthority? =
        runCatching { authorityProvider.current() }.getOrNull()

    private fun isCurrent(authority: LiteVideoRealPlaybackAuthority): Boolean =
        currentAuthorityOrNull() == authority

    private fun ensureCurrent(authority: LiteVideoRealPlaybackAuthority) {
        if (!isCurrent(authority)) reject(RemoteDataError.AuthRequired)
    }

    private suspend fun <T> boundary(block: () -> T): RemoteDataResult<T> = withContext(ioDispatcher) {
        try { RemoteDataResult.Success(block()) }
        catch (failure: DownloadRejection) { RemoteDataResult.Failure(failure.error) }
        catch (_: SocketTimeoutException) { RemoteDataResult.Failure(RemoteDataError.Timeout) }
        catch (_: IOException) { RemoteDataResult.Failure(RemoteDataError.Network) }
    }

    private fun <T> RemoteDataResult<T>.required(): T = when (this) {
        is RemoteDataResult.Success -> value
        is RemoteDataResult.Failure -> reject(error)
    }
    private fun reject(error: RemoteDataError): Nothing = throw DownloadRejection(error)
    private class DownloadRejection(val error: RemoteDataError) : RuntimeException()
    private companion object {
        val HASH = Regex("[a-fA-F0-9]{32}")
        val SD = SupportedRole(LiteVideoRenditionRole.Mp4Sd, "标清", "sd")
        val QHD = SupportedRole(LiteVideoRenditionRole.Mp4Qhd, "高清", "qhd")
        val HD = SupportedRole(LiteVideoRenditionRole.Mp4Hd, "超清", "hd")
        val FHD = SupportedRole(LiteVideoRenditionRole.Mp4Fhd, "蓝光", "fhd")
    }
}

/** Dispatch from durable rendition identity, never the current UI backend or a fallback. */
internal fun backendVideoDownloadSourceRepository(
    standard: VideoSourceRepository,
    lite: VideoSourceRepository,
): VideoSourceRepository = object : VideoSourceRepository {
    override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult =
        when (rendition.backend) {
            KugouBackend.STANDARD -> standard.resolve(rendition)
            KugouBackend.LITE -> lite.resolve(rendition)
        }

    override fun isCurrentSourceAuthority(rendition: VideoRendition): Boolean =
        when (rendition.backend) {
            KugouBackend.STANDARD -> standard.isCurrentSourceAuthority(rendition)
            KugouBackend.LITE -> lite.isCurrentSourceAuthority(rendition)
        }
}
