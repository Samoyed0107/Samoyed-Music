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
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_DELETE_LIST_SECURE_URL
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_DELETE_LIST_PURPOSE
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.toByteString
import okio.BufferedSink

/** Secure Account DELETE_LIST policy registered by Account Auth A2. */
internal class KugouAccountDeleteListAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = SecureRandom().let { random ->
        { randomAccountDeleteSeed(random) }
    },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        val semantics = validateLogicalRequest(request)
        if (credential.accountIdentity.provider != AccountProvider.KUGOU) {
            rejectDeleteList("Account DELETE_LIST requires a KuGou credential.")
        }
        val userId = credential.accountIdentity.nativeUserId.toLongOrNull()
            ?.takeIf { it > 0L }
            ?: rejectDeleteList("Account DELETE_LIST requires a positive numeric KuGou userid.")
        if (credential.token.isBlank()) rejectDeleteList("Account DELETE_LIST requires a nonblank KuGou token.")
        val dfid = device.dfid?.takeIf(String::isNotBlank)
            ?: rejectDeleteList("Account DELETE_LIST requires the authenticated Standard dfid authority.")

        val seed = seedProvider().also(::requireDeleteSeed)
        val clientTime = clockSeconds().also {
            if (it < 0L) rejectDeleteList("Account DELETE_LIST clienttime must be non-negative Unix seconds.")
        }.toString()
        val semanticBody = requireNotNull(request.body)
        val encryptedBody = standardAccountDeleteAesEncrypt(
            semanticBody.toByteArray(StandardCharsets.UTF_8),
            seed,
        ).toByteString().base64()
        val proofBytes = standardRsaPkcs1Encrypt(
            buildCloudProofPlaintext(seed, userId, credential.token).toByteArray(StandardCharsets.UTF_8),
        )
        if (proofBytes.size != STANDARD_DELETE_RSA_CIPHERTEXT_BYTES) {
            rejectDeleteList("Account DELETE_LIST RSA proof width is outside the accepted Standard contract.")
        }
        val query = linkedMapOf(
            "appid" to KUGOU_APP_ID,
            "clientver" to KUGOU_CLIENT_VERSION,
            "clienttime" to clientTime,
            "mid" to device.mid,
            "dfid" to dfid,
            "key" to standardSignParamsKey(KUGOU_APP_ID, KUGOU_CLIENT_VERSION, clientTime),
            "p" to proofBytes.hexUpper(),
        )
        query["signature"] = standardAndroidSignature(query, encryptedBody)
        val providerUrl = ACCOUNT_DELETE_LIST_SECURE_URL.toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val providerContext = KugouAnonymousContext(
            mid = device.mid,
            uuid = device.uuid,
            dfid = dfid,
            userId = userId.toString(),
        )
        val replayableBody = encryptedBody.toRequestBody(DELETE_JSON_MEDIA_TYPE)
        val oneShotBody = OneShotAccountDeleteListRequestBody(replayableBody)
        val providerRequest = Request.Builder()
            .url(providerUrl)
            .post(oneShotBody)
            .header("Accept", "application/json")
            .kugouAndroidHeaders(
                router = ACCOUNT_DELETE_LIST_ROUTER,
                context = providerContext,
                clientTime = clientTime,
            )
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .build()

        return KugouPreparedAuthenticatedRequest(
            request = providerRequest,
            responseBodyTransformer = { response ->
                transformDeleteResponse(
                    response = response,
                    seed = seed,
                    expectedUserId = userId,
                    submittedTotalVersion = semantics.totalVersion,
                )
            },
        )
    }

    private fun validateLogicalRequest(request: AuthenticatedRequest): DeleteSemantics {
        if (request.purpose != ACCOUNT_WRITE_DELETE_LIST_PURPOSE) rejectDeleteList("Account DELETE_LIST purpose mismatch.")
        if (request.method != "POST") rejectDeleteList("Account DELETE_LIST accepts only POST.")
        if (request.endpoint != ACCOUNT_DELETE_LIST_SECURE_URL) {
            rejectDeleteList("Account DELETE_LIST endpoint is not the frozen HTTPS gateway authority.")
        }
        if (request.query.isNotEmpty()) rejectDeleteList("Account DELETE_LIST logical query must be empty.")
        if (request.binaryBody != null) rejectDeleteList("Account DELETE_LIST logical request must not contain a binary body.")
        val body = request.body ?: rejectDeleteList("Account DELETE_LIST logical JSON body is required.")
        val root = parseDeleteObject(body)
        if (root.keySet() != DELETE_SEMANTIC_KEYS) rejectDeleteList("Account DELETE_LIST body contains unexpected semantic keys.")
        val listId = root.strictUnsignedLong("listid")
        if (listId <= 0L) rejectDeleteList("Account DELETE_LIST listid must be positive.")
        val totalVersion = root.strictUnsignedLong("total_ver")
        root.strictUnsignedInt("type")
        return DeleteSemantics(totalVersion)
    }
}

