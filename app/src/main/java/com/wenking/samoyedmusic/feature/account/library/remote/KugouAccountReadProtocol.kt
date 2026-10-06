package com.wenking.samoyedmusic.feature.account.library.remote

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose

internal val ACCOUNT_READ_PURPOSE = AuthenticatedRequestPurpose("account-read")

internal class KugouAccountReadRequestFactory(
    private val gson: Gson = Gson(),
) {
    fun playlists(page: Int, pageSize: Int): AuthenticatedRequest {
        requireRootPage(page, pageSize)
        return AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = ACCOUNT_READ_PURPOSE,
            endpoint = "/cloudlist.service/v8/get_all_list",
            method = "POST",
            query = mapOf("plat" to "1"),
            body = gson.toJson(
                JsonObject().apply {
                    addProperty("total_ver", 0)
                    addProperty("type", 2)
                    addProperty("page", page)
                    addProperty("pagesize", pageSize)
                },
            ),
        )
    }

    fun membership(
        providerListId: String,
        page: Int,
        pageSize: Int,
        snap: String? = null,
        providerType: Int,
    ): AuthenticatedRequest {
        val wireListId = requireNotNull(standardV5MembershipListIdOrNull(providerListId)) {
            "ACCOUNT-R V5 membership list identity must be a positive Int."
        }
        requireMembershipPage(page, pageSize)
        return AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = ACCOUNT_READ_PURPOSE,
            endpoint = "/cloudlist.service/v5/get_list_all_file",
            method = "POST",
            query = emptyMap(),
            body = gson.toJson(
                JsonObject().apply {
                    addProperty("listid", wireListId)
                    addProperty("type", providerType)
                    addProperty("page", page)
                    addProperty("pagesize", pageSize)
                    addProperty("area_code", "1")
                    snap?.let { addProperty("snap", it) }
                },
            ),
        )
    }

    private fun requireRootPage(page: Int, pageSize: Int) {
        require(page >= 1) { "ACCOUNT-R pages are one-based." }
        require(pageSize in 1..100) { "ACCOUNT-R root page size must remain bounded." }
    }

    private fun requireMembershipPage(page: Int, pageSize: Int) {
        require(page >= 1) { "ACCOUNT-R pages are one-based." }
        require(pageSize in 1..300) { "ACCOUNT-R page size must remain bounded." }
    }
}

internal fun standardV5MembershipListIdOrNull(providerListId: String): Int? {
    if (providerListId.isEmpty() || !providerListId.all(Char::isDigit)) return null
    return providerListId.toIntOrNull()?.takeIf { it > 0 }
}
