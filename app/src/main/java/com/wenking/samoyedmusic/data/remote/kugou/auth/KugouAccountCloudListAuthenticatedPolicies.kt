package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.library.remote.ACCOUNT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_ADD_LIST_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_ADD_SONGS_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_DELETE_SONGS_PURPOSE
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.charset.StandardCharsets

internal class KugouAccountReadAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareAccountCloudListWire(
        request = request,
        credential = credential,
        device = device,
        expectedPurpose = ACCOUNT_READ_PURPOSE,
        acceptedPaths = ACCOUNT_READ_PATHS,
        expectedSemanticQuery = if (request.endpoint == ACCOUNT_GET_LIST_ALL_FILE_PATH) emptyMap() else ACCOUNT_READ_SEMANTIC_QUERY,
        clockSeconds = clockSeconds,
        noAutomaticReplay = false,
        providerQuery = { emptyMap() },
        rawResponse = request.endpoint == ACCOUNT_GET_LIST_ALL_FILE_PATH,
    )
}

internal class KugouAccountAddListAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareAccountCloudListWire(
        request = request,
        credential = credential,
        device = device,
        expectedPurpose = ACCOUNT_WRITE_ADD_LIST_PURPOSE,
        acceptedPaths = setOf(ACCOUNT_ADD_LIST_PATH),
        expectedSemanticQuery = emptyMap(),
        clockSeconds = clockSeconds,
        noAutomaticReplay = true,
        providerQuery = { _ ->
            mapOf(
                "last_area" to ACCOUNT_ADD_LIST_LAST_AREA,
                "last_time" to "",
            )
        },
    )
}

internal class KugouAccountAddSongsAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareAccountCloudListWire(
        request = request,
        credential = credential,
        device = device,
        expectedPurpose = ACCOUNT_WRITE_ADD_SONGS_PURPOSE,
        acceptedPaths = setOf(ACCOUNT_ADD_SONGS_PATH),
        expectedSemanticQuery = emptyMap(),
        clockSeconds = clockSeconds,
        noAutomaticReplay = true,
        providerQuery = { emptyMap() },
        rawResponse = true,
    )
}

internal class KugouAccountDeleteSongsAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareAccountCloudListWire(
        request = request,
        credential = credential,
        device = device,
        expectedPurpose = ACCOUNT_WRITE_DELETE_SONGS_PURPOSE,
        acceptedPaths = setOf(ACCOUNT_DELETE_SONGS_PATH),
        expectedSemanticQuery = emptyMap(),
        clockSeconds = clockSeconds,
        noAutomaticReplay = true,
        providerQuery = { emptyMap() },
        rawResponse = true,
    )
}