private fun transformDeleteResponse(
    response: KugouAuthHttpResponse,
    seed: String,
    expectedUserId: Long,
    submittedTotalVersion: Long,
): String? {
    if (response.statusCode != 200) return null
    val encrypted = response.bodyBytes ?: return null
    if (encrypted.isEmpty() || encrypted.size > MAX_DELETE_RESPONSE_BYTES || encrypted.size % 16 != 0) return null
    val plaintext = standardAccountDeleteAesDecrypt(encrypted, seed)
        ?.let { String(it, StandardCharsets.UTF_8) }
        ?: return null
    val root = runCatching { JsonParser.parseString(plaintext) }.getOrNull()
        ?.takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: return null
    val status = root.canonicalProviderNumberOrNull("status")?.toIntExactOrNull() ?: return null
    val errorCode = root.canonicalProviderNumberOrNull("error_code")?.toIntExactOrNull() ?: return null
    if (status != 1 || errorCode != 0) return plaintext
    val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null
    val userId = data.canonicalProviderNumberOrNull("userid") ?: return null
    val previous = data.canonicalProviderNumberOrNull("pre_total_ver") ?: return null
    val current = data.canonicalProviderNumberOrNull("total_ver") ?: return null
    data.canonicalProviderNumberOrNull("list_count") ?: return null
    if (userId != expectedUserId || previous != submittedTotalVersion || current < previous) return null
    return plaintext
}

private fun parseDeleteObject(body: String): JsonObject = runCatching { JsonParser.parseString(body) }.getOrNull()
    ?.takeIf(JsonElement::isJsonObject)?.asJsonObject
    ?: rejectDeleteList("Account DELETE_LIST logical body must be a JSON object.")

private fun JsonObject.strictUnsignedLong(name: String): Long {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: rejectDeleteList("Account DELETE_LIST $name must be a JSON integer.")
    val raw = primitive.asString.takeIf(CANONICAL_UNSIGNED_INTEGER::matches)
        ?: rejectDeleteList("Account DELETE_LIST $name must be a canonical non-negative integer.")
    return raw.toLongOrNull() ?: rejectDeleteList("Account DELETE_LIST $name is outside the supported integer range.")
}

private fun JsonObject.strictUnsignedInt(name: String): Int {
    val value = strictUnsignedLong(name)
    return value.toIntExactOrNull()
        ?: rejectDeleteList("Account DELETE_LIST $name is outside the supported integer range.")
}

private fun JsonObject.canonicalProviderNumberOrNull(name: String): Long? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    val raw = when {
        primitive.isNumber -> primitive.asString
        primitive.isString -> primitive.asString
        else -> return null
    }
    if (!CANONICAL_UNSIGNED_INTEGER.matches(raw)) return null
    return raw.toLongOrNull()
}

private fun Long.toIntExactOrNull(): Int? = toInt().takeIf { it.toLong() == this }

private fun requireDeleteSeed(seed: String) {
    if (seed.length != 6 || seed.any { it !in DELETE_SEED_ALPHABET }) {
        rejectDeleteList("Account DELETE_LIST AES seed must be six alphanumeric ASCII characters.")
    }
}

private class OneShotAccountDeleteListRequestBody(
    private val delegate: RequestBody,
) : RequestBody() {
    override fun contentType() = delegate.contentType()
    override fun contentLength(): Long = delegate.contentLength()
    override fun isOneShot(): Boolean = true
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
}

private fun randomAccountDeleteSeed(random: SecureRandom): String = buildString(6) {
    repeat(6) { append(DELETE_SEED_ALPHABET[random.nextInt(DELETE_SEED_ALPHABET.length)]) }
}

private fun ByteArray.hexUpper(): String = joinToString("") { "%02X".format(it.toInt() and 0xff) }

private fun rejectDeleteList(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private data class DeleteSemantics(val totalVersion: Long)

private const val ACCOUNT_DELETE_LIST_ROUTER = "cloudlist.service.kugou.com"
private const val MAX_DELETE_RESPONSE_BYTES = 1_048_576
private const val STANDARD_DELETE_RSA_CIPHERTEXT_BYTES = 128
private const val DELETE_SEED_ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
private val DELETE_SEMANTIC_KEYS = setOf("listid", "total_ver", "type")
private val CANONICAL_UNSIGNED_INTEGER = Regex("0|[1-9][0-9]*")
private val DELETE_JSON_MEDIA_TYPE = "application/json".toMediaType()
