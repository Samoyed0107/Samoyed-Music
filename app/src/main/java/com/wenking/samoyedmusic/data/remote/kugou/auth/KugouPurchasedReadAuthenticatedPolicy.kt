package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_ALBUMS_PATH
import com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_SONGS_PATH
import com.wenking.samoyedmusic.feature.account.purchased.purchasedTidFor
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class KugouPurchasedReadAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (request.purpose != PURCHASED_READ_PURPOSE) rejectPurchased("Purchased purpose mismatch.")
        if (request.method != "POST") rejectPurchased("Purchased read accepts only POST.")
        if (request.endpoint !in PURCHASED_PATHS) rejectPurchased("Purchased endpoint is not accepted.")
        if (request.query.isNotEmpty() || request.binaryBody != null) {
            rejectPurchased("Purchased logical request must not carry provider authority.")
        }
        val feature = parsePurchasedFeatureBody(request.body)
        val userId = credential.accountIdentity.nativeUserId.toLongOrNull()?.takeIf { it > 0L }
            ?: rejectPurchased("Purchased read requires a positive numeric KuGou userid.")
        if (credential.token.isBlank()) rejectPurchased("Purchased read requires a nonblank KuGou token.")

        val clientTime = clockSeconds().also {
            if (it < 0L) rejectPurchased("Purchased clienttime must be non-negative.")
        }.toString()
        val profile = KugouRequestProfiles.STANDARD_MAIN_1005_20489
        val body = purchasedProviderBody(
            request = request,
            feature = feature,
            appId = profile.appId,
            clientVersion = profile.clientVersion,
            userId = userId,
            token = credential.token,
        )
        val dfid = device.dfid ?: "-"
        val query = linkedMapOf(
            "dfid" to dfid,
            "mid" to device.mid,
            "uuid" to device.uuid,
            "appid" to profile.appId,
            "clientver" to profile.clientVersion,
            "clienttime" to clientTime,
            "token" to credential.token,
            "userid" to userId.toString(),
        )
        query["signature"] = profile.sign(query, body)
        val url = HttpUrl.Builder()
            .scheme("https")
            .host(PURCHASED_GATEWAY_HOST)
            .encodedPath(request.endpoint)
            .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        val providerContext = KugouAnonymousContext(
            mid = device.mid,
            uuid = device.uuid,
            dfid = dfid,
            userId = userId.toString(),
        )
        val providerRequest = Request.Builder()
            .url(url)
            .post(body.toRequestBody(PURCHASED_JSON))
            .header("Content-Type", "application/json; charset=UTF-8")
            .kugouAndroidHeaders(
                router = PURCHASED_ROUTER,
                context = providerContext,
                clientTime = clientTime,
            )
            .removeHeader("x-router")
            .header("KG-TID", purchasedTidFor(request.endpoint))
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(PURCHASED_MAX_RESPONSE_BYTES))
            .build()
        return KugouPreparedAuthenticatedRequest(providerRequest)
    }
}

internal fun parsePurchasedFeatureBody(body: String?): JsonObject {
    val root = body?.let { raw ->
        runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?.takeIf(JsonElement::isJsonObject)?.asJsonObject
    } ?: rejectPurchased("Purchased logical JSON body is required.")
    if (root.keySet() != setOf("page", "pagesize")) {
        rejectPurchased("Purchased logical JSON has unexpected semantic keys.")
    }
    val page = root.strictPurchasedInt("page")
    val pageSize = root.strictPurchasedInt("pagesize")
    if (page < 1) rejectPurchased("Purchased page must be positive.")
    if (pageSize !in 1..100) rejectPurchased("Purchased pagesize is outside the accepted bound.")
    return root
}

internal fun purchasedProviderBody(
    request: AuthenticatedRequest,
    feature: JsonObject,
    appId: String,
    clientVersion: String,
    userId: Long,
    token: String,
): String = JsonObject().apply {
    addProperty("appid", appId.toInt())
    addProperty("userid", userId)
    addProperty("token", token)
    addProperty("page", feature["page"].asInt)
    addProperty("pagesize", feature["pagesize"].asInt)
    addProperty("clientver", clientVersion)
    addProperty("deleted", 0)
    if (request.endpoint == PURCHASED_SONGS_PATH) {
        addProperty("need_audio_info", 1)
        addProperty("area_code", "1")
    }
}.toString()

private fun JsonObject.strictPurchasedInt(name: String): Int {
    val value = get(name)?.takeIf {
        it.isJsonPrimitive && it.asJsonPrimitive.isNumber
    }?.asString?.toIntOrNull()
    return value ?: rejectPurchased("Purchased $name must be an Int JSON number.")
}

private fun rejectPurchased(message: String): Nothing =
    throw UnacceptedAuthProviderWireException(message)

internal const val PURCHASED_GATEWAY_HOST = "gateway.kugou.com"
internal const val PURCHASED_ROUTER = "media.store.kugou.com"
internal const val PURCHASED_MAX_RESPONSE_BYTES = 1_048_576L
private val PURCHASED_JSON = "application/json; charset=utf-8".toMediaType()
private val PURCHASED_PATHS = setOf(PURCHASED_SONGS_PATH, PURCHASED_ALBUMS_PATH)
