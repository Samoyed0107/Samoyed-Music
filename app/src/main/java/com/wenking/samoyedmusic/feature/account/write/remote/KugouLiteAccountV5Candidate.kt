package com.wenking.samoyedmusic.feature.account.write.remote

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.LITE_V5_CREATE_OWNED_CANDIDATE_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V5_SAVE_PLAYLIST_CANDIDATE_CONTRACT

/**
 * Fixed-open-source V5 candidate only. It is not a production Provider contract.
 * Current live acceptance, response identity and 11440-vs-11590 remain independently gated.
 */
internal data class LiteV5CreateOwnedCandidate(
    val name: String,
    val providerPrivateFlag: Int,
) {
    init {
        require(name.isNotBlank())
        require(providerPrivateFlag in 0..1)
    }
}

internal data class LiteV5SavedSourceIdentity(
    val canonicalPlaylist: RemoteCatalogRef,
    val creatorUserId: String,
    val sourceListId: String,
    val sourceGlobalId: String,
) {
    init {
        require(canonicalPlaylist.provider == RemoteCatalogProvider.Kugou)
        require(canonicalPlaylist.entityKind == RemoteCatalogEntityKind.Playlist)
        require(creatorUserId.isNotBlank())
        require(sourceListId.isNotBlank())
        require(sourceGlobalId.isNotBlank())
        require(canonicalPlaylist.nativeId == sourceGlobalId)
    }
}

internal data class LiteV5SavePlaylistCandidate(
    val name: String,
    val source: LiteV5SavedSourceIdentity,
) {
    init {
        require(name.isNotBlank())
    }
}

internal class KugouLiteAccountV5CandidateRequestFactory {
    fun createOwned(candidate: LiteV5CreateOwnedCandidate): AuthenticatedRequest =
        AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = LITE_V5_CREATE_OWNED_CANDIDATE_CONTRACT.purpose,
            endpoint = LITE_V5_CREATE_OWNED_CANDIDATE_CONTRACT.endpoint,
            method = "POST",
            body = JsonObject().apply {
                addProperty("total_ver", 0)
                addProperty("name", candidate.name)
                addProperty("type", 0)
                addProperty("source", 1)
                addProperty("is_pri", candidate.providerPrivateFlag)
                addProperty("from_shupinmv", 0)
            }.toString(),
        )

    fun savePlaylist(candidate: LiteV5SavePlaylistCandidate): AuthenticatedRequest =
        AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = LITE_V5_SAVE_PLAYLIST_CANDIDATE_CONTRACT.purpose,
            endpoint = LITE_V5_SAVE_PLAYLIST_CANDIDATE_CONTRACT.endpoint,
            method = "POST",
            body = JsonObject().apply {
                addProperty("total_ver", 0)
                addProperty("name", candidate.name)
                addProperty("type", 1)
                addProperty("source", 1)
                addProperty("is_pri", 0)
                addProperty("list_create_userid", candidate.source.creatorUserId)
                addProperty("list_create_listid", candidate.source.sourceListId)
                addProperty("list_create_gid", candidate.source.sourceGlobalId)
                addProperty("from_shupinmv", 0)
            }.toString(),
        )
}
