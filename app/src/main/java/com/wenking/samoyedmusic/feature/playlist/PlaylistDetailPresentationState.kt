package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState

/**
 * Route-scoped, non-destructive presentation state for shared playlist detail surfaces.
 *
 * Selection, confirmations, pending downloads and SongAction requests intentionally do not live
 * here: Activity recreation or a temporary Loading projection must never re-authorize an old
 * destructive target.
 */
class PlaylistDetailPresentationState private constructor(
    initialSearchState: CollectionSearchState,
    initialSelectedSortOptionId: String?,
) {
    val searchState: MutableState<CollectionSearchState> = mutableStateOf(initialSearchState)
    val selectedSortOptionId: MutableState<String?> = mutableStateOf(initialSelectedSortOptionId)

    companion object {
        fun create(): PlaylistDetailPresentationState =
            PlaylistDetailPresentationState(CollectionSearchState(), null)

        val Saver: Saver<PlaylistDetailPresentationState, List<String>> = Saver(
            save = { state ->
                listOf(
                    state.searchState.value.isActive.toString(),
                    state.searchState.value.query,
                    state.selectedSortOptionId.value.orEmpty(),
                )
            },
            restore = { saved ->
                PlaylistDetailPresentationState(
                    initialSearchState = CollectionSearchState(
                        isActive = saved.getOrNull(0) == "true",
                        query = saved.getOrNull(1).orEmpty(),
                    ),
                    initialSelectedSortOptionId = saved.getOrNull(2)?.takeIf(String::isNotBlank),
                )
            },
        )
    }
}

@Composable
internal fun rememberPlaylistDetailPresentationState(
    scopeIdentity: String,
): PlaylistDetailPresentationState = rememberSaveable(
    scopeIdentity,
    saver = PlaylistDetailPresentationState.Saver,
) {
    PlaylistDetailPresentationState.create()
}

@Composable
internal fun rememberPlaylistDetailListState(
    scopeIdentity: String,
): LazyListState = rememberSaveable(
    scopeIdentity,
    saver = LazyListState.Saver,
) {
    LazyListState()
}
