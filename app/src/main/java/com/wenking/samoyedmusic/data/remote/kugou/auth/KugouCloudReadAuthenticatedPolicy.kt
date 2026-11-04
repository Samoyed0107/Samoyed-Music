package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.library.remote.ACCOUNT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_ADD_LIST_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_ADD_SONGS_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_DELETE_LIST_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_DELETE_SONGS_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal val CLOUD_READ_AUTHENTICATED_PURPOSE = AuthenticatedRequestPurpose("cloud-read")
internal const val CLOUD_READ_MAX_RESPONSE_BYTES = 1_048_576L

internal fun productionAuthenticatedRequestPolicies(): Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> =
    mapOf(
        CLOUD_READ_AUTHENTICATED_PURPOSE to KugouCloudReadAuthenticatedPolicy(),
        com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_CAPACITY_PURPOSE to KugouCloudCapacityAuthenticatedPolicy(),
        com.wenking.samoyedmusic.data.remote.kugou.CLOUD_SOURCE_RESOLVE_PURPOSE to KugouCloudPlaybackAuthenticatedPolicy(),
        CLOUD_WRITE_UPLOAD_AUTH_PURPOSE to KugouCloudWriteUploadAuthPolicy(),
        CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE to KugouCloudWriteUploadInitiatePolicy(),
        CLOUD_WRITE_UPLOAD_PART_PURPOSE to KugouCloudWriteUploadPartPolicy(),
        CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE to KugouCloudWriteUploadCompletePolicy(),
        CLOUD_WRITE_ADD_FILES_PURPOSE to KugouCloudWriteAddFilesPolicy(),
        CLOUD_WRITE_DELETE_PURPOSE to KugouCloudWriteDeletePolicy(),
        PROFILE_READ_AUTHENTICATED_PURPOSE to KugouProfileReadAuthenticatedPolicy(),
        LISTENING_RANK_READ_AUTHENTICATED_PURPOSE to KugouListeningRankReadAuthenticatedPolicy(),
        ACCOUNT_READ_PURPOSE to KugouAccountReadAuthenticatedPolicy(),
        PURCHASED_READ_PURPOSE to KugouPurchasedReadAuthenticatedPolicy(),
        ACCOUNT_WRITE_ADD_LIST_PURPOSE to KugouAccountAddListAuthenticatedPolicy(),
        ACCOUNT_WRITE_ADD_SONGS_PURPOSE to KugouAccountAddSongsAuthenticatedPolicy(),
        ACCOUNT_WRITE_DELETE_SONGS_PURPOSE to KugouAccountDeleteSongsAuthenticatedPolicy(),
        ACCOUNT_WRITE_DELETE_LIST_PURPOSE to KugouAccountDeleteListAuthenticatedPolicy(),
        ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE to KugouAccountModifyListAuthenticatedPolicy(),
        // Relationship READs are available in both release and debug. Write policies
        // remain intentionally absent from Release until operation-specific acceptance.
        com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_EXACT_READ_PURPOSE to KugouArtistFollowInfoAuthenticatedPolicy(),
        com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_LIST_READ_PURPOSE to KugouArtistFollowListAuthenticatedPolicy(),
        com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_READ_PURPOSE to KugouMvCollectStandardReadPolicy(),
        KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE to KugouTrackerAuthenticatedPolicy(),
        STANDARD_DOWNLOAD_PRIVILEGE_PURPOSE to KugouDownloadPrivilegeAuthenticatedPolicy(),
        com.wenking.samoyedmusic.data.remote.kugou.KUGOU_AUDIO_IDENTITY_PURPOSE to KugouAudioIdentityAuthenticatedPolicy(),
        com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior.PLAY.purpose to StandardMvAuthenticatedPolicy(),
        com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior.DOWNLOAD.purpose to StandardMvAuthenticatedPolicy(),
    ) + if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
        // Controlled debug-only real Provider operations; never present in release registry.
        mapOf(
            com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_SINGER_PURPOSE to KugouArtistFollowSingerAuthenticatedPolicy(),
            com.wenking.samoyedmusic.feature.account.artist.ARTIST_UNFOLLOW_SINGER_PURPOSE to KugouArtistUnfollowSingerAuthenticatedPolicy(),
            com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_MUTATE_PURPOSE to KugouMvCollectStandardCollectPolicy(),
            com.wenking.samoyedmusic.feature.account.mvcollect.MV_CANCEL_MUTATE_PURPOSE to KugouMvCollectStandardCancelPolicy(),
        )
    } else emptyMap()

