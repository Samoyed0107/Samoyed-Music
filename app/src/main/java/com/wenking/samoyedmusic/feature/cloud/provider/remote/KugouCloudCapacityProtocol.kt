package com.wenking.samoyedmusic.feature.cloud.provider.remote

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose

internal val CLOUD_CAPACITY_PURPOSE = AuthenticatedRequestPurpose("cloud-capacity")
internal const val CLOUD_CAPACITY_URL = "https://mcloudservice.kugou.com/v1/get_version"

internal fun interface CloudCapacityRequestFactory {
    fun request(providerListVersion: Long?): AuthenticatedRequest
}

internal class KugouStandardCloudCapacityRequestFactory(
    private val gson: Gson = Gson(),
) : CloudCapacityRequestFactory {
    override fun request(providerListVersion: Long?): AuthenticatedRequest =
        capacityRequest(KugouBackend.STANDARD, providerListVersion, includeVipType = true, gson = gson)
}

internal class KugouLiteCloudCapacityRequestFactory(
    private val gson: Gson = Gson(),
) : CloudCapacityRequestFactory {
    override fun request(providerListVersion: Long?): AuthenticatedRequest =
        capacityRequest(KugouBackend.LITE, providerListVersion, includeVipType = false, gson = gson)
}

private fun capacityRequest(
    backend: KugouBackend,
    providerListVersion: Long?,
    includeVipType: Boolean,
    gson: Gson,
): AuthenticatedRequest {
    val listVersion = providerListVersion
        ?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
        ?.toInt()
        ?: 0
    val body = JsonObject().apply {
        addProperty("list_ver", listVersion)
        if (includeVipType) addProperty("get_vip_type", 2)
    }
    return AuthenticatedRequest(
        backend = backend,
        purpose = CLOUD_CAPACITY_PURPOSE,
        endpoint = CLOUD_CAPACITY_URL,
        method = "POST",
        body = gson.toJson(body),
    )
}
