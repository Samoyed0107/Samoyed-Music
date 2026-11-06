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
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadQualityDurableState
import com.wenking.samoyedmusic.feature.download.DownloadTierCapabilityResult
import com.wenking.samoyedmusic.feature.download.ProgressiveDownloadQualityCapabilityRepository

/**
 * Reuses the playlist quality picker for one canonical Lite Song.
 * The parent owns the actual admission coroutine so dismissing this surface cannot cancel submission.
 */
@Composable
internal fun LiteSongDownloadQualitySurface(
    song: Song,
    isDownloadRootReady: Boolean,
    onConfirm: (Song, AudioQuality) -> Unit,
    onDismiss: () -> Unit,
    repository: DownloadQualityCapabilityRepository,
    durableQualityState: DownloadQualityDurableState = DownloadQualityDurableState(),
) {
    val request = remember(song.id) {
        PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(song.id))
    }
    val owner = remember(song.id, repository) {
        PlaylistDownloadQualityStateOwner(repository, PlaylistDownloadQualityPolicy.LiteSingleTruthful)
    }
    var retryGeneration by remember(song.id) { mutableIntStateOf(0) }
    var selectedQuality by remember(song.id) { mutableStateOf<AudioQuality?>(null) }
    var progressiveAttempt by remember(song.id) { mutableIntStateOf(0) }
    var progressiveResults by remember(song.id, repository) {
        mutableStateOf<Map<AudioQuality, DownloadTierCapabilityResult>>(emptyMap())
    }

    LaunchedEffect(owner, request, song, isDownloadRootReady, retryGeneration) {
        val attempt = ++progressiveAttempt
        progressiveResults = emptyMap()
        if (!isDownloadRootReady) {
            owner.invalidate()
            return@LaunchedEffect
        }
        val progressive = repository as? ProgressiveDownloadQualityCapabilityRepository
        val query = com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery.fromSong(song)
        if (progressive != null && query != null) {
            owner.invalidate()
            progressive.queryProgressive(query) { quality, result ->
                if (attempt == progressiveAttempt) {
                    progressiveResults = progressiveResults + (quality to result)
                }
            }
        } else {
            owner.load(request, listOf(song))
        }
    }

    val rawState = owner.state
    val progressiveRepository = repository is ProgressiveDownloadQualityCapabilityRepository
    val state = if (progressiveRepository && isDownloadRootReady) {
        PlaylistDownloadQualityState.Content(
            request,
            listOf(song),
            liteProgressiveQualityOptions(song, progressiveResults, durableQualityState),
        )
    } else if (rawState is PlaylistDownloadQualityState.Content &&
        rawState.request == request &&
        rawState.tracks == listOf(song)
    ) {
        rawState.copy(options = liteDurableQualityOptions(rawState.options, durableQualityState))
    } else if (rawState is PlaylistDownloadQualityState.Content) {
        PlaylistDownloadQualityState.Loading
    } else {
        rawState
    }

    LaunchedEffect(state) {
        if (state is PlaylistDownloadQualityState.Content &&
            state.options.none { it.quality == selectedQuality }
        ) {
            selectedQuality = state.options.firstOrNull { it.enabled }?.quality ?: state.options.firstOrNull()?.quality
        }
    }

    PlaylistDownloadQualitySurface(
        request = request,
        state = state,
        selectedQuality = selectedQuality,
        windowWidthDp = LocalConfiguration.current.screenWidthDp,
        onQualitySelected = { quality ->
            if (state is PlaylistDownloadQualityState.Content &&
                state.options.any { it.quality == quality }
            ) {
                selectedQuality = quality
            }
        },
        onRetry = { progressiveAttempt++; retryGeneration += 1 },
        showContentRetry = progressiveResults.values.any { it is DownloadTierCapabilityResult.Failed },
        allowPendingSelection = true,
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

internal fun liteProgressiveQualityOptions(
    song: Song,
    results: Map<AudioQuality, DownloadTierCapabilityResult>,
    durable: DownloadQualityDurableState,
): List<PlaylistDownloadOption> {
    val capabilities = results.values.mapNotNull {
        (it as? DownloadTierCapabilityResult.Available)?.capability
    }
    val resolved = playlistDownloadOptions(
        tracks = listOf(song),
        capabilitiesByTrackId = mapOf(song.id to capabilities),
        policy = PlaylistDownloadQualityPolicy.LiteSingleTruthful,
    ).associateBy(PlaylistDownloadOption::quality)
    val options = AudioQuality.providerRequestable.map { quality ->
        when (results[quality]) {
            is DownloadTierCapabilityResult.Available -> resolved.getValue(quality)
            DownloadTierCapabilityResult.Absent -> PlaylistDownloadOption(
                quality, playlistDownloadQualityLabel(quality), null, quality != AudioQuality.Standard,
                downloadAccess = null, enabled = false,
                unavailableReason = "Provider 未提供该音质的可验证资源",
            )
            is DownloadTierCapabilityResult.Failed -> PlaylistDownloadOption(
                quality, playlistDownloadQualityLabel(quality), null, quality != AudioQuality.Standard,
                downloadAccess = null, enabled = false,
                unavailableReason = "该音质验证失败，可重试",
            )
            null -> PlaylistDownloadOption(
                quality, playlistDownloadQualityLabel(quality), null, quality != AudioQuality.Standard,
                downloadAccess = null, enabled = false,
                unavailableReason = "正在验证该音质的下载权限…",
            )
        }
    }
    return liteDurableQualityOptions(options, durable)
}

internal fun liteDurableQualityOptions(
    advertised: List<PlaylistDownloadOption>,
    durable: DownloadQualityDurableState,
): List<PlaylistDownloadOption> = advertised.map { option ->
    val durableReason = when (option.quality) {
        in durable.activeRequestedQualities -> "该音质已有进行中的下载任务，请在下载管理中查看"
        in durable.completedRequestedQualities -> "该音质已下载"
        in durable.completedResolvedQualities -> "该音质已下载"
        else -> null
    }
    option.copy(
        enabled = option.enabled && durableReason == null,
        unavailableReason = durableReason ?: option.unavailableReason,
    )
}
