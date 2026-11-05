package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.LITE_V5_CREATE_OWNED_CANDIDATE_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V5_SAVE_PLAYLIST_CANDIDATE_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteOperation
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/**
 * Offline-only wire candidate derived from fixed 3116/11440 third-party source.
 *
 * Intentionally absent from [productionAuthenticatedRequestPolicies]. Current Concept-derived reads
 * use 3116/11590; no real account mutation may use this policy until a later independent Provider
 * gate explicitly accepts the operation/profile.
 */
internal class KugouLiteAccountV5CandidatePolicy(
    private val operation: LiteAccountCollectionWriteOperation,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    init {
        require(operation == LiteAccountCollectionWriteOperation.CreateOwned ||
            operation == LiteAccountCollectionWriteOperation.SavePlaylist)
    }

    override val backend: KugouBackend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (
            request.backend != KugouBackend.LITE ||
            credential.accountIdentity.provider != AccountProvider.KUGOU ||
            credential.protocolProfile != LITE_CREDENTIAL_PROFILE
        ) {
            rejectLiteV5Candidate("Lite V5 candidate backend/profile authority mismatch.")
        }
        if (
            request.purpose != operation.purpose ||
            request.endpoint != candidateContract().endpoint ||
            request.method != "POST" ||
            request.query.isNotEmpty() ||
            request.binaryBody != null
        ) {
            rejectLiteV5Candidate("Lite V5 candidate logical request is outside its closed operation.")
        }
        val feature = request.body
            ?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: rejectLiteV5Candidate("Lite V5 candidate requires a JSON object body.")
        validateFeature(feature)

        val userId = credential.accountIdentity.nativeUserId
        if (!LITE_V5_POSITIVE_ID.matches(userId)) rejectLiteV5Candidate("Lite V5 userid is invalid.")
        if (credential.token.any(Char::isISOControl)) rejectLiteV5Candidate("Lite V5 token is invalid.")
        val now = clockSeconds()
        if (now < 0L) rejectLiteV5Candidate("Lite V5 clienttime is invalid.")

        val providerBody = JsonObject().apply {
            addProperty("userid", userId.toLong())
            addProperty("token", credential.token)
            feature.entrySet().forEach { (name, value) -> add(name, value.deepCopy()) }
        }.toString()
        val query = linkedMapOf(
            "dfid" to (device.dfid ?: "-"),
            "appid" to LITE_V5_SOURCE_APP_ID,
            "mid" to device.mid,
            "uuid" to device.uuid,
            "clientver" to LITE_V5_SOURCE_CLIENT_VERSION,
            "clienttime" to now.toString(),
            "token" to credential.token,
            "userid" to userId,
        )
        if (operation == LiteAccountCollectionWriteOperation.CreateOwned) {
            query["last_time"] = now.toString()
            query["last_area"] = LITE_V5_CREATE_LAST_AREA
        }
        query["signature"] = KugouSigningProfile.LITE_ANDROID.sign(query, providerBody)
        val url = "https://gateway.kugou.com".toHttpUrl().newBuilder()
            .encodedPath(candidateContract().endpoint)
            .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        val delegate = providerBody.toRequestBody(LITE_V5_JSON)
        val oneShotBody = object : RequestBody() {
            override fun contentType() = delegate.contentType()
            override fun contentLength() = delegate.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
        }
        return KugouPreparedAuthenticatedRequest(
            Request.Builder()
                .url(url)
                .post(oneShotBody)
                .header("Accept", "application/json")
                .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
                .build(),
        )
    }

    private fun validateFeature(root: JsonObject) {
        val expected = when (operation) {
            LiteAccountCollectionWriteOperation.CreateOwned -> LITE_V5_CREATE_KEYS
            LiteAccountCollectionWriteOperation.SavePlaylist -> LITE_V5_SAVE_KEYS
            else -> rejectLiteV5Candidate("Unsupported Lite V5 candidate operation.")
        }
        if (root.keySet() != expected) rejectLiteV5Candidate("Lite V5 candidate semantic keys mismatch.")
        if (root.strictCandidateInt("total_ver") != 0) rejectLiteV5Candidate("Lite V5 source candidate total_ver must be 0.")
        if (root.strictCandidateString("name").isBlank()) rejectLiteV5Candidate("Lite V5 name is blank.")
        if (root.strictCandidateInt("source") != 1) rejectLiteV5Candidate("Lite V5 source must be 1.")
        if (root.strictCandidateInt("from_shupinmv") != 0) rejectLiteV5Candidate("Lite V5 from_shupinmv must be 0.")
        when (operation) {
            LiteAccountCollectionWriteOperation.CreateOwned -> {
                if (root.strictCandidateInt("type") != 0) rejectLiteV5Candidate("Lite V5 Create type must be 0.")
                if (root.strictCandidateInt("is_pri") !in 0..1) rejectLiteV5Candidate("Lite V5 Create privacy is invalid.")
            }
            LiteAccountCollectionWriteOperation.SavePlaylist -> {
                if (root.strictCandidateInt("type") != 1) rejectLiteV5Candidate("Lite V5 Save type must be 1.")
                if (root.strictCandidateInt("is_pri") != 0) rejectLiteV5Candidate("Lite V5 Save source fixture privacy must be 0.")
                root.strictCandidateId("list_create_userid")
                root.strictCandidateId("list_create_listid")
                root.strictCandidateString("list_create_gid").takeIf(String::isNotBlank)
                    ?: rejectLiteV5Candidate("Lite V5 Save source gid is blank.")
            }
            else -> rejectLiteV5Candidate("Unsupported Lite V5 candidate operation.")
        }
    }

    private fun candidateContract() = when (operation) {
        LiteAccountCollectionWriteOperation.CreateOwned -> LITE_V5_CREATE_OWNED_CANDIDATE_CONTRACT
        LiteAccountCollectionWriteOperation.SavePlaylist -> LITE_V5_SAVE_PLAYLIST_CANDIDATE_CONTRACT
        else -> rejectLiteV5Candidate("Unsupported Lite V5 candidate operation.")
    }
}

