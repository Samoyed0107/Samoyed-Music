package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_AUDIO_IDENTITY_ENDPOINT
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_AUDIO_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.audioIdentityBody
import com.wenking.samoyedmusic.data.remote.kugou.positiveKugouIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity

/** Metadata only: the existing tracker remains the entitlement/source authority. */
internal class KugouAudioIdentityAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        fun reject(): Nothing = throw UnacceptedAuthProviderWireException("Unaccepted audio identity request/context.")
        if (request.purpose != KUGOU_AUDIO_IDENTITY_PURPOSE || request.endpoint != KUGOU_AUDIO_IDENTITY_ENDPOINT ||
            request.method != "POST" || request.query.isNotEmpty() || request.binaryBody != null ||
            credential.accountIdentity.provider != AccountProvider.KUGOU || credential.protocolProfile != "kugou-standard-android"
        ) reject()
        val locator = try {
            JsonParser.parseString(request.body).asJsonObject.getAsJsonArray("data").single().asJsonObject
                .get("entity_id").asString.let(::positiveKugouIdentity) ?: reject()
        } catch (_: RuntimeException) {
            reject()
        }
        if (request.body != audioIdentityBody(locator)) reject()
        val dfid = device.dfid?.trim()?.takeIf { it.isNotEmpty() && it != "-" } ?: reject()
        val userId = credential.accountIdentity.nativeUserId.trim().takeIf { positiveKugouIdentity(it) != null } ?: reject()
        val context = KugouAnonymousContext(mid = device.mid, uuid = device.uuid, dfid = dfid, userId = userId)
        return KugouPreparedAuthenticatedRequest(KugouAudioIdentityRequestFactory(context, clockSeconds).create(locator))
    }
}
