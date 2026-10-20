package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.data.remote.kugou.video.*
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A single proven MV operation, never a caller-selected authenticated HTTP destination. */
internal class StandardMvAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        fun reject(): Nothing = throw UnacceptedAuthProviderWireException("Unaccepted Standard MV authority request/context.")
        // Exact string comparison additionally refuses path normalization, query injection and aliases.
        if (request.endpoint != STANDARD_MV_PRIVILEGE_ENDPOINT || request.method != "POST" ||
            request.query.isNotEmpty() || request.binaryBody != null) reject()
        val behavior = StandardMvBehavior.entries.singleOrNull { it.purpose == request.purpose } ?: reject()
        val claim = try {
            val root = strictMvObject(request.body ?: reject())
            if (root.keySet() != setOf("id", "level", "hash")) reject()
            val hash = root["hash"].asJsonPrimitive.also { if (!it.isString) reject() }.asString
            StandardMvClaim(root.mvInt("id").toString(), root.mvInt("level"), hash, behavior, 0)
                .also { if (StandardMvPrivilegeContract.logicalBody(it) != request.body) reject() }
        } catch (_: Exception) { reject() }
        val userId = credential.accountIdentity.nativeUserId
        val numericUserId = userId.toLongOrNull()?.takeIf { it > 0 && it.toString() == userId } ?: reject()
        if (device.mid.isBlank() || device.uuid.isBlank() || device.dfid.isNullOrBlank() || device.dfid == "-") reject()
        val clientTime = clockSeconds().takeIf { it >= 0 }?.toString() ?: reject()

        // jl3.b + jl3.g.k + bl3.a.c: JSON bytes with the official form content type.
        val body = JsonObject().apply {
            addProperty("appid", KUGOU_APP_ID.toInt())
            addProperty("clientver", KUGOU_CLIENT_VERSION)
            addProperty("userid", numericUserId)
            addProperty("token", credential.token)
            // oh3.a.U1 default sentinel. Membership is not exposed by this runtime; never invent a VIP tier.
            // A live observation with this unhydrated hint is qualified as such, not VIP parity proof.
            addProperty("vip", 65530)
            val fields = StandardMvPrivilegeContract.logicalForm(claim)
            addProperty("behavior", fields.getValue("behavior"))
            addProperty("area_code", fields.getValue("area_code"))
            addProperty("relate", fields.getValue("relate"))
            add("resource", JsonParser.parseString(fields.getValue("resource")))
        }.toString()
        // ParamGenerator.V/W -> A0/B0 -> Utils.z/r. Reuse the accepted Standard signing family.
        val parameters = linkedMapOf(
            "clienttime" to clientTime, "mid" to device.mid, "dfid" to requireNotNull(device.dfid),
            "uuid" to device.uuid, "appid" to KUGOU_APP_ID, "clientver" to KUGOU_CLIENT_VERSION,
            "token" to credential.token, "userid" to userId,
        )
        parameters["signature"] = standardAndroidSignature(parameters, body)
        val url = STANDARD_MV_PRIVILEGE_ENDPOINT.toHttpUrl().newBuilder().apply {
            parameters.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        return KugouPreparedAuthenticatedRequest(Request.Builder().url(url)
            .post(body.toRequestBody("application/x-www-form-urlencoded; charset=UTF-8".toMediaType()))
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(StandardMvBehavior::class.java, behavior)
            .build())
    }
}
