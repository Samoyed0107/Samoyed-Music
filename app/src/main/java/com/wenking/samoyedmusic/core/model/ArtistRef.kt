package com.wenking.samoyedmusic.core.model

/** Canonical artist identity used only when an entity can safely open shared Artist Detail. */
data class ArtistRef(
    val id: String,
    val name: String,
) {
    init {
        require(id.isNotBlank()) { "An artist reference requires a stable ID." }
        require(name.isNotBlank()) { "An artist reference requires a display name." }
    }
}
