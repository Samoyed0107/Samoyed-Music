package com.wenking.samoyedmusic.core.model

import com.wenking.samoyedmusic.core.remote.KugouBackend

/** Provider lookup evidence for lyrics. Identity domains remain independent by construction. */
data class LyricsLookupEvidence(
    val canonicalSongRef: RemoteCatalogRef?,
    val providerAlbumAudioId: String?,
    val hash: String?,
    val durationMs: Long?,
    val keyword: String?,
    val backend: KugouBackend = KugouBackend.STANDARD,
    val localMediaLocation: String? = null,
) {
    init {
        require(durationMs == null || durationMs >= 0L) { "Lyrics duration evidence must be non-negative." }
    }
}