internal class KugouCloudReadAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = SecureRandom().let { random ->
        { randomLowercaseLetters(random, CLOUD_AES_SEED_LENGTH) }
    },
) : StandardKugouAuthenticatedRequestPolicy() {
    private val cloudWireFactory = KugouCloudEncryptedWireFactory(clockSeconds, seedProvider)

    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        val logicalBody = validateLogicalRequest(request)
        return cloudWireFactory.prepare(
            operation = KugouCloudEncryptedOperation.CloudRead,
            logicalBody = logicalBody,
            credential = credential,
            device = device,
        )
    }

    private fun validateLogicalRequest(request: AuthenticatedRequest): String {
        if (request.purpose != CLOUD_READ_AUTHENTICATED_PURPOSE) reject("Cloud-R purpose mismatch.")
        if (request.method != "POST") reject("Cloud-R accepts only POST.")
        if (request.query.isNotEmpty()) reject("Cloud-R logical request must not contain query parameters.")
        if (request.binaryBody != null) reject("Cloud-R logical request must not contain a binary body.")
        val endpoint = request.endpoint.toHttpUrlOrNull() ?: reject("Cloud-R endpoint is invalid.")
        if (endpoint.scheme != "https" || endpoint.host != CLOUD_READ_HOST || endpoint.port != 443 ||
            endpoint.encodedPath != CLOUD_READ_PATH || endpoint.querySize != 0 || endpoint.fragment != null ||
            endpoint.username.isNotEmpty() || endpoint.password.isNotEmpty()
        ) {
            reject("Cloud-R endpoint is outside the accepted direct HTTPS authority.")
        }
        val body = request.body ?: reject("Cloud-R logical JSON body is required.")
        val root = parseStrictCloudLogicalObject(body)
        if (root.keySet() != CLOUD_LOGICAL_KEYS) reject("Cloud-R logical JSON contains unexpected semantic keys.")
        val page = root.strictJsonInt("page")
        val pageSize = root.strictJsonInt("pagesize")
        val getKmr = root.strictJsonInt("getkmr")
        if (page < 1) reject("Cloud-R page must be positive and one-based.")
        if (pageSize !in 1..100) reject("Cloud-R pagesize is outside the accepted bound.")
        if (getKmr != 1) reject("Cloud-R getkmr must equal 1.")
        return body
    }
}

internal enum class KugouCloudEncryptedOperation(
    val url: String,
    val automaticReplayAllowed: Boolean,
) {
    CloudRead(CLOUD_READ_URL, true),
    Capacity(com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_CAPACITY_URL, true),
    AddFiles("https://mcloudservice.kugou.com/v1/add_files", false),
    Delete("https://mcloudservice.kugou.com/v1/del_files", false),
}

