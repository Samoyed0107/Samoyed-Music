package com.wenking.samoyedmusic.feature.account.library.remote

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose

internal val ACCOUNT_READ_PURPOSE = AuthenticatedRequestPurpose("account-read")

internal class KugouAccountReadRequestFactory(
    private val gson: Gson = Gson(),
) {
    fun playlists(page: Int, pageSize: Int): AuthenticatedRequest {
        requirePage(page, pageSize)
        return AuthenticatedRequest(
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

    fun membership(providerListId: String, page: Int, pageSize: Int): AuthenticatedRequest {
        require(providerListId.isNotBlank())
        requirePage(page, pageSize)
        return AuthenticatedRequest(
            purpose = ACCOUNT_READ_PURPOSE,
            endpoint = "/cloudlist.service/v4/get_list_all_file",
            method = "POST",
            query = mapOf("plat" to "1"),
            body = gson.toJson(
                JsonObject().apply {
                    addProperty("listid", providerListId)
                    addProperty("area_code", 1)
                    addProperty("show_relate_goods", 0)
                    addProperty("pagesize", pageSize)
                    addProperty("allplatform", 1)
                    addProperty("show_cover", 1)
                    addProperty("type", 0)
                    addProperty("page", page)
                },
            ),
        )
    }

    private fun requirePage(page: Int, pageSize: Int) {
        require(page >= 1) { "ACCOUNT-R pages are one-based." }
        require(pageSize in 1..100) { "ACCOUNT-R page size must remain bounded." }
    }
}
