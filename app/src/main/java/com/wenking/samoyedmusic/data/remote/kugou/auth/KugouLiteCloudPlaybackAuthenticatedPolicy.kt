package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.CLOUD_SOURCE_RESOLVE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.CLOUD_SOURCE_RESOLVE_URL
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.data.remote.kugou.liteCloudPlaybackRequest
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Evidence-backed Concept/Lite authenticated owner for Cloud playback source resolution.
 * Callers can provide only the Cloud-native locator; credential/device proof is injected here.
 */
internal class KugouLiteCloudPlaybackAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        require(request.backend == KugouBackend.LITE)
        require(request.purpose == CLOUD_SOURCE_RESOLVE_PURPOSE)
        require(request.endpoint == CLOUD_SOURCE_RESOLVE_URL)
        require(request.method == "GET")
        require(request.body == null && request.binaryBody == null)
        require(credential.protocolProfile == LITE_CREDENTIAL_PROFILE)
        require(credential.accountIdentity.provider == AccountProvider.KUGOU)

        val hash = request.query["hash"] ?: error("Missing Lite Cloud hash.")
        val audioId = request.query["audio_id"]?.takeUnless { it == "0" }
        val albumAudioId = request.query["album_audio_id"]?.takeUnless { it == "0" }
        val fileName = request.query["name"]?.takeIf(String::isNotEmpty)
        val expectedLogical = liteCloudPlaybackRequest(
            CloudPlaybackSourceRef(
                providerHash = hash,
                audioId = audioId,
                albumAudioId = albumAudioId,
                fileName = fileName,
            ),
        )
        require(request.query == expectedLogical.query) { "Unexpected Lite Cloud source logical fields." }

        val userId = credential.accountIdentity.nativeUserId
        require(userId.matches(Regex("[1-9][0-9]{0,19}"))) { "Invalid Lite Cloud userid." }
        val token = credential.token.also {
            require(it.isNotBlank() && it.none { char -> char.isISOControl() }) { "Invalid Lite Cloud token." }
        }
        val now = clockSeconds().also { require(it >= 0L) }.toString()
        val params = linkedMapOf(
            "appid" to LITE_CLOUD_SOURCE_APP_ID,
            "clientver" to LITE_CLOUD_SOURCE_CLIENT_VERSION,
            "clienttime" to now,
            "mid" to device.mid,
            "uuid" to device.uuid,
            "dfid" to (device.dfid ?: "-"),
            "userid" to userId,
            "token" to token,
        )
        request.query.forEach { (name, value) -> params[name] = value }
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)

        val url = CLOUD_SOURCE_RESOLVE_URL.toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return KugouPreparedAuthenticatedRequest(
            Request.Builder()
                .url(url)
                .get()
                // Idempotent lookup; signed query credentials must never follow redirects.
                .tag(KugouNoRedirects::class.java, KugouNoRedirects)
                .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(262_144L))
                .build(),
        )
    }
}

private const val LITE_CLOUD_SOURCE_APP_ID = "3116"
private const val LITE_CLOUD_SOURCE_CLIENT_VERSION = "11590"
