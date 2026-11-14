package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_CANCEL_ENDPOINT
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_CANCEL_MUTATE_PURPOSE
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_ENDPOINT
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_LIST_ENDPOINT
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_MUTATE_PURPOSE
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_READ_PURPOSE
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/**
 * Lite MV relation policies are scoped to the Lite authenticated gateway.
 * They share operation-purpose keys with Standard, but never its profile,
 * signer, credential namespace, or session authority.
 */
internal fun productionLiteMvCollectPolicies(): Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> =
    mapOf(
        MV_COLLECT_READ_PURPOSE to KugouMvCollectLiteReadPolicy(),
        MV_COLLECT_MUTATE_PURPOSE to KugouMvCollectLiteCollectPolicy(),
        MV_CANCEL_MUTATE_PURPOSE to KugouMvCollectLiteCancelPolicy(),
    )

internal class KugouMvCollectStandardReadPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest =
        prepareReadPolicy(
            request = request,
            credential = credential,
            device = device,
            backend = KugouBackend.STANDARD,
            appId = STANDARD_MV_APP_ID,
            clientVersion = STANDARD_MV_CLIENT_VERSION,
            signingProfile = KugouSigningProfile.STANDARD_ANDROID,
            clockSeconds = clockSeconds,
        )
}

internal class KugouMvCollectLiteReadPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override val backend: KugouBackend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireLiteAuthority(request, credential)
        return prepareReadPolicy(
            request = request,
            credential = credential,
            device = device,
            backend = KugouBackend.LITE,
            appId = LITE_MV_APP_ID,
            clientVersion = LITE_MV_CLIENT_VERSION,
            signingProfile = KugouSigningProfile.LITE_ANDROID,
            clockSeconds = clockSeconds,
        )
    }
}

internal class KugouMvCollectStandardCollectPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = defaultSeedProvider(),
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest =
        prepareMutationPolicy(
            request = request,
            credential = credential,
            device = device,
            backend = KugouBackend.STANDARD,
            expectedPurpose = MV_COLLECT_MUTATE_PURPOSE,
            expectedEndpoint = MV_COLLECT_ENDPOINT,
            appId = STANDARD_MV_APP_ID,
            clientVersion = STANDARD_MV_CLIENT_VERSION,
            rsaEncrypt = ::standardRsaPkcs1Encrypt,
            signKey = ::standardSignParamsKey,
            clockSeconds = clockSeconds,
            seedProvider = seedProvider,
        )
}

internal class KugouMvCollectStandardCancelPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = defaultSeedProvider(),
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest =
        prepareMutationPolicy(
            request = request,
            credential = credential,
            device = device,
            backend = KugouBackend.STANDARD,
            expectedPurpose = MV_CANCEL_MUTATE_PURPOSE,
            expectedEndpoint = MV_CANCEL_ENDPOINT,
            appId = STANDARD_MV_APP_ID,
            clientVersion = STANDARD_MV_CLIENT_VERSION,
            rsaEncrypt = ::standardRsaPkcs1Encrypt,
            signKey = ::standardSignParamsKey,
            clockSeconds = clockSeconds,
            seedProvider = seedProvider,
        )
}

internal class KugouMvCollectLiteCollectPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = defaultSeedProvider(),
) : KugouAuthenticatedRequestPolicy {
    override val backend: KugouBackend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireLiteAuthority(request, credential)
        return prepareMutationPolicy(
            request = request,
            credential = credential,
            device = device,
            backend = KugouBackend.LITE,
            expectedPurpose = MV_COLLECT_MUTATE_PURPOSE,
            expectedEndpoint = MV_COLLECT_ENDPOINT,
            appId = LITE_MV_APP_ID,
            clientVersion = LITE_MV_CLIENT_VERSION,
            rsaEncrypt = ::liteRsaPkcs1Encrypt,
            signKey = ::liteCloudSignParamsKey,
            clockSeconds = clockSeconds,
            seedProvider = seedProvider,
        )
    }
}

internal class KugouMvCollectLiteCancelPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = defaultSeedProvider(),
) : KugouAuthenticatedRequestPolicy {
    override val backend: KugouBackend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireLiteAuthority(request, credential)
        return prepareMutationPolicy(
            request = request,
            credential = credential,
            device = device,
            backend = KugouBackend.LITE,
            expectedPurpose = MV_CANCEL_MUTATE_PURPOSE,
            expectedEndpoint = MV_CANCEL_ENDPOINT,
            appId = LITE_MV_APP_ID,
            clientVersion = LITE_MV_CLIENT_VERSION,
            rsaEncrypt = ::liteRsaPkcs1Encrypt,
            signKey = ::liteCloudSignParamsKey,
            clockSeconds = clockSeconds,
            seedProvider = seedProvider,
        )
    }
}

