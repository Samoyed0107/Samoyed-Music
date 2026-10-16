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
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository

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
    LaunchedEffect(owner, request, song, isDownloadRootReady, retryGeneration) {
        if (isDownloadRootReady) owner.load(request, listOf(song)) else owner.invalidate()
    }
    val rawState = owner.state
    val state = if (rawState is PlaylistDownloadQualityState.Content &&
        rawState.request == request && rawState.tracks == listOf(song)
    ) {
        rawState.copy(options = standardUpgradeOptions(
            rawState.options, downloadedResolvedQualities, completedRequestedQualities, activeRequestedQualities,
        ))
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

/** Preserve absent and restricted capabilities as visible, disabled options. */
internal fun standardUpgradeOptions(
    advertised: List<PlaylistDownloadOption>,
    downloadedResolvedQualities: Set<AudioQuality>,
    completedRequestedQualities: Set<AudioQuality> = emptySet(),
    activeRequestedQualities: Set<AudioQuality> = emptySet(),
): List<PlaylistDownloadOption> {
    val ranking = AudioQuality.providerRequestable
    val bestIndex = downloadedResolvedQualities.map(ranking::indexOf).filter { it >= 0 }.maxOrNull() ?: -1
    return ranking.map { quality ->
        val existing = advertised.firstOrNull { it.quality == quality }
        val index = ranking.indexOf(quality)
        val reason = when {
            quality in activeRequestedQualities -> "该音质已有进行中的下载任务，请在下载管理中查看"
            quality in completedRequestedQualities && quality !in downloadedResolvedQualities ->
                "该请求曾降级为其他音质，需先管理原完成记录"
            quality in downloadedResolvedQualities -> "该音质已下载"
            index <= bestIndex -> "已有更高音质的本地文件"
            existing == null -> "未提供可验证的下载资源或权限"
            existing.requiresPrivilege -> "需要经过验证的会员下载授权"
            !existing.enabled -> existing.unavailableReason ?: "当前音质不可用"
            else -> null
        }
        (existing ?: PlaylistDownloadOption(
            quality = quality,
            label = playlistDownloadQualityLabel(quality),
            estimatedBytes = null,
            requiresPrivilege = false,
        )).copy(enabled = reason == null, unavailableReason = reason)
    }
}
