package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.write.LitePlaylistSourceIdentity
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult

/**
 * Single search-row-qualified, GID-only public playlist Save candidate.
 * A gid-only row cannot be routed as a specialid detail; save is independent of browse.
 */
data class LiteGidOnlyPlaylistSaveCandidate(
    val canonicalPlaylist: RemoteCatalogRef,
    val name: String,
    val source: LitePlaylistSourceIdentity,
    val qualifiedRowKey: String,
    val operationQuery: String,
) {
    companion object {
        fun fromQualifiedSearchRow(
            result: SearchPlaylistResult,
            qualifiedRowKey: String?,
            operationQuery: String,
        ): LiteGidOnlyPlaylistSaveCandidate? {
            if (result.detailActionEnabled ||
                qualifiedRowKey.isNullOrBlank() || operationQuery.isBlank() ||
                result.playlist.title.isBlank() || result.qualifiedLiteSelection != null
            ) return null
            val gid = result.sourceGlobalId ?: return null
            if (result.playlist.id != "lite-public-search-gid:$gid") return null
            val source = verifiedLitePlaylistSourceFromGid(result.creatorId, gid) ?: return null
            return LiteGidOnlyPlaylistSaveCandidate(
                canonicalPlaylist = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "gid:$gid",
                ),
                name = result.playlist.title,
                source = source,
                qualifiedRowKey = qualifiedRowKey,
                operationQuery = operationQuery,
            )
        }
    }
}

/** GID is structured provider-native source identity, not a browse specialid. */
internal fun verifiedLitePlaylistSourceFromGid(
    creatorId: String?,
    sourceGlobalId: String?,
): LitePlaylistSourceIdentity? {
    val author = creatorId?.toLongOrNull()?.takeIf { it > 0L } ?: return null
    val gid = sourceGlobalId
        ?.takeIf { it.length in 16..120 && Regex("collection_[0-9]+_[0-9]+_[0-9]+_[0-9]+").matches(it) }
        ?: return null
    val parts = gid.split('_')
    val authorFromGid = parts[2].toLongOrNull()?.takeIf { it > 0L } ?: return null
    val sourceListId = parts[3].toLongOrNull()?.takeIf { it > 0L } ?: return null
    if (authorFromGid != author) return null
    return LitePlaylistSourceIdentity(
        creatorUserId = author.toString(),
        sourceListId = sourceListId.toString(),
        sourceGlobalId = gid,
    )
}
