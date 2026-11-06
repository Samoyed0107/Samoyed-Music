package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfile
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_EXACT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_INFO_ENDPOINT
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_LIST_ENDPOINT
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_LIST_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_SINGER_ENDPOINT
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_SINGER_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_UNFOLLOW_SINGER_ENDPOINT
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_UNFOLLOW_SINGER_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.ByteString.Companion.toByteString

internal class KugouArtistFollowInfoAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val tempKeyProvider: () -> String = ::randomArtistTempKey,
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareArtistExactWire(
        request = request,
        credential = credential,
        device = device,
        expectedPurpose = ARTIST_FOLLOW_EXACT_READ_PURPOSE,
        expectedEndpoint = ARTIST_FOLLOW_INFO_ENDPOINT,
        mutation = false,
        clockSeconds = clockSeconds,
        tempKeyProvider = tempKeyProvider,
    )
}

internal class KugouArtistFollowSingerAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val tempKeyProvider: () -> String = ::randomArtistTempKey,
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareArtistExactWire(
        request = request,
        credential = credential,
        device = device,
        expectedPurpose = ARTIST_FOLLOW_SINGER_PURPOSE,
        expectedEndpoint = ARTIST_FOLLOW_SINGER_ENDPOINT,
        mutation = true,
        clockSeconds = clockSeconds,
        tempKeyProvider = tempKeyProvider,
    )
}

internal class KugouArtistUnfollowSingerAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val tempKeyProvider: () -> String = ::randomArtistTempKey,
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareArtistExactWire(
        request = request,
        credential = credential,
        device = device,
        expectedPurpose = ARTIST_UNFOLLOW_SINGER_PURPOSE,
        expectedEndpoint = ARTIST_UNFOLLOW_SINGER_ENDPOINT,
        mutation = true,
        clockSeconds = clockSeconds,
        tempKeyProvider = tempKeyProvider,
    )
}

/**
 * Lite Artist follow-service candidate: uses the independent Lite app signing profile
 * and Lite credential namespace. Debug-only pending real Provider read/write proof.
 * This must never be interpreted as Standard fallback or Release acceptance.
 */
internal fun productionLiteArtistFollowDebugPolicies(): Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> =
    if (com.wenking.samoyedmusic.BuildConfig.DEBUG) mapOf(
        ARTIST_FOLLOW_EXACT_READ_PURPOSE to KugouArtistLiteExactPolicy(),
        ARTIST_FOLLOW_LIST_READ_PURPOSE to KugouArtistLiteListPolicy(),
        ARTIST_FOLLOW_SINGER_PURPOSE to KugouArtistLiteMutationPolicy(follow = true),
        ARTIST_UNFOLLOW_SINGER_PURPOSE to KugouArtistLiteMutationPolicy(follow = false),
    ) else emptyMap()

internal class KugouArtistLiteExactPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val tempKeyProvider: () -> String = ::randomArtistTempKey,
) : KugouAuthenticatedRequestPolicy {
    override val backend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareArtistExactWire(
        request, credential, device, ARTIST_FOLLOW_EXACT_READ_PURPOSE, ARTIST_FOLLOW_INFO_ENDPOINT,
        mutation = false, clockSeconds = clockSeconds, tempKeyProvider = tempKeyProvider,
        profile = ARTIST_LITE_CANDIDATE_PROFILE,
    )
}

internal class KugouArtistLiteMutationPolicy(
    private val follow: Boolean,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val tempKeyProvider: () -> String = ::randomArtistTempKey,
) : KugouAuthenticatedRequestPolicy {
    override val backend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest = prepareArtistExactWire(
        request, credential, device,
        if (follow) ARTIST_FOLLOW_SINGER_PURPOSE else ARTIST_UNFOLLOW_SINGER_PURPOSE,
        if (follow) ARTIST_FOLLOW_SINGER_ENDPOINT else ARTIST_UNFOLLOW_SINGER_ENDPOINT,
        mutation = true, clockSeconds = clockSeconds, tempKeyProvider = tempKeyProvider,
        profile = ARTIST_LITE_CANDIDATE_PROFILE,
    )
}

