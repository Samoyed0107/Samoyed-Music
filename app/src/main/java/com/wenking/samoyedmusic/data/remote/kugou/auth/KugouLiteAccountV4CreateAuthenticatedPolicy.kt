package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_CREATE_OWNED_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteProviderGate
import java.io.StringReader
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

internal fun productionLiteAccountCollectionWriteAuthenticatedPolicies(
    providerGate: LiteAccountCollectionWriteProviderGate = LiteAccountCollectionWriteProviderGate.PRODUCTION,
): Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> =
    (if (providerGate.accepts(LITE_V4_CREATE_OWNED_CONTRACT)) {
        mapOf(
            LITE_V4_CREATE_OWNED_CONTRACT.purpose to
                KugouLiteAccountV4CreateAuthenticatedPolicy(providerGate = providerGate),
        )
    } else {
        emptyMap()
    }) + productionLiteAccountCollectionMutationAuthenticatedPolicies(providerGate)

internal class KugouLiteAccountV4CreateAuthenticatedPolicy(
    private val providerGate: LiteAccountCollectionWriteProviderGate =
        LiteAccountCollectionWriteProviderGate.PRODUCTION,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override val backend: KugouBackend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (!providerGate.accepts(LITE_V4_CREATE_OWNED_CONTRACT)) rejectLiteV4Create("Lite V4 Create Provider gate is closed.")
        if (
            request.backend != KugouBackend.LITE ||
            request.purpose != LITE_V4_CREATE_OWNED_CONTRACT.purpose ||
            request.endpoint != LITE_V4_CREATE_OWNED_CONTRACT.endpoint ||
            request.method != "POST" || request.query.isNotEmpty() || request.binaryBody != null ||
            credential.accountIdentity.provider != AccountProvider.KUGOU ||
            credential.protocolProfile != LITE_CREDENTIAL_PROFILE
        ) rejectLiteV4Create("Lite V4 Create authority/operation mismatch.")

        val logical = request.body?.let(::strictLiteV4LogicalObject)
            ?: rejectLiteV4Create("Lite V4 Create requires a JSON object body.")
        if (logical.keySet() != LITE_V4_CREATE_LOGICAL_KEYS) rejectLiteV4Create("Lite V4 Create semantic keys mismatch.")
        val totalVersion = logical.strictV4Long("total_ver").also {
            if (it !in 0L..Int.MAX_VALUE.toLong()) rejectLiteV4Create("Lite V4 Create total_ver invalid.")
        }
        val name = logical.strictV4String("name").takeIf(String::isNotBlank)
            ?: rejectLiteV4Create("Lite V4 Create name is blank.")
        if (logical.strictV4Int("type") != 0 || logical.strictV4Int("source") != 1 ||
            logical.strictV4Int("list_create_userid") != 0 || logical.strictV4Int("list_create_listid") != 0
        ) rejectLiteV4Create("Lite V4 Create semantic values mismatch.")

        val userId = credential.accountIdentity.nativeUserId.takeIf(LITE_V4_POSITIVE_ID::matches)?.toLongOrNull()
            ?: rejectLiteV4Create("Lite V4 userid is invalid.")
        if (credential.token.isBlank() || credential.token.any(Char::isISOControl)) rejectLiteV4Create("Lite V4 token invalid.")
        val dfid = device.dfid?.takeIf { it.isNotBlank() && it != "-" } ?: rejectLiteV4Create("Lite V4 requires DFID.")
        if (device.mid.isBlank() || device.uuid.isBlank()) rejectLiteV4Create("Lite V4 requires MID/UUID.")
        val now = clockSeconds().also { if (it <= 0L) rejectLiteV4Create("Lite V4 clienttime invalid.") }

        val providerBody = JsonObject().apply {
            addProperty("userid", userId)
            addProperty("token", credential.token)
            addProperty("total_ver", totalVersion)
            addProperty("name", name)
            addProperty("type", 0)
            addProperty("source", 1)
            addProperty("list_create_userid", 0)
            addProperty("list_create_listid", 0)
        }.toString()
        return preparedLiteAccountCollectionRequest(
            endpoint = LITE_V4_CREATE_OWNED_CONTRACT.endpoint,
            providerBody = providerBody,
            device = device,
            dfid = dfid,
            clientTime = now,
        )
    }
}

