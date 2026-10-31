package com.wenking.samoyedmusic.feature.account.purchased

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose

internal val PURCHASED_READ_PURPOSE = AuthenticatedRequestPurpose("purchased-read")
internal const val PURCHASED_SONGS_PATH = "/openapi/copyright/v1/audio/get_goods"
internal const val PURCHASED_ALBUMS_PATH = "/openapi/v1/copyright/get_album_goods"
internal const val PURCHASED_SONGS_TID = "480"
internal const val PURCHASED_ALBUMS_TID = "508"

internal fun purchasedTidFor(endpoint: String): String = when (endpoint) {
    PURCHASED_SONGS_PATH -> PURCHASED_SONGS_TID
    PURCHASED_ALBUMS_PATH -> PURCHASED_ALBUMS_TID
    else -> error("Unsupported Purchased endpoint.")
}

internal class KugouPurchasedReadRequestFactory {
    fun songs(page: Int, pageSize: Int, backend: KugouBackend): AuthenticatedRequest =
        request(PURCHASED_SONGS_PATH, page, pageSize, backend)

    fun albums(page: Int, pageSize: Int, backend: KugouBackend): AuthenticatedRequest =
        request(PURCHASED_ALBUMS_PATH, page, pageSize, backend)

    private fun request(endpoint: String, page: Int, pageSize: Int, backend: KugouBackend): AuthenticatedRequest {
        require(page > 0)
        require(pageSize in 1..100)
        return AuthenticatedRequest(
            backend = backend,
            purpose = PURCHASED_READ_PURPOSE,
            endpoint = endpoint,
            method = "POST",
            query = emptyMap(),
            body = JsonObject().apply {
                addProperty("page", page)
                addProperty("pagesize", pageSize)
            }.toString(),
        )
    }
}