private fun prepareReadPolicy(
    request: AuthenticatedRequest,
    credential: AccountCredentialEnvelope,
    device: InstallDeviceIdentity,
    backend: KugouBackend,
    appId: String,
    clientVersion: String,
    signingProfile: KugouSigningProfile,
    clockSeconds: () -> Long,
): KugouPreparedAuthenticatedRequest {
    if (request.backend != backend ||
        request.purpose != MV_COLLECT_READ_PURPOSE ||
        request.endpoint != MV_COLLECT_LIST_ENDPOINT ||
        request.method != "POST" ||
        request.query.isNotEmpty() ||
        request.binaryBody != null
    ) rejectMvPolicy("MV collect-list logical request is outside the accepted profile.")
    val logical = parseObject(request.body) ?: rejectMvPolicy("MV collect-list logical body is required.")
    if (logical.keySet() != setOf("page", "pagesize")) rejectMvPolicy("MV collect-list logical keys are invalid.")
    val page = logical.strictPositiveInt("page") ?: rejectMvPolicy("MV collect-list page is invalid.")
    val pageSize = logical.strictPositiveInt("pagesize")?.takeIf { it <= 100 }
        ?: rejectMvPolicy("MV collect-list pagesize is invalid.")
    val userId = credential.numericUserId()
    val token = credential.exactToken()
    val clientTime = clockSeconds().takeIf { it >= 0L }?.toString()
        ?: rejectMvPolicy("MV collect-list clienttime is invalid.")
    val providerBody = JsonObject().apply {
        addProperty("userid", userId)
        addProperty("token", token)
        addProperty("page", page)
        addProperty("pagesize", pageSize)
    }.toString()
    val query = linkedMapOf(
        "appid" to appId,
        "clientver" to clientVersion,
        "mid" to device.mid,
        "uuid" to device.uuid,
        "dfid" to (device.dfid ?: "-"),
        "uuid" to "-",
        "userid" to userId.toString(),
        "token" to token,
        "clienttime" to clientTime,
        "plat" to "1",
    )
    query["signature"] = signingProfile.sign(query, providerBody)
    val url = gatewayUrl(MV_COLLECT_LIST_ENDPOINT, query)
    return KugouPreparedAuthenticatedRequest(
        Request.Builder()
            .url(url)
            .post(providerBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
            .header("dfid", device.dfid ?: "-")
            .header("mid", device.mid)
            .header("clienttime", clientTime)
            .build(),
    )
}

private fun prepareMutationPolicy(
    request: AuthenticatedRequest,
    credential: AccountCredentialEnvelope,
    device: InstallDeviceIdentity,
    backend: KugouBackend,
    expectedPurpose: AuthenticatedRequestPurpose,
    expectedEndpoint: String,
    appId: String,
    clientVersion: String,
    rsaEncrypt: (ByteArray) -> ByteArray,
    signKey: (String, String, String) -> String,
    clockSeconds: () -> Long,
    seedProvider: () -> String,
): KugouPreparedAuthenticatedRequest {
    if (request.backend != backend ||
        request.purpose != expectedPurpose ||
        request.endpoint != expectedEndpoint ||
        request.method != "POST" ||
        request.query.isNotEmpty() ||
        request.binaryBody != null
    ) rejectMvPolicy("MV mutation logical request is outside the accepted profile.")
    val logicalBody = validateMutationBody(request.body)
    val userId = credential.numericUserId()
    val token = credential.exactToken()
    val seed = seedProvider().also(::requireSeed)
    val clientTime = clockSeconds().takeIf { it >= 0L }?.toString()
        ?: rejectMvPolicy("MV mutation clienttime is invalid.")
    val encryptedBody = standardCloudAesEncrypt(logicalBody.toByteArray(StandardCharsets.UTF_8), seed)
    val proof = rsaEncrypt(
        buildCloudProofPlaintext(seed, userId, token).toByteArray(StandardCharsets.UTF_8),
    )
    val query = linkedMapOf(
        "clienttime" to clientTime,
        "mid" to device.mid,
        "key" to signKey(appId, clientVersion, clientTime),
        "dfid" to (device.dfid ?: "-"),
        "uuid" to "-",
        "userid" to userId.toString(),
        "token" to token,
        "clientver" to clientVersion,
        "appid" to appId,
        "p" to proof.hexUpper(),
    )
    val url = collectServiceUrl(expectedEndpoint, query)
    val body = OneShotMvRequestBody(encryptedBody.toRequestBody(JSON_MEDIA_TYPE))
    return KugouPreparedAuthenticatedRequest(
        request = Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json")
            .header("User-Agent", if (expectedEndpoint == MV_COLLECT_ENDPOINT)
                MV_COLLECT_USER_AGENT else MV_CANCEL_USER_AGENT)
            .header("KG-THash", mvHeaderRandom.nextInt(0x10000000).toString())
            .header("dfid", device.dfid ?: "-")
            .header("mid", device.mid)
            .header("clienttime", clientTime)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .build(),
        responseBodyTransformer = { response ->
            val bytes = response.bodyBytes ?: response.body.toByteArray(StandardCharsets.UTF_8)
            val plaintext = String(bytes, StandardCharsets.UTF_8)
            if (parseObject(plaintext) != null) plaintext
            else standardCloudAesDecrypt(bytes, seed)?.let { String(it, StandardCharsets.UTF_8) }
        },
    )
}

private fun validateMutationBody(body: String?): String {
    val root = parseObject(body) ?: rejectMvPolicy("MV mutation logical body is required.")
    if (root.keySet() != setOf("ctype", "data") || root.strictLong("ctype") != 2L) {
        rejectMvPolicy("MV mutation requires ctype=2 only.")
    }
    val data = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
        ?: rejectMvPolicy("MV mutation data must be an array.")
    if (data.size() != 1) rejectMvPolicy("MV mutation is single-target only.")
    val item = data[0].takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: rejectMvPolicy("MV mutation target must be an object.")
    if (item.keySet() != setOf("obj_id") || item.strictLong("obj_id")?.let { it > 0L } != true) {
        rejectMvPolicy("MV mutation obj_id must be one exact positive Provider MV ID.")
    }
    return root.toString()
}

private fun requireLiteAuthority(
    request: AuthenticatedRequest,
    credential: AccountCredentialEnvelope,
) {
    if (request.backend != KugouBackend.LITE ||
        credential.accountIdentity.provider != AccountProvider.KUGOU ||
        credential.protocolProfile != LITE_CREDENTIAL_PROFILE
    ) rejectMvPolicy("MV Lite backend/profile authority mismatch.")
}

private fun AccountCredentialEnvelope.numericUserId(): Long =
    accountIdentity.nativeUserId.toLongOrNull()?.takeIf { it > 0L }
        ?: rejectMvPolicy("MV policy requires a positive numeric KuGou userid.")

private fun AccountCredentialEnvelope.exactToken(): String =
    token.takeIf { it.isNotBlank() && it.length <= 8192 && it.none { ch -> ch.code < 33 || ch.code == 127 } }
        ?: rejectMvPolicy("MV policy token is outside accepted representation.")

private fun parseObject(body: String?): JsonObject? = body?.let {
    runCatching { JsonParser.parseString(it).takeIf(JsonElement::isJsonObject)?.asJsonObject }.getOrNull()
}

private fun JsonObject.strictLong(name: String): Long? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
    val raw = element.toString()
    if (!INTEGER.matches(raw)) return null
    return raw.toLongOrNull()
}

