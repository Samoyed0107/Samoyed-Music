package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_DELETE_OWNED_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNSAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_ADD_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_DELETE_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_SAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_COLLECT_ALBUM_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNCOLLECT_ALBUM_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteContract
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteOperation
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteProviderGate
import java.io.StringReader

internal fun productionLiteAccountCollectionMutationAuthenticatedPolicies(
    providerGate: LiteAccountCollectionWriteProviderGate,
): Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> =
    listOf(
        LITE_V4_SAVE_PLAYLIST_CONTRACT,
        LITE_V4_COLLECT_ALBUM_CONTRACT,
        LITE_V3_UNCOLLECT_ALBUM_CONTRACT,
        LITE_V3_DELETE_OWNED_CONTRACT,
        LITE_V3_UNSAVE_PLAYLIST_CONTRACT,
        LITE_V4_ADD_SONGS_CONTRACT,
        LITE_V4_DELETE_SONGS_CONTRACT,
    ).filter(providerGate::accepts).associate { contract ->
        contract.purpose to KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            contract = contract,
            providerGate = providerGate,
        )
    }

internal class KugouLiteAccountCollectionMutationAuthenticatedPolicy(
    private val contract: LiteAccountCollectionWriteContract,
    private val providerGate: LiteAccountCollectionWriteProviderGate,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override val backend: KugouBackend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (!providerGate.accepts(contract)) rejectLiteCollectionMutation("Lite ${contract.operation} gate is closed.")
        if (
            request.backend != KugouBackend.LITE ||
            request.purpose != contract.purpose ||
            request.endpoint != contract.endpoint ||
            request.method != "POST" ||
            request.query.isNotEmpty() ||
            request.binaryBody != null
        ) rejectLiteCollectionMutation("Lite collection operation mismatch.")

        val (userId, dfid) = validateLiteAccountWriteCredentialAndDevice(
            credential = credential,
            device = device,
        )
        val logical = request.body?.let(::strictLiteCollectionLogicalObject)
            ?: rejectLiteCollectionMutation("Lite collection mutation requires a strict JSON object.")
        val providerBody = when (contract.operation) {
            LiteAccountCollectionWriteOperation.SavePlaylist -> buildSaveBody(logical, userId, credential.token)
            LiteAccountCollectionWriteOperation.CollectAlbum -> buildAlbumCollectBody(logical, userId, credential.token)
            LiteAccountCollectionWriteOperation.UncollectAlbum ->
                buildDeleteListBody(logical, userId, credential.token, expectedType = 1)
            LiteAccountCollectionWriteOperation.DeleteOwned ->
                buildDeleteListBody(logical, userId, credential.token, expectedType = 0)
            LiteAccountCollectionWriteOperation.UnsavePlaylist ->
                buildDeleteListBody(logical, userId, credential.token, expectedType = 1)
            LiteAccountCollectionWriteOperation.AddSongs -> buildAddSongsBody(logical, userId, credential.token)
            LiteAccountCollectionWriteOperation.DeleteSongs -> buildDeleteSongsBody(logical, userId, credential.token)
            LiteAccountCollectionWriteOperation.CreateOwned ->
                rejectLiteCollectionMutation("CreateOwned must use its separately live-accepted V4 policy.")
        }
        val now = clockSeconds()
        if (now <= 0L) rejectLiteCollectionMutation("Lite collection clienttime must be positive.")
        return preparedLiteAccountCollectionRequest(
            endpoint = contract.endpoint,
            providerBody = providerBody,
            device = device,
            dfid = dfid,
            clientTime = now,
        )
    }
}