private val ARTIST_LITE_CANDIDATE_PROFILE =
    KugouRequestProfiles.ACCEPTED_RECOGNITION_LITE_3116_11440

internal class KugouArtistFollowListAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest =
        prepareArtistListWire(request, credential, device, clockSeconds)
}

internal class KugouArtistLiteListPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override val backend = KugouBackend.LITE
    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest =
        prepareArtistListWire(request, credential, device, clockSeconds, ARTIST_LITE_CANDIDATE_PROFILE)
}

private fun prepareArtistListWire(
    request: AuthenticatedRequest,
    credential: AccountCredentialEnvelope,
    device: InstallDeviceIdentity,
    clockSeconds: () -> Long,
    profile: KugouRequestProfile = KugouRequestProfiles.STANDARD_MAIN_1005_20489,
): KugouPreparedAuthenticatedRequest {
        if (request.backend != profile.backend ||
            (profile.backend == KugouBackend.LITE && credential.protocolProfile != LITE_CREDENTIAL_PROFILE) ||
            request.purpose != ARTIST_FOLLOW_LIST_READ_PURPOSE ||
            request.endpoint != ARTIST_FOLLOW_LIST_ENDPOINT ||
            request.method != "POST" ||
            request.query.isNotEmpty() ||
            request.binaryBody != null
        ) rejectArtistWire("Artist follow-list logical request is outside the accepted contract.")
        val semantic = strictObject(request.body)
            ?: rejectArtistWire("Artist follow-list logical JSON is required.")
        if (semantic.keySet() != setOf("page", "page_size")) {
            rejectArtistWire("Artist follow-list logical JSON contains unexpected fields.")
        }
        val page = semantic.strictPositiveInt("page")
            ?: rejectArtistWire("Artist follow-list page is invalid.")
        val pageSize = semantic.strictPositiveInt("page_size")?.takeIf { it <= 100 }
            ?: rejectArtistWire("Artist follow-list page size is invalid.")
        val userId = credential.requireArtistUserId()
        val clientTime = clockSeconds().takeIf { it >= 0L }
            ?: rejectArtistWire("Artist follow-list clienttime is invalid.")
        val proofPlain = JsonObject().apply {
            addProperty("clienttime", clientTime)
            addProperty("token", credential.token)
        }.toString()
        val proofBytes = proofPlain.toByteArray(StandardCharsets.UTF_8)
        val proof = (if (profile.backend == KugouBackend.LITE)
            liteRawRsaNoPaddingProof(proofBytes)
        else standardRawRsaNoPaddingProof(proofBytes)).toByteString().hex().uppercase()
        val providerBody = JsonObject().apply {
            addProperty("merge", 2)
            addProperty("need_iden_type", 1)
            addProperty("ext_params", "k_pic,jumptype,singerid,score")
            addProperty("userid", userId)
            addProperty("type", 0)
            addProperty("id_type", 0)
            // Public /v4/follow_list Lite contract has no paginated body fields.
            // Keep existing Standard behavior unchanged.
            if (profile.backend == KugouBackend.STANDARD) {
                addProperty("page", page)
                addProperty("page_size", pageSize)
            }
            addProperty("p", proof)
        }.toString()
        return buildArtistRequest(
            endpoint = ARTIST_FOLLOW_LIST_ENDPOINT,
            providerBody = providerBody,
            device = device,
            clientTime = clientTime,
            router = ARTIST_FOLLOW_LIST_ROUTER,
            extraQuery = mapOf("plat" to "1"),
            noAutomaticReplay = false,
            oneShot = false,
            profile = profile,
        )
}

internal enum class ArtistExactRsaAuthority { StandardPkcs1, LitePkcs1 }

