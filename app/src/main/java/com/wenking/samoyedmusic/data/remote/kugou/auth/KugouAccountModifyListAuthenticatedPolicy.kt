package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.ByteString.Companion.toByteString

/** Exact Standard 20.8.0 V4 modify_list Rename authority; isolated from generic CloudList writes. */
internal class KugouAccountModifyListAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = SecureRandom().let { random ->
        { randomModifyListSeed(random) }
    },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        val semantic = validateLogicalRequest(request)
        if (credential.accountIdentity.provider != AccountProvider.KUGOU) {
            rejectModifyList("V4 modify_list requires a KuGou credential.")
        }
        val userId = credential.accountIdentity.nativeUserId.toLongOrNull()
            ?.takeIf { it > 0L }
            ?: rejectModifyList("V4 modify_list requires a positive numeric KuGou userid.")
        if (credential.token.isBlank()) rejectModifyList("V4 modify_list requires a nonblank KuGou token.")

        val seed = seedProvider().also(::requireModifyListSeed)
        val clientTime = clockSeconds().also {
            if (it < 0L) rejectModifyList("V4 modify_list clienttime must be non-negative Unix seconds.")
        }.toString()
        val dfid = device.dfid ?: "-"

        val enckeyBytes = standardRsaPkcs1Encrypt(seed.toByteArray(StandardCharsets.UTF_8))
        if (enckeyBytes.size != STANDARD_V4_RSA_CIPHERTEXT_BYTES) {
            rejectModifyList("V4 modify_list RSA proof width is outside the accepted Standard contract.")
        }
        val tokenPayload = JsonObject().apply { addProperty("token", credential.token) }.toString()
        val encstr = standardV4ModifyListAesEncrypt(
            tokenPayload.toByteArray(StandardCharsets.UTF_8),
            seed,
        ).toByteString().base64()

        val providerBody = JsonObject().apply {
            semantic.entrySet().forEach { (name, value) -> add(name, value.deepCopy()) }
            addProperty("userid", userId)
            addProperty("enckey", enckeyBytes.hexUpper())
            addProperty("encstr", encstr)
        }.toString()
        val profile = KugouRequestProfiles.STANDARD_ACCOUNT_WRITE_1005_20809
        val query = linkedMapOf(
            "appid" to profile.appId,
            "clientver" to profile.clientVersion,
            "mid" to device.mid,
            "clienttime" to clientTime,
            "dfid" to dfid,
        )
        query["signature"] = profile.sign(query, providerBody)

        val providerUrl = HttpUrl.Builder()
            .scheme("https")
            .host(MODIFY_LIST_GATEWAY_HOST)
            .encodedPath(ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT)
            .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        val providerContext = KugouAnonymousContext(
            mid = device.mid,
            uuid = device.uuid,
            dfid = dfid,
            userId = userId.toString(),
        )
        val replayableBody = providerBody.toRequestBody(MODIFY_LIST_JSON_MEDIA_TYPE)
        val oneShotBody = object : RequestBody() {
            override fun contentType() = replayableBody.contentType()
            override fun contentLength() = replayableBody.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = replayableBody.writeTo(sink)
        }
        val providerRequest = Request.Builder()
            .url(providerUrl)
            .post(oneShotBody)
            .header("Accept", "application/json")
            .kugouAndroidHeaders(context = providerContext, clientTime = clientTime)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .build()

        return KugouPreparedAuthenticatedRequest(request = providerRequest)
    }

    private fun validateLogicalRequest(request: AuthenticatedRequest): JsonObject {
        if (request.purpose != ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE) {
            rejectModifyList("V4 modify_list purpose mismatch.")
        }
        if (request.endpoint != ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT) {
            rejectModifyList("V4 modify_list endpoint mismatch.")
        }
        if (request.method != "POST") rejectModifyList("V4 modify_list accepts only POST.")
        if (request.query.isNotEmpty()) rejectModifyList("V4 modify_list logical query must be empty.")
        if (request.binaryBody != null) rejectModifyList("V4 modify_list logical binary body is unsupported.")
        val root = runCatching { JsonParser.parseString(requireNotNull(request.body)) }.getOrNull()
            ?.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: rejectModifyList("V4 modify_list logical body must be a JSON object.")
        if (root.keySet() != MODIFY_LIST_SEMANTIC_KEYS) {
            rejectModifyList("V4 modify_list body contains missing or unexpected semantic keys.")
        }
        root.strictUnsignedLong("total_ver")
        if (root.strictPositiveInt("listid") <= 0) rejectModifyList("V4 modify_list listid must be positive.")
        if (root.strictInt("type") != 0) rejectModifyList("V4 Rename accepts only Owned provider type 0.")
        if (root.strictString("name").isBlank()) rejectModifyList("V4 Rename name must be nonblank.")
        root.strictInt("sort")
        root.strictBoolean("is_pri")
        root.strictBoolean("is_mutual")
        if (root.strictInt("support_pub") != 1) rejectModifyList("V4 Rename support_pub must equal 1.")
        root.strictString("tags")
        root.strictString("intro")
        return root
    }
}

