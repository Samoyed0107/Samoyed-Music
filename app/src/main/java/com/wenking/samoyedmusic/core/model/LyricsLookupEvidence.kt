package com.wenking.samoyedmusic.core.model

/** Provider lookup evidence for lyrics. Identity domains remain independent by construction. */
data class LyricsLookupEvidence(
    val canonicalSongRef: RemoteCatalogRef?,
    val providerAlbumAudioId: String?,
    val hash: String?,
    val durationMs: Long?,
    val keyword: String?,
) {
    init {
        require(durationMs == null || durationMs >= 0L) { "Lyrics duration evidence must be non-negative." }
    }
}
