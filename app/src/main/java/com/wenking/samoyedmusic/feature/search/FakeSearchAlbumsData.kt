package com.wenking.samoyedmusic.feature.search

import java.util.Locale

object FakeSearchAlbumsData {
    private val whereIStandResults = SearchAlbumResults(
        totalCount = 23,
        albums = listOf(
            album(
                index = 1,
                title = "Where I Stand",
                artist = "Alec Benjamin",
                releaseLabel = "2020",
                artworkIdentity = SearchAlbumArtworkIdentity.SkyPeak,
            ),
            album(
                index = 2,
                title = "The Vault",
                artist = "NF",
                releaseLabel = "2017",
                artworkIdentity = SearchAlbumArtworkIdentity.SilverVault,
            ),
            album(
                index = 3,
                title = "The Vault (Deluxe)",
                artist = "NF",
                releaseLabel = "2017-03-31",
                artworkIdentity = SearchAlbumArtworkIdentity.GoldVault,
            ),
            album(
                index = 4,
                title = "Where I Stand — Single",
                artist = "Maverick City Music",
                releaseLabel = "2021",
                artworkIdentity = SearchAlbumArtworkIdentity.Desert,
                songCount = 1,
                typeLabel = "单曲专辑",
            ),
            album(
                index = 5,
                title = "Where I Stand?",
                artist = "Hillsong UNITED",
                releaseLabel = "2019",
                artworkIdentity = SearchAlbumArtworkIdentity.MistyMountains,
            ),
            album(
                index = 6,
                title = "I Stand",
                artist = "Kirk Franklin",
                releaseLabel = "2011",
                artworkIdentity = SearchAlbumArtworkIdentity.SunsetRidge,
            ),
            album(
                index = 7,
                title = "Live From The Vault",
                artist = "NF",
                releaseLabel = "2018",
                artworkIdentity = SearchAlbumArtworkIdentity.LiveStage,
            ),
            album(
                index = 8,
                title = "Where I Stand",
                artist = "Kyle Lee",
                releaseLabel = "2016",
                artworkIdentity = SearchAlbumArtworkIdentity.Meadow,
            ),
            album(
                index = 9,
                title = "Where I Stand (Live)",
                artist = "BETHEL MUSIC",
                releaseLabel = "2021",
                artworkIdentity = SearchAlbumArtworkIdentity.Ocean,
            ),
            album(
                index = 10,
                title = "The Vault (Instrumentals)",
                artist = "NF",
                releaseLabel = "2017",
                artworkIdentity = SearchAlbumArtworkIdentity.InstrumentalFrame,
            ),
            album(
                index = 11,
                title = "Where I Stand",
                artist = "The Williams Brothers",
                releaseLabel = "2007",
                artworkIdentity = SearchAlbumArtworkIdentity.PaleSky,
            ),
            album(
                index = 12,
                title = "Where I Stand (Deluxe)",
                artist = "Cutts",
                releaseLabel = "2022",
                artworkIdentity = SearchAlbumArtworkIdentity.NightRange,
            ),
            album(
                index = 13,
                title = "This Is Where I Stand",
                artist = "Bryan & Katie Torwalt",
                releaseLabel = "2015",
                artworkIdentity = SearchAlbumArtworkIdentity.BlueHorizon,
            ),
            album(
                index = 14,
                title = "Where I Stand EP",
                artist = "Jo Dee Messina",
                releaseLabel = "2014",
                artworkIdentity = SearchAlbumArtworkIdentity.CityLights,
            ),
            album(
                index = 15,
                title = "The Ground I Stand On",
                artist = "Vertical Worship",
                releaseLabel = "2020",
                artworkIdentity = SearchAlbumArtworkIdentity.DawnHill,
            ),
        ),
    )

    fun resolve(query: String): SearchAlbumResults = when (normalize(query)) {
        "where i stand" -> whereIStandResults
        else -> SearchAlbumResults.Empty
    }

    fun findById(id: String): SearchAlbumResult? = whereIStandResults.albums.firstOrNull { it.id == id }

    private fun normalize(query: String): String = query
        .trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")

    private fun album(
        index: Int,
        title: String,
        artist: String,
        releaseLabel: String,
        artworkIdentity: SearchAlbumArtworkIdentity,
        songCount: Int = 8 + index,
        typeLabel: String? = null,
    ) = SearchAlbumResult(
        id = "search-album-where-i-stand-${"%02d".format(Locale.ROOT, index)}",
        title = title,
        artist = artist,
        releaseLabel = releaseLabel,
        artworkIdentity = artworkIdentity,
        songCount = songCount,
        typeLabel = typeLabel,
    )
}
