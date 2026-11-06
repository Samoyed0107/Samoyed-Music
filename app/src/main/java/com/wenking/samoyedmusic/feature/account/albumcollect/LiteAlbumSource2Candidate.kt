package com.wenking.samoyedmusic.feature.account.albumcollect

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId

/**
 * Independently qualified Lite Album source. Offline protocol candidate only.
 * An album ID is NOT its saved account membership listid; do not dispatch a
 * write from this type without a separately accepted Lite contract and Root proof.
 */
internal data class LiteAlbumSource2Candidate(
    val nativeAlbumId: Long,
    val creatorAuthorId: Long,
    val title: String,
) {
    init {
        require(nativeAlbumId > 0)
        require(creatorAuthorId > 0)
        require(title.isNotBlank())
    }

    /** Semantic parity with source=2 in KuGou's public API; no signer or gateway here. */
    fun proposalBody(): String = JsonObject().apply {
        addProperty("total_ver", 0)
        addProperty("name", title)
        addProperty("type", 1)
        addProperty("source", 2)
        addProperty("is_pri", 0)
        addProperty("list_create_userid", creatorAuthorId)
        addProperty("list_create_listid", nativeAlbumId)
        addProperty("list_create_gid", "")
        addProperty("from_shupinmv", 0)
    }.toString()

    companion object {
        fun fromQualifiedDetail(
            expectedAlbumId: LiteAlbumId,
            detail: LiteAlbumDetail,
        ): LiteAlbumSource2Candidate? {
            if (detail.albumId != expectedAlbumId) return null
            val title = detail.name?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val rawAuthors = detail.authors ?: return null
            val authors = rawAuthors.mapNotNull { author ->
                author.nativeAuthorId?.toLongOrNull()?.takeIf { it > 0 }
            }
            // Multiple creators, duplicated sources or missing IDs are ambiguous:
            // an artist display string is not a provider-native creator identity.
            if (authors.size != 1 || rawAuthors.size != 1) return null
            return LiteAlbumSource2Candidate(
                nativeAlbumId = expectedAlbumId.value,
                creatorAuthorId = authors.single(),
                title = title,
            )
        }
    }
}