internal fun artistExactRsaAuthority(profile: KugouRequestProfile): ArtistExactRsaAuthority =
    when (profile.backend) {
        KugouBackend.STANDARD -> ArtistExactRsaAuthority.StandardPkcs1
        KugouBackend.LITE -> ArtistExactRsaAuthority.LitePkcs1
    }

private fun prepareArtistExactWire(
    request: AuthenticatedRequest,
    credential: AccountCredentialEnvelope,
    device: InstallDeviceIdentity,
    expectedPurpose: AuthenticatedRequestPurpose,
    expectedEndpoint: String,
    mutation: Boolean,
    clockSeconds: () -> Long,
    tempKeyProvider: () -> String,
    profile: KugouRequestProfile = KugouRequestProfiles.STANDARD_MAIN_1005_20489,
): KugouPreparedAuthenticatedRequest {
    if (request.backend != profile.backend ||
        (profile.backend == KugouBackend.LITE && credential.protocolProfile != LITE_CREDENTIAL_PROFILE) ||
        request.purpose != expectedPurpose ||
        request.endpoint != expectedEndpoint ||
        request.method != "POST" ||
        request.query.isNotEmpty() ||
        request.binaryBody != null
    ) rejectArtistWire("Artist exact logical request is outside the accepted contract.")
    val semantic = strictObject(request.body) ?: rejectArtistWire("Artist exact logical JSON is required.")
    if (semantic.keySet() != setOf("singerid")) rejectArtistWire("Artist exact logical JSON contains unexpected fields.")
    val singerId = semantic.strictPositiveLong("singerid")
        ?: rejectArtistWire("Artist singerid must be a positive exact integer.")
    val userId = credential.requireArtistUserId()
    val clientTime = clockSeconds().takeIf { it >= 0L }
        ?: rejectArtistWire("Artist clienttime is invalid.")
    val tempKey = tempKeyProvider().takeIf { ARTIST_TEMP_KEY.matches(it) }
        ?: rejectArtistWire("Artist temporary key is invalid.")

    val encryptedParams = encryptArtistParams(
        JsonObject().apply {
            addProperty("singerid", singerId)
            addProperty("token", credential.token)
        }.toString(),
        tempKey,
    )
    val proofPlaintext = JsonObject().apply {
        addProperty("clienttime", clientTime)
        addProperty("key", tempKey)
    }.toString().toByteArray(StandardCharsets.UTF_8)
    val proof = when (artistExactRsaAuthority(profile)) {
        ArtistExactRsaAuthority.StandardPkcs1 -> standardRsaPkcs1Encrypt(proofPlaintext)
        ArtistExactRsaAuthority.LitePkcs1 -> liteRsaPkcs1Encrypt(proofPlaintext)
    }.toByteString().hex()
    val providerBody = JsonObject().apply {
        addProperty("plat", 0)
        addProperty("userid", userId)
        addProperty("singerid", singerId)
        if (mutation) addProperty("source", ARTIST_FOLLOW_SOURCE)
        addProperty("p", proof)
        addProperty("params", encryptedParams)
    }.toString()
    return buildArtistRequest(
        endpoint = expectedEndpoint,
        providerBody = providerBody,
        device = device,
        clientTime = clientTime,
        router = null,
        noAutomaticReplay = mutation,
        oneShot = mutation,
        profile = profile,
    )
}

