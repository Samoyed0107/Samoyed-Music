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
    suspend fun loadOptions(
        videoRef: RemoteCatalogRef,
        searchMvHash: String,
    ): RemoteDataResult<List<ExactRenditionOption>> = boundary {
        val detail = detail(videoRef, searchMvHash)
        val providerHd = detail.evidence.rendition(LiteVideoRenditionRole.Mp4Hd)
        val hd = providerHd?.toRendition(videoRef, searchMvHash)
        val hdOption = if (hd == null) {
            disabled(videoRef, searchMvHash, "HD", "hd", "该视频暂无可下载的 HD 版本")
        } else {
            val rights = downloadPrivilege(detail, hd)
            val reason = rights.disabledReason()
            ExactRenditionOption("HD", hd, enabled = reason == null, disabledReason = reason)
        }
        listOf(
            hdOption,
            disabled(videoRef, searchMvHash, "SD", "sd", "暂不支持下载此清晰度"),
            disabled(videoRef, searchMvHash, "SQ", "sq", "暂不支持下载此清晰度"),
            disabled(videoRef, searchMvHash, "RQ", "rq", "暂不支持下载此清晰度"),
        )
    }

    /** Checked again at the actual UI submit boundary; displayed rights can be revoked. */
    suspend fun authorize(rendition: VideoRendition): RemoteDataResult<Unit> = boundary {
        admittedHd(rendition)
        Unit
    }

    override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult =
        when (val result = boundary {
            val admitted = admittedHd(rendition)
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
                LiteVideoRenditionRole.Mp4Hd,
            ).required()
            val expected = requireNotNull(rendition.filesize)
            if (source.fileSizeBytes != expected ||
                (admitted.privilege.evidence.infoFileSizeBytes != null &&
                    admitted.privilege.evidence.infoFileSizeBytes != expected)
            ) reject(RemoteDataError.InvalidResponse)
            val urls = (listOfNotNull(source.primary) + source.backups).distinctBy { it.uri }
            if (urls.isEmpty() || urls.any {
                val path = it.uri.path.orEmpty()
                !path.endsWith(".mp4", ignoreCase = true) && !path.endsWith(".m4v", ignoreCase = true)
            }) reject(RemoteDataError.InvalidResponse)
            ensureCurrent(admitted.detail.authority)
            ResolvedVideoSource(
                videoRef = rendition.videoRef,
                rendition = rendition,
                primaryUrl = urls.first().uri.toASCIIString(),
                backupUrls = urls.drop(1).map { it.uri.toASCIIString() },
                expectedFileSize = expected,
                containerFamily = "mp4",
            )
        }) {
            is RemoteDataResult.Success -> VideoSourceResolutionResult.Success(result.value)
            is RemoteDataResult.Failure -> VideoSourceResolutionResult.Failure(
                VideoSourceResolutionFailure.Transport(result.error),
            )
        }

    private fun admittedHd(rendition: VideoRendition): AdmittedHd {
        if (rendition.backend != KugouBackend.LITE || rendition.providerTier != "hd" ||
            rendition.codecFamily != "AVC_H264" || rendition.containerFamily != "mp4"
        ) reject(RemoteDataError.InvalidResponse)
        val searchHash = rendition.liteSearchMvHash ?: reject(RemoteDataError.InvalidResponse)
        val detail = detail(rendition.videoRef, searchHash)
        val exact = detail.evidence.rendition(LiteVideoRenditionRole.Mp4Hd)
            ?.toRendition(rendition.videoRef, searchHash)
        if (exact != rendition) reject(RemoteDataError.InvalidResponse)
        val privilege = downloadPrivilege(detail, rendition)
        if (privilege.disabledReason() != null) reject(RemoteDataError.AccessDenied)
        return AdmittedHd(detail, privilege)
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

    private fun downloadPrivilege(detail: QualifiedDetail, rendition: VideoRendition): DownloadPrivilege {
        val body = exchange(detail.authority, LiteVideoDirectSourceLeaf(clockSeconds).downloadPrivilege(
            detail.authority.deviceContext,
            LiteVideoQualifiedHash.Privilege(
                LiteVideoBackend.LITE, requireNotNull(rendition.providerHash),
                LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION,
            ), detail.id,
        ))
        val evidence = LiteVideoRealPrivilegeResponseParser().parse(
            body, detail.body, detail.id, detail.searchHash, LiteVideoRenditionRole.Mp4Hd,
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
    private data class AdmittedHd(val detail: QualifiedDetail, val privilege: DownloadPrivilege)

    private fun LiteVideoProviderRendition.toRendition(videoRef: RemoteCatalogRef, searchHash: String): VideoRendition? {
        if (hash.role != LiteVideoRenditionRole.Mp4Hd || hash.qualifiedMvId != videoRef.nativeId ||
            width == null || width <= 0 || height == null || height <= 0 || fileSizeBytes == null
        ) return null
        return VideoRendition(
            videoRef, videoRef.provider, "AVC_H264", "hd", width, height, bitrate,
            fileSizeBytes, hash.value, "mp4", KugouBackend.LITE, searchHash,
        )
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

    private fun ensureCurrent(authority: LiteVideoRealPlaybackAuthority) {
        if (authorityProvider.current() != authority) reject(RemoteDataError.AuthRequired)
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
    private companion object { val HASH = Regex("[a-fA-F0-9]{32}") }
}

/** Dispatch from durable rendition identity, never the current UI backend or a fallback. */
internal fun backendVideoDownloadSourceRepository(
    standard: VideoSourceRepository,
    lite: VideoSourceRepository,
): VideoSourceRepository = VideoSourceRepository { rendition ->
    when (rendition.backend) {
        KugouBackend.STANDARD -> standard.resolve(rendition)
        KugouBackend.LITE -> lite.resolve(rendition)
    }
}