internal fun preparedLiteAccountCollectionRequest(
    endpoint: String,
    providerBody: String,
    device: InstallDeviceIdentity,
    dfid: String,
    clientTime: Long,
): KugouPreparedAuthenticatedRequest {
    val query = linkedMapOf(
        "appid" to LITE_ACCOUNT_WRITE_APP_ID,
        "clientver" to LITE_ACCOUNT_WRITE_CLIENT_VERSION,
        "mid" to device.mid,
        "uuid" to device.uuid,
        "dfid" to dfid,
        "clienttime" to clientTime.toString(),
    )
    query["signature"] = KugouSigningProfile.LITE_ANDROID.sign(query, providerBody)
    val url = LITE_ACCOUNT_WRITE_GATEWAY.toHttpUrl().newBuilder()
        .encodedPath(endpoint)
        .apply { query.toSortedMap().forEach { (key, value) -> addQueryParameter(key, value) } }
        .build()
    val delegate = providerBody.toRequestBody(LITE_ACCOUNT_WRITE_JSON)
    val oneShotBody = object : RequestBody() {
        override fun contentType() = delegate.contentType()
        override fun contentLength() = delegate.contentLength()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
    }
    return KugouPreparedAuthenticatedRequest(
        Request.Builder().url(url).post(oneShotBody)
            .header("Content-Type", LITE_ACCOUNT_WRITE_CONTENT_TYPE)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .build(),
    )
}

internal fun validateLiteAccountWriteCredentialAndDevice(
    credential: AccountCredentialEnvelope,
    device: InstallDeviceIdentity,
    allowPlaceholderDfid: Boolean = false,
): Pair<Long, String> {
    if (credential.accountIdentity.provider != AccountProvider.KUGOU || credential.protocolProfile != LITE_CREDENTIAL_PROFILE)
        throw UnacceptedAuthProviderWireException("Lite account write credential profile mismatch.")
    val userId = credential.accountIdentity.nativeUserId.takeIf(LITE_ACCOUNT_WRITE_POSITIVE_ID::matches)?.toLongOrNull()
        ?: throw UnacceptedAuthProviderWireException("Lite account write userid invalid.")
    if (credential.token.isBlank() || credential.token.any(Char::isISOControl))
        throw UnacceptedAuthProviderWireException("Lite account write token invalid.")
    val dfid = device.dfid?.takeIf { it.isNotBlank() && it != "-" }
        ?: "-".takeIf { allowPlaceholderDfid }
        ?: throw UnacceptedAuthProviderWireException("Lite account write requires DFID.")
    if (device.mid.isBlank() || device.uuid.isBlank())
        throw UnacceptedAuthProviderWireException("Lite account write requires MID/UUID.")
    return userId to dfid
}

private fun strictLiteV4LogicalObject(body: String): JsonObject? = runCatching {
    JsonReader(StringReader(body)).use { reader ->
        reader.strictness = Strictness.STRICT
        fun consume() {
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject(); val names = mutableSetOf<String>()
                    while (reader.hasNext()) { require(names.add(reader.nextName())); consume() }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> { reader.beginArray(); while (reader.hasNext()) consume(); reader.endArray() }
                JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NULL -> reader.nextNull()
                else -> error("Invalid Lite V4 JSON.")
            }
        }
        consume(); require(reader.peek() == JsonToken.END_DOCUMENT)
    }
    JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
}.getOrNull()

private fun JsonObject.strictV4Int(name: String): Int = strictV4IntegerText(name).toIntOrNull()
    ?: rejectLiteV4Create("Lite V4 $name outside Int range.")
private fun JsonObject.strictV4Long(name: String): Long = strictV4IntegerText(name).toLongOrNull()
    ?: rejectLiteV4Create("Lite V4 $name outside Long range.")
private fun JsonObject.strictV4IntegerText(name: String): String {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.takeIf { it.isNumber }
        ?: rejectLiteV4Create("Lite V4 $name must be integer.")
    return primitive.asString.takeIf(LITE_ACCOUNT_WRITE_INTEGER::matches)
        ?: rejectLiteV4Create("Lite V4 $name must be integer.")
}
private fun JsonObject.strictV4String(name: String): String =
    get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.takeIf { it.isString }?.asString
        ?: rejectLiteV4Create("Lite V4 $name must be string.")
private fun rejectLiteV4Create(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

internal const val LITE_ACCOUNT_WRITE_GATEWAY = "https://gateway.kugou.com"
internal const val LITE_ACCOUNT_WRITE_APP_ID = "3116"
internal const val LITE_ACCOUNT_WRITE_CLIENT_VERSION = "11590"
internal const val LITE_ACCOUNT_WRITE_CONTENT_TYPE = "application/json;charset=utf-8"
internal val LITE_ACCOUNT_WRITE_JSON = LITE_ACCOUNT_WRITE_CONTENT_TYPE.toMediaType()
internal val LITE_ACCOUNT_WRITE_INTEGER = Regex("-?(?:0|[1-9][0-9]*)")
internal val LITE_ACCOUNT_WRITE_POSITIVE_ID = Regex("[1-9][0-9]{0,18}")
private val LITE_V4_POSITIVE_ID = LITE_ACCOUNT_WRITE_POSITIVE_ID
private val LITE_V4_CREATE_LOGICAL_KEYS = setOf(
    "total_ver", "name", "type", "source", "list_create_userid", "list_create_listid",
)
