package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Immutable
import com.wenking.samoyedmusic.core.model.PlaylistSummary

@Immutable
data class SearchPlaylistResult(
    val playlist: PlaylistSummary,
    val creator: String,
    val playCount: Int,
    val artworkIdentity: String,
)
