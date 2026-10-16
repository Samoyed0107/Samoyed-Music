package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.StandardDownloadAdmissionRepository
import com.wenking.samoyedmusic.feature.download.StandardDownloadQualityAdmission
import kotlinx.coroutines.CancellationException

/**
 * The shared picker with a Standard-only upgrade policy. A privilege marker is not
 * proof of authorization; until the backend proves it, restricted tiers fail closed.
 * Completed tiers are ranked by actual resolved rendition, not the requested tier.
 */
@Composable
internal fun StandardSongDownloadQualitySurface(
    song: Song,
    isDownloadRootReady: Boolean,
    downloadedResolvedQualities: Set<AudioQuality>,
    completedRequestedQualities: Set<AudioQuality> = emptySet(),
    activeRequestedQualities: Set<AudioQuality> = emptySet(),
    admissionRepository: StandardDownloadAdmissionRepository,
    onConfirm: (Song, AudioQuality) -> Unit,
    onDismiss: () -> Unit,
    repository: DownloadQualityCapabilityRepository = remember { KugouDownloadQualityCapabilityRepository() },
) {
    val request = remember(song.id) {
        PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(song.id))
    }
    val owner = remember(song.id, repository) {
        PlaylistDownloadQualityStateOwner(repository, PlaylistDownloadQualityPolicy.StandardAuthorizedSingle)
    }
    var retryGeneration by remember(song.id) { mutableIntStateOf(0) }
    var selectedQuality by remember(song.id) { mutableStateOf<AudioQuality?>(null) }
    var admissions by remember(song.id, admissionRepository) {
        mutableStateOf<Map<AudioQuality, StandardDownloadQualityAdmission>?>(null)
    }
    LaunchedEffect(owner, request, song, isDownloadRootReady, retryGeneration, admissionRepository) {
        admissions = null
        if (isDownloadRootReady) {
            owner.load(request, listOf(song))
            val loaded = owner.state
            if (loaded is PlaylistDownloadQualityState.Content &&
                loaded.request == request &&
                loaded.tracks == listOf(song)
            ) {
                admissions = verifyStandardDownloadAdmissions(song, loaded.options, admissionRepository)
            }
        } else {
            owner.invalidate()
        }
    }
    val rawState = owner.state
    val state = if (rawState is PlaylistDownloadQualityState.Content &&
        rawState.request == request && rawState.tracks == listOf(song)
    ) {
        val currentAdmissions = admissions
        if (currentAdmissions == null) {
            PlaylistDownloadQualityState.Loading
        } else {
            rawState.copy(options = standardUpgradeOptions(
                rawState.options,
                downloadedResolvedQualities,
                completedRequestedQualities,
                activeRequestedQualities,
                currentAdmissions,
            ))
        }
    } else if (rawState is PlaylistDownloadQualityState.Content) {
        PlaylistDownloadQualityState.Loading
    } else {
        rawState
    }
    LaunchedEffect(state) {
        if (state is PlaylistDownloadQualityState.Content &&
            state.options.none { it.quality == selectedQuality && it.enabled }
        ) selectedQuality = state.options.firstOrNull { it.enabled }?.quality
    }
    PlaylistDownloadQualitySurface(
        request = request,
        state = state,
        selectedQuality = selectedQuality,
        windowWidthDp = LocalConfiguration.current.screenWidthDp,
        onQualitySelected = { quality ->
            if (state is PlaylistDownloadQualityState.Content &&
                state.options.any { it.quality == quality && it.enabled }
            ) selectedQuality = quality
        },
        onRetry = { retryGeneration++ },
        onConfirm = {
            val (songs, quality) = playlistDownloadConfirmation(
                request = request,
                state = state,
                chosenQuality = selectedQuality,
                tracks = listOf(song),
            ) ?: return@PlaylistDownloadQualitySurface
            owner.invalidate()
            onDismiss()
            onConfirm(songs.single(), quality)
        },
        onDismiss = {
            owner.invalidate()
            onDismiss()
        },
    )
}

internal suspend fun verifyStandardDownloadAdmissions(
    song: Song,
    options: List<PlaylistDownloadOption>,
    repository: StandardDownloadAdmissionRepository,
): Map<AudioQuality, StandardDownloadQualityAdmission> = buildMap {
    for (option in options) {
        val admission = when (val access = option.downloadAccess) {
            DownloadAccess.Free,
            DownloadAccess.VipRequired,
            DownloadAccess.AuthRequired,
            -> try {
                repository.verify(song, option.quality)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                StandardDownloadQualityAdmission.Unresolved
            }
            is DownloadAccess.Unavailable -> StandardDownloadQualityAdmission.Restricted(access)
            DownloadAccess.Unresolved -> StandardDownloadQualityAdmission.Restricted(DownloadAccess.Unresolved)
            null -> StandardDownloadQualityAdmission.NotAdvertised
        }
        put(option.quality, admission)
    }
}

/** Preserve absent and restricted capabilities as visible, disabled options. */
internal fun standardUpgradeOptions(
    advertised: List<PlaylistDownloadOption>,
    downloadedResolvedQualities: Set<AudioQuality>,
    completedRequestedQualities: Set<AudioQuality> = emptySet(),
    activeRequestedQualities: Set<AudioQuality> = emptySet(),
    admissions: Map<AudioQuality, StandardDownloadQualityAdmission>,
): List<PlaylistDownloadOption> {
    val ranking = AudioQuality.providerRequestable
    val bestIndex = downloadedResolvedQualities.map(ranking::indexOf).filter { it >= 0 }.maxOrNull() ?: -1
    return ranking.map { quality ->
        val existing = advertised.firstOrNull { it.quality == quality }
        val admission = admissions[quality]
        val index = ranking.indexOf(quality)
        val reason = when {
            quality in activeRequestedQualities -> "该音质已有进行中的下载任务，请在下载管理中查看"
            quality in completedRequestedQualities && quality !in downloadedResolvedQualities ->
                "该请求曾降级为其他音质，需先管理原完成记录"
            quality in downloadedResolvedQualities -> "该音质已下载"
            index <= bestIndex -> "已有更高音质的本地文件"
            existing == null -> "未提供可验证的下载资源或权限"
            admission is StandardDownloadQualityAdmission.Authorized -> null
            admission is StandardDownloadQualityAdmission.Fallback ->
                "Provider 未验证所选音质，实际只解析到 " + playlistDownloadQualityLabel(admission.resolvedQuality)
            admission is StandardDownloadQualityAdmission.Restricted -> when (val access = admission.access) {
                DownloadAccess.AuthRequired -> "需要登录或重新验证下载授权"
                DownloadAccess.VipRequired -> "当前账户的会员下载授权尚未通过验证"
                is DownloadAccess.Unavailable -> access.reason ?: "当前账户无该音质下载权限"
                DownloadAccess.Unresolved -> "下载授权状态尚未验证"
                DownloadAccess.Free -> "下载授权状态尚未验证"
            }
            admission == StandardDownloadQualityAdmission.NotAdvertised -> "Provider 未提供该音质下载资源"
            admission == StandardDownloadQualityAdmission.SourceMissing -> "该音质下载资源已确认不存在"
            else -> "下载授权或资源状态尚未验证"
        }
        val exactBytes = (admission as? StandardDownloadQualityAdmission.Authorized)?.exactFileSizeBytes
        (existing ?: PlaylistDownloadOption(
            quality = quality,
            label = playlistDownloadQualityLabel(quality),
            estimatedBytes = null,
            requiresPrivilege = false,
        )).copy(
            estimatedBytes = exactBytes,
            enabled = reason == null,
            unavailableReason = reason,
        )
    }
}
