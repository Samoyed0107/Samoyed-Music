package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadSection
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadTrack
import com.wenking.samoyedmusic.feature.localmusic.groupLocalAlbums
import com.wenking.samoyedmusic.feature.localmusic.groupLocalArtists
import com.wenking.samoyedmusic.feature.localmusic.tracksForAlbumCollection
import com.wenking.samoyedmusic.feature.localmusic.tracksForArtistCollection

/** Resolves production Local detail strictly from the current real Local projection. */
fun realLocalArtistDetail(
    id: String?,
    tracks: List<LocalDownloadTrack>,
): LocalArtistDetail? = groupLocalArtists(tracks)
    .firstOrNull { it.id == id }
    ?.let { collection ->
        LocalArtistDetail(
            id = collection.id,
            artist = collection.artist,
            tracks = tracksForArtistCollection(collection.id, tracks, LocalDownloadSection.Local),
        )
    }

fun realLocalAlbumDetail(
    id: String?,
    tracks: List<LocalDownloadTrack>,
): LocalAlbumDetail? = groupLocalAlbums(tracks)
    .firstOrNull { it.id == id }
    ?.let { collection ->
        LocalAlbumDetail(
            id = collection.id,
            title = collection.album,
            artist = collection.artist,
            year = "本地元数据",
            tracks = tracksForAlbumCollection(collection.id, tracks, LocalDownloadSection.Local),
        )
    }