private fun buildSaveBody(logical: JsonObject, userId: Long, token: String): String {
    val allowedBase = setOf(
        "total_ver", "name", "type", "source", "list_create_userid", "list_create_listid",
    )
    val withGid = logical.has("list_create_gid")
    val expectedKeys = if (withGid) allowedBase + "list_create_gid" else allowedBase
    if (logical.keySet() != expectedKeys) rejectLiteCollectionMutation("Lite V4 Save semantic keys mismatch.")
    val totalVersion = logical.strictNonNegativeLong("total_ver", Int.MAX_VALUE.toLong())
    val name = logical.strictString("name").takeIf(String::isNotBlank)
        ?: rejectLiteCollectionMutation("Lite V4 Save name is blank.")
    if (logical.strictInt("type") != 1 || logical.strictInt("source") != 1) {
        rejectLiteCollectionMutation("Lite V4 Save relation type/source mismatch.")
    }
    val creatorUserId = logical.strictStringOrIntegerText("list_create_userid")
        .toLongOrNull()?.takeIf { it > 0L }
        ?: rejectLiteCollectionMutation("Lite V4 Save creator userid is invalid.")
    val sourceListId = logical.strictStringOrIntegerText("list_create_listid")
        .toLongOrNull()?.takeIf { it >= 0L && it <= Int.MAX_VALUE.toLong() }
        ?: rejectLiteCollectionMutation("Lite V4 Save source list id is invalid.")
    val gid = logical.get("list_create_gid")?.let {
        logical.strictString("list_create_gid").takeIf(String::isNotBlank)
            ?: rejectLiteCollectionMutation("Lite V4 Save gid is blank.")
    }
    if (gid != null) {
        val parts = gid.split('_')
        if (parts.size != 5 || parts[0] != "collection" ||
            parts.drop(1).any { !it.matches(Regex("[0-9]+")) } ||
            parts[2].toLongOrNull() != creatorUserId ||
            parts[3].toLongOrNull()?.let { it > 0L } != true ||
            sourceListId != 0L
        ) rejectLiteCollectionMutation("Lite V4 Save gid-backed source identity is invalid.")
    } else if (sourceListId <= 0L) {
        rejectLiteCollectionMutation("Lite V4 Save source listid must be positive without gid.")
    }
    return JsonObject().apply {
        addProperty("userid", userId)
        addProperty("token", token)
        addProperty("total_ver", totalVersion)
        addProperty("name", name)
        addProperty("type", 1)
        addProperty("source", 1)
        addProperty("list_create_userid", creatorUserId)
        addProperty("list_create_listid", sourceListId)
        if (gid != null) addProperty("list_create_gid", gid)
    }.toString()
}

/** Lite V4 source=2 follows the upstream add-list body. An absent creator stays
 * absent through the authenticated adapter rather than becoming a fake ID.
 */
private fun buildAlbumCollectBody(logical: JsonObject, userId: Long, token: String): String {
    val required = setOf("total_ver", "name", "type", "source", "is_pri",
        "list_create_listid", "list_create_gid", "from_shupinmv")
    if (!logical.keySet().containsAll(required) ||
        (logical.keySet() - required - setOf("list_create_userid")).isNotEmpty()
    ) rejectLiteCollectionMutation("Lite Album V4 body mismatch.")
    val version = logical.strictNonNegativeLong("total_ver", Int.MAX_VALUE.toLong())
    val name = logical.strictString("name").trim().takeIf(String::isNotBlank)
        ?: rejectLiteCollectionMutation("Lite Album name is blank.")
    if (logical.strictInt("type") != 1 || logical.strictInt("source") != 2 ||
        logical.strictInt("is_pri") != 0 || logical.strictInt("from_shupinmv") != 0 ||
        logical.strictString("list_create_gid") != ""
    ) rejectLiteCollectionMutation("Lite Album source=2 fields invalid.")
    val creator = if (logical.has("list_create_userid")) {
        logical.strictStringOrIntegerText("list_create_userid").toLongOrNull()
            ?.takeIf { it > 0L }
            ?: rejectLiteCollectionMutation("Lite Album creator ID invalid.")
    } else null
    val album = logical.strictStringOrIntegerText("list_create_listid").toLongOrNull()
        ?.takeIf { it > 0L }
        ?: rejectLiteCollectionMutation("Lite Album native Album ID invalid.")
    return JsonObject().apply {
        addProperty("userid", userId.toString())
        addProperty("token", token)
        addProperty("total_ver", version)
        addProperty("name", name)
        addProperty("type", 1)
        addProperty("source", 2)
        addProperty("is_pri", 0)
        creator?.let { addProperty("list_create_userid", it) }
        addProperty("list_create_listid", album)
        addProperty("list_create_gid", "")
        addProperty("from_shupinmv", 0)
    }.toString()
}

