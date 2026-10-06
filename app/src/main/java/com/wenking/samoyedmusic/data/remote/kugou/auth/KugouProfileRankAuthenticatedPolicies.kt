package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.nio.charset.StandardCharsets
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal val PROFILE_READ_AUTHENTICATED_PURPOSE = AuthenticatedRequestPurpose("profile-read")
internal val LISTENING_RANK_READ_AUTHENTICATED_PURPOSE = AuthenticatedRequestPurpose("listening-rank-read")

private const val PROFILE_READ_URL = "https://gateway.kugou.com/v3/get_my_info"
private const val PROFILE_ROUTER = "usercenter.kugou.com"
private const val LISTENING_RANK_URL = "https://listenservice.kugou.com/v3/get_list"
private const val LISTENING_RANK_AREA_CODE = 1
private const val PROFILE_VISIT_FALLBACK_SECONDS = 24L * 60L * 60L
private val PROFILE_RANK_GSON: Gson = GsonBuilder().disableHtmlEscaping().create()
private val LISTENING_RANK_JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

internal class KugouProfileReadAuthenticatedPolicy(
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val previousVisitSeconds: (AccountIdentity) -> Long? = { null },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        validateLogicalProfileRequest(request)
        val userId = authenticatedNumericUserId(credential)
        val nowMillis = clockMillis().also { require(it >= 0L) { "Profile clock must be non-negative." } }
        val clientTimeSeconds = nowMillis / 1_000L
        val visitTimeSeconds = previousVisitSeconds(credential.accountIdentity)
            ?: (clientTimeSeconds - PROFILE_VISIT_FALLBACK_SECONDS).coerceAtLeast(0L)
        if (visitTimeSeconds < 0L || visitTimeSeconds > clientTimeSeconds) {
            rejectProfileRank("Profile previous visit time must be within the authenticated request timeline.")
        }

        val proof = standardProfileRankProof(clientTimeSeconds, credential.token)
        val body = PROFILE_RANK_GSON.toJson(
            linkedMapOf<String, Any>(
                "visit_time" to visitTimeSeconds,
                "userid" to userId,
                "usertype" to 1,
                "p" to proof,
            ),
        )
        val query = linkedMapOf(
            "appid" to KUGOU_APP_ID,
            "clientver" to KUGOU_CLIENT_VERSION,
            "mid" to device.mid,
            "uuid" to device.uuid,
            "dfid" to (device.dfid ?: "-"),
            "clienttime" to clientTimeSeconds.toString(),
            "plat" to "1",
        )
        query["signature"] = standardAndroidSignature(query, body)
        val url = PROFILE_READ_URL.toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()

        return KugouPreparedAuthenticatedRequest(
            Request.Builder()
                .url(url)
                .post(body.toRequestBody())
                .header("x-router", PROFILE_ROUTER)
                .header("KG-DEVID", device.deviceCode)
                .header("KG-CLIENTTIMEMS", nowMillis.toString())
                .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
                .build(),
        )
    }
}

internal class KugouListeningRankReadAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        val listType = validateLogicalRankRequest(request)
        val userId = authenticatedNumericUserId(credential)
        val clientTimeSeconds = clockSeconds().also { require(it >= 0L) { "Rank clock must be non-negative." } }
        val proof = standardProfileRankProof(clientTimeSeconds, credential.token)
        val body = PROFILE_RANK_GSON.toJson(
            linkedMapOf<String, Any>(
                "userid" to userId,
                "t_userid" to userId,
                "p" to proof,
                "area_code" to LISTENING_RANK_AREA_CODE,
                "list_type" to listType,
                "cover" to 2,
                "concept" to "1",
            ),
        )
        val query = linkedMapOf(
            "dfid" to (device.dfid ?: "-"),
            "appid" to KUGOU_APP_ID,
            "mid" to device.mid,
            "uuid" to device.uuid,
            "clientver" to KUGOU_CLIENT_VERSION,
            "clienttime" to clientTimeSeconds.toString(),
            "plat" to "1",
        )
        query["signature"] = standardAndroidSignature(query, body)
        val url = LISTENING_RANK_URL.toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        return KugouPreparedAuthenticatedRequest(
            Request.Builder()
                .url(url)
                .post(body.toRequestBody(LISTENING_RANK_JSON_MEDIA_TYPE))
                .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
                .build(),
        )
    }
}

private fun validateLogicalProfileRequest(request: AuthenticatedRequest) {
    if (
        request.purpose != PROFILE_READ_AUTHENTICATED_PURPOSE ||
        request.method != "POST" ||
        request.endpoint != "/v3/get_my_info" ||
        request.query.isNotEmpty() ||
        request.body != null ||
        request.binaryBody != null
    ) {
        rejectProfileRank("Profile logical request must contain no provider authority.")
    }
}

private fun validateLogicalRankRequest(request: AuthenticatedRequest): Int {
    if (
        request.purpose != LISTENING_RANK_READ_AUTHENTICATED_PURPOSE ||
        request.method != "POST" ||
        request.endpoint != LISTENING_RANK_URL ||
        request.body != null ||
        request.binaryBody != null ||
        request.query.keys != setOf("list_type")
    ) {
        rejectProfileRank("Listening Rank logical request must contain only list_type.")
    }
    return request.query.getValue("list_type").toIntOrNull()
        ?.takeIf { it == 0 || it == 1 }
        ?: rejectProfileRank("Listening Rank list_type must be 0 or 1.")
}

private fun authenticatedNumericUserId(credential: AccountCredentialEnvelope): Long {
    if (credential.accountIdentity.provider != AccountProvider.KUGOU) {
        rejectProfileRank("Profile/Rank policies require an active KuGou credential.")
    }
    return credential.accountIdentity.nativeUserId.toLongOrNull()
        ?.takeIf { it > 0L }
        ?: rejectProfileRank("Profile/Rank policies require a positive numeric KuGou userid.")
}

private fun standardProfileRankProof(clientTimeSeconds: Long, token: String): String {
    val plaintext = PROFILE_RANK_GSON.toJson(
        linkedMapOf<String, Any>(
            "clienttime" to clientTimeSeconds,
            "token" to token,
        ),
    )
    return standardRawRsaNoPaddingProof(plaintext.toByteArray(StandardCharsets.UTF_8)).hexUpper()
}

private fun ByteArray.hexUpper(): String = joinToString(separator = "") { byte ->
    "%02X".format(byte.toInt() and 0xff)
}

private fun rejectProfileRank(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)
