package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.Gson
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestSigner
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.math.BigInteger
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal val STANDARD_DOWNLOAD_PRIVILEGE_PURPOSE = AuthenticatedRequestPurpose("standard-download-privilege")
internal const val STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT = "/v1/get_res_privilege/lite"
// R27 official Standard download capture. Independent from the anonymous v2 profile.
internal const val STANDARD_DOWNLOAD_PRIVILEGE_CLIENT_VERSION = "20829"

internal fun standardDownloadPrivilegeRequest(hash: String, albumId: String, albumAudioId: String, vip: Int) =
    AuthenticatedRequest(
        backend = KugouBackend.STANDARD,
        purpose = STANDARD_DOWNLOAD_PRIVILEGE_PURPOSE,
        endpoint = STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT,
        method = "POST",
        query = linkedMapOf("hash" to hash, "album_id" to albumId, "album_audio_id" to albumAudioId, "vip" to vip.toString()),
    )

/** Credentials are obtained by the canonical authenticated dispatcher at dispatch time. */
internal class KugouDownloadPrivilegeAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        fun reject(): Nothing = throw UnacceptedAuthProviderWireException("Invalid Standard download privilege authority/request.")
        if (request.purpose != STANDARD_DOWNLOAD_PRIVILEGE_PURPOSE || request.endpoint != STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT ||
            request.method != "POST" || request.body != null || request.binaryBody != null ||
            request.query.keys != setOf("hash", "album_id", "album_audio_id", "vip")
        ) reject()
        val hash = request.query.getValue("hash").takeIf { it.matches(Regex("[0-9a-f]{32}")) } ?: reject()
        fun positive(value: String) = value.takeIf { it.matches(Regex("[1-9][0-9]*")) } ?: reject()
        val albumId = request.query.getValue("album_id").takeIf { it.matches(Regex("0|[1-9][0-9]*")) } ?: reject()
        val albumAudioId = positive(request.query.getValue("album_audio_id"))
        val userId = positive(credential.accountIdentity.nativeUserId)
        val vip = request.query.getValue("vip").takeIf { it.matches(Regex("0|[1-9][0-9]*")) }
            ?.toIntOrNull() ?: reject()
        val dfid = device.dfid?.takeIf(String::isNotBlank) ?: "-"
        val context = KugouAnonymousContext(mid = device.mid, uuid = device.uuid, dfid = dfid, userId = userId)
        val body = Gson().toJson(linkedMapOf<String, Any>(
            "source" to mapOf("page_id" to 857461132),
            "behavior" to "download", "clientver" to STANDARD_DOWNLOAD_PRIVILEGE_CLIENT_VERSION,
            "vip" to vip, "need_buycount" to 0,
            "resource" to listOf(linkedMapOf<String, Any>(
                "id" to 0, "type" to "audio", "hash" to hash, "album_id" to albumId,
                "album_audio_id" to BigInteger(albumAudioId), "page_id" to 857461132,
            )),
            "token" to credential.token, "relate" to 1, "userid" to BigInteger(userId),
            "need_userinfo" to 1, "area_code" to "1", "appid" to 1005, "quality" to "128",
            "qualities" to listOf("128", "320", "flac", "high"),
        ))
        val clientTime = clockSeconds().toString()
        val query = linkedMapOf(
            "dfid" to dfid, "appid" to "1005", "mid" to device.mid,
            "clientver" to STANDARD_DOWNLOAD_PRIVILEGE_CLIENT_VERSION, "clienttime" to clientTime,
            "uuid" to device.uuid, "userid" to userId, "token" to credential.token,
        )
        query["signature"] = KugouRequestSigner.sign(query, body)
        val url = "https://gateway.kugou.com$STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT".toHttpUrl().newBuilder()
            .apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        return KugouPreparedAuthenticatedRequest(Request.Builder().url(url)
            .post(body.toRequestBody("application/x-www-form-urlencoded; charset=UTF-8".toMediaType()))
            .kugouAndroidHeaders("goodsmstore.kugou.com", context, clientTime)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay).build())
    }
}