private fun prepareAccountCloudListWire(
    request: AuthenticatedRequest,
    credential: AccountCredentialEnvelope,
    device: InstallDeviceIdentity,
    expectedPurpose: AuthenticatedRequestPurpose,
    acceptedPaths: Set<String>,
    expectedSemanticQuery: Map<String, String>,
    clockSeconds: () -> Long,
    noAutomaticReplay: Boolean,
    providerQuery: (clientTime: String) -> Map<String, String>,
    rawResponse: Boolean = false,
): KugouPreparedAuthenticatedRequest {
    if (request.purpose != expectedPurpose) rejectAccountCloudList("Account CloudList purpose mismatch.")
    if (request.method != "POST") rejectAccountCloudList("Account CloudList accepts only POST.")
    if (request.endpoint !in acceptedPaths) rejectAccountCloudList("Account CloudList endpoint is not accepted for this purpose.")
    if (request.query != expectedSemanticQuery) rejectAccountCloudList("Account CloudList logical query contains provider authority or unexpected fields.")
    if (request.binaryBody != null) rejectAccountCloudList("Account CloudList does not accept a logical binary body.")
    val featureBody = request.body ?: rejectAccountCloudList("Account CloudList logical JSON body is required.")
    val featureBodyObject = parseFeatureBody(featureBody)
    if (request.endpoint == ACCOUNT_ADD_SONGS_PATH) validateAddSongV7Identities(featureBodyObject)
    if (request.endpoint == ACCOUNT_DELETE_SONGS_PATH) validateDeleteSongsV5Body(featureBodyObject)
    if (request.endpoint == ACCOUNT_GET_LIST_ALL_FILE_PATH) {
        val allowed = setOf("listid", "type", "page", "pagesize", "area_code", "priority_area", "snap")
        if (!featureBodyObject.keySet().containsAll(setOf("listid", "type", "page", "pagesize", "area_code")) ||
            featureBodyObject.keySet().any { it !in allowed }
        ) {
            rejectAccountCloudList("Standard V5 membership body contains missing or unexpected fields.")
        }
    }

    if (credential.accountIdentity.provider != AccountProvider.KUGOU) {
        rejectAccountCloudList("Account CloudList requires a KuGou credential.")
    }
    val userId = credential.accountIdentity.nativeUserId.toLongOrNull()
        ?.takeIf { it > 0L }
        ?.toString()
        ?: rejectAccountCloudList("Account CloudList requires a positive numeric KuGou userid.")
    if (credential.token.isBlank()) rejectAccountCloudList("Account CloudList requires a nonblank KuGou token.")

    val clientTime = clockSeconds().also {
        if (it < 0L) rejectAccountCloudList("Account CloudList clienttime must be non-negative Unix seconds.")
    }.toString()
    val dfid = device.dfid ?: "-"
    val body = JsonObject().apply {
        addProperty("userid", userId.toLong())
        addProperty("token", credential.token)
        featureBodyObject.entrySet().forEach { (name, value) -> add(name, value.deepCopy()) }
    }.toString()
    val query = linkedMapOf<String, String>().apply {
        putAll(request.query)
        put(
            "appid",
            when (request.endpoint) {
                ACCOUNT_ADD_SONGS_PATH -> ACCOUNT_STANDARD_ADD_SONGS_APP_ID
                ACCOUNT_DELETE_SONGS_PATH -> ACCOUNT_STANDARD_DELETE_SONGS_APP_ID
                else -> KUGOU_APP_ID
            },
        )
        put(
            "clientver",
            when (request.endpoint) {
                ACCOUNT_GET_LIST_ALL_FILE_PATH -> ACCOUNT_STANDARD_MEMBERSHIP_CLIENT_VERSION
                ACCOUNT_ADD_SONGS_PATH -> ACCOUNT_STANDARD_ADD_SONGS_CLIENT_VERSION
                ACCOUNT_DELETE_SONGS_PATH -> ACCOUNT_STANDARD_DELETE_SONGS_CLIENT_VERSION
                else -> KUGOU_CLIENT_VERSION
            },
        )
        put("mid", device.mid)
        put("uuid", device.uuid)
        put("dfid", dfid)
        put("clienttime", clientTime)
        putAll(providerQuery(clientTime))
    }
    query["signature"] = standardAndroidSignature(query, body)

    val providerUrl = okhttp3.HttpUrl.Builder()
        .scheme("https")
        .host(ACCOUNT_CLOUDLIST_GATEWAY_HOST)
        .encodedPath(request.endpoint)
        .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
        .build()
    val providerContext = KugouAnonymousContext(
        mid = device.mid,
        uuid = device.uuid,
        dfid = dfid,
        userId = userId,
    )
    val builder = Request.Builder()
        .url(providerUrl)
        .post(body.toRequestBody(JSON_MEDIA_TYPE))
        .kugouAndroidHeaders(
            context = providerContext,
            clientTime = clientTime,
        )
    if (noAutomaticReplay) {
        builder.tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
    }
    return KugouPreparedAuthenticatedRequest(
        request = builder.build(),
        responseBodyTransformer = { response ->
            if (rawResponse) String(
                response.bodyBytes ?: response.body.toByteArray(StandardCharsets.UTF_8),
                StandardCharsets.ISO_8859_1,
            ) else response.body
        },
        responseBodyBytesTransformer = { response ->
            if (rawResponse) response.bodyBytes else null
        },
    )
}

