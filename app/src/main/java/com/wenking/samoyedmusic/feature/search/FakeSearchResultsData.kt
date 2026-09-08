package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import java.util.Locale

object FakeSearchResultsData {
    private val whereIStandSongs = listOf(
        result(
            index = 1,
            title = "Where I Stand",
            artist = "Ashanti",
            album = "The Vault",
            quality = AudioQuality.HighQuality,
            qualityLabel = "HQ",
            durationMs = 251_000L,
        ),
        result(
            index = 2,
            title = "Where I Stand (Acoustic)",
            artist = "Ashanti",
            album = "The Vault (Deluxe)",
            quality = AudioQuality.SuperQuality,
            qualityLabel = "SQ",
            durationMs = 243_000L,
        ),
        result(
            index = 3,
            title = "Where I Stand (feat. Akon)",
            artist = "Ashanti",
            album = "The Declaration",
            quality = AudioQuality.HighQuality,
            qualityLabel = "HQ",
            durationMs = 255_000L,
        ),
        result(
            index = 4,
            title = "Where I Stand",
            artist = "Building 429",
            album = "Where I Stand - Single",
            quality = AudioQuality.HighQuality,
            qualityLabel = "HQ",
            durationMs = 227_000L,
        ),
        result(
            index = 5,
            title = "Where I Stand",
            artist = "Tristan Prettyman",
            album = "Cedar + Gold",
            quality = AudioQuality.SuperQuality,
            qualityLabel = "SQ",
            durationMs = 258_000L,
        ),
        result(
            index = 6,
            title = "Where I Stand (Stripped)",
            artist = "Switchfoot",
            album = "Where The Light Shines Through",
            quality = AudioQuality.HighQuality,
            qualityLabel = "HQ",
            durationMs = 261_000L,
        ),
        result(
            index = 7,
            title = "Where I Stand",
            artist = "Maren Morris",
            album = "HERO (Deluxe Edition)",
            quality = AudioQuality.SuperQuality,
            qualityLabel = "SQ",
            durationMs = 209_000L,
        ),
        result(
            index = 8,
            title = "Where I Stand",
            artist = "Hillsong UNITED",
            album = "Empires",
            quality = AudioQuality.HiRes,
            qualityLabel = "Hi-Res",
            durationMs = 333_000L,
        ),
        result(
            index = 9,
            title = "Where I Stand",
            artist = "Leeland",
            album = "Better Word (Deluxe)",
            quality = AudioQuality.SuperQuality,
            qualityLabel = "SQ",
            durationMs = 274_000L,
        ),
    )

    private val whereIStandResults = SearchSongResults(
        totalCount = 48,
        songs = whereIStandSongs,
    )

    fun resolve(query: String): SearchSongResults = when (normalize(query)) {
        "where i stand" -> whereIStandResults
        else -> SearchSongResults.Empty
    }

    private fun normalize(query: String): String = query
        .trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")

    private fun result(
        index: Int,
        title: String,
        artist: String,
        album: String,
        quality: AudioQuality,
        qualityLabel: String,
        durationMs: Long,
    ): SearchSongResult {
        val stableIndex = "%02d".format(Locale.ROOT, index)
        val song = Song(
            id = "search-where-i-stand-$stableIndex",
            hash = "fake-search-hash-$stableIndex",
            title = title,
            artist = artist,
            album = album,
            artworkUrl = null,
            durationMs = durationMs,
            quality = quality,
            playbackAccess = PlaybackAccess.Free,
        )
        return SearchSongResult(
            id = "result-where-i-stand-$stableIndex",
            song = song,
            albumTitle = album,
            qualityLabel = qualityLabel,
            artworkIdentity = "where-i-stand-art-$stableIndex",
        )
    }
}
