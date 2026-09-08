package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Immutable

@Immutable
enum class SearchAlbumArtworkIdentity {
    SkyPeak,
    SilverVault,
    GoldVault,
    Desert,
    MistyMountains,
    SunsetRidge,
    LiveStage,
    Meadow,
    Ocean,
    InstrumentalFrame,
    PaleSky,
    NightRange,
    BlueHorizon,
    CityLights,
    DawnHill,
}

@Immutable
data class SearchAlbumResult(
    val id: String,
    val title: String,
    val artist: String,
    val releaseLabel: String,
    val artworkIdentity: SearchAlbumArtworkIdentity,
    val songCount: Int,
    val typeLabel: String? = null,
)

@Immutable
data class SearchAlbumResults(
    val totalCount: Int,
    val albums: List<SearchAlbumResult>,
) {
    init {
        require(totalCount >= albums.size)
    }

    companion object {
        val Empty = SearchAlbumResults(totalCount = 0, albums = emptyList())
    }
}
