package com.kugouconcept.pad.core.model

enum class VideoQuality(val label: String) {
    P720("720P"),
    P1080("1080P"),
    P2K("2K"),
}

/** Canonical Stage-1 MV/video entity shared by every video entry surface. */
data class VideoEntity(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkIdentity: String,
    val ownedShareUrl: String? = null,
    val availableQualities: List<VideoQuality>,
    val defaultQuality: VideoQuality? = availableQualities.lastOrNull(),
    val artistRef: ArtistRef? = null,
) {
    init {
        require(id.isNotBlank()) { "A video entity requires a stable ID." }
        require(availableQualities.distinct().size == availableQualities.size) {
            "Video quality capabilities must be unique."
        }
        require(defaultQuality == null || defaultQuality in availableQualities) {
            "Default quality must be available for the video."
        }
    }
}