private fun JsonObject.strictString(name: String): String {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isString }
        ?: rejectModifyList("V4 modify_list $name must be a JSON string.")
    return primitive.asString
}

private fun JsonObject.strictBoolean(name: String): Boolean {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isBoolean }
        ?: rejectModifyList("V4 modify_list $name must be a JSON boolean.")
    return primitive.asBoolean
}

private fun JsonObject.strictInt(name: String): Int {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: rejectModifyList("V4 modify_list $name must be a JSON integer.")
    return primitive.asString.toIntOrNull()
        ?: rejectModifyList("V4 modify_list $name is outside the supported integer shape.")
}

private fun JsonObject.strictPositiveInt(name: String): Int = strictInt(name).also {
    if (it <= 0) rejectModifyList("V4 modify_list $name must be positive.")
}

private fun JsonObject.strictUnsignedLong(name: String): Long {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: rejectModifyList("V4 modify_list $name must be a JSON integer.")
    val raw = primitive.asString
    if (!MODIFY_LIST_UNSIGNED_INTEGER.matches(raw)) {
        rejectModifyList("V4 modify_list $name must be a canonical non-negative integer.")
    }
    return raw.toLongOrNull()
        ?: rejectModifyList("V4 modify_list $name is outside the supported integer range.")
}

private fun requireModifyListSeed(seed: String) {
    if (seed.length != 6 || seed.any { it !in MODIFY_LIST_SEED_ALPHABET }) {
        rejectModifyList("V4 modify_list AES seed must be six alphanumeric ASCII characters.")
    }
}

private fun randomModifyListSeed(random: SecureRandom): String = buildString(6) {
    repeat(6) { append(MODIFY_LIST_SEED_ALPHABET[random.nextInt(MODIFY_LIST_SEED_ALPHABET.length)]) }
}

private fun ByteArray.hexUpper(): String = joinToString("") { "%02X".format(it.toInt() and 0xff) }

private fun rejectModifyList(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private const val MODIFY_LIST_GATEWAY_HOST = "gateway.kugou.com"
private const val STANDARD_V4_RSA_CIPHERTEXT_BYTES = 128
private const val MODIFY_LIST_SEED_ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
private val MODIFY_LIST_UNSIGNED_INTEGER = Regex("0|[1-9][0-9]*")
private val MODIFY_LIST_JSON_MEDIA_TYPE = "application/json;charset=utf-8".toMediaType()
private val MODIFY_LIST_SEMANTIC_KEYS = setOf(
    "total_ver",
    "listid",
    "type",
    "name",
    "sort",
    "is_pri",
    "is_mutual",
    "support_pub",
    "tags",
    "intro",
)
