package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Immutable
import com.wenking.samoyedmusic.core.model.ArtistRef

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
    val artist: String?,
    val artistRef: ArtistRef? = null,
    val artworkUrl: String? = null,
    val releaseLabel: String? = null,
    val songCount: Int? = null,
    val artworkIdentity: SearchAlbumArtworkIdentity? = null,
    val typeLabel: String? = null,
)

@Immutable
data class SearchAlbumResults(
    val totalCount: Int,
    val albums: List<SearchAlbumResult>,
) {
    init {
        require(totalCount >= albums.size)
        require(albums.distinctBy(SearchAlbumResult::id).size == albums.size)
    }

    companion object {
        val Empty = SearchAlbumResults(totalCount = 0, albums = emptyList())
    }
}
