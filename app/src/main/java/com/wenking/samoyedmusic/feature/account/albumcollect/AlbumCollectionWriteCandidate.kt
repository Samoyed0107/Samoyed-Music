package com.wenking.samoyedmusic.feature.account.albumcollect

import com.google.gson.JsonObject

/** Standard V5 source=2 Album request; the upstream creator field is optional. */
internal data class AlbumCollectV5Candidate(
    val albumCatalogId: Long,
    val artistProviderId: Long?,
    val albumName: String,
) {
    init {
        require(albumCatalogId > 0L)
        require(artistProviderId == null || artistProviderId > 0L)
        require(albumName.isNotBlank())
    }

    fun semanticBody(): String = JsonObject().apply {
        addProperty("total_ver", 0)
        addProperty("name", albumName)
        addProperty("type", 1)
        addProperty("source", 2)
        addProperty("is_pri", 0)
        artistProviderId?.let { addProperty("list_create_userid", it) }
        addProperty("list_create_listid", albumCatalogId)
        addProperty("list_create_gid", "")
        addProperty("from_shupinmv", 0)
    }.toString()
}

/**
 * V2 candidate consumes Account Membership listid, NEVER source Catalog Album ID.
 * A caller must first prove an exact source=2 mapping using a real fixture.
 */
internal data class AlbumUncollectV2Candidate(
    val providerMembershipListId: Long,
    val accountTotalVersion: Long,
    val providerType: Int,
) {
    init {
        require(providerMembershipListId > 0L)
        require(accountTotalVersion >= 0L)
        require(providerType >= 0)
    }

    fun semanticBody(): String = JsonObject().apply {
        addProperty("listid", providerMembershipListId)
        addProperty("total_ver", accountTotalVersion)
        addProperty("type", providerType)
    }.toString()
}
