package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/** Closed Standard Android GET authority; unrelated Cloud-R RSA/AES is never selected. */
internal class KugouCloudPlaybackAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(request: AuthenticatedRequest, credential: AccountCredentialEnvelope, device: InstallDeviceIdentity): KugouPreparedAuthenticatedRequest {
        fun reject(): Nothing = throw UnacceptedAuthProviderWireException("Cloud playback request is outside the accepted contract.")
        if (request.purpose != CLOUD_SOURCE_RESOLVE_PURPOSE || request.endpoint != CLOUD_SOURCE_RESOLVE_URL ||
            request.method != "GET" || request.body != null || request.binaryBody != null || credential.accountIdentity.provider != AccountProvider.KUGOU) reject()
        val ref = runCatching {
            CloudPlaybackSourceRef(request.query.getValue("hash"), request.query.getValue("audio_id"),
                request.query.getValue("album_audio_id"), request.query.getValue("name"))
        }.getOrElse { reject() }
        if (request.query != cloudPlaybackRequest(ref).query) reject()
        if (!Regex("[0-9]+").matches(ref.audioId.orEmpty()) || !Regex("[0-9]+").matches(ref.albumAudioId.orEmpty())) reject()
        val dfid = device.dfid?.takeIf { it.isNotBlank() && it != "-" } ?: reject()
        val time = clockSeconds().takeIf { it >= 0L }?.toString() ?: reject()
        val context = KugouAnonymousContext(device.mid, device.uuid, dfid, credential.accountIdentity.nativeUserId)
        val params = linkedMapOf("dfid" to dfid, "mid" to device.mid, "uuid" to device.uuid,
            "appid" to KUGOU_APP_ID, "clientver" to KUGOU_CLIENT_VERSION, "clienttime" to time,
            "token" to credential.token, "userid" to credential.accountIdentity.nativeUserId)
        params.putAll(request.query)
        params["signature"] = standardAndroidSignature(params)
        val url = CLOUD_SOURCE_RESOLVE_URL.toHttpUrl().newBuilder().apply {
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        return KugouPreparedAuthenticatedRequest(Request.Builder().url(url).get()
            .kugouAndroidHeaders(context = context, clientTime = time).build())
    }
}
