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
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadSourceAuthorityScope
import com.wenking.samoyedmusic.feature.download.StandardDownloadAdmissionRepository
import com.wenking.samoyedmusic.feature.download.StandardDownloadAuthorityGeneration
import com.wenking.samoyedmusic.feature.download.StandardDownloadQualityAdmission
import kotlinx.coroutines.CancellationException

internal data class StandardDownloadAdmissionBatch(
    val authorityGeneration: StandardDownloadAuthorityGeneration?,
    val admissions: Map<AudioQuality, StandardDownloadQualityAdmission>,
)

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
    vipPreparationSupported: Boolean = false,
    authorityGeneration: StandardDownloadAuthorityGeneration?,
    isAuthorityCurrent: (StandardDownloadAuthorityGeneration) -> Boolean,
    onConfirm: (Song, AudioQuality) -> Unit,
    onDismiss: () -> Unit,
    repository: DownloadQualityCapabilityRepository,
) {
    val request = remember(song.id) {
        PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(song.id))
    }
    val owner = remember(song.id, repository) {
        PlaylistDownloadQualityStateOwner(repository, PlaylistDownloadQualityPolicy.StandardAuthorizedSingle)
    }
    var retryGeneration by remember(song.id) { mutableIntStateOf(0) }
    var admissionAttemptGeneration by remember(song.id) { mutableIntStateOf(0) }
    var selectedQuality by remember(song.id) { mutableStateOf<AudioQuality?>(null) }
    var admissionBatch by remember(song.id, admissionRepository) {
        mutableStateOf<StandardDownloadAdmissionBatch?>(null)
    }
    LaunchedEffect(
        owner,
        request,
        song,
        isDownloadRootReady,
        retryGeneration,
        admissionRepository,
        authorityGeneration,
    ) {
        val attempt = ++admissionAttemptGeneration
        admissionBatch = null
        if (isDownloadRootReady) {
            owner.load(request, listOf(song))
            val loaded = owner.state
            if (loaded is PlaylistDownloadQualityState.Content &&
                loaded.request == request &&
                loaded.tracks == listOf(song)
            ) {
                val verified = verifyStandardDownloadAdmissions(
                    song = song,
                    options = loaded.options,
                    repository = admissionRepository,
                    authorityGeneration = authorityGeneration,
                    isAuthorityCurrent = isAuthorityCurrent,
                )
                if (isCurrentStandardAdmissionAttempt(attempt, admissionAttemptGeneration)) {
                    admissionBatch = publishStandardDownloadAdmissionBatch(
                        current = admissionBatch,
                        candidate = verified,
                        currentAuthorityGeneration = authorityGeneration,
                        isAuthorityCurrent = isAuthorityCurrent,
                    )
                }
            }
        } else {
            owner.invalidate()
            admissionBatch = null
        }
    }
    val rawState = owner.state
    val retryableUnresolved = admissionBatch?.let { batch ->
        (rawState as? PlaylistDownloadQualityState.Content)?.options?.let { options ->
            hasRetryableStandardUnresolved(options, batch.admissions)
        }
    } == true
    val state = if (rawState is PlaylistDownloadQualityState.Content &&
        rawState.request == request && rawState.tracks == listOf(song)
    ) {
        val currentAdmissions = admissionBatch?.currentAdmissions(
            options = rawState.options,
            currentAuthorityGeneration = authorityGeneration,
            isAuthorityCurrent = isAuthorityCurrent,
        )
        if (currentAdmissions == null) {
            PlaylistDownloadQualityState.Loading
        } else {
            rawState.copy(options = standardUpgradeOptions(
                rawState.options,
                downloadedResolvedQualities,
                completedRequestedQualities,
                activeRequestedQualities,
                currentAdmissions,
                vipPreparationSupported && authorityGeneration?.let(isAuthorityCurrent) == true,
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
        onRetry = {
            admissionAttemptGeneration++
            admissionBatch = null
            retryGeneration++
        },
        showContentRetry = isDownloadRootReady && (retryableUnresolved ||
            ((rawState as? PlaylistDownloadQualityState.Content)?.options?.let { options ->
                options.isNotEmpty() && options.none { it.enabled }
            } == true)),
        onConfirm = {
            val (songs, quality) = standardDownloadConfirmation(
                request = request,
                state = state,
                chosenQuality = selectedQuality,
                tracks = listOf(song),
                admissionBatch = admissionBatch,
                currentAuthorityGeneration = authorityGeneration,
                isAuthorityCurrent = isAuthorityCurrent,
                vipPreparationSupported = vipPreparationSupported,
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

internal fun isCurrentStandardAdmissionAttempt(attempt: Int, latestAttempt: Int): Boolean =
    attempt == latestAttempt

internal fun hasRetryableStandardUnresolved(
    options: List<PlaylistDownloadOption>,
    admissions: Map<AudioQuality, StandardDownloadQualityAdmission>,
): Boolean = options.any { option ->
    option.downloadAccess != null &&
        option.downloadAccess !is DownloadAccess.Unavailable &&
        option.downloadAccess != DownloadAccess.Unresolved &&
        admissions[option.quality] == StandardDownloadQualityAdmission.Unresolved
}

internal suspend fun verifyStandardDownloadAdmissions(
    song: Song,
    options: List<PlaylistDownloadOption>,
    repository: StandardDownloadAdmissionRepository,
    authorityGeneration: StandardDownloadAuthorityGeneration? = null,
    isAuthorityCurrent: (StandardDownloadAuthorityGeneration) -> Boolean = { false },
): StandardDownloadAdmissionBatch {
    val admissions = buildMap {
        for (option in options) {
            val admission = when (val access = option.downloadAccess) {
                DownloadAccess.Free -> try {
                    repository.verify(song, option.quality)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    StandardDownloadQualityAdmission.Unresolved
                }

                DownloadAccess.VipRequired,
                DownloadAccess.AuthRequired,
                DownloadAccess.ExactSourceCandidate,
                -> if (authorityGeneration?.let(isAuthorityCurrent) == true) {
                    try {
                        repository.verify(song, option.quality)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        StandardDownloadQualityAdmission.Unresolved
                    }
                } else {
                    StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired)
                }

                is DownloadAccess.Unavailable -> StandardDownloadQualityAdmission.Restricted(access)
                DownloadAccess.Unresolved -> StandardDownloadQualityAdmission.Restricted(DownloadAccess.Unresolved)
                null -> StandardDownloadQualityAdmission.NotAdvertised
            }
            put(option.quality, admission)
        }
    }
    val verified = StandardDownloadAdmissionBatch(authorityGeneration, admissions)
    return if (verified.hasCurrentRestrictedAuthority(isAuthorityCurrent)) {
        verified
    } else {
        verified.withRestrictedAdmissionsRevoked(options)
    }
}

internal fun StandardDownloadAdmissionBatch.currentAdmissions(
    options: List<PlaylistDownloadOption>,
    currentAuthorityGeneration: StandardDownloadAuthorityGeneration?,
    isAuthorityCurrent: (StandardDownloadAuthorityGeneration) -> Boolean,
): Map<AudioQuality, StandardDownloadQualityAdmission> =
    if (authorityGeneration == currentAuthorityGeneration && hasCurrentRestrictedAuthority(isAuthorityCurrent)) {
        admissions
    } else {
        withRestrictedAdmissionsRevoked(options).admissions
    }

internal fun publishStandardDownloadAdmissionBatch(
    current: StandardDownloadAdmissionBatch?,
    candidate: StandardDownloadAdmissionBatch,
    currentAuthorityGeneration: StandardDownloadAuthorityGeneration?,
    isAuthorityCurrent: (StandardDownloadAuthorityGeneration) -> Boolean,
): StandardDownloadAdmissionBatch? {
    if (candidate.authorityGeneration != currentAuthorityGeneration) return current
    if (candidate.authorityGeneration != null &&
        !candidate.hasCurrentRestrictedAuthority(isAuthorityCurrent)
    ) {
        return if (current?.authorityGeneration != null &&
            current.authorityGeneration != candidate.authorityGeneration
        ) current else candidate
    }
    return candidate
}

internal fun standardDownloadConfirmation(
    request: PlaylistDownloadRequest,
    state: PlaylistDownloadQualityState,
    chosenQuality: AudioQuality?,
    tracks: List<Song>,
    admissionBatch: StandardDownloadAdmissionBatch?,
    currentAuthorityGeneration: StandardDownloadAuthorityGeneration?,
    isAuthorityCurrent: (StandardDownloadAuthorityGeneration) -> Boolean,
    vipPreparationSupported: Boolean = false,
): Pair<List<Song>, AudioQuality>? {
    val confirmation = playlistDownloadConfirmation(request, state, chosenQuality, tracks) ?: return null
    val quality = confirmation.second
    val batch = admissionBatch ?: return null
    val admission = batch.admissions[quality]
    val access = (state as? PlaylistDownloadQualityState.Content)
        ?.options
        ?.firstOrNull { it.quality == quality }
        ?.downloadAccess
    val isPreparingVip = vipPreparationSupported &&
        quality in setOf(AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes) &&
        access == DownloadAccess.VipRequired &&
        admission !is StandardDownloadQualityAdmission.Authorized &&
        (admission == StandardDownloadQualityAdmission.Unresolved ||
            (admission is StandardDownloadQualityAdmission.Restricted &&
                admission.access == DownloadAccess.VipRequired))
    if (admission !is StandardDownloadQualityAdmission.Authorized && !isPreparingVip) return null
    val requiresCurrentSession = (admission as? StandardDownloadQualityAdmission.Authorized)
        ?.authorityScope == DownloadSourceAuthorityScope.CurrentAccountSession ||
        access == DownloadAccess.VipRequired || access == DownloadAccess.AuthRequired ||
        access == DownloadAccess.ExactSourceCandidate
    if (requiresCurrentSession &&
        (batch.authorityGeneration != currentAuthorityGeneration ||
            !batch.hasCurrentRestrictedAuthority(isAuthorityCurrent))
    ) return null
    return confirmation
}

private fun StandardDownloadAdmissionBatch.hasCurrentRestrictedAuthority(
    isAuthorityCurrent: (StandardDownloadAuthorityGeneration) -> Boolean,
): Boolean = authorityGeneration?.let(isAuthorityCurrent) == true

private fun StandardDownloadAdmissionBatch.withRestrictedAdmissionsRevoked(
    options: List<PlaylistDownloadOption>,
): StandardDownloadAdmissionBatch = copy(
    admissions = admissions.mapValues { (quality, admission) ->
        val access = options.firstOrNull { it.quality == quality }?.downloadAccess
        if (access == DownloadAccess.VipRequired || access == DownloadAccess.AuthRequired ||
            access == DownloadAccess.ExactSourceCandidate ||
            (admission as? StandardDownloadQualityAdmission.Authorized)?.authorityScope ==
            DownloadSourceAuthorityScope.CurrentAccountSession
        ) {
            StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired)
        } else {
            admission
        }
    },
)

/** Preserve absent and restricted capabilities as visible, disabled options. */
internal fun standardUpgradeOptions(
    advertised: List<PlaylistDownloadOption>,
    downloadedResolvedQualities: Set<AudioQuality>,
    completedRequestedQualities: Set<AudioQuality> = emptySet(),
    activeRequestedQualities: Set<AudioQuality> = emptySet(),
    admissions: Map<AudioQuality, StandardDownloadQualityAdmission>,
    vipPreparationSupported: Boolean = false,
): List<PlaylistDownloadOption> {
    val ranking = AudioQuality.providerRequestable
    val bestIndex = downloadedResolvedQualities.map(ranking::indexOf).filter { it >= 0 }.maxOrNull() ?: -1
    return ranking.map { quality ->
        val existing = advertised.firstOrNull { it.quality == quality }
        val admission = admissions[quality]
        val canPrepareVip = vipPreparationSupported && quality != AudioQuality.Standard &&
            existing?.downloadAccess == DownloadAccess.VipRequired &&
            (admission == StandardDownloadQualityAdmission.Unresolved ||
                (admission is StandardDownloadQualityAdmission.Restricted &&
                    admission.access == DownloadAccess.VipRequired))
        val index = ranking.indexOf(quality)
        val reason = when {
            quality in activeRequestedQualities -> "该音质已有进行中的下载任务，请在下载管理中查看"
            quality in completedRequestedQualities && quality !in downloadedResolvedQualities ->
                "该请求曾降级为其他音质，需先管理原完成记录"
            quality in downloadedResolvedQualities -> "该音质已下载"
            index <= bestIndex -> "已有更高音质的本地文件"
            existing == null -> "未提供可验证的下载资源或权限"
            admission is StandardDownloadQualityAdmission.Authorized -> null
            canPrepareVip -> null
            admission is StandardDownloadQualityAdmission.Fallback ->
                "Provider 未验证所选音质，实际只解析到 " + playlistDownloadQualityLabel(admission.resolvedQuality)
            admission is StandardDownloadQualityAdmission.Restricted -> when (val access = admission.access) {
                DownloadAccess.AuthRequired -> "需要登录或重新验证下载授权"
                DownloadAccess.VipRequired -> "当前账户的会员下载授权尚未通过验证"
                DownloadAccess.ExactSourceCandidate -> "等待当前会员账号的精确取源验证"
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
            label = if (canPrepareVip && reason == null) "${playlistDownloadQualityLabel(quality)} · 会员确认后准备" else
                (existing?.label ?: playlistDownloadQualityLabel(quality)),
            estimatedBytes = exactBytes,
            enabled = reason == null,
            unavailableReason = reason,
        )
    }
}
