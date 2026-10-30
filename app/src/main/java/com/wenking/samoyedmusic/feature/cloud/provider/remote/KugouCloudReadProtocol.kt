package com.wenking.samoyedmusic.feature.cloud.provider.remote

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose

internal val CLOUD_READ_PURPOSE = AuthenticatedRequestPurpose("cloud-read")

internal fun interface CloudReadPageRequestFactory {
    fun page(page: Int, pageSize: Int): AuthenticatedRequest
}

internal class KugouCloudReadRequestFactory(
    private val gson: Gson = Gson(),
) : CloudReadPageRequestFactory {
    override fun page(page: Int, pageSize: Int): AuthenticatedRequest {
        require(page >= 1) { "Cloud-R pages are one-based." }
        require(pageSize in 1..100) { "Cloud-R page size must remain bounded." }
        return AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = CLOUD_READ_PURPOSE,
            endpoint = "https://mcloudservice.kugou.com/v1/get_list",
            method = "POST",
            body = gson.toJson(
                JsonObject().apply {
                    addProperty("page", page)
                    addProperty("pagesize", pageSize)
                    addProperty("getkmr", 1)
                },
            ),
        )
    }
}

internal class KugouLiteCloudReadRequestFactory(
    private val gson: Gson = Gson(),
) : CloudReadPageRequestFactory {
    override fun page(page: Int, pageSize: Int): AuthenticatedRequest {
        require(page >= 1) { "Cloud-R pages are one-based." }
        require(pageSize in 1..100) { "Cloud-R page size must remain bounded." }
        return AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = CLOUD_READ_PURPOSE,
            endpoint = "https://mcloudservice.kugou.com/v1/get_list",
            method = "POST",
            body = gson.toJson(
                JsonObject().apply {
                    addProperty("page", page)
                    addProperty("pagesize", pageSize)
                    addProperty("getkmr", 1)
                },
            ),
        )
    }
}
