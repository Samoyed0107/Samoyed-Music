package com.wenking.samoyedmusic.core.model

enum class PlaylistOrigin {
    PersonalLibrary,
    DiscoverRecommendation,
    SearchResults,
    RecentPlayback,
    RemoteCatalog,
}

enum class PlaylistWriteOwnership {
    OwnedWritable,
    ReadOnly,
    Unknown,
}

data class PlaylistSummary(
    val id: String,
    val title: String,
    val songCount: Int?,
    val description: String?,
    val origin: PlaylistOrigin,
    val writeOwnership: PlaylistWriteOwnership = PlaylistWriteOwnership.Unknown,
    val artworkUrl: String? = null,
)
