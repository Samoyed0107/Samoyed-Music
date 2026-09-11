package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import java.util.Locale

object FakeSearchPlaylistsData {
    private val whereIStandResults = listOf(
        result(1, creator = "Aurora", playCount = 32_000L),
        result(2, creator = "Luna", playCount = 28_000L),
        result(3, creator = "Mia", playCount = 16_000L),
        result(4, creator = "Leo", playCount = 24_000L),
        result(5, creator = "Night Owl", playCount = 19_000L),
        result(6, creator = "治愈集散地", playCount = 20_000L),
        result(7, creator = "Vinyl Room", playCount = 17_000L),
        result(8, creator = "Quiet Moments", playCount = 15_000L),
    )

    fun resolve(query: String): List<SearchPlaylistResult> = when (normalize(query)) {
        "where i stand" -> whereIStandResults
        else -> emptyList()
    }

    private fun normalize(query: String): String = query
        .trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")

    private fun result(
        index: Int,
        creator: String,
        playCount: Long,
    ): SearchPlaylistResult {
        val stableIndex = "%02d".format(Locale.ROOT, index)
        val playlistId = "search-playlist-where-i-stand-$stableIndex"
        return SearchPlaylistResult(
            playlist = requireNotNull(FakePlaylistCatalog.playlist(playlistId)),
            creator = creator,
            playCount = playCount,
            artworkIdentity = "search-playlist-art-$stableIndex",
        )
    }
}
