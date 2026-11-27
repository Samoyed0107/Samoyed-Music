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
    private data class DetailCacheKey(
        val authority: LiteVideoRealPlaybackAuthority,
        val videoRef: RemoteCatalogRef,
        val searchMvHash: String,
    )
    private data class CachedDetail(
        val detail: QualifiedDetail,
        val cachedAtSeconds: Long,
    )
    private val resolvedAuthorities = ConcurrentHashMap<VideoRendition, ResolutionSlot>()
    private val detailCache = ConcurrentHashMap<DetailCacheKey, CachedDetail>()

    suspend fun loadOptions(
        videoRef: RemoteCatalogRef,
        searchMvHash: String,
    ): RemoteDataResult<List<ExactRenditionOption>> = boundary {
        val detail = detail(videoRef, searchMvHash, allowCached = false)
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
        admittedRendition(rendition, allowCachedDetail = true)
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
            val admitted = admittedRendition(rendition, allowCachedDetail = false)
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
            val observedSizes = listOfNotNull(
                rendition.filesize,
                admitted.privilege.evidence.infoFileSizeBytes,
                source.fileSizeBytes,
            ).distinct()
            if (observedSizes.size > 1) reject(RemoteDataError.InvalidResponse)
            val expected = observedSizes.singleOrNull()
            if (expected != null && expected <= 0L) reject(RemoteDataError.InvalidResponse)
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
            (rendition.filesize == null || rendition.filesize > 0L)

    private fun admittedRendition(
        rendition: VideoRendition,
        allowCachedDetail: Boolean,
    ): AdmittedRendition {
        val role = supportedRole(rendition.providerTier) ?: reject(RemoteDataError.InvalidResponse)
        if (rendition.backend != KugouBackend.LITE ||
            rendition.codecFamily != "AVC_H264" || rendition.containerFamily != "mp4" ||
            rendition.providerHash?.let(HASH::matches) != true ||
            (rendition.filesize != null && rendition.filesize <= 0L)
        ) reject(RemoteDataError.InvalidResponse)
        val searchHash = rendition.liteSearchMvHash ?: reject(RemoteDataError.InvalidResponse)
        val detail = detail(rendition.videoRef, searchHash, allowCached = allowCachedDetail)
        val exact = detail.evidence.rendition(role.role)
            ?.toRendition(rendition.videoRef, searchHash, role)
        if (exact == null || exact.videoRef != rendition.videoRef ||
            exact.backend != rendition.backend || exact.providerTier != rendition.providerTier ||
            !exact.providerHash.equals(rendition.providerHash, ignoreCase = true) ||
            (exact.filesize != null && rendition.filesize != null && exact.filesize != rendition.filesize)
        ) reject(RemoteDataError.InvalidResponse)
        val privilege = downloadPrivilege(detail, rendition, role.role)
        privilege.rejectionError()?.let(::reject)
        return AdmittedRendition(detail, privilege, role)
    }

    private fun detail(
        videoRef: RemoteCatalogRef,
        searchMvHash: String,
        allowCached: Boolean,
    ): QualifiedDetail {
        if (videoRef.entityKind != RemoteCatalogEntityKind.Video || !HASH.matches(searchMvHash)) {
            reject(RemoteDataError.InvalidResponse)
        }
        val id = try {
            LiteSearchMvId(LiteVideoBackend.LITE, LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF, videoRef.nativeId)
        } catch (_: IllegalArgumentException) { reject(RemoteDataError.InvalidResponse) }
        val authority = authorityProvider.current() ?: reject(RemoteDataError.AuthRequired)
        val key = DetailCacheKey(authority, videoRef, searchMvHash)
        val nowSeconds = clockSeconds()
        if (allowCached) {
            detailCache[key]?.let { cached ->
                if (nowSeconds >= cached.cachedAtSeconds &&
                    nowSeconds - cached.cachedAtSeconds <= DETAIL_CACHE_TTL_SECONDS &&
                    isCurrent(cached.detail.authority)
                ) {
                    return cached.detail
                }
            }
        }
        val searchHash = LiteSearchMvHash(LiteVideoBackend.LITE, searchMvHash)
        val body = exchange(authority, LiteVideoDirectSourceLeaf(clockSeconds).detail(
            authority.deviceContext, id, searchHash,
        ))
        val evidence = LiteVideoRealDetailResponseParser().parse(body, id, searchHash).required()
        val qualified = QualifiedDetail(authority, id, searchHash, body, evidence)
        if (detailCache.size >= 16) detailCache.clear()
        detailCache[key] = CachedDetail(qualified, nowSeconds)
        return qualified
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
        if (evidence.infoFileSizeBytes != null &&
            rendition.filesize != null &&
            evidence.infoFileSizeBytes != rendition.filesize
        ) {
            reject(RemoteDataError.InvalidResponse)
        }
        return DownloadPrivilege(evidence, classifyDownloadPrivilege(detail.authority, evidence))
    }

    private enum class DownloadPrivilegeDisposition {
        AllowedFree,
        AllowedAuthenticated,
        DeniedCopyright,
        DeniedMembershipOrAuth,
        UnverifiedRetryable,
    }

    private fun classifyDownloadPrivilege(
        authority: LiteVideoRealPlaybackAuthority,
        evidence: LiteVideoProviderPrivilegeEvidence,
    ): DownloadPrivilegeDisposition {
        val priv = evidence.privilege
        if (priv != null && priv > 0 && (priv and (4 or 64 or 1024)) != 0) {
            return DownloadPrivilegeDisposition.DeniedCopyright
        }
        val status = evidence.resourceStatus
        if (status == null || status < 0) {
            return DownloadPrivilegeDisposition.UnverifiedRetryable
        }
        if (status == 0) {
            return DownloadPrivilegeDisposition.DeniedMembershipOrAuth
        }
        if (status > 7 || (evidence.failProcess ?: 0) != 0) {
            return DownloadPrivilegeDisposition.UnverifiedRetryable
        }
        if (priv == null) {
            return DownloadPrivilegeDisposition.UnverifiedRetryable
        }
        return when {
            priv == 0 -> DownloadPrivilegeDisposition.AllowedFree
            authority.deviceContext.authenticatedContext != null ->
                DownloadPrivilegeDisposition.AllowedAuthenticated
            else -> DownloadPrivilegeDisposition.DeniedMembershipOrAuth
        }
    }

    /** Only a reply to the download-specific exchange can construct this consumer input. */
    private data class DownloadPrivilege(
        val evidence: LiteVideoProviderPrivilegeEvidence,
        val disposition: DownloadPrivilegeDisposition,
    ) {
        fun disabledReason(): String? = when (disposition) {
            DownloadPrivilegeDisposition.AllowedFree,
            DownloadPrivilegeDisposition.AllowedAuthenticated -> null
            DownloadPrivilegeDisposition.DeniedCopyright -> "版权限制，无法下载"
            DownloadPrivilegeDisposition.DeniedMembershipOrAuth -> "当前账户无此清晰度下载权限"
            // Q09: unknown provider tuples stay selectable so UI submission attempts
            // authorization and fails retryably instead of presenting a permanent denial.
            DownloadPrivilegeDisposition.UnverifiedRetryable -> null
        }

        fun rejectionError(): RemoteDataError? = when (disposition) {
            DownloadPrivilegeDisposition.AllowedFree,
            DownloadPrivilegeDisposition.AllowedAuthenticated -> null
            DownloadPrivilegeDisposition.DeniedCopyright,
            DownloadPrivilegeDisposition.DeniedMembershipOrAuth -> RemoteDataError.AccessDenied
            DownloadPrivilegeDisposition.UnverifiedRetryable -> RemoteDataError.InvalidResponse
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
            (fileSizeBytes != null && fileSizeBytes <= 0L)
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
        private const val DETAIL_CACHE_TTL_SECONDS = 15L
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
