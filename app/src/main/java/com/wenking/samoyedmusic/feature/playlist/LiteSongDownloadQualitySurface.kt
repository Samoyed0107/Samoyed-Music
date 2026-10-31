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

    LaunchedEffect(owner, request, song, isDownloadRootReady, retryGeneration) {
        if (isDownloadRootReady) owner.load(request, listOf(song)) else owner.invalidate()
    }

    val rawState = owner.state
    val state = if (rawState is PlaylistDownloadQualityState.Content &&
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
            state.options.none { it.quality == selectedQuality && it.enabled }
        ) {
            selectedQuality = state.options.firstOrNull { it.enabled }?.quality
        }
    }

    PlaylistDownloadQualitySurface(
        request = request,
        state = state,
        selectedQuality = selectedQuality,
        windowWidthDp = LocalConfiguration.current.screenWidthDp,
        onQualitySelected = { quality ->
            if (state is PlaylistDownloadQualityState.Content &&
                state.options.any { it.quality == quality && it.enabled }
            ) {
                selectedQuality = quality
            }
        },
        onRetry = { retryGeneration += 1 },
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