private fun buildDeleteListBody(
    logical: JsonObject,
    userId: Long,
    token: String,
    expectedType: Int,
): String {
    if (logical.keySet() != setOf("listid", "total_ver", "type")) {
        rejectLiteCollectionMutation("Lite V3 DeleteList semantic keys mismatch.")
    }
    val listId = logical.strictStringOrIntegerText("listid").toIntOrNull()?.takeIf { it > 0 }
        ?: rejectLiteCollectionMutation("Lite V3 DeleteList listid invalid.")
    val totalVersion = logical.strictNonNegativeLong("total_ver", Int.MAX_VALUE.toLong())
    if (logical.strictInt("type") != expectedType) rejectLiteCollectionMutation("Lite V3 DeleteList relation type mismatch.")
    return JsonObject().apply {
        addProperty("userid", userId)
        addProperty("token", token)
        addProperty("listid", listId)
        addProperty("total_ver", totalVersion)
        addProperty("type", expectedType)
    }.toString()
}

private fun buildAddSongsBody(logical: JsonObject, userId: Long, token: String): String {
    if (logical.keySet() != setOf("listid", "list_ver", "type", "data")) {
        rejectLiteCollectionMutation("Lite V4 AddSong semantic keys mismatch.")
    }
    val listId = logical.strictStringOrIntegerText("listid").toIntOrNull()?.takeIf { it > 0 }
        ?: rejectLiteCollectionMutation("Lite V4 AddSong listid invalid.")
    val listVersion = logical.strictNonNegativeInt("list_ver")
    val type = logical.strictNonNegativeInt("type")
    val rows = logical.strictArray("data")
    if (rows.size() !in 1..300) rejectLiteCollectionMutation("Lite V4 AddSong row count is invalid.")
    val providerRows = JsonArray()
    rows.forEach { element ->
        val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: rejectLiteCollectionMutation("Lite V4 AddSong row is not an object.")
        if (row.keySet() != LITE_V4_ADD_SONG_ROW_KEYS) rejectLiteCollectionMutation("Lite V4 AddSong row keys mismatch.")
        if (row.strictInt("number") != 1) rejectLiteCollectionMutation("Lite V4 AddSong number must be 1.")
        val name = row.strictString("name").takeIf(String::isNotBlank)
            ?: rejectLiteCollectionMutation("Lite V4 AddSong name is blank.")
        val hash = row.strictString("hash").takeIf(String::isNotBlank)
            ?: rejectLiteCollectionMutation("Lite V4 AddSong hash is blank.")
        if (hash != hash.lowercase()) rejectLiteCollectionMutation("Lite V4 AddSong hash must be lowercase.")
        val size = row.strictNonNegativeLong("size", Long.MAX_VALUE)
        val sort = row.strictNonNegativeInt("sort")
        val timelen = row.strictNonNegativeLong("timelen", Int.MAX_VALUE.toLong())
        val bitrate = row.strictNonNegativeInt("bitrate")
        val albumId = row.strictStringOrIntegerText("album_id")
            .takeIf { it.toLongOrNull()?.let { id -> id >= 0L } == true }
            ?: rejectLiteCollectionMutation("Lite V4 AddSong album_id is invalid.")
        val mixSongId = row.strictStringOrIntegerText("mixsongid")
            .toLongOrNull()?.takeIf { it > 0L }
            ?: rejectLiteCollectionMutation("Lite V4 AddSong mixsongid is invalid.")
        providerRows.add(JsonObject().apply {
            addProperty("number", 1)
            addProperty("name", name)
            addProperty("hash", hash)
            addProperty("size", size)
            addProperty("sort", sort)
            addProperty("timelen", timelen)
            addProperty("bitrate", bitrate)
            addProperty("album_id", albumId)
            addProperty("mixsongid", mixSongId)
        })
    }
    return JsonObject().apply {
        addProperty("userid", userId.toString())
        addProperty("token", token)
        addProperty("listid", listId)
        addProperty("list_ver", listVersion)
        addProperty("type", type)
        add("data", providerRows)
    }.toString()
}

