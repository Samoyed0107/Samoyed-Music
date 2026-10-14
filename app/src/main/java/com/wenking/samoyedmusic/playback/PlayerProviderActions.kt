package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance

/** Audio integration does not grant Standard-only Comments, Favorite, Download or navigation. */
internal fun PlayerUiState.standardPlayerProviderActionsAllowed(): Boolean =
    currentOccurrence?.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)

internal fun PlayerUiState.standardPlayerProviderSong(): Song? =
    currentSong.takeIf { standardPlayerProviderActionsAllowed() }
