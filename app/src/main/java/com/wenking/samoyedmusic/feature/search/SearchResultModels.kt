package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Immutable
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song

@Immutable
data class SearchSongResult(
    val id: String,
    val song: Song,
    val albumTitle: String?,
    val qualityLabel: String?,
    val artworkIdentity: String,
    val providerMetadata: SearchSongProviderMetadata? = null,
)

@Immutable
data class SearchSongProviderMetadata(
    val mixSongId: String,
    val providerSongId: String?,
    val albumId: String?,
    val fileHash: String?,
    val highQualityFileHash: String?,
    val superQualityFileHash: String?,
    val privilege: Int?,
)

@Immutable
data class SearchSongResults(
    val totalCount: Int,
    val songs: List<SearchSongResult>,
) {
    init {
        require(totalCount >= songs.size)
    }

    companion object {
        val Empty = SearchSongResults(totalCount = 0, songs = emptyList())
    }
}

internal fun remoteArtistTargetFor(result: SearchSongResult): ArtistRef? {
    val artistRef = result.song.artistRef ?: return null
    val catalogRef = RemoteCatalogRef.parseCanonicalId(artistRef.id) ?: return null
    return artistRef.takeIf {
        catalogRef.provider == RemoteCatalogProvider.Kugou &&
            catalogRef.entityKind == RemoteCatalogEntityKind.Artist
    }
}

internal data class SearchPlaybackRequest(
    val queue: List<Song>,
    val startIndex: Int,
)

internal fun searchPlaybackRequest(
    results: List<SearchSongResult>,
    startIndex: Int,
): SearchPlaybackRequest? {
    if (results.isEmpty() || startIndex !in results.indices) return null
    return SearchPlaybackRequest(
        queue = results.map(SearchSongResult::song),
        startIndex = startIndex,
    )
}