private fun validateAddSongV7Identities(body: JsonObject) {
    val listId = body["listid"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
        ?.asString?.toIntOrNull()
    if (listId == null) rejectAccountCloudList("V7 add_song listid must be an Int JSON number.")
    val data = body["data"]?.takeIf(JsonElement::isJsonArray)?.asJsonArray
        ?: rejectAccountCloudList("V7 add_song data must be an array.")
    if (data.isEmpty) rejectAccountCloudList("V7 add_song data must be nonempty.")
    data.forEach { item ->
        val mixSongId = item.takeIf(JsonElement::isJsonObject)?.asJsonObject?.get("mixsongid")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toLongOrNull()
        if (mixSongId == null || mixSongId <= 0L) {
            rejectAccountCloudList("V7 add_song mixsongid must be a positive Long JSON number.")
        }
    }
}

private fun validateDeleteSongsV5Body(body: JsonObject) {
    val expectedKeys = listOf("listid", "list_ver", "type", "scene", "data")
    if (body.keySet().toList() != expectedKeys) {
        rejectAccountCloudList("V5 delete_songs body contains missing, unexpected, or misordered fields.")
    }
    val listId = body["listid"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
        ?.asString?.toIntOrNull()
    if (listId == null || listId == 0) {
        rejectAccountCloudList("V5 delete_songs listid must be a nonzero Int JSON number.")
    }
    if (body["list_ver"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toIntOrNull() == null) {
        rejectAccountCloudList("V5 delete_songs list_ver must be an Int JSON number.")
    }
    if (body["type"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toIntOrNull() == null) {
        rejectAccountCloudList("V5 delete_songs type must be an Int JSON number.")
    }
    val scene = body["scene"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    if (scene != ACCOUNT_STANDARD_DELETE_SONGS_SCENE) {
        rejectAccountCloudList("V5 delete_songs scene must match the Standard manual-remove contract.")
    }
    val data = body["data"]?.takeIf(JsonElement::isJsonArray)?.asJsonArray
        ?: rejectAccountCloudList("V5 delete_songs data must be an array.")
    if (data.isEmpty) rejectAccountCloudList("V5 delete_songs data must be nonempty.")
    data.forEach { item ->
        val objectItem = item.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: rejectAccountCloudList("V5 delete_songs data items must be objects.")
        if (objectItem.keySet() != setOf("fileid")) {
            rejectAccountCloudList("V5 delete_songs data items contain unexpected fields.")
        }
        val fileId = objectItem["fileid"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asString?.toIntOrNull()
        if (fileId == null || fileId <= 0) {
            rejectAccountCloudList("V5 delete_songs fileid must be a positive Int JSON number.")
        }
    }
}

private fun parseFeatureBody(body: String): JsonObject {
    val root = try {
        JsonParser.parseString(body)
    } catch (_: RuntimeException) {
        rejectAccountCloudList("Account CloudList logical body must be valid JSON.")
    }
    if (!root.isJsonObject) rejectAccountCloudList("Account CloudList logical body must be a JSON object.")
    rejectProviderAuthorityInJson(root)
    return root.asJsonObject
}

private fun rejectProviderAuthorityInJson(element: JsonElement) {
    when {
        element.isJsonObject -> element.asJsonObject.entrySet().forEach { (name, value) ->
            if (name in PROVIDER_AUTHORITY_KEYS) {
                rejectAccountCloudList("Account CloudList logical body cannot own provider authority field $name.")
            }
            rejectProviderAuthorityInJson(value)
        }
        element.isJsonArray -> element.asJsonArray.forEach(::rejectProviderAuthorityInJson)
    }
}

private fun rejectAccountCloudList(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private const val ACCOUNT_CLOUDLIST_GATEWAY_HOST = "gateway.kugou.com"
private const val ACCOUNT_GET_ALL_LIST_PATH = "/cloudlist.service/v8/get_all_list"
private const val ACCOUNT_GET_LIST_ALL_FILE_PATH = "/cloudlist.service/v5/get_list_all_file"
private const val ACCOUNT_ADD_LIST_PATH = "/cloudlist.service/v5/add_list"
private const val ACCOUNT_ADD_SONGS_PATH = "/cloudlist.service/v7/add_song"
private const val ACCOUNT_DELETE_SONGS_PATH = "/cloudlist.service/v5/delete_songs"
private const val ACCOUNT_ADD_LIST_LAST_AREA = "gztx"
private const val ACCOUNT_STANDARD_MEMBERSHIP_CLIENT_VERSION = "20829"
private const val ACCOUNT_STANDARD_ADD_SONGS_APP_ID = "1005"
private const val ACCOUNT_STANDARD_ADD_SONGS_CLIENT_VERSION = "20809"
private const val ACCOUNT_STANDARD_DELETE_SONGS_APP_ID = "1005"
private const val ACCOUNT_STANDARD_DELETE_SONGS_CLIENT_VERSION = "20809"
private const val ACCOUNT_STANDARD_DELETE_SONGS_SCENE = "false,2"
private val ACCOUNT_READ_PATHS = setOf(ACCOUNT_GET_ALL_LIST_PATH, ACCOUNT_GET_LIST_ALL_FILE_PATH)
private val ACCOUNT_READ_SEMANTIC_QUERY = mapOf("plat" to "1")
private val PROVIDER_AUTHORITY_KEYS = setOf(
    "token",
    "userid",
    "signature",
    "key",
    "appid",
    "clientver",
    "mid",
    "uuid",
    "dfid",
    "clienttime",
    "last_area",
    "last_time",
)
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