/** Shared, closed Cloud AES + RSAES-PKCS1-v1_5 wire mechanics. */
internal class KugouCloudEncryptedWireFactory(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = SecureRandom().let { random ->
        { randomLowercaseLetters(random, CLOUD_AES_SEED_LENGTH) }
    },
) {
    fun prepare(
        operation: KugouCloudEncryptedOperation,
        logicalBody: String,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (credential.accountIdentity.provider != AccountProvider.KUGOU) reject("Cloud authenticated wire requires a KuGou credential.")
        val uid = credential.accountIdentity.nativeUserId.toLongOrNull()
            ?: reject("Cloud authenticated userid must use the accepted numeric provider representation.")
        val seed = seedProvider().also(::requireCloudSeed)
        val clientTime = clockSeconds().also {
            if (it < 0L) reject("Cloud clienttime must be non-negative Unix seconds.")
        }.toString()
        val proofPlaintext = buildCloudProofPlaintext(seed, uid, credential.token)
        val proofBytes = standardRsaPkcs1Encrypt(proofPlaintext.toByteArray(StandardCharsets.UTF_8))
        if (proofBytes.size != STANDARD_RSA_CIPHERTEXT_BYTES) {
            reject("Cloud PKCS#1 proof did not produce the accepted Standard RSA ciphertext width.")
        }
        val encryptedBody = standardCloudAesEncrypt(logicalBody.toByteArray(StandardCharsets.UTF_8), seed)
        val query = linkedMapOf(
            "clienttime" to clientTime,
            "mid" to device.mid,
            "key" to standardSignParamsKey(KUGOU_APP_ID, KUGOU_CLIENT_VERSION, clientTime),
            "clientver" to KUGOU_CLIENT_VERSION,
            "appid" to KUGOU_APP_ID,
            "p" to proofBytes.hexUpper(),
        )
        val providerUrl = operation.url.toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val requestBuilder = Request.Builder()
            .url(providerUrl)
            .post(encryptedBody.toRequestBody())
        if (
            operation == KugouCloudEncryptedOperation.CloudRead ||
            operation == KugouCloudEncryptedOperation.Capacity
        ) {
            requestBuilder.tag(
                KugouAuthResponseLimit::class.java,
                KugouAuthResponseLimit(CLOUD_READ_MAX_RESPONSE_BYTES),
            )
        }
        if (!operation.automaticReplayAllowed) {
            requestBuilder.tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
        }
        return KugouPreparedAuthenticatedRequest(
            request = requestBuilder.build(),
            responseBodyTransformer = { response ->
                response.bodyBytes
                    ?.let { standardCloudAesDecrypt(it, seed) }
                    ?.let { String(it, StandardCharsets.UTF_8) }
            },
        )
    }
}

internal fun buildCloudProofPlaintext(seed: String, numericUserId: Long, token: String): String =
    CLOUD_WIRE_GSON.toJson(
        linkedMapOf<String, Any>(
            "aes" to seed,
            "uid" to numericUserId,
            "token" to token,
        ),
    )

private fun parseStrictCloudLogicalObject(body: String): JsonObject {
    val reader = JsonReader(StringReader(body)).apply {
        strictness = Strictness.STRICT
    }
    val root = try {
        val parsed = JsonParser.parseReader(reader)
        if (reader.peek() != JsonToken.END_DOCUMENT) {
            reject("Cloud-R logical JSON body must contain exactly one JSON value.")
        }
        parsed
    } catch (_: Exception) {
        reject("Cloud-R logical JSON body is invalid.")
    }
    return root.takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: reject("Cloud-R logical JSON body must be a top-level object.")
}

private fun JsonObject.strictJsonInt(name: String): Int {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: reject("Cloud-R $name must be a JSON integer.")
    val raw = primitive.asString
    if (!STRICT_NONNEGATIVE_INTEGER.matches(raw)) reject("Cloud-R $name must be a JSON integer.")
    return raw.toIntOrNull() ?: reject("Cloud-R $name is outside the supported integer range.")
}

private fun requireCloudSeed(seed: String) {
    if (seed.length != CLOUD_AES_SEED_LENGTH || seed.any { it !in 'a'..'z' }) {
        reject("Cloud-R AES seed must be six lowercase letters.")
    }
}

private fun randomLowercaseLetters(random: SecureRandom, length: Int): String = buildString(length) {
    repeat(length) { append(('a'.code + random.nextInt(26)).toChar()) }
}

private fun ByteArray.hexUpper(): String = joinToString("") { "%02X".format(it.toInt() and 0xff) }

private fun reject(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private const val CLOUD_READ_URL = "https://mcloudservice.kugou.com/v1/get_list"
private const val CLOUD_READ_HOST = "mcloudservice.kugou.com"
private const val CLOUD_READ_PATH = "/v1/get_list"
private const val CLOUD_AES_SEED_LENGTH = 6
private const val STANDARD_RSA_CIPHERTEXT_BYTES = 128
private val CLOUD_LOGICAL_KEYS = setOf("page", "pagesize", "getkmr")
private val STRICT_NONNEGATIVE_INTEGER = Regex("0|[1-9][0-9]*")
private val CLOUD_WIRE_GSON: Gson = GsonBuilder().disableHtmlEscaping().create()
