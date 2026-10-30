package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_READ_PURPOSE
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Lite Cloud-R leaf policy. Shared Lite executor registration is deliberately separate so C1
 * cannot overwrite the Purchased auth-purpose work while that owner is active.
 */
internal class KugouLiteCloudReadAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = SecureRandom().let { random ->
        { randomLiteCloudSeed(random) }
    },
) : KugouAuthenticatedRequestPolicy {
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
            rejectLiteCloud("Cloud-R backend/profile contradicts Lite authority.")
        }
        val logicalBody = validateLiteCloudLogicalRequest(request)
        val userId = credential.accountIdentity.nativeUserId.toLongOrNull()?.takeIf { it > 0L }
            ?: rejectLiteCloud("Cloud-R Lite userid must be a positive numeric provider id.")
        val token = credential.token.takeIf {
            it.isNotBlank() && it.length <= 8192 && it.none { ch -> ch.code < 33 || ch.code == 127 }
        } ?: rejectLiteCloud("Cloud-R Lite token is outside the accepted provider representation.")
        val seed = seedProvider().also(::requireLiteCloudSeed)
        val clientTime = clockSeconds().also {
            if (it < 0L) rejectLiteCloud("Cloud-R Lite clienttime must be non-negative Unix seconds.")
        }.toString()
        val proofPlaintext = buildCloudProofPlaintext(seed, userId, token)
        val proofBytes = standardRsaPkcs1Encrypt(proofPlaintext.toByteArray(StandardCharsets.UTF_8))
        if (proofBytes.size != LITE_CLOUD_RSA_CIPHERTEXT_BYTES) {
            rejectLiteCloud("Cloud-R Lite PKCS#1 proof has an unexpected ciphertext width.")
        }
        val encryptedBody = standardCloudAesEncrypt(logicalBody.toByteArray(StandardCharsets.UTF_8), seed)
        val query = linkedMapOf(
            "clienttime" to clientTime,
            "mid" to device.mid,
            "key" to standardSignParamsKey(LITE_CLOUD_APP_ID, LITE_CLOUD_CLIENT_VERSION, clientTime),
            "clientver" to LITE_CLOUD_CLIENT_VERSION,
            "appid" to LITE_CLOUD_APP_ID,
            "p" to proofBytes.hexUpperLiteCloud(),
        )
        val providerUrl = LITE_CLOUD_READ_URL.toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        return KugouPreparedAuthenticatedRequest(
            request = Request.Builder()
                .url(providerUrl)
                .post(encryptedBody.toRequestBody())
                .tag(
                    KugouAuthResponseLimit::class.java,
                    KugouAuthResponseLimit(CLOUD_READ_MAX_RESPONSE_BYTES),
                )
                .build(),
            responseBodyTransformer = { response ->
                response.bodyBytes
                    ?.let { standardCloudAesDecrypt(it, seed) }
                    ?.let { String(it, StandardCharsets.UTF_8) }
            },
        )
    }

    private fun validateLiteCloudLogicalRequest(request: AuthenticatedRequest): String {
        if (request.purpose != CLOUD_READ_PURPOSE) rejectLiteCloud("Cloud-R Lite purpose mismatch.")
        if (request.method != "POST") rejectLiteCloud("Cloud-R Lite accepts only POST.")
        if (request.query.isNotEmpty()) rejectLiteCloud("Cloud-R Lite logical request must not contain query parameters.")
        if (request.binaryBody != null) rejectLiteCloud("Cloud-R Lite logical request must not contain a binary body.")
        val endpoint = request.endpoint.toHttpUrlOrNull() ?: rejectLiteCloud("Cloud-R Lite endpoint is invalid.")
        if (
            endpoint.scheme != "https" ||
            endpoint.host != LITE_CLOUD_READ_HOST ||
            endpoint.port != 443 ||
            endpoint.encodedPath != LITE_CLOUD_READ_PATH ||
            endpoint.querySize != 0 ||
            endpoint.fragment != null ||
            endpoint.username.isNotEmpty() ||
            endpoint.password.isNotEmpty()
        ) {
            rejectLiteCloud("Cloud-R Lite endpoint is outside the accepted direct HTTPS authority.")
        }
        val body = request.body ?: rejectLiteCloud("Cloud-R Lite logical JSON body is required.")
        val root = parseStrictLiteCloudObject(body)
        if (root.keySet() != LITE_CLOUD_LOGICAL_KEYS) rejectLiteCloud("Cloud-R Lite logical JSON contains unexpected keys.")
        val page = root.strictLiteCloudInt("page")
        val pageSize = root.strictLiteCloudInt("pagesize")
        val getKmr = root.strictLiteCloudInt("getkmr")
        if (page < 1) rejectLiteCloud("Cloud-R Lite page must be positive and one-based.")
        if (pageSize !in 1..100) rejectLiteCloud("Cloud-R Lite pagesize is outside the accepted bound.")
        if (getKmr != 1) rejectLiteCloud("Cloud-R Lite getkmr must equal 1.")
        return body
    }
}

private fun parseStrictLiteCloudObject(body: String): JsonObject {
    val reader = JsonReader(StringReader(body)).apply { strictness = Strictness.STRICT }
    val root = try {
        val parsed = JsonParser.parseReader(reader)
        if (reader.peek() != JsonToken.END_DOCUMENT) {
            rejectLiteCloud("Cloud-R Lite logical JSON must contain exactly one JSON value.")
        }
        parsed
    } catch (_: Exception) {
        rejectLiteCloud("Cloud-R Lite logical JSON body is invalid.")
    }
    return root.takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: rejectLiteCloud("Cloud-R Lite logical JSON body must be an object.")
}

private fun JsonObject.strictLiteCloudInt(name: String): Int {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: rejectLiteCloud("Cloud-R Lite $name must be a JSON integer.")
    val raw = primitive.asString
    if (!LITE_CLOUD_NONNEGATIVE_INTEGER.matches(raw)) rejectLiteCloud("Cloud-R Lite $name must be a JSON integer.")
    return raw.toIntOrNull() ?: rejectLiteCloud("Cloud-R Lite $name is outside the supported integer range.")
}

private fun requireLiteCloudSeed(seed: String) {
    if (seed.length != LITE_CLOUD_AES_SEED_LENGTH || seed.any { it !in 'a'..'z' }) {
        rejectLiteCloud("Cloud-R Lite AES seed must be six lowercase letters.")
    }
}

private fun randomLiteCloudSeed(random: SecureRandom): String = buildString(LITE_CLOUD_AES_SEED_LENGTH) {
    repeat(LITE_CLOUD_AES_SEED_LENGTH) {
        append(('a'.code + random.nextInt(26)).toChar())
    }
}

private fun ByteArray.hexUpperLiteCloud(): String = joinToString("") { "%02X".format(it.toInt() and 0xff) }

private fun rejectLiteCloud(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private const val LITE_CLOUD_READ_URL = "https://mcloudservice.kugou.com/v1/get_list"
private const val LITE_CLOUD_READ_HOST = "mcloudservice.kugou.com"
private const val LITE_CLOUD_READ_PATH = "/v1/get_list"
private const val LITE_CLOUD_APP_ID = "3116"
private const val LITE_CLOUD_CLIENT_VERSION = "11590"
private const val LITE_CLOUD_AES_SEED_LENGTH = 6
private const val LITE_CLOUD_RSA_CIPHERTEXT_BYTES = 128
private val LITE_CLOUD_LOGICAL_KEYS = setOf("page", "pagesize", "getkmr")
private val LITE_CLOUD_NONNEGATIVE_INTEGER = Regex("0|[1-9][0-9]*")
