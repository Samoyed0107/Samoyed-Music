package com.wenking.samoyedmusic.core.model

import com.wenking.samoyedmusic.core.remote.KugouBackend

/**
 * Provider-backed Video identity and display metadata.
 *
 * Stage-1 fake video shells remain represented by [VideoEntity]. Provider-backed code must use
 * this type so a Song ID, rendition hash, source URL, or display text cannot become Video identity.
 */
data class Video(
    val remoteRef: RemoteCatalogRef,
    val title: String,
    val durationMs: Long?,
    val artistRefs: List<ArtistRef> = emptyList(),
    val artistDisplayNames: List<String> = emptyList(),
) {
    val id: String
        get() = remoteRef.canonicalId()

    val providerVideoId: String
        get() = remoteRef.nativeId

    init {
        require(remoteRef.entityKind == RemoteCatalogEntityKind.Video) {
            "A Video requires a canonical Video remote reference."
        }
        require(title.isNotBlank()) { "A Video requires a display title." }
        require(durationMs == null || durationMs >= 0L) {
            "Video durationMs must be null or non-negative."
        }
        require(artistRefs.distinctBy(ArtistRef::id).size == artistRefs.size) {
            "Canonical Video artist identities must be unique."
        }
        artistRefs.forEach { artistRef ->
            val remoteArtistRef = RemoteCatalogRef.parseCanonicalId(artistRef.id)
            require(
                remoteArtistRef?.entityKind == RemoteCatalogEntityKind.Artist &&
                    remoteArtistRef.provider == remoteRef.provider,
            ) {
                "Provider Video artist references must be canonical Artist identities from the same provider."
            }
        }
        require(artistDisplayNames.all(String::isNotBlank)) {
            "Video artist display names must be nonblank."
        }
    }
}

/** Stable identity for one provider-declared Song-to-Video relation. */
data class SongVideoRelationIdentity(
    val songRef: RemoteCatalogRef,
    val videoRef: RemoteCatalogRef,
)

/**
 * Provider relation metadata. Recommendation and ordering affect projection, never identity.
 */
data class SongVideoRelation(
    val songRef: RemoteCatalogRef,
    val videoRef: RemoteCatalogRef,
    val isRecommend: Boolean? = null,
    val providerOrder: Int? = null,
) {
    val identity: SongVideoRelationIdentity
        get() = SongVideoRelationIdentity(songRef, videoRef)

    init {
        require(songRef.entityKind == RemoteCatalogEntityKind.Song) {
            "A Song-to-Video relation requires a Song reference."
        }
        require(videoRef.entityKind == RemoteCatalogEntityKind.Video) {
            "A Song-to-Video relation requires a Video reference."
        }
        require(songRef.provider == videoRef.provider) {
            "A Song-to-Video relation must stay within one provider family."
        }
        require(providerOrder == null || providerOrder >= 0) {
            "Provider order must be null or non-negative."
        }
    }
}

/**
 * Selects the UI's primary MV target without altering or reducing the caller's full relation list.
 */
fun selectPrimaryVideoRef(
    relations: List<SongVideoRelation>,
    trustedMvdataVideoIdHint: String? = null,
): RemoteCatalogRef? {
    if (relations.isEmpty()) return null

    val songRef = relations.first().songRef
    require(relations.all { it.songRef == songRef }) {
        "Primary Video projection requires relations for exactly one Song."
    }

    if (relations.size == 1) return relations.single().videoRef

    relations.singleOrNull { it.isRecommend == true }?.let { return it.videoRef }

    trustedMvdataVideoIdHint
        ?.let { hint -> relations.firstOrNull { it.videoRef.nativeId == hint } }
        ?.let { return it.videoRef }

    return relations.minWithOrNull(
        compareBy<SongVideoRelation> { it.providerOrder ?: Int.MAX_VALUE }
            .thenBy { it.videoRef.canonicalId() },
    )?.videoRef
}

/**
 * Provider rendition metadata. Container and codec are deliberately separate; for example, MKV is
 * a container family and is never inferred to be a codec family.
 */
data class VideoRendition(
    val videoRef: RemoteCatalogRef,
    val providerFamily: RemoteCatalogProvider,
    val codecFamily: String? = null,
    val providerTier: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val bitrate: Long? = null,
    val filesize: Long? = null,
    val providerHash: String? = null,
    val containerFamily: String? = null,
    /** Download authority survives background execution independently of the selected UI backend. */
    val backend: KugouBackend = KugouBackend.STANDARD,
    /** Lite Search-to-Detail correlation evidence; never a rendition or Source hash substitute. */
    val liteSearchMvHash: String? = null,
) {
    init {
        require(videoRef.entityKind == RemoteCatalogEntityKind.Video) {
            "A Video rendition requires a Video reference."
        }
        require(providerFamily == videoRef.provider) {
            "A Video rendition must use the Video reference's provider family."
        }
        require(codecFamily == null || codecFamily.isNotBlank()) {
            "Video rendition codec family must be null or nonblank."
        }
        require(providerTier == null || providerTier.isNotBlank()) {
            "Video rendition provider tier must be null or nonblank."
        }
        require(width == null || width >= 0) {
            "Video rendition width must be null or non-negative."
        }
        require(height == null || height >= 0) {
            "Video rendition height must be null or non-negative."
        }
        require(bitrate == null || bitrate >= 0L) {
            "Video rendition bitrate must be null or non-negative."
        }
        require(filesize == null || filesize >= 0L) {
            "Video rendition filesize must be null or non-negative."
        }
        require(providerHash == null || providerHash.isNotBlank()) {
            "Video rendition provider hash must be null or nonblank."
        }
        require(containerFamily == null || containerFamily.isNotBlank()) {
            "Video rendition container family must be null or nonblank."
        }
    }
}
