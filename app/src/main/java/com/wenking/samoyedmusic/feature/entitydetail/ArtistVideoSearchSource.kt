package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchVideoRepository
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchVideoResults
import com.wenking.samoyedmusic.feature.search.remote.normalizeKugouArtwork
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val ARTIST_VIDEO_SEARCH_PAGE_SIZE = 30
private const val ARTIST_VIDEO_SEARCH_MAX_PAGE = 50

/** Search is an actual remote candidate source; no claim it is a provider Artist/MV catalogue. */
internal data class ArtistVideoSearchPage(
    val items: List<SearchVideoResult>,
    val rawPageCount: Int,
    val totalSearchResults: Int,
    val hasMorePages: Boolean,
)

/**
 * Only rows tied to this exact canonical singer identity can be shown as singer matches.
 * If the provider omitted structured Singer IDs, an exact displayed singer-name match is
 * allowed as a search-level association (not a verified full official Artist catalogue).
 * A different structured Singer ID always wins over any coincidentally matching text.
 */
internal fun matchingArtistVideoSearchRows(
    artistCanonicalId: String,
    artistName: String,
    results: SearchVideoResults,
): List<SearchVideoResult> {
    val artist = RemoteCatalogRef.parseCanonicalId(artistCanonicalId)
        ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Artist }
        ?: return emptyList()
    val name = artistName.trim()
    if (name.isBlank()) return emptyList()
    return results.videos.filter { item ->
        val video = item.video
        if (video.remoteRef.provider != RemoteCatalogProvider.Kugou) return@filter false
        if (video.artistRefs.isNotEmpty()) {
            video.artistRefs.any { it.id == artist.canonicalId() }
        } else {
            video.artistDisplayNames.any { it.trim().equals(name, ignoreCase = true) }
        }
    }
}

internal suspend fun loadArtistVideoSearchPage(
    artistCanonicalId: String,
    artistName: String,
    page: Int,
    repository: SearchVideoRepository,
): RemoteDataResult<ArtistVideoSearchPage> {
    require(page in 1..ARTIST_VIDEO_SEARCH_MAX_PAGE)
    require(artistName.isNotBlank())
    return when (val result = repository.searchVideos(artistName, page)) {
        is RemoteDataResult.Failure -> result
        is RemoteDataResult.Success -> {
            val data = result.value
            RemoteDataResult.Success(
                ArtistVideoSearchPage(
                    items = matchingArtistVideoSearchRows(artistCanonicalId, artistName, data),
                    rawPageCount = data.videos.size,
                    totalSearchResults = data.totalCount,
                    hasMorePages = data.videos.isNotEmpty() &&
                        page < ARTIST_VIDEO_SEARCH_MAX_PAGE &&
                        page.toLong() * ARTIST_VIDEO_SEARCH_PAGE_SIZE < data.totalCount,
                ),
            )
        }
    }
}

internal fun mergeArtistVideoSearchRows(
    original: List<SearchVideoResult>,
    additions: List<SearchVideoResult>,
): List<SearchVideoResult> {
    val unique = LinkedHashMap<String, SearchVideoResult>()
    original.forEach { unique[it.video.id] = it }
    additions.forEach { candidate ->
        val previous = unique[candidate.video.id]
        unique[candidate.video.id] = if (previous == null) candidate else candidate.copy(
            relationArtworkUrl = candidate.relationArtworkUrl ?: previous.relationArtworkUrl,
            relatedSongRef = candidate.relatedSongRef ?: previous.relatedSongRef,
        )
    }
    return unique.values.toList()
}

/** Enrich covers independently, after the first Search page is already rendered. */
internal suspend fun enrichArtistVideoSearchArtwork(
    source: List<SearchVideoResult>,
    repository: VideoRelationRepository,
): List<SearchVideoResult> {
    val songs = source.mapNotNull(SearchVideoResult::relatedSongRef).distinct()
    if (songs.isEmpty()) return source
    val artwork = linkedMapOf<String, String>()
    for (songBatch in songs.chunked(40)) {
        val data = when (val response = repository.loadRelations(songBatch)) {
            is RemoteDataResult.Failure -> return source
            is RemoteDataResult.Success -> response.value
        }
        source.forEach { item ->
            val song = item.relatedSongRef?.takeIf(songBatch::contains) ?: return@forEach
            val matched = data.relationsFor(song).firstOrNull { it.videoRef == item.video.remoteRef }
                ?: return@forEach
            val url = normalizeKugouArtwork(data.rawArtworkFor(matched))
                ?.takeIf { it.toHttpUrlOrNull() != null }
            if (url != null) artwork[item.video.id] = url
        }
    }
    return source.map { item ->
        item.copy(relationArtworkUrl = artwork[item.video.id] ?: item.relationArtworkUrl)
    }
}