private fun JsonObject.strictCandidateInt(name: String): Int {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: rejectLiteV5Candidate("Lite V5 $name must be an integer.")
    val raw = primitive.asString
    if (!LITE_V5_INTEGER.matches(raw)) rejectLiteV5Candidate("Lite V5 $name must be an integer.")
    return raw.toIntOrNull() ?: rejectLiteV5Candidate("Lite V5 $name is outside Int range.")
}

private fun JsonObject.strictCandidateString(name: String): String =
    get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isString }?.asString
        ?: rejectLiteV5Candidate("Lite V5 $name must be a string.")

private fun JsonObject.strictCandidateId(name: String): String =
    strictCandidateString(name).also {
        if (!LITE_V5_POSITIVE_ID.matches(it)) rejectLiteV5Candidate("Lite V5 $name must be a positive decimal id.")
    }

private fun rejectLiteV5Candidate(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private const val LITE_V5_SOURCE_APP_ID = "3116"
private const val LITE_V5_SOURCE_CLIENT_VERSION = "11440"
private const val LITE_V5_CREATE_LAST_AREA = "gztx"
private val LITE_V5_JSON = "application/json; charset=utf-8".toMediaType()
private val LITE_V5_INTEGER = Regex("-?(?:0|[1-9][0-9]*)")
private val LITE_V5_POSITIVE_ID = Regex("[1-9][0-9]{0,18}")
private val LITE_V5_CREATE_KEYS = setOf(
    "total_ver", "name", "type", "source", "is_pri", "from_shupinmv",
)
private val LITE_V5_SAVE_KEYS = LITE_V5_CREATE_KEYS + setOf(
    "list_create_userid", "list_create_listid", "list_create_gid",
)
