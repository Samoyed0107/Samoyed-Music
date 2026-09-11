package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.discover.remote.defaultKugouDiscoverPlaylistRepository
import java.util.Locale

internal const val DISCOVER_LANDING_PLAYLIST_LIMIT = 6

data class DiscoverPlaylistRecommendation(
    val playlist: PlaylistSummary,
    val artworkUrl: String?,
    val creatorName: String?,
    val creatorId: String?,
    val playCount: Long?,
) {
    val id: String get() = playlist.id
    val title: String get() = playlist.title
    val subtitle: String get() = creatorName ?: playlist.description.orEmpty()
    val playCountLabel: String? get() = formatDiscoverPlaylistPlayCount(playCount)
}

fun interface DiscoverPlaylistRecommendationRepository {
    suspend fun loadRecommendations(): RemoteDataResult<List<DiscoverPlaylistRecommendation>>
}

internal fun defaultDiscoverPlaylistRecommendationRepository(): DiscoverPlaylistRecommendationRepository =
    defaultKugouDiscoverPlaylistRepository()

internal fun landingDiscoverPlaylistRecommendations(
    recommendations: List<DiscoverPlaylistRecommendation>,
): List<DiscoverPlaylistRecommendation> = recommendations.take(DISCOVER_LANDING_PLAYLIST_LIMIT)

internal fun formatDiscoverPlaylistPlayCount(playCount: Long?): String? = when {
    playCount == null -> null
    playCount >= 10_000L -> "%.1f万".format(Locale.ROOT, playCount / 10_000.0)
    else -> playCount.toString()
}
