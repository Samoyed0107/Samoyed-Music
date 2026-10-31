package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_CAPACITY_PURPOSE
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_CAPACITY_URL
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class KugouCloudCapacityAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = SecureRandom().let { random ->
        { randomCapacitySeed(random) }
    },
) : StandardKugouAuthenticatedRequestPolicy() {
    private val cloudWireFactory = KugouCloudEncryptedWireFactory(clockSeconds, seedProvider)

    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        val body = validateCapacityLogicalRequest(request, standard = true)
        return cloudWireFactory.prepare(
            operation = KugouCloudEncryptedOperation.Capacity,
            logicalBody = body,
            credential = credential,
            device = device,
        )
    }
}

internal class KugouLiteCloudCapacityAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = SecureRandom().let { random ->
        { randomCapacitySeed(random) }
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
            rejectCapacity("Cloud capacity backend/profile contradicts Lite authority.")
        }
        val logicalBody = validateCapacityLogicalRequest(request, standard = false)
        val userId = credential.accountIdentity.nativeUserId.toLongOrNull()?.takeIf { it > 0L }
            ?: rejectCapacity("Cloud capacity Lite userid must be a positive numeric provider id.")
        val token = credential.token.takeIf {
            it.isNotBlank() && it.length <= 8192 && it.none { ch -> ch.code < 33 || ch.code == 127 }
        } ?: rejectCapacity("Cloud capacity Lite token is outside the accepted provider representation.")
        val seed = seedProvider().also(::requireCapacitySeed)
        val clientTime = clockSeconds().also {
            if (it < 0L) rejectCapacity("Cloud capacity Lite clienttime must be non-negative Unix seconds.")
        }.toString()
        val proofPlaintext = buildCloudProofPlaintext(seed, userId, token)
        val proofBytes = liteRsaPkcs1Encrypt(proofPlaintext.toByteArray(StandardCharsets.UTF_8))
        val encryptedBody = standardCloudAesEncrypt(logicalBody.toByteArray(StandardCharsets.UTF_8), seed)
        val query = linkedMapOf(
            "clienttime" to clientTime,
            "mid" to device.mid,
            "key" to liteCloudSignParamsKey("3116", "11590", clientTime),
            "clientver" to "11590",
            "appid" to "3116",
            "p" to proofBytes.capacityHexUpper(),
        )
        val providerUrl = CLOUD_CAPACITY_URL.toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        return KugouPreparedAuthenticatedRequest(
            request = Request.Builder()
                .url(providerUrl)
                .post(encryptedBody.toRequestBody())
                .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(CLOUD_READ_MAX_RESPONSE_BYTES))
                .build(),
            responseBodyTransformer = { response ->
                response.bodyBytes
                    ?.let { standardCloudAesDecrypt(it, seed) }
                    ?.let { String(it, StandardCharsets.UTF_8) }
            },
        )
    }
}

private fun validateCapacityLogicalRequest(
    request: AuthenticatedRequest,
    standard: Boolean,
): String {
    if (request.purpose != CLOUD_CAPACITY_PURPOSE) rejectCapacity("Cloud capacity purpose mismatch.")
    if (request.method != "POST") rejectCapacity("Cloud capacity accepts only POST.")
    if (request.query.isNotEmpty() || request.binaryBody != null) {
        rejectCapacity("Cloud capacity logical request shape is invalid.")
    }
    val endpoint = request.endpoint.toHttpUrlOrNull() ?: rejectCapacity("Cloud capacity endpoint is invalid.")
    val accepted = CLOUD_CAPACITY_URL.toHttpUrl()
    if (
        endpoint.scheme != accepted.scheme ||
        endpoint.host != accepted.host ||
        endpoint.port != accepted.port ||
        endpoint.encodedPath != accepted.encodedPath ||
        endpoint.querySize != 0 ||
        endpoint.fragment != null ||
        endpoint.username.isNotEmpty() ||
        endpoint.password.isNotEmpty()
    ) {
        rejectCapacity("Cloud capacity endpoint is outside the accepted direct HTTPS authority.")
    }
    val root = runCatching {
        JsonParser.parseString(request.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
    }.getOrNull() ?: rejectCapacity("Cloud capacity logical JSON body is invalid.")
    val expectedKeys = if (standard) setOf("list_ver", "get_vip_type") else setOf("list_ver")
    if (root.keySet() != expectedKeys) rejectCapacity("Cloud capacity logical JSON contains unexpected keys.")
    val listVersion = root.strictCapacityInt("list_ver")
    if (listVersion < 0) rejectCapacity("Cloud capacity list_ver must be non-negative.")
    if (standard && root.strictCapacityInt("get_vip_type") != 2) {
        rejectCapacity("Standard Cloud capacity get_vip_type must equal 2.")
    }
    return requireNotNull(request.body)
}

private fun JsonObject.strictCapacityInt(name: String): Int {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber } ?: rejectCapacity("Cloud capacity $name must be an integer.")
    val raw = primitive.asString
    if (!Regex("[0-9]+").matches(raw)) rejectCapacity("Cloud capacity $name must be an integer.")
    return raw.toIntOrNull() ?: rejectCapacity("Cloud capacity $name is outside the supported range.")
}

private fun randomCapacitySeed(random: SecureRandom): String = buildString(6) {
    repeat(6) { append(('a'.code + random.nextInt(26)).toChar()) }
}

private fun requireCapacitySeed(seed: String) {
    if (seed.length != 6 || seed.any { it !in 'a'..'z' }) {
        rejectCapacity("Cloud capacity AES seed must be six lowercase letters.")
    }
}

private fun ByteArray.capacityHexUpper(): String =
    joinToString("") { "%02X".format(it.toInt() and 0xff) }

private fun rejectCapacity(message: String): Nothing =
    throw UnacceptedAuthProviderWireException(message)
