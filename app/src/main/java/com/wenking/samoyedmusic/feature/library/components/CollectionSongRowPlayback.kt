package com.wenking.samoyedmusic.feature.library.components

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.playback.PlayerUiState

enum class CollectionSongRowPlaybackResult {
    StartedSelectedSong,
    ToggledCurrentSong,
    IgnoredInvalidSelection,
}

/**
 * Canonical v1.4 row-body playback boundary.
 *
 * A current song always toggles the single root controller, regardless of which collection
 * originally supplied its queue. A non-current song adopts the caller's collection queue.
 */
fun dispatchCollectionSongRowPlayback(
    collectionQueue: List<Song>,
    selectedIndex: Int,
    playerState: PlayerUiState,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onToggleCurrentSong: () -> Unit,
): CollectionSongRowPlaybackResult {
    val selectedSong = collectionQueue.getOrNull(selectedIndex)
        ?: return CollectionSongRowPlaybackResult.IgnoredInvalidSelection

    return if (playerState.currentSong?.id == selectedSong.id) {
        onToggleCurrentSong()
        CollectionSongRowPlaybackResult.ToggledCurrentSong
    } else {
        onPlayQueue(collectionQueue, selectedIndex)
        CollectionSongRowPlaybackResult.StartedSelectedSong
    }
}
