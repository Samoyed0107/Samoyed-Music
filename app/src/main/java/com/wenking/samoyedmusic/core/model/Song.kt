package com.wenking.samoyedmusic.core.model

data class Song(
    val id: String,
    val hash: String?,
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationMs: Long?,
    val quality: AudioQuality,
    val playbackAccess: PlaybackAccess,
    val artistRef: ArtistRef? = null,
    /** Provider AlbumAudioID used only by protocols that explicitly require that playback identity. */
    val providerAlbumAudioId: String? = null,
    /** Provider audio identity; distinct from canonical MixSongID and AlbumAudioID. */
    val providerAudioId: String? = null,
    /** Provider album identity used only when a playback protocol accepts a real catalog AlbumID. */
    val providerAlbumId: String? = null,
)

enum class AudioQuality {
    Standard,
    HighQuality,
    SuperQuality,
    HiRes,
    /** No evidence-backed quality tier is known; container/codec alone is not tier evidence. */
    Unknown,
    ;

    val isProviderRequestable: Boolean
        get() = this != Unknown

    companion object {
        /** Explicit provider/request tier order; Unknown must never enter remote quality selectors. */
        val providerRequestable: List<AudioQuality> = listOf(Standard, HighQuality, SuperQuality, HiRes)
    }
}

sealed interface PlaybackAccess {
    data object Free : PlaybackAccess
    data object VipRequired : PlaybackAccess
    data class Unavailable(val reason: String? = null) : PlaybackAccess
    data object Unresolved : PlaybackAccess
}
