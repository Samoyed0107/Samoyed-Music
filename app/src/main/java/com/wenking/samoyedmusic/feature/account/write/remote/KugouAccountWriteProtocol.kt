package com.wenking.samoyedmusic.feature.account.write.remote

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.CreatePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.SavePlaylistCommand

internal val ACCOUNT_WRITE_ADD_LIST_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-add-list")
internal val ACCOUNT_WRITE_DELETE_LIST_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-delete-list")
internal val ACCOUNT_WRITE_ADD_SONGS_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-add-songs")
internal val ACCOUNT_WRITE_DELETE_SONGS_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-delete-songs")

internal class KugouAccountWriteRequestFactory(
    private val gson: Gson = Gson(),
) {
    fun createPlaylist(command: CreatePlaylistCommand): AuthenticatedRequest = AuthenticatedRequest(
        purpose = ACCOUNT_WRITE_ADD_LIST_PURPOSE,
        endpoint = "/cloudlist.service/v5/add_list",
        method = "POST",
        body = gson.toJson(addListBody(
            name = command.name,
            type = 0,
            providerPrivateFlag = command.providerPrivateFlag,
            sourceGid = "",
        )),
    )

    fun savePlaylist(command: SavePlaylistCommand): AuthenticatedRequest = AuthenticatedRequest(
        purpose = ACCOUNT_WRITE_ADD_LIST_PURPOSE,
        endpoint = "/cloudlist.service/v5/add_list",
        method = "POST",
        body = gson.toJson(addListBody(
            name = command.name,
            type = 1,
            providerPrivateFlag = command.providerPrivateFlag,
            sourceGid = command.canonicalPlaylist.nativeId,
        )),
    )

    fun deletePlaylist(providerListId: String): AuthenticatedRequest = deleteList(providerListId, type = 0)

    fun unsavePlaylist(providerListId: String): AuthenticatedRequest = deleteList(providerListId, type = 1)

    fun addSong(providerListId: String, song: AccountWriteSong): AuthenticatedRequest {
        require(providerListId.isNotBlank())
        val data = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("name", song.name)
                addProperty("hash", song.providerHash)
                addProperty("mixsongid", song.canonicalSong.nativeId)
            })
        }
        return AuthenticatedRequest(
            purpose = ACCOUNT_WRITE_ADD_SONGS_PURPOSE,
            endpoint = "/cloudlist.service/v6/add_song",
            method = "POST",
            body = gson.toJson(JsonObject().apply {
                addProperty("listid", providerListId)
                addProperty("list_ver", 0)
                addProperty("type", 0)
                addProperty("slow_upload", 1)
                addProperty("scene", "false;null")
                add("data", data)
            }),
        )
    }

    fun deleteSong(providerListId: String, providerFileId: String): AuthenticatedRequest {
        require(providerListId.isNotBlank())
        require(providerFileId.isNotBlank())
        val data = JsonArray().apply {
            add(JsonObject().apply { addProperty("fileid", providerFileId) })
        }
        return AuthenticatedRequest(
            purpose = ACCOUNT_WRITE_DELETE_SONGS_PURPOSE,
            endpoint = "/cloudlist.service/v4/delete_songs",
            method = "POST",
            body = gson.toJson(JsonObject().apply {
                addProperty("listid", providerListId)
                addProperty("type", 0)
                addProperty("list_ver", 0)
                add("data", data)
            }),
        )
    }

    private fun addListBody(
        name: String,
        type: Int,
        providerPrivateFlag: Int,
        sourceGid: String,
    ): JsonObject = JsonObject().apply {
        addProperty("total_ver", 0)
        addProperty("name", name)
        addProperty("type", type)
        addProperty("source", 1)
        addProperty("is_pri", providerPrivateFlag)
        addProperty("list_create_userid", 0)
        addProperty("list_create_listid", 0)
        addProperty("list_create_gid", sourceGid)
        addProperty("from_shupinmv", 0)
    }

    private fun deleteList(providerListId: String, type: Int): AuthenticatedRequest {
        require(providerListId.isNotBlank())
        return AuthenticatedRequest(
            purpose = ACCOUNT_WRITE_DELETE_LIST_PURPOSE,
            endpoint = "/cloudlist.service/v3/delete_list",
            method = "POST",
            body = gson.toJson(JsonObject().apply {
                addProperty("listid", providerListId)
                addProperty("total_ver", 0)
                addProperty("type", type)
            }),
        )
    }
}

internal sealed interface KugouWriteResponseResult {
    data class Accepted(val providerListId: String? = null) : KugouWriteResponseResult
    data class Rejected(val failure: AccountWriteFailure) : KugouWriteResponseResult
}

internal class KugouAccountWriteResponseParser {
    fun parse(response: AuthenticatedResponse, requireProviderListId: Boolean): KugouWriteResponseResult {
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession)
        }
        if (response.statusCode !in 200..299) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val root = try {
            JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        } catch (_: RuntimeException) {
            null
        } ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)

        val status = root.intOrNull("status")
            ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
        val code = root.firstInt("code", "error_code")
            ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
        if (status != 1 || code != 0) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }

        val providerListId = root.firstString("listid", "list_id")
            ?: root.objectOrNull("data")?.firstString("listid", "list_id")
        if (requireProviderListId) {
            val positiveId = providerListId?.takeIf { id -> id.toLongOrNull()?.let { it != 0L } ?: true }
                ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
            return KugouWriteResponseResult.Accepted(positiveId)
        }
        return KugouWriteResponseResult.Accepted(providerListId)
    }
}

private fun JsonObject.objectOrNull(name: String): JsonObject? =
    get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.firstString(vararg names: String): String? = names.firstNotNullOfOrNull { name ->
    runCatching { get(name)?.takeUnless(JsonElement::isJsonNull)?.asString?.trim()?.takeIf(String::isNotEmpty) }.getOrNull()
}

private fun JsonObject.firstInt(vararg names: String): Int? = names.firstNotNullOfOrNull { name -> intOrNull(name) }

private fun JsonObject.intOrNull(name: String): Int? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asInt
}.getOrNull()
