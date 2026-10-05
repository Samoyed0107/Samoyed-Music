package com.wenking.samoyedmusic.core.remote

internal enum class KugouNativeIdentityRole {
    MIX_SONG_ID,
    SONG_ID,
    ALBUM_ID,
    ALBUM_AUDIO_ID,
    AUDIO_ID,
    TRACK_ID,
    ARTIST_ID,
    VIDEO_ID,
    PLAYLIST_ID,
    FILE_ID,
    HASH,
}

internal data class KugouNativeIdentity(
    val role: KugouNativeIdentityRole,
    val value: String,
) {
    init {
        require(value.isNotBlank()) { "Kugou provider-native identity values must be nonblank." }
    }
}

internal data class KugouRemoteBinding(
    val provenance: KugouBackendProvenance,
    val nativeIdentity: KugouNativeIdentity,
)
