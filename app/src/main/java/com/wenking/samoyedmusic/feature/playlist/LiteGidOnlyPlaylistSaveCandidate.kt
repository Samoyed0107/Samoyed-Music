package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.write.LitePlaylistSourceIdentity
import com.wenking.samoyedmusic.feature.account.write.verifiedLitePlaylistSourceIdentity
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult

enum class LiteGidOnlyPlaylistSaveUiState {
    NotSaved,
    PendingSave,
    ConfirmedSaved,
    Failed,
    Ambiguous,
    Unavailable,
}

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
): LitePlaylistSourceIdentity? =
    sourceGlobalId?.takeIf(String::isNotBlank)?.let { gid ->
        verifiedLitePlaylistSourceIdentity(creatorId, explicitSourceListId = null, sourceGlobalId = gid)
    }
