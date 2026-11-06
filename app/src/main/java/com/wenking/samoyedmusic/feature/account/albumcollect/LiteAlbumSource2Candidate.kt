package com.wenking.samoyedmusic.feature.account.albumcollect

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId

/**
 * Lite native source=2 Album identity derived from an exact single-author detail.
 * An Album ID is never its server-assigned Saved membership listid. The owner
 * separately reads fresh Root and claims one-shot authenticated mutation admission.
 */
data class LiteAlbumSource2Candidate(
    val nativeAlbumId: Long,
    val creatorAuthorId: Long,
    val title: String,
) {
    init {
        require(nativeAlbumId > 0)
        require(creatorAuthorId > 0)
        require(title.isNotBlank())
    }

    /** Lite native V4 source=2 request; Root supplies total_ver on dispatch. */
    fun proposalBody(totalVersion: Long): String = JsonObject().apply {
        require(totalVersion >= 0L)
        addProperty("total_ver", totalVersion)
        addProperty("name", title)
        addProperty("type", 1)
        addProperty("source", 2)
        addProperty("list_create_userid", creatorAuthorId)
        addProperty("list_create_listid", nativeAlbumId)
    }.toString()

    companion object {
        internal fun fromQualifiedDetail(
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
