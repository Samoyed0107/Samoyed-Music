package com.kugouconcept.pad.feature.search

import androidx.compose.runtime.Immutable
import com.kugouconcept.pad.core.model.PlaylistSummary

@Immutable
data class SearchPlaylistResult(
    val playlist: PlaylistSummary,
    val creator: String,
    val playCount: Int,
    val artworkIdentity: String,
)