private fun buildDeleteSongsBody(logical: JsonObject, userId: Long, token: String): String {
    if (logical.keySet() != setOf("listid", "list_ver", "type", "data")) {
        rejectLiteCollectionMutation("Lite V4 DeleteSongs semantic keys mismatch.")
    }
    val listId = logical.strictStringOrIntegerText("listid").toIntOrNull()?.takeIf { it > 0 }
        ?: rejectLiteCollectionMutation("Lite V4 DeleteSongs listid invalid.")
    val listVersion = logical.strictNonNegativeInt("list_ver")
    val type = logical.strictNonNegativeInt("type")
    val rows = logical.strictArray("data")
    if (rows.size() == 0) rejectLiteCollectionMutation("Lite V4 DeleteSongs requires at least one member.")
    val fileIds = mutableSetOf<Int>()
    val providerRows = JsonArray()
    rows.forEach { element ->
        val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: rejectLiteCollectionMutation("Lite V4 DeleteSongs row is not an object.")
        if (row.keySet() != setOf("fileid")) rejectLiteCollectionMutation("Lite V4 DeleteSongs row keys mismatch.")
        val fileId = row.strictStringOrIntegerText("fileid").toIntOrNull()?.takeIf { it > 0 }
            ?: rejectLiteCollectionMutation("Lite V4 DeleteSongs fileid invalid.")
        if (!fileIds.add(fileId)) rejectLiteCollectionMutation("Lite V4 DeleteSongs duplicate fileid.")
        providerRows.add(JsonObject().apply { addProperty("fileid", fileId) })
    }
    return JsonObject().apply {
        addProperty("userid", userId)
        addProperty("token", token)
        addProperty("listid", listId)
        addProperty("list_ver", listVersion)
        addProperty("type", type)
        add("data", providerRows)
    }.toString()
}

private fun strictLiteCollectionLogicalObject(body: String): JsonObject? = runCatching {
    JsonReader(StringReader(body)).use { reader ->
        reader.strictness = Strictness.STRICT
        fun consume() {
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    val names = mutableSetOf<String>()
                    while (reader.hasNext()) {
                        require(names.add(reader.nextName()))
                        consume()
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    while (reader.hasNext()) consume()
                    reader.endArray()
                }
                JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NULL -> reader.nextNull()
                else -> error("Invalid Lite collection JSON.")
            }
        }
        consume()
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }
    JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
}.getOrNull()

private fun JsonObject.strictArray(name: String): JsonArray =
    get(name)?.takeIf(JsonElement::isJsonArray)?.asJsonArray
        ?: rejectLiteCollectionMutation("Lite collection $name must be an array.")

private fun JsonObject.strictString(name: String): String =
    get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.takeIf { it.isString }?.asString
        ?: rejectLiteCollectionMutation("Lite collection $name must be a string.")

private fun JsonObject.strictStringOrIntegerText(name: String): String {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?: rejectLiteCollectionMutation("Lite collection $name must be scalar.")
    return when {
        primitive.isString -> primitive.asString
        primitive.isNumber && LITE_ACCOUNT_WRITE_INTEGER.matches(primitive.asString) -> primitive.asString
        else -> rejectLiteCollectionMutation("Lite collection $name must be a string or integer.")
    }
}

private fun JsonObject.strictIntegerText(name: String): String {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.takeIf { it.isNumber }
        ?: rejectLiteCollectionMutation("Lite collection $name must be an integer.")
    return primitive.asString.takeIf(LITE_ACCOUNT_WRITE_INTEGER::matches)
        ?: rejectLiteCollectionMutation("Lite collection $name must be an integer.")
}

private fun JsonObject.strictInt(name: String): Int =
    strictIntegerText(name).toIntOrNull()
        ?: rejectLiteCollectionMutation("Lite collection $name is outside Int range.")

private fun JsonObject.strictNonNegativeInt(name: String): Int =
    strictInt(name).takeIf { it >= 0 }
        ?: rejectLiteCollectionMutation("Lite collection $name must be non-negative.")

private fun JsonObject.strictNonNegativeLong(name: String, max: Long): Long =
    strictIntegerText(name).toLongOrNull()?.takeIf { it in 0L..max }
        ?: rejectLiteCollectionMutation("Lite collection $name is outside the accepted range.")

private fun rejectLiteCollectionMutation(message: String): Nothing =
    throw UnacceptedAuthProviderWireException(message)

private val LITE_V4_ADD_SONG_ROW_KEYS = setOf(
    "number", "name", "hash", "size", "sort", "timelen", "bitrate", "album_id", "mixsongid",
)
