package com.wenking.samoyedmusic.feature.account.albumcollect

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId

/**
 * Lite native source=2 Album identity derived from an exact Provider detail.
 * An Album ID is never its server-assigned Saved membership listid. The owner
 * separately reads fresh Root and claims one-shot authenticated mutation admission.
 */
data class LiteAlbumSource2Candidate(
    val nativeAlbumId: Long,
    val creatorAuthorId: Long?,
    val title: String,
) {
    init {
        require(nativeAlbumId > 0)
        require(creatorAuthorId == null || creatorAuthorId > 0)
        require(title.isNotBlank())
    }

    /** Lite native V4 source=2 request; Root supplies total_ver on dispatch. */
    fun proposalBody(totalVersion: Long): String = JsonObject().apply {
        require(totalVersion >= 0L)
        addProperty("total_ver", totalVersion)
        addProperty("name", title)
        addProperty("type", 1)
        addProperty("source", 2)
        addProperty("is_pri", 0)
        creatorAuthorId?.let { addProperty("list_create_userid", it) }
        addProperty("list_create_listid", nativeAlbumId)
        addProperty("list_create_gid", "")
        addProperty("from_shupinmv", 0)
    }.toString()

    companion object {
        internal fun fromQualifiedDetail(
            expectedAlbumId: LiteAlbumId,
            detail: LiteAlbumDetail,
        ): LiteAlbumSource2Candidate? {
            if (detail.albumId != expectedAlbumId) return null
            val title = detail.name?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val authors = detail.authors.orEmpty().map { author ->
                author.nativeAuthorId?.toLongOrNull()?.takeIf { it > 0 }
            }
            // V4 upstream serializes an omitted creator when it is not supplied.
            // Keep a unique native identity; never choose one of several authors.
            val creator = authors.takeIf { it.isNotEmpty() && it.all { id -> id != null } }
                ?.distinct()?.singleOrNull()
            return LiteAlbumSource2Candidate(
                nativeAlbumId = expectedAlbumId.value,
                creatorAuthorId = creator,
                title = title,
            )
        }
    }
}
