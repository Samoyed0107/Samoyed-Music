package com.wenking.samoyedmusic.feature.discover.remote

import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class KugouDiscoverSongMappingInput(
    val nativeId: String,
    val albumAudioId: String?,
    val title: String,
    val artist: String?,
    val album: String?,
    val hash: String?,
    val artworkUrl: String?,
    val durationMs: Long?,
    val artistRef: ArtistRef?,
)

internal fun mapKugouDiscoverSong(input: KugouDiscoverSongMappingInput): Song? {
    val nativeId = input.nativeId.trim().takeIf(String::isNotEmpty) ?: return null
    val title = input.title.trim().takeIf(String::isNotEmpty) ?: return null
    val durationMs = input.durationMs?.also { if (it < 0L) return null }
    val artist = input.artist?.trim()?.takeIf(String::isNotEmpty) ?: input.artistRef?.name.orEmpty()
    return Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId).canonicalId(),
        hash = input.hash?.trim()?.takeIf(String::isNotEmpty),
        title = title,
        artist = artist,
        album = input.album?.trim()?.takeIf(String::isNotEmpty),
        artworkUrl = normalizeKugouDiscoverArtwork(input.artworkUrl),
        durationMs = durationMs,
        quality = AudioQuality.Unknown,
        playbackAccess = PlaybackAccess.Unresolved,
        artistRef = input.artistRef,
        providerAlbumAudioId = input.albumAudioId?.takeIf { it.toLongOrNull()?.let { id -> id > 0L } == true },
    )
}

internal fun kugouDiscoverArtistRef(nativeId: String?, name: String?): ArtistRef? {
    val id = nativeId?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val display = name?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return ArtistRef(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, id).canonicalId(),
        name = display,
    )
}

internal fun normalizeKugouDiscoverArtwork(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val url = source.replace("{size}", "400").toHttpUrlOrNull() ?: return null
    return when {
        url.isHttps -> url.toString()
        url.host.equals("kugou.com", ignoreCase = true) || url.host.endsWith(".kugou.com", ignoreCase = true) ->
            url.newBuilder().scheme("https").build().toString()
        else -> null
    }
}
