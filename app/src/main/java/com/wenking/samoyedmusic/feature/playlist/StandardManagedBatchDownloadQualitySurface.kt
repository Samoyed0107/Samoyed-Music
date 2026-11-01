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

/**
 * Standard multi-song request-intent surface shared by collection screens.
 *
 * Highest Known metadata never supplies the requested tier. Provider capabilities populate the
 * existing quality picker, then the user selects the tier that is submitted to Download.
 */
@Composable
fun StandardManagedBatchDownloadQualitySurface(
    songs: List<Song>,
    isDownloadRootReady: Boolean,
    repository: DownloadQualityCapabilityRepository,
    onConfirm: (List<Song>, AudioQuality) -> Unit,
    onDismiss: () -> Unit,
) {
    val distinctSongs = remember(songs) { songs.distinctBy(Song::id) }
    val ids = remember(distinctSongs) { distinctSongs.map(Song::id) }
    val request = remember(ids) {
        PlaylistDownloadRequest(PlaylistDownloadScope.Selection, ids)
    }
    val owner = remember(repository) {
        PlaylistDownloadQualityStateOwner(
            repository = repository,
            policy = PlaylistDownloadQualityPolicy.ProviderCapabilities,
        )
    }
    var retryGeneration by remember(ids) { mutableIntStateOf(0) }
    var selectedQuality by remember(ids) { mutableStateOf<AudioQuality?>(null) }

    LaunchedEffect(owner, request, distinctSongs, isDownloadRootReady, retryGeneration) {
        if (isDownloadRootReady) owner.load(request, distinctSongs) else owner.invalidate()
    }

    val state = owner.state
    LaunchedEffect(state) {
        if (state is PlaylistDownloadQualityState.Content &&
            state.options.none { option -> option.quality == selectedQuality && option.enabled }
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
                state.options.any { option -> option.quality == quality && option.enabled }
            ) {
                selectedQuality = quality
            }
        },
        onRetry = { retryGeneration++ },
        onConfirm = {
            val (confirmedSongs, quality) = playlistDownloadConfirmation(
                request = request,
                state = state,
                chosenQuality = selectedQuality,
                tracks = distinctSongs,
            ) ?: return@PlaylistDownloadQualitySurface
            owner.invalidate()
            onConfirm(confirmedSongs, quality)
        },
        onDismiss = {
            owner.invalidate()
            onDismiss()
        },
    )
}
