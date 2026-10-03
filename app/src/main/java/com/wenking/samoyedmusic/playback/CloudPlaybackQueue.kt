package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem

/** Display facts do not confer catalog identity or source authority. */
data class PlaybackPresentation(
    val title: String,
    val artist: String,
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long? = null,
    val artistRef: ArtistRef? = null,
    val playbackAccess: PlaybackAccess = PlaybackAccess.Unresolved,
    val artworkSeed: String = "$title:$artist",
) {
    companion object {
        fun from(song: Song) = PlaybackPresentation(song.title, song.artist, song.album,
            song.artworkUrl, song.durationMs, song.artistRef, song.playbackAccess, song.id)
    }
}

/** Only provider-native, durable file identity; membership provenance lives in the context. */
data class CloudPlaybackSourceRef(
    val providerHash: String,
    val audioId: String? = null,
    val albumAudioId: String? = null,
    val fileName: String? = null,
) {
    init { require(isValidCloudPlaybackHash(providerHash)) }
}

internal fun isValidCloudPlaybackHash(hash: String?): Boolean =
    hash != null && Regex("[0-9a-fA-F]{32}").matches(hash)

fun CloudProviderItem.toCloudPlaybackQueueEntryOrNull(): PlaybackQueueEntry? {
    val hash = providerHash?.takeIf(::isValidCloudPlaybackHash) ?: return null
    val song = canonicalSong
    return PlaybackQueueEntry(
        song = song,
        source = PlaybackQueueSource.PrivateMusicCloud,
        sourceContext = PlaybackSourceContext.PrivateMusicCloudResolution(
            membershipId, CloudPlaybackSourceRef(hash, audioId, albumAudioId, fileName),
        ),
        presentation = PlaybackPresentation(
            title = providerTitle?.takeIf(String::isNotBlank) ?: fileName?.takeIf(String::isNotBlank)
                ?: song?.title?.takeIf(String::isNotBlank) ?: "云盘歌曲",
            artist = providerArtist ?: song?.artist ?: "未知歌手",
            album = providerAlbum ?: song?.album,
            artworkUrl = song?.artworkUrl,
            durationMs = providerDurationMs?.takeIf { it >= 0L } ?: song?.durationMs?.takeIf { it >= 0L },
            artistRef = song?.artistRef,
        ),
    )
}
