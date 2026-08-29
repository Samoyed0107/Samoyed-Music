package com.kugouconcept.pad.core.model

enum class PlaylistOrigin {
    PersonalLibrary,
    DiscoverRecommendation,
    SearchResults,
    RecentPlayback,
}

data class PlaylistSummary(
    val id: String,
    val title: String,
    val songCount: Int?,
    val description: String?,
    val origin: PlaylistOrigin,
)
