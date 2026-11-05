package com.wenking.samoyedmusic.feature.account.write.remote

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_CREATE_OWNED_CONTRACT

internal data class LiteV4CreateOwnedCommand(
    val name: String,
    val totalVersion: Long,
) {
    init {
        require(name.isNotBlank())
        require(totalVersion >= 0L)
    }
}

internal class KugouLiteAccountV4CreateRequestFactory {
    fun createOwned(command: LiteV4CreateOwnedCommand): AuthenticatedRequest =
        AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = LITE_V4_CREATE_OWNED_CONTRACT.purpose,
            endpoint = LITE_V4_CREATE_OWNED_CONTRACT.endpoint,
            method = "POST",
            body = JsonObject().apply {
                addProperty("total_ver", command.totalVersion)
                addProperty("name", command.name)
                addProperty("type", 0)
                addProperty("source", 1)
                addProperty("list_create_userid", 0)
                addProperty("list_create_listid", 0)
            }.toString(),
        )
}