private fun buildArtistRequest(
    endpoint: String,
    providerBody: String,
    device: InstallDeviceIdentity,
    clientTime: Long,
    router: String?,
    extraQuery: Map<String, String> = emptyMap(),
    noAutomaticReplay: Boolean,
    oneShot: Boolean,
    profile: KugouRequestProfile = KugouRequestProfiles.STANDARD_MAIN_1005_20489,
): KugouPreparedAuthenticatedRequest {
    val time = clientTime.toString()
    val query = linkedMapOf(
        "appid" to profile.appId,
        "clientver" to profile.clientVersion,
        "mid" to device.mid,
        "uuid" to device.uuid,
        "dfid" to (device.dfid ?: "-"),
        "clienttime" to time,
    )
    query.putAll(extraQuery)
    query["signature"] = profile.sign(query, providerBody)
    val url = okhttp3.HttpUrl.Builder()
        .scheme("https")
        .host(ARTIST_GATEWAY_HOST)
        .encodedPath(endpoint)
        .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
        .build()
    val baseBody = providerBody.toRequestBody(JSON_MEDIA_TYPE)
    val body = if (oneShot) OneShotArtistRequestBody(baseBody) else baseBody
    val context = KugouAnonymousContext(
        mid = device.mid,
        uuid = device.uuid,
        dfid = device.dfid ?: "-",
    )
    val builder = Request.Builder()
        .url(url)
        .post(body)
        .header("Accept", "application/json")
        .kugouAndroidHeaders(router = router, context = context, clientTime = time)
    if (noAutomaticReplay) builder.tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
    return KugouPreparedAuthenticatedRequest(builder.build())
}

private class OneShotArtistRequestBody(
    private val delegate: RequestBody,
) : RequestBody() {
    override fun contentType() = delegate.contentType()
    override fun contentLength(): Long = delegate.contentLength()
    override fun isOneShot(): Boolean = true
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
}

private fun AccountCredentialEnvelope.requireArtistUserId(): Long {
    if (accountIdentity.provider != AccountProvider.KUGOU || token.isBlank()) {
        rejectArtistWire("Artist policy requires a KuGou credential.")
    }
    return accountIdentity.nativeUserId.toLongOrNull()?.takeIf { it > 0L }
        ?: rejectArtistWire("Artist policy requires a positive numeric KuGou userid.")
}

private fun encryptArtistParams(plainText: String, tempKey: String): String {
    val digest = MessageDigest.getInstance("MD5")
        .digest(tempKey.toByteArray(StandardCharsets.UTF_8))
        .toByteString().hex()
    val key = digest.toByteArray(StandardCharsets.UTF_8)
    val iv = digest.takeLast(16).toByteArray(StandardCharsets.UTF_8)
    return Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        doFinal(plainText.toByteArray(StandardCharsets.UTF_8)).toByteString().hex()
    }
}

private fun strictObject(body: String?): JsonObject? = body?.let {
    runCatching { JsonParser.parseString(it).takeIf(JsonElement::isJsonObject)?.asJsonObject }.getOrNull()
}

private fun JsonObject.strictPositiveLong(name: String): Long? {
    val value = get(name) ?: return null
    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return null
    val raw = value.toString()
    if (!POSITIVE_INTEGER.matches(raw)) return null
    return raw.toLongOrNull()?.takeIf { it > 0L }
}

private fun JsonObject.strictPositiveInt(name: String): Int? =
    strictPositiveLong(name)?.takeIf { it <= Int.MAX_VALUE.toLong() }?.toInt()

private fun randomArtistTempKey(): String {
    val random = SecureRandom()
    return buildString(16) {
        repeat(16) { append(ARTIST_TEMP_ALPHABET[random.nextInt(ARTIST_TEMP_ALPHABET.length)]) }
    }
}

private fun rejectArtistWire(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private const val ARTIST_GATEWAY_HOST = "gateway.kugou.com"
private const val ARTIST_FOLLOW_LIST_ROUTER = "relationuser.kugou.com"
private const val ARTIST_FOLLOW_SOURCE = 7
private const val ARTIST_TEMP_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
private val ARTIST_TEMP_KEY = Regex("[a-z0-9]{16}")
private val POSITIVE_INTEGER = Regex("[1-9][0-9]*")
private val JSON_MEDIA_TYPE = "application/json;charset=utf-8".toMediaType()
