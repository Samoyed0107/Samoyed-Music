package com.wenking.samoyedmusic.feature.account.write.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure

internal class KugouLiteAccountCollectionWriteResponseParser {
    /** Playlist Save needs the native success code and membership ID, not optional counters. */
    fun parsePlaylistSave(response: AuthenticatedResponse): KugouWriteResponseResult {
        staleOrHttpFailure(response)?.let { return it }
        val root = strictRoot(response) ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val info = root.objectOrNullLite("data")?.objectOrNullLite("info")
            ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val result = KugouAccountWriteResponseParser().parsePlaylistSave(response)
        return if (result is KugouWriteResponseResult.Accepted && info.positiveLongOrNull("listid") == null) {
            KugouWriteResponseResult.UnknownAcknowledgement
        } else result
    }

    fun parseAlbumCollect(response: AuthenticatedResponse): KugouWriteResponseResult =
        KugouAccountWriteResponseParser().parseAlbumCollect(response)

    /** Single V3 delete needs its business envelope, not local cache counters. */
    fun parseAlbumUncollect(response: AuthenticatedResponse): KugouWriteResponseResult {
        staleOrHttpFailure(response)?.let { return it }
        val root = strictRoot(response) ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val status = root.strictIntOrNull("status") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (status != 1) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        for (name in listOf("error_code", "code").filter(root::has)) {
            val code = root.strictIntOrNull(name) ?: return KugouWriteResponseResult.UnknownAcknowledgement
            if (code != 0) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        return KugouWriteResponseResult.Accepted()
    }

    fun parseAddList(response: AuthenticatedResponse): KugouWriteResponseResult {
        staleOrHttpFailure(response)?.let { return it }
        val root = strictRoot(response) ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val status = root.strictIntOrNull("status") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (status != 1) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        val data = root.objectOrNullLite("data") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val info = data.objectOrNullLite("info") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val infoCode = info.strictIntOrNull("code") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (infoCode != 1) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        if (
            data.positiveLongOrNull("userid") == null ||
            data.nonNegativeIntOrNull("total_ver") == null ||
            data.nonNegativeIntOrNull("pre_total_ver") == null ||
            data.nonNegativeIntOrNull("list_count") == null
        ) return KugouWriteResponseResult.UnknownAcknowledgement
        val listId = info.positiveIntOrNull("listid") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (info.nonNegativeIntOrNull("list_ver") == null) return KugouWriteResponseResult.UnknownAcknowledgement
        return KugouWriteResponseResult.Accepted(listId.toString())
    }

    fun parseDeleteList(response: AuthenticatedResponse): KugouWriteResponseResult {
        staleOrHttpFailure(response)?.let { return it }
        val root = strictRoot(response) ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val status = root.strictIntOrNull("status") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (status != 1) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        val data = root.objectOrNullLite("data") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (
            data.positiveLongOrNull("userid") == null ||
            data.nonNegativeIntOrNull("total_ver") == null ||
            data.nonNegativeIntOrNull("pre_total_ver") == null ||
            data.nonNegativeIntOrNull("list_count") == null
        ) return KugouWriteResponseResult.UnknownAcknowledgement
        return KugouWriteResponseResult.Accepted()
    }

    fun parseAddSongs(response: AuthenticatedResponse): KugouWriteResponseResult {
        staleOrHttpFailure(response)?.let { return it }
        val root = strictRoot(response) ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val status = root.strictIntOrNull("status") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (status != 1) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        val data = root.objectOrNullLite("data") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (
            data.positiveLongOrNull("userid") == null ||
            data.positiveIntOrNull("listid") == null ||
            data.nonNegativeIntOrNull("count") == null ||
            data.nonNegativeIntOrNull("list_ver") == null ||
            data.nonNegativeIntOrNull("pre_list_ver") == null
        ) return KugouWriteResponseResult.UnknownAcknowledgement
        val info = data.get("info")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (info.size() == 0) return KugouWriteResponseResult.UnknownAcknowledgement
        for (element in info) {
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return KugouWriteResponseResult.UnknownAcknowledgement
            if (
                row.positiveIntOrNull("fileid") == null ||
                row.nonNegativeIntOrNull("sort") == null ||
                row.stringOrNullLite("hash").isNullOrBlank()
            ) return KugouWriteResponseResult.UnknownAcknowledgement
            val rowCode = row.strictIntOrNull("code")
            if (rowCode == 205) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
            if (rowCode != null && rowCode !in setOf(0, 1)) return KugouWriteResponseResult.UnknownAcknowledgement
        }
        return KugouWriteResponseResult.Accepted()
    }

    fun parseDeleteSongs(response: AuthenticatedResponse): KugouWriteResponseResult {
        staleOrHttpFailure(response)?.let { return it }
        val root = strictRoot(response) ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val status = root.strictIntOrNull("status") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (status != 1) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        val data = root.objectOrNullLite("data") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (
            data.positiveLongOrNull("userid") == null ||
            data.positiveIntOrNull("listid") == null ||
            data.nonNegativeIntOrNull("count") == null ||
            data.nonNegativeIntOrNull("list_ver") == null ||
            data.nonNegativeIntOrNull("pre_list_ver") == null
        ) return KugouWriteResponseResult.UnknownAcknowledgement
        return KugouWriteResponseResult.Accepted()
    }

    private fun staleOrHttpFailure(response: AuthenticatedResponse): KugouWriteResponseResult? {
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession)
        }
        if (response.statusCode !in 200..299) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        return null
    }

    private fun strictRoot(response: AuthenticatedResponse): JsonObject? = runCatching {
        JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
    }.getOrNull()
}

private fun JsonObject.objectOrNullLite(name: String): JsonObject? =
    get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.strictIntOrNull(name: String): Int? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber } ?: return null
    val raw = primitive.asString
    if (!LITE_ACK_INTEGER.matches(raw)) return null
    return raw.toIntOrNull()
}

private fun JsonObject.nonNegativeIntOrNull(name: String): Int? =
    strictIntOrNull(name)?.takeIf { it >= 0 }

private fun JsonObject.positiveIntOrNull(name: String): Int? =
    strictIntOrNull(name)?.takeIf { it > 0 }

private fun JsonObject.positiveLongOrNull(name: String): Long? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    val raw = when {
        primitive.isNumber -> primitive.asString
        primitive.isString -> primitive.asString
        else -> return null
    }
    if (!LITE_ACK_INTEGER.matches(raw)) return null
    return raw.toLongOrNull()?.takeIf { it > 0L }
}

private fun JsonObject.stringOrNullLite(name: String): String? =
    get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.let { primitive ->
        if (primitive.isString) primitive.asString else null
    }

private val LITE_ACK_INTEGER = Regex("-?(?:0|[1-9][0-9]*)")