private fun JsonObject.strictPositiveInt(name: String): Int? =
    strictLong(name)?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()

private fun gatewayUrl(path: String, query: Map<String, String>): HttpUrl =
    HttpUrl.Builder().scheme("https").host("gateway.kugou.com").encodedPath(path).apply {
        query.forEach { (name, value) -> addQueryParameter(name, value) }
    }.build()

private fun collectServiceUrl(path: String, query: Map<String, String>): HttpUrl =
    HttpUrl.Builder().scheme("https").host("collectservice.kugou.com").encodedPath(path).apply {
        query.forEach { (name, value) -> addQueryParameter(name, value) }
    }.build()

private class OneShotMvRequestBody(
    private val delegate: RequestBody,
) : RequestBody() {
    override fun contentType() = delegate.contentType()
    override fun contentLength(): Long = delegate.contentLength()
    override fun isOneShot(): Boolean = true
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
}

private fun defaultSeedProvider(): () -> String {
    val random = SecureRandom()
    return {
        buildString(6) {
            repeat(6) { append(('a'.code + random.nextInt(26)).toChar()) }
        }
    }
}

private fun requireSeed(seed: String) {
    if (seed.length != 6 || seed.any { it !in 'a'..'z' }) rejectMvPolicy("MV AES seed must be six lowercase letters.")
}

private fun ByteArray.hexUpper(): String = joinToString("") { "%02X".format(it.toInt() and 0xff) }

private fun rejectMvPolicy(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

// Literal User-Agent template matches both upstream MV implementations.
private const val MV_COLLECT_USER_AGENT = "Android9-1070-\${clientver}-18-0-MV/Care-wifi"
private const val MV_CANCEL_USER_AGENT = "Android9-1070-\${clientver}-18-0-MV/UnCare-wifi"
private val mvHeaderRandom = SecureRandom()

private const val STANDARD_MV_APP_ID = "1005"
private const val STANDARD_MV_CLIENT_VERSION = "20489"
private const val LITE_MV_APP_ID = "3116"
private const val LITE_MV_CLIENT_VERSION = "11440"
private val INTEGER = Regex("-?(0|[1-9][0-9]*)")
private val JSON_MEDIA_TYPE = "application/json;charset=utf-8".toMediaType()
