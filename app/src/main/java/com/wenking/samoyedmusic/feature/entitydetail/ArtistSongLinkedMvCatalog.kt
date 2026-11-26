package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.normalizeKugouArtwork
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository

/**
 * Real provider-backed Song→MV relationships for the artist's currently loaded songs.
 * This is deliberately NOT represented as the complete provider Artist MV catalogue.
 */
internal data class ArtistLinkedMv(
    val video: Video,
    val songRef: RemoteCatalogRef,
    val artworkUrl: String?,
) {
    val playbackTarget: SongRowMvTarget get() = SongRowMvTarget(
        songRef = songRef,
        videoRef = video.remoteRef,
        video = video,
    )
}

/**
 * Resolve only canonical Kugou Song IDs already owned by the real Artist song listing.
 * Never fabricate MV IDs, fetch user favorites, or infer playback capability from artwork.
 * An actual Video identity can be shown before its playback rendition has been resolved.
 */
internal suspend fun loadArtistSongLinkedMvs(
    songs: List<Song>,
    repository: VideoRelationRepository,
): RemoteDataResult<List<ArtistLinkedMv>> {
    val songRefs = songs.mapNotNull { song ->
        RemoteCatalogRef.parseCanonicalId(song.id)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
    }.distinct()
    if (songRefs.isEmpty()) return RemoteDataResult.Success(emptyList())

    val result = linkedMapOf<RemoteCatalogRef, ArtistLinkedMv>()
    for (chunk in songRefs.chunked(40)) {
        val batch = when (val response = repository.loadRelations(chunk)) {
            is RemoteDataResult.Failure -> return response
            is RemoteDataResult.Success -> response.value
        }
        for (songRef in chunk) {
            for (relation in batch.relationsFor(songRef)) {
                if (relation.songRef != songRef ||
                    relation.videoRef.provider != RemoteCatalogProvider.Kugou ||
                    relation.videoRef.entityKind != RemoteCatalogEntityKind.Video
                ) return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

                val videoRef = relation.videoRef
                val video = batch.videoFor(videoRef)?.takeIf { it.remoteRef == videoRef } ?: continue
                result.putIfAbsent(
                    videoRef,
                    ArtistLinkedMv(
                        video = video,
                        songRef = songRef,
                        artworkUrl = normalizeKugouArtwork(batch.rawArtworkFor(relation)),
                    ),
                )
            }
        }
    }
    return RemoteDataResult.Success(result.values.toList())
}
