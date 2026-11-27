package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.diagnostics.RankPadDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.data.remote.kugou.CLOUD_SOURCE_RESOLVE_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthProviderGateway
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDispatchAdmission
import com.wenking.samoyedmusic.feature.account.auth.DispatchAwareAuthenticatedExecutor
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.DeviceRegistrationResult
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import com.wenking.samoyedmusic.feature.account.auth.QrPollResult
import com.wenking.samoyedmusic.feature.account.auth.SecureSessionValidator
import com.wenking.samoyedmusic.feature.account.auth.SmsSendReceipt
import com.wenking.samoyedmusic.feature.account.library.remote.ACCOUNT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.purchased.purchasedTidFor
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_READ_PURPOSE
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.coroutineContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString

internal const val LITE_CREDENTIAL_PROFILE = "kugou-concept-5.2.9-token-restore"

internal data class LitePairRequest(
    val request: Request,
    val responseDecryptSeed: String,
    val expectedUserId: String,
)

internal data class LiteSmsLoginRequest(
    val request: Request,
    val responseDecryptSeed: String,
)

private data class LiteMachineHeaders(
    val deviceEnvelope: String,
    val clientTimeMs: String,
)

/** Evidence-backed Concept 5.2.9 QR and token-restore request construction. */
internal class KugouLiteAuthRequestFactory(
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val responseSeed: () -> String = {
        ByteArray(8).also(random::nextBytes).toByteString().hex().uppercase()
    },
    private val machineModel: (() -> String)? = null,
    private val originAndroidId: (() -> String)? = null,
    private val loginUserAgent: (() -> String)? = null,
    private val gson: Gson = Gson(),
) {
    fun createQrChallenge(device: InstallDeviceIdentity): Request {
        val now = clockMillis() / 1_000L
        val params = liteBaseQuery(device, now, LITE_QR_CLIENT_VERSION).toMutableMap().apply {
            this["appid"] = LITE_QR_OUTER_APP_ID
            this["type"] = "1"
            this["plat"] = "4"
            this["qrcode_txt"] = "$LITE_QR_DISPLAY_BASE?appid=$LITE_APP_ID&"
            this["srcappid"] = LITE_SOURCE_APP_ID
        }
        params["signature"] = webAuthSignature(params)
        return Request.Builder()
            .url(LITE_QR_CREATE_URL.toHttpUrl().newBuilder().addQuery(params).build())
            .get()
            .liteQrHeaders(device, now)
            .boundedLiteAuthResponse()
            .build()
    }

    fun pollQrChallenge(key: String, device: InstallDeviceIdentity): Request {
        require(key.matches(Regex("[A-Za-z0-9_-]{1,512}"))) { "Invalid Lite QR challenge key." }
        val now = clockMillis() / 1_000L
        val params = liteBaseQuery(device, now, LITE_QR_CLIENT_VERSION).toMutableMap().apply {
            this["plat"] = "4"
            this["srcappid"] = LITE_SOURCE_APP_ID
            this["qrcode"] = key
            this["dev"] = liteDeviceCode(device)
        }
        params["signature"] = webAuthSignature(params)
        return Request.Builder()
            .url(LITE_QR_POLL_URL.toHttpUrl().newBuilder().addQuery(params).build())
            .get()
            .liteQrHeaders(device, now)
            .boundedLiteAuthResponse()
            .build()
    }

    fun qrPayload(key: String): String {
        require(key.matches(Regex("[A-Za-z0-9_-]{1,512}")))
        return LITE_QR_DISPLAY_BASE.toHttpUrl().newBuilder().addQueryParameter("qrcode", key).build().toString()
    }

    fun tokenRestore(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity): LitePairRequest {
        require(credential.protocolProfile == LITE_CREDENTIAL_PROFILE)
        val uid = credential.accountIdentity.nativeUserId
        require(uid.matches(Regex("[1-9][0-9]{0,19}"))) { "Invalid Lite native user id." }
        val queryTimeSeconds = clockMillis() / 1_000L
        val t1Clock = clockMillis()
        val t2Clock = clockMillis()
        val nativeClock = clockMillis()
        val t1 = aesHex("|$t1Clock", LITE_T1_KEY, LITE_T1_IV)
        // Official Concept 5.2.9 j._e denied-identity projection:
        // "" | MD5(default MAC) | default MAC | Build.MODEL | currentTimeMillis.
        // Samoyed deliberately does not synthesize a telephony/Android-id input from providerSeed.
        val model = machineModel?.invoke()?.trim()?.takeIf(String::isNotEmpty)
            ?: error("Lite token restore requires source-backed machine model authority.")
        val component2 = md5Hex(LITE_DEFAULT_MAC)
        val t2 = aesHex(
            "|$component2|$LITE_DEFAULT_MAC|$model|$t2Clock",
            LITE_T2_KEY,
            LITE_T2_IV,
        )
        var residue = 0
        t2.toByteArray(StandardCharsets.US_ASCII).forEach { residue = (31 * residue + (it.toInt() and 0xff)) % 677 }
        val clientTimeMs = nativeClock + residue
        val seed = responseSeed().also { require(it.matches(Regex("[0-9A-F]{16}"))) }
        val pk = rawRsaNoPadding(
            gson.toJson(linkedMapOf("clienttime_ms" to clientTimeMs.toString(), "key" to seed))
                .toByteArray(StandardCharsets.UTF_8),
        ).toByteString().hex().uppercase()
        val p3Plain = "{\"clienttime\":$queryTimeSeconds,\"token\":\"${credential.token.requireExactP3Token()}\"}"
        val bodyObject = linkedMapOf<String, Any>(
            "t1" to t1,
            "t2" to t2,
            "clienttime_ms" to clientTimeMs.toString(),
            "dfid" to (device.dfid ?: "-"),
            "plat" to 1,
            "pk" to pk,
            "userid" to uid.toLong(),
            "p3" to aesHex(p3Plain, LITE_P3_KEY, LITE_P3_IV),
            "dev" to liteDeviceCode(device),
            "gitversion" to LITE_GIT_VERSION,
            "params" to encryptResponseParams("{}", seed),
        )
        val body = gson.toJson(bodyObject)
        val query = liteBaseQuery(device, queryTimeSeconds, LITE_PAIR_CLIENT_VERSION).toMutableMap()
        query["signature"] = liteSignedQuery(query, body)
        val request = Request.Builder()
            .url(LITE_PAIR_URL.toHttpUrl().newBuilder().addQuery(query).build())
            .post(body.toRequestBody(JSON))
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("User-Agent", "Android15-1070-$LITE_PAIR_CLIENT_VERSION-201-0-LOGIN-wifi")
            .header("SUPPORT-CALM", "1")
            .header("X-Router", LITE_PAIR_ROUTER)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(MAX_RESPONSE_BYTES.toLong()))
            .build()
        check(request.url.isHttps && request.url.host == "gateway.kugou.com")
        return LitePairRequest(request, seed, uid)
    }

    fun sendSmsCode(phone: MainlandChinaPhone, device: InstallDeviceIdentity): Request {
        val now = clockMillis() / 1_000L
        val stamp = now.toString()
        val seed = responseSeed().also { require(it.matches(Regex("[0-9A-F]{16}"))) }
        val pk = rawRsaNoPadding(
            gson.toJson(linkedMapOf("clienttime_ms" to stamp, "key" to seed))
                .toByteArray(StandardCharsets.UTF_8),
        ).toByteString().hex().uppercase()
        val body = gson.toJson(
            linkedMapOf<String, Any>(
                "plat" to "1",
                "businessid" to 5,
                "clienttime_ms" to stamp,
                "pk" to pk,
                "mobile" to phone.maskedForProvider(),
                "params" to encryptResponseParams(
                    gson.toJson(linkedMapOf("mobile" to phone.digits)),
                    seed,
                ),
            ),
        )
        val query = liteBaseQuery(device, now, LITE_PAIR_CLIENT_VERSION).toMutableMap()
        query["signature"] = liteSignedQuery(query, body)
        return Request.Builder()
            .url(LITE_SMS_SEND_URL.toHttpUrl().newBuilder().addQuery(query).build())
            .post(body.toRequestBody(JSON))
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("X-Router", LITE_SMS_SEND_ROUTER)
            .boundedLiteAuthResponse()
            .build()
            .also { request ->
                check(request.url.isHttps && request.url.host == "gateway.kugou.com")
            }
    }

    fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): LiteSmsLoginRequest {
        require(verificationCode.matches(Regex("[0-9]{6}"))) { "Invalid Lite SMS verification code shape." }
        val queryTimeSeconds = clockMillis() / 1_000L
        val t1Clock = clockMillis()
        val t2Clock = clockMillis()
        val nativeClock = clockMillis()
        val model = requireNotNull(machineModel) {
            "Lite SMS verification requires source-backed machine model authority."
        }.invoke().trim().also {
            require(it.isNotEmpty() && '|' !in it && it.none(Char::isISOControl)) {
                "Invalid Lite SMS machine model."
            }
        }
        val androidId = requireNotNull(originAndroidId) {
            "Lite SMS verification requires the current app-scoped Android id."
        }.invoke().trim().also {
            require(it.matches(Regex("[0-9A-Fa-f]{16}")) && !it.equals(LITE_LEGACY_BAD_ANDROID_ID, true)) {
                "Invalid Lite SMS app-scoped Android id."
            }
        }
        val t1 = aesHex("|$t1Clock", LITE_T1_KEY, LITE_T1_IV)
        val component1 = md5Hex(androidId)
        val component2 = md5Hex(LITE_DEFAULT_MAC)
        val t2 = aesHex(
            "$component1|$component2|$LITE_DEFAULT_MAC|$model|$t2Clock",
            LITE_T2_KEY,
            LITE_T2_IV,
        )
        var residue = 0
        t2.toByteArray(StandardCharsets.US_ASCII).forEach { residue = (31 * residue + (it.toInt() and 0xff)) % 677 }
        val clientTimeMs = Math.addExact(nativeClock, residue.toLong())
        val stamp = clientTimeMs.toString()
        val seed = responseSeed().also { require(it.matches(Regex("[0-9A-F]{16}"))) }
        val pk = rawRsaNoPadding(
            gson.toJson(linkedMapOf("clienttime_ms" to stamp, "key" to seed))
                .toByteArray(StandardCharsets.UTF_8),
        ).toByteString().hex().uppercase()
        val inner = gson.toJson(linkedMapOf("mobile" to phone.digits, "code" to verificationCode))
        val body = gson.toJson(
            linkedMapOf<String, Any>(
                "t1" to t1,
                "t2" to t2,
                "clienttime_ms" to stamp,
                "dfid" to (device.dfid ?: "-"),
                "plat" to 1,
                "pk" to pk,
                "mobile" to phone.maskedForProvider(),
                "support_multi" to 1,
                "key" to liteCloudSignParamsKey(LITE_APP_ID, LITE_PAIR_CLIENT_VERSION, stamp),
                "dev" to model,
                "gitversion" to LITE_GIT_VERSION,
                "params" to encryptResponseParams(inner, seed),
            ),
        )
        val query = liteBaseQuery(device, queryTimeSeconds, LITE_PAIR_CLIENT_VERSION).toMutableMap()
        query["signature"] = liteSignedQuery(query, body)
        val request = Request.Builder()
            .url(LITE_SMS_VERIFY_URL.toHttpUrl().newBuilder().addQuery(query).build())
            .post(body.toRequestBody(JSON))
            .header("Content-Type", "application/json; charset=UTF-8")
            .header(
                "User-Agent",
                requireNotNull(loginUserAgent) { "Lite SMS verification requires LOGIN User-Agent authority." }
                    .invoke().trim().also { require(it.isNotEmpty()) },
            )
            .header("SUPPORT-CALM", "1")
            .boundedLiteAuthResponse()
            .build()
        check(request.url.isHttps && request.url.host == "loginserviceretry.kugou.com")
        return LiteSmsLoginRequest(request, seed)
    }

    /**
     * Evidence-backed Concept self-profile read. Provider authority is built only here from the
     * validated Lite credential pair; the logical request is not allowed to inject provider wire.
     */
    fun profileRead(
        logicalRequest: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): Request {
        require(logicalRequest.backend == KugouBackend.LITE)
        require(logicalRequest.purpose == PROFILE_READ_AUTHENTICATED_PURPOSE)
        require(logicalRequest.method == "POST")
        require(logicalRequest.endpoint == "/v3/get_my_info")
        require(logicalRequest.query.isEmpty() && logicalRequest.body == null && logicalRequest.binaryBody == null)
        require(credential.protocolProfile == LITE_CREDENTIAL_PROFILE)
        require(credential.accountIdentity.provider == AccountProvider.KUGOU)
        val uid = credential.accountIdentity.nativeUserId
        require(uid.matches(Regex("[1-9][0-9]{0,19}"))) { "Invalid Lite native user id." }
        val now = clockMillis() / 1_000L
        val token = credential.token.requireExactP3Token()
        val proofPlain = gson.toJson(linkedMapOf("token" to token, "clienttime" to now))
        val proof = rawRsaNoPadding(proofPlain.toByteArray(StandardCharsets.UTF_8))
            .toByteString()
            .hex()
            .uppercase()
        val body = gson.toJson(
            linkedMapOf<String, Any>(
                "visit_time" to now,
                "usertype" to 1,
                "p" to proof,
                "userid" to uid.toLong(),
            ),
        )
        val query = liteBaseQuery(device, now, LITE_QR_CLIENT_VERSION).toMutableMap().apply {
            this["userid"] = uid
            this["token"] = token
            this["plat"] = "1"
        }
        query["signature"] = liteSignedQuery(query, body)
        return Request.Builder()
            .url(LITE_PROFILE_URL.toHttpUrl().newBuilder().addQuery(query).build())
            .post(body.toRequestBody(JSON))
            .liteQrHeaders(device, now)
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("X-Router", LITE_PROFILE_ROUTER)
            .boundedLiteAuthResponse()
            .build()
            .also { request ->
                check(request.url.isHttps && request.url.host == "gateway.kugou.com")
            }
    }

    /**
     * Concept 5.2.9 current-account CloudList read policy. The logical request owns only endpoint
     * semantics; validated userid/token/device authority is injected here. [body] is serialized
     * once and the exact same bytes are used for both signing and transmission.
     */
    fun accountCollectionRead(
        logicalRequest: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): Request {
        require(logicalRequest.backend == KugouBackend.LITE)
        require(logicalRequest.purpose == ACCOUNT_READ_PURPOSE)
        require(logicalRequest.method == "POST")
        require(logicalRequest.query.isEmpty() && logicalRequest.binaryBody == null)
        require(credential.protocolProfile == LITE_CREDENTIAL_PROFILE)
        require(credential.accountIdentity.provider == AccountProvider.KUGOU)

        val uid = credential.accountIdentity.nativeUserId
        require(uid.matches(Regex("[1-9][0-9]{0,19}"))) { "Invalid Lite native user id." }
        val token = credential.token.requireExactP3Token()
        val featureBody = logicalRequest.body
            ?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: error("Lite account collection logical JSON body is required.")
        validateLiteAccountCollectionFeatureBody(logicalRequest.endpoint, featureBody)

        val bodyObject = JsonObject().apply {
            addProperty("userid", uid.toLong())
            addProperty("token", token)
            featureBody.entrySet().forEach { (name, value) -> add(name, value.deepCopy()) }
        }
        val body = bodyObject.toString()
        val nowMillis = clockMillis().also { require(it >= 0L) }
        val nowSeconds = nowMillis / 1_000L
        val query = linkedMapOf(
            "appid" to LITE_APP_ID,
            "clientver" to LITE_PAIR_CLIENT_VERSION,
            "clienttime" to nowSeconds.toString(),
            "mid" to liteMid(device),
            "uuid" to device.uuid,
            "dfid" to (device.dfid ?: "-"),
        )
        val isRoot = logicalRequest.endpoint == LITE_COLLECTION_ROOT_PATH
        val rootMachineHeaders = if (isRoot) liteMachineHeaders(nowMillis) else null
        if (isRoot) {
            query["plat"] = "1"
        } else {
            query["userid"] = uid
            query["token"] = token
        }
        query["signature"] = liteSignedQuery(query, body)

        val builder = Request.Builder()
            .url(
                "https://gateway.kugou.com".toHttpUrl().newBuilder()
                    .encodedPath(logicalRequest.endpoint)
                    .addQuery(query)
                    .build(),
            )
            .post(body.toRequestBody(JSON))
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("Accept", "application/json")
            .tag(
                KugouAuthResponseLimit::class.java,
                KugouAuthResponseLimit(LITE_COLLECTION_MAX_RESPONSE_BYTES),
            )
        if (isRoot) {
            val machineHeaders = checkNotNull(rootMachineHeaders)
            builder
                .header("KG-TID", "27")
                .header("KG-DEVID", machineHeaders.deviceEnvelope)
                .header("KG-CLIENTTIMEMS", machineHeaders.clientTimeMs)
        }
        return builder.build().also { request ->
            check(request.url.isHttps && request.url.host == "gateway.kugou.com")
        }
    }

    /** Concept 5.2.9 current-account Purchased songs/albums read. */
    fun purchasedRead(
        logicalRequest: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): Request {
        require(logicalRequest.backend == KugouBackend.LITE)
        require(logicalRequest.purpose == PURCHASED_READ_PURPOSE)
        require(logicalRequest.method == "POST")
        require(logicalRequest.query.isEmpty() && logicalRequest.binaryBody == null)
        require(logicalRequest.endpoint == com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_SONGS_PATH ||
            logicalRequest.endpoint == com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_ALBUMS_PATH)
        require(credential.protocolProfile == LITE_CREDENTIAL_PROFILE)
        require(credential.accountIdentity.provider == AccountProvider.KUGOU)

        val uid = credential.accountIdentity.nativeUserId.toLongOrNull()?.takeIf { it > 0L }
            ?: error("Invalid Lite Purchased native user id.")
        val token = credential.token.requireExactP3Token()
        val feature = parsePurchasedFeatureBody(logicalRequest.body)
        val body = purchasedProviderBody(
            request = logicalRequest,
            feature = feature,
            appId = LITE_APP_ID,
            clientVersion = LITE_PAIR_CLIENT_VERSION,
            userId = uid,
            token = token,
        )
        val now = clockMillis().also { require(it >= 0L) } / 1_000L
        val query = linkedMapOf(
            "dfid" to (device.dfid ?: "-"),
            "mid" to liteMid(device),
            "uuid" to device.uuid,
            "appid" to LITE_APP_ID,
            "clientver" to LITE_PAIR_CLIENT_VERSION,
            "clienttime" to now.toString(),
            "token" to token,
            "userid" to uid.toString(),
        )
        query["signature"] = KugouSigningProfile.LITE_ANDROID.sign(query, body)
        val url = "https://gateway.kugou.com".toHttpUrl().newBuilder()
            .encodedPath(logicalRequest.endpoint)
            .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON))
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("Accept", "application/json")
            .header("User-Agent", LITE_QR_USER_AGENT)
            .header("dfid", device.dfid ?: "-")
            .header("clienttime", now.toString())
            .header("mid", liteMid(device))
            .header("kg-rc", "1")
            .header("kg-thash", "5d816a0")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .header("KG-TID", purchasedTidFor(logicalRequest.endpoint))
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(PURCHASED_MAX_RESPONSE_BYTES))
            .build()
            .also { request -> check(request.url.isHttps && request.url.host == "gateway.kugou.com") }
    }

    /** Official Concept 5.2.9 current-account Listening Rank read. */
    fun listeningRankRead(
        logicalRequest: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): Request {
        require(logicalRequest.backend == KugouBackend.LITE)
        require(logicalRequest.purpose == LISTENING_RANK_READ_AUTHENTICATED_PURPOSE)
        require(logicalRequest.method == "POST")
        require(logicalRequest.endpoint == LITE_LISTENING_RANK_URL)
        require(logicalRequest.body == null && logicalRequest.binaryBody == null)
        require(logicalRequest.query.keys == setOf("list_type"))
        val listType = logicalRequest.query.getValue("list_type").toIntOrNull()
            ?.takeIf { it == 0 || it == 1 }
            ?: error("Invalid Lite Listening Rank list_type.")
        require(credential.protocolProfile == LITE_CREDENTIAL_PROFILE)
        require(credential.accountIdentity.provider == AccountProvider.KUGOU)
        val uid = credential.accountIdentity.nativeUserId
        val numericUid = uid.toLongOrNull()?.takeIf { it > 0L }
            ?: error("Invalid Lite native user id.")
        val token = credential.token.requireExactP3Token()
        val now = clockMillis().also { require(it >= 0L) } / 1_000L
        // Match official JSONObject insertion bytes exactly; do not let a JSON serializer
        // introduce alternate escaping into the raw-RSA proof payload.
        val proofPlain = "{\"clienttime\":$now,\"token\":\"$token\"}"
        val proof = rawRsaNoPadding(proofPlain.toByteArray(StandardCharsets.UTF_8))
            .toByteString().hex().uppercase()
        val body = gson.toJson(
            linkedMapOf<String, Any>(
                "userid" to numericUid,
                "t_userid" to numericUid,
                "p" to proof,
                "area_code" to 1,
                "list_type" to listType,
                "cover" to 2,
                "concept" to "1",
            ),
        )
        val query = linkedMapOf(
            "dfid" to (device.dfid ?: "-"),
            "appid" to LITE_APP_ID,
            "mid" to liteMid(device),
            "uuid" to device.uuid,
            "clientver" to LITE_PAIR_CLIENT_VERSION,
            "clienttime" to now.toString(),
            "plat" to LITE_LISTENING_RANK_PLATFORM,
        )
        query["signature"] = KugouSigningProfile.LITE_ANDROID.sign(query, body)
        val url = LITE_LISTENING_RANK_URL.toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        return Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON))
            .header("Content-Type", "application/json; charset=UTF-8")
            .boundedLiteListeningRankResponse()
            .build()
    }

    /**
     * Concept 5.2.9 NativeParams.getMachineIdCode/getTimeStamp denied-identity branch.
     *
     * Original ARM32 _e builds:
     *   "" | MD5("02:00:00:00:00:00") | default MAC | Build.MODEL | unixMillis
     * and AES-256-CBC encrypts that UTF-8 string with the same key/IV family used by Lite t2.
     * Original _h then binds KG-CLIENTTIMEMS to the latest envelope through the base-31 mod-677
     * residue. No generic InstallDeviceIdentity field is a substitute for this wire material.
     */
    private fun liteMachineHeaders(nowMillis: Long): LiteMachineHeaders {
        require(nowMillis >= 0L)
        val model = requireNotNull(machineModel) {
            "Lite machine header material is unavailable outside an explicitly bound Android runtime."
        }.invoke()
        require(model.isNotBlank() && '|' !in model && model.none(Char::isISOControl)) {
            "Invalid Lite machine model."
        }
        val normalizedDeviceId = md5Hex(LITE_DEFAULT_MAC)
        val plain = "|$normalizedDeviceId|$LITE_DEFAULT_MAC|$model|$nowMillis"
        val envelope = aesHex(plain, LITE_T2_KEY, LITE_T2_IV)
        var residue = 0
        envelope.toByteArray(StandardCharsets.US_ASCII).forEach { byte ->
            residue = (31 * residue + (byte.toInt() and 0xff)) % 677
        }
        val clientTimeMs = Math.addExact(Math.floorDiv(nowMillis, 1_000L) * 1_000L, residue.toLong())
        return LiteMachineHeaders(
            deviceEnvelope = envelope,
            clientTimeMs = clientTimeMs.toString(),
        )
    }

    private fun validateLiteAccountCollectionFeatureBody(endpoint: String, body: JsonObject) {
        when (endpoint) {
            LITE_COLLECTION_ROOT_PATH -> {
                require(body.keySet() == setOf("total_ver", "type", "page", "pagesize"))
                require(body["total_ver"].jsonLongOrNull()?.let { it >= 0L } == true)
                require(body["type"].jsonIntOrNull() == 2)
                require(body["page"].jsonIntOrNull()?.let { it >= 1 } == true)
                require(body["pagesize"].jsonIntOrNull()?.let { it in 1..100 } == true)
            }
            LITE_COLLECTION_MEMBERS_PATH -> {
                require(
                    body.keySet() == setOf(
                        "listid",
                        "type",
                        "page",
                        "pagesize",
                        "area_code",
                        "allplatform",
                        "show_cover",
                        "split_name",
                    ),
                )
                require(body["listid"].jsonIntOrNull()?.let { it > 0 } == true)
                require(body["type"].jsonIntOrNull() in 0..1)
                require(body["page"].jsonIntOrNull()?.let { it >= 1 } == true)
                require(body["pagesize"].jsonIntOrNull()?.let { it in 1..300 } == true)
                require(
                    body["area_code"]
                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                        ?.asString == "1",
                )
                require(body["allplatform"].jsonIntOrNull() == 1)
                require(body["show_cover"].jsonIntOrNull() == 1)
                require(body["split_name"].jsonIntOrNull() == 1)
                require(!body.has("snap") && !body.has("list_ver"))
            }
            else -> error("Unsupported Lite account collection endpoint.")
        }
    }

    internal fun decryptSecuParams(ciphertext: String, seed: String): String? = runCatching {
        require(ciphertext.matches(Regex("[0-9A-Fa-f]+")) && ciphertext.length % 32 == 0)
        val digest = md5Hex(seed)
        val decrypted = aesDecrypt(
            ciphertext.hexBytes(),
            digest.toByteArray(StandardCharsets.US_ASCII),
            digest.takeLast(16).toByteArray(StandardCharsets.US_ASCII),
        )
        String(decrypted, StandardCharsets.UTF_8)
    }.getOrNull()

    private fun liteBaseQuery(
        device: InstallDeviceIdentity,
        clientTimeSeconds: Long,
        clientVersion: String,
    ): LinkedHashMap<String, String> = linkedMapOf(
        "clienttime" to clientTimeSeconds.toString(),
        "mid" to liteMid(device),
        "dfid" to (device.dfid ?: "-"),
        "uuid" to "-",
        "appid" to LITE_APP_ID,
        "clientver" to clientVersion,
    )

    private fun Request.Builder.liteQrHeaders(device: InstallDeviceIdentity, now: Long): Request.Builder =
        header("User-Agent", LITE_QR_USER_AGENT)
            .header("dfid", device.dfid ?: "-")
            .header("mid", liteMid(device))
            .header("clienttime", now.toString())
            .header("kg-rc", "1")
            .header("kg-thash", "5d816a0")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .header("Accept", "application/json")

    private fun Request.Builder.boundedLiteListeningRankResponse(): Request.Builder =
        tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(
                KugouAuthResponseLimit::class.java,
                KugouAuthResponseLimit(LITE_LISTENING_RANK_MAX_RESPONSE_BYTES),
            )

    private fun Request.Builder.boundedLiteAuthResponse(): Request.Builder =
        tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(MAX_RESPONSE_BYTES.toLong()))

    private fun okhttp3.HttpUrl.Builder.addQuery(params: Map<String, String>) = apply {
        params.forEach { (key, value) -> addQueryParameter(key, value) }
    }

    private fun String.requireExactP3Token(): String = also {
        require(isNotEmpty() && none { char -> char == '"' || char == '\\' || char == '\r' || char == '\n' }) {
            "Unsupported Lite token shape."
        }
    }
}

/**
 * Lite gateway owns the provisional status-4 pair. It never exposes Authorized until one
 * evidence-backed same-UID Concept 5.2.9 token rotation returns a non-empty refreshed token.
 */
internal class KugouLiteAuthProviderGateway(
    private val requestFactory: KugouLiteAuthRequestFactory = KugouLiteAuthRequestFactory(),
    private val transport: KugouAuthTransport = OkHttpKugouAuthTransport(),
    private val gson: Gson = Gson(),
    private val vipWireFactory: KugouLiteVipWireFactory = KugouLiteVipWireFactory(),
    private val cloudReadPolicy: KugouLiteCloudReadAuthenticatedPolicy = KugouLiteCloudReadAuthenticatedPolicy(),
    private val cloudCapacityPolicy: KugouLiteCloudCapacityAuthenticatedPolicy = KugouLiteCloudCapacityAuthenticatedPolicy(),
    private val cloudPlaybackPolicy: KugouLiteCloudPlaybackAuthenticatedPolicy = KugouLiteCloudPlaybackAuthenticatedPolicy(),
    private val cloudWritePolicies: Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> =
        productionLiteCloudWriteAuthenticatedPolicies() +
            productionLiteAccountCollectionWriteAuthenticatedPolicies() +
            productionLiteMvCollectPolicies() +
            productionLiteArtistFollowPolicies() +
            mapOf(com.wenking.samoyedmusic.data.remote.kugou.LITE_VIDEO_AUTHENTICATED_PURPOSE to
                com.wenking.samoyedmusic.data.remote.kugou.LiteVideoAuthenticatedPolicy()),
) : AuthProviderGateway, SecureSessionValidator {
    override val isConfiguredByEvidence: Boolean = true

    override suspend fun registerDevice(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): AuthGatewayResult<DeviceRegistrationResult> =
        AuthGatewayResult.Failure(AuthFailure.SecureValidationUnavailable)

    override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> =
        execute(requestFactory.createQrChallenge(device)) { response ->
            parseEnvelope(response).flatMap { root ->
                val data = root.objectValue("data") ?: root
                val key = data.stringValue("qrcode")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,512}")) }
                    ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
                AuthGatewayResult.Success(QrLoginChallenge(key, requestFactory.qrPayload(key)))
            }
        }

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> = execute(requestFactory.pollQrChallenge(challenge.key, device)) { response ->
        parseEnvelope(response).flatMap { root ->
            val data = root.objectValue("data") ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
            when (data.intValue("status")) {
                0 -> AuthGatewayResult.Success(QrPollResult.Expired)
                1 -> AuthGatewayResult.Success(QrPollResult.Waiting)
                2 -> AuthGatewayResult.Success(QrPollResult.ScannedAwaitingConfirmation)
                4 -> {
                    val provisional = data.credentialOrNull(credentialVersion = 0L)
                        ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
                    // Deliberately return an internal marker. The actual pair request is executed below.
                    AuthGatewayResult.Success(QrPollResult.Authorized(provisional))
                }
                else -> AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
            }
        }
    }.let { parsed ->
        val provisional = ((parsed as? AuthGatewayResult.Success)?.value as? QrPollResult.Authorized)?.credential
            ?: return@let parsed
        when (val validated = validatePair(provisional, device)) {
            is AuthGatewayResult.Success -> AuthGatewayResult.Success(QrPollResult.Authorized(validated.value))
            is AuthGatewayResult.Failure -> validated
        }
    }

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> = validatePair(credential, device)

    private suspend fun validatePair(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        if (credential.protocolProfile != LITE_CREDENTIAL_PROFILE) {
            return AuthGatewayResult.Failure(AuthFailure.InvalidCredentials)
        }
        val prepared = try {
            requestFactory.tokenRestore(credential, device)
        } catch (_: IllegalArgumentException) {
            return AuthGatewayResult.Failure(AuthFailure.InvalidCredentials)
        }
        return execute(prepared.request) { response -> parsePair(response, prepared, credential.credentialVersion) }
    }

    private fun parsePair(
        response: KugouAuthHttpResponse,
        prepared: LitePairRequest,
        priorVersion: Long,
    ): AuthGatewayResult<AccountCredentialEnvelope> = parseEnvelope(response).flatMap { root ->
        val data = root.objectValue("data") ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        val returnedUid = data.firstStringValue("userid", "uid")
            ?.takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) }
            ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        if (returnedUid != prepared.expectedUserId) {
            return@flatMap AuthGatewayResult.Failure(AuthFailure.AccountIdentityMismatch)
        }
        val directToken = data.stringValue("token")?.takeIf(::isAcceptableLiteToken)
        val refreshedToken = directToken ?: data.stringValue("secu_params")?.let { encrypted ->
            requestFactory.decryptSecuParams(encrypted, prepared.responseDecryptSeed)
                ?.let(::parseObject)
                ?.stringValue("token")
                ?.takeIf(::isAcceptableLiteToken)
        } ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        val nextVersion = runCatching { Math.addExact(priorVersion, 1L) }
            .getOrElse { return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse) }
        AuthGatewayResult.Success(
            AccountCredentialEnvelope(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, returnedUid),
                token = refreshedToken,
                protocolProfile = LITE_CREDENTIAL_PROFILE,
                credentialVersion = nextVersion,
            ),
        )
    }

    override suspend fun sendSmsCode(
        phone: MainlandChinaPhone,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<SmsSendReceipt> {
        val request = try {
            requestFactory.sendSmsCode(phone, device)
        } catch (_: IllegalArgumentException) {
            return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        }
        return execute(request) { response ->
            parseEnvelope(response).flatMap { root ->
                val data = root.objectValue("data") ?: root
                val retryAfter = data.intValue("retry_after")
                    ?: data.intValue("retry_after_seconds")
                    ?: root.intValue("retry_after")
                AuthGatewayResult.Success(SmsSendReceipt(retryAfter?.coerceAtLeast(0)))
            }
        }
    }

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        val prepared = try {
            requestFactory.loginBySms(phone, verificationCode, device)
        } catch (_: IllegalArgumentException) {
            return AuthGatewayResult.Failure(AuthFailure.InvalidCredentials)
        } catch (_: IllegalStateException) {
            return AuthGatewayResult.Failure(AuthFailure.SecureValidationUnavailable)
        }
        return execute(prepared.request) { response ->
            parseEnvelope(response).flatMap { root ->
                val data = root.objectValue("data") ?: root
                val returnedUid = data.firstStringValue("userid", "uid")
                    ?.takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) }
                    ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
                val token = data.stringValue("token")?.takeIf(::isAcceptableLiteToken)
                    ?: data.stringValue("secu_params")?.let { encrypted ->
                        requestFactory.decryptSecuParams(encrypted, prepared.responseDecryptSeed)
                            ?.let(::parseObject)
                            ?.stringValue("token")
                            ?.takeIf(::isAcceptableLiteToken)
                    }
                    ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
                AuthGatewayResult.Success(
                    AccountCredentialEnvelope(
                        accountIdentity = AccountIdentity(AccountProvider.KUGOU, returnedUid),
                        token = token,
                        protocolProfile = LITE_CREDENTIAL_PROFILE,
                        credentialVersion = 1L,
                    ),
                )
            }
        }
    }

    override fun authenticatedExecutor(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthenticatedRequestExecutor = object : DispatchAwareAuthenticatedExecutor {
        override suspend fun execute(request: AuthenticatedRequest): AuthenticatedResponse =
            executeAuthenticatedRequest(request, credential, device, null)

        override suspend fun executeBound(
            request: AuthenticatedRequest,
            admission: AuthenticatedDispatchAdmission,
        ): AuthenticatedResponse = executeAuthenticatedRequest(request, credential, device, admission)
    }

    private suspend fun executeAuthenticatedRequest(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
        admission: AuthenticatedDispatchAdmission?,
    ): AuthenticatedResponse {
        if (request.backend != KugouBackend.LITE || credential.protocolProfile != LITE_CREDENTIAL_PROFILE) {
            return AuthenticatedResponse(409, "Authenticated request backend does not match Lite session authority.")
        }
        if (admission != null) {
            if (!admission.matchesBackend(request.backend)) {
                return AuthenticatedResponse(409, "Authenticated request backend does not match Lite session authority.")
            }
            if (!admission.isCurrent()) {
                return AuthenticatedResponse(
                    AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
                    "Authenticated session generation is stale.",
                )
            }
        }
        if (
            request.purpose == CLOUD_READ_PURPOSE ||
            request.purpose == com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_CAPACITY_PURPOSE
        ) {
            val prepared = runCatching {
                if (request.purpose == CLOUD_READ_PURPOSE) {
                    cloudReadPolicy.prepare(request, credential, device)
                } else {
                    cloudCapacityPolicy.prepare(request, credential, device)
                }
            }.getOrElse {
                return AuthenticatedResponse(
                    400,
                    "Lite Cloud read/capacity logical request was rejected by the accepted provider policy.",
                )
            }
            val transportResult = if (admission != null && transport is GenerationAwareKugouAuthTransport) {
                transport.executeAuthenticated(prepared.request, admission)
            } else if (admission != null) {
                return AuthenticatedResponse(
                    AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
                    "Lite authenticated transport cannot provide generation-bound admission.",
                )
            } else {
                transport.execute(prepared.request)
            }
            return when (val result = transportResult) {
                is AuthGatewayResult.Success -> {
                    val transformedBody = runCatching {
                        prepared.responseBodyTransformer(result.value)
                    }.getOrNull()
                    val transformedBodyBytes = runCatching {
                        prepared.responseBodyBytesTransformer(result.value)
                    }.getOrNull()
                    AuthenticatedResponse(
                        statusCode = result.value.statusCode,
                        body = transformedBody.orEmpty(),
                        bodyBytes = transformedBodyBytes,
                        safeProviderHeaders = result.value.headers
                            .filterKeys { name ->
                                LITE_SAFE_PROVIDER_RESPONSE_HEADERS.any { safeName ->
                                    safeName.equals(name, ignoreCase = true)
                                }
                            }
                            .filterValues(String::isNotBlank),
                    )
                }
                is AuthGatewayResult.Failure -> AuthenticatedResponse(
                    599,
                    result.error.toString(),
                    failureCategory = result.diagnosticCategory,
                    transportFailure = result.error,
                )
            }
        }
        cloudWritePolicies[request.purpose]?.let { policy ->
            val prepared = runCatching {
                policy.prepare(request, credential, device)
            }.getOrElse {
                return AuthenticatedResponse(
                    400,
                    "Lite Cloud write logical request was rejected by the accepted provider policy.",
                )
            }
            val transportResult = if (admission != null && transport is GenerationAwareKugouAuthTransport) {
                transport.executeAuthenticated(prepared.request, admission)
            } else if (admission != null) {
                return AuthenticatedResponse(
                    AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
                    "Lite authenticated transport cannot provide generation-bound admission.",
                )
            } else {
                transport.execute(prepared.request)
            }
            return when (val result = transportResult) {
                is AuthGatewayResult.Success -> {
                    val transformedBody = runCatching {
                        prepared.responseBodyTransformer(result.value)
                    }.getOrNull()
                    val transformedBodyBytes = runCatching {
                        prepared.responseBodyBytesTransformer(result.value)
                    }.getOrNull()
                    AuthenticatedResponse(
                        statusCode = result.value.statusCode,
                        body = transformedBody.orEmpty(),
                        bodyBytes = transformedBodyBytes,
                        safeProviderHeaders = result.value.headers
                            .filterKeys { name ->
                                LITE_SAFE_PROVIDER_RESPONSE_HEADERS.any { safeName ->
                                    safeName.equals(name, ignoreCase = true)
                                }
                            }
                            .filterValues(String::isNotBlank),
                    )
                }
                is AuthGatewayResult.Failure -> AuthenticatedResponse(
                    599,
                    result.error.toString(),
                    failureCategory = result.diagnosticCategory,
                    transportFailure = result.error,
                )
            }
        }
        if (
            request.purpose != PROFILE_READ_AUTHENTICATED_PURPOSE &&
            request.purpose != ACCOUNT_READ_PURPOSE &&
            request.purpose != PURCHASED_READ_PURPOSE &&
            request.purpose != LISTENING_RANK_READ_AUTHENTICATED_PURPOSE &&
            request.purpose != CLOUD_SOURCE_RESOLVE_PURPOSE &&
            request.purpose != LITE_DAILY_VIP_CLAIM_PURPOSE &&
            request.purpose != LITE_VIP_ENTITLEMENT_PURPOSE &&
            request.purpose != LITE_VIP_PRIVILEGE_PURPOSE &&
            request.purpose != LITE_VIP_IDENTITY_PURPOSE &&
            request.purpose != LITE_VIP_SHORT_IDENTITY_PURPOSE &&
            request.purpose != LITE_VIP_SHORT_USER_VERIFY_PURPOSE &&
            request.purpose != LITE_VIP_SHORT_SONG_AUTH_PURPOSE &&
            request.purpose != LITE_VIP_CHARGED_SOURCE_PURPOSE &&
            request.purpose != LITE_DOWNLOAD_PRIVILEGE_PURPOSE &&
            request.purpose != LITE_DOWNLOAD_SOURCE_PURPOSE
        ) {
            return AuthenticatedResponse(
                501,
                "No accepted Lite account-private policy is configured for ${request.purpose.value}.",
            )
        }
        val providerRequest = runCatching {
            when (request.purpose) {
                PROFILE_READ_AUTHENTICATED_PURPOSE -> requestFactory.profileRead(request, credential, device)
                ACCOUNT_READ_PURPOSE -> requestFactory.accountCollectionRead(request, credential, device)
                PURCHASED_READ_PURPOSE -> requestFactory.purchasedRead(request, credential, device)
                LISTENING_RANK_READ_AUTHENTICATED_PURPOSE -> requestFactory.listeningRankRead(request, credential, device)
                CLOUD_SOURCE_RESOLVE_PURPOSE -> cloudPlaybackPolicy.prepare(request, credential, device).request
                LITE_DAILY_VIP_CLAIM_PURPOSE,
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_PRIVILEGE_PURPOSE,
                LITE_VIP_IDENTITY_PURPOSE,
                LITE_VIP_SHORT_IDENTITY_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
                LITE_DOWNLOAD_PRIVILEGE_PURPOSE,
                LITE_DOWNLOAD_SOURCE_PURPOSE,
                -> vipWireFactory.prepare(request, credential, device)
                else -> error("Unsupported Lite authenticated request purpose.")
            }
        }.getOrElse {
            LiteAudioPlaybackDiagnostics.emit(
                coroutineContext[PlaybackDiagnosticAttempt],
                LiteAudioPlaybackDiagnostics.Stage.REQUEST_REJECTED,
                "LOCAL_POLICY_REJECT",
            )
            return AuthenticatedResponse(
                400,
                "Lite authenticated logical request was rejected by the accepted provider policy.",
                failureCategory = AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT,
            )
        }
        val transportResult = if (admission != null && transport is GenerationAwareKugouAuthTransport) {
            transport.executeAuthenticated(providerRequest, admission)
        } else if (
            admission != null
        ) {
            return AuthenticatedResponse(
                AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
                "Lite authenticated transport cannot provide generation-bound admission.",
            )
        } else {
            transport.execute(providerRequest)
        }
        return when (val result = transportResult) {
            is AuthGatewayResult.Success -> {
                if (result.value.statusCode !in 200..299) {
                    LiteAudioPlaybackDiagnostics.emit(
                        coroutineContext[PlaybackDiagnosticAttempt],
                        LiteAudioPlaybackDiagnostics.Stage.TRANSPORT_RESPONSE,
                        "PROVIDER_HTTP_ERROR",
                        result.value.statusCode,
                    )
                }
                AuthenticatedResponse(
                    statusCode = result.value.statusCode,
                    body = result.value.body,
                    bodyBytes = result.value.bodyBytes,
                    failureCategory = AuthFailureDiagnosticCategory.PROVIDER_HTTP_ERROR
                        .takeIf { result.value.statusCode !in 200..299 },
                    safeProviderHeaders = result.value.headers
                        .filterKeys { name ->
                            LITE_SAFE_PROVIDER_RESPONSE_HEADERS.any { safeName ->
                                safeName.equals(name, ignoreCase = true)
                            }
                        }
                        .filterValues(String::isNotBlank),
                )
            }
            is AuthGatewayResult.Failure -> {
                RuntimeClosureDiagnostics.rankSynthetic599ForPadRank(
                    coroutineContext[RankPadDiagnosticAttempt], result.diagnosticCategory,
                )
                AuthenticatedResponse(
                    599,
                    result.error.toString(),
                    failureCategory = result.diagnosticCategory,
                    transportFailure = result.error,
                )
            }
        }
    }

    override fun cancelActiveRequests() = transport.cancelActiveRequests()

    private suspend fun <T> execute(
        request: Request,
        parse: (KugouAuthHttpResponse) -> AuthGatewayResult<T>,
    ): AuthGatewayResult<T> {
        if (!request.url.isHttps) return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        return when (val result = transport.execute(request)) {
            is AuthGatewayResult.Success -> parse(result.value)
            is AuthGatewayResult.Failure -> result
        }
    }

    private fun parseEnvelope(response: KugouAuthHttpResponse): AuthGatewayResult<JsonObject> {
        if (response.headers.any { (name, value) ->
                name.equals("ssa-code", true) && value.isNotBlank()
            }
        ) return AuthGatewayResult.Failure(AuthFailure.RiskVerificationRequired())
        when (response.statusCode) {
            401 -> return AuthGatewayResult.Failure(AuthFailure.InvalidCredentials)
            403 -> return AuthGatewayResult.Failure(AuthFailure.AccessDenied)
            429 -> return AuthGatewayResult.Failure(AuthFailure.RateLimited)
        }
        if (response.statusCode !in 200..299 || response.body.toByteArray().size > MAX_RESPONSE_BYTES) {
            return AuthGatewayResult.Failure(AuthFailure.ProviderFailure(response.statusCode, null))
        }
        val root = parseObject(response.body) ?: return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        val error = root.intValue("error_code") ?: root.intValue("errcode")
        val nestedError = root.objectValue("data")?.intValue("error_code")
            ?: root.objectValue("data")?.intValue("errcode")
        val effectiveError = nestedError?.takeIf { it != 0 } ?: error
        if (effectiveError != null && effectiveError != 0) {
            return AuthGatewayResult.Failure(mapLiteProviderFailure(effectiveError, root.firstStringValue("error_msg", "message")))
        }
        if (root.intValue("status") != 1) {
            return AuthGatewayResult.Failure(AuthFailure.ProviderFailure(error, root.firstStringValue("error_msg", "message")))
        }
        return AuthGatewayResult.Success(root)
    }

    private fun parseObject(json: String): JsonObject? = runCatching {
        JsonParser.parseString(json).takeIf(JsonElement::isJsonObject)?.asJsonObject
    }.getOrNull()
}

private fun mapLiteProviderFailure(code: Int, message: String?): AuthFailure = when (code) {
    20017 -> AuthFailure.SessionExpired
    20028, 34139 -> AuthFailure.RiskVerificationRequired()
    else -> AuthFailure.ProviderFailure(code, message)
}

private fun JsonObject.credentialOrNull(credentialVersion: Long): AccountCredentialEnvelope? {
    val uid = firstStringValue("userid", "uid")?.takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) } ?: return null
    val token = stringValue("token")?.takeIf(::isAcceptableLiteToken) ?: return null
    return AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, uid),
        token = token,
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = credentialVersion,
    )
}

private fun isAcceptableLiteToken(value: String): Boolean =
    value.isNotBlank() && value.length <= 8192 && value.none { it.code < 33 || it.code == 127 }

private fun JsonObject.objectValue(name: String): JsonObject? = get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject
private fun JsonObject.stringValue(name: String): String? = runCatching { get(name)?.takeUnless(JsonElement::isJsonNull)?.asString }.getOrNull()
private fun JsonObject.intValue(name: String): Int? = runCatching { get(name)?.takeUnless(JsonElement::isJsonNull)?.asInt }.getOrNull()
private fun JsonObject.firstStringValue(vararg names: String): String? = names.firstNotNullOfOrNull(::stringValue)

private inline fun <T, R> AuthGatewayResult<T>.flatMap(transform: (T) -> AuthGatewayResult<R>): AuthGatewayResult<R> = when (this) {
    is AuthGatewayResult.Success -> transform(value)
    is AuthGatewayResult.Failure -> this
}

private fun liteMid(device: InstallDeviceIdentity): String = device.mid

private fun liteDeviceCode(device: InstallDeviceIdentity): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    val digest = MessageDigest.getInstance("SHA-256").digest(device.providerSeed.toByteArray(StandardCharsets.UTF_8))
    return buildString(10) { repeat(10) { append(alphabet[(digest[it].toInt() and 0xff) % alphabet.length]) } }
}

private fun liteSignedQuery(query: Map<String, String>, body: String): String {
    val fields = query.toSortedMap().entries.joinToString("") { (key, value) -> "$key=$value" }
    return md5Hex(LITE_APP_KEY + fields + body + LITE_APP_KEY)
}

internal fun liteCloudSignParamsKey(
    appId: String,
    clientVersion: String,
    clientTime: String,
): String = md5Hex("$appId$LITE_APP_KEY$clientVersion$clientTime")

private fun JsonElement?.jsonIntOrNull(): Int? = runCatching {
    this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
}.getOrNull()

private fun JsonElement?.jsonLongOrNull(): Long? = runCatching {
    this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong
}.getOrNull()

private fun encryptResponseParams(plain: String, seed: String): String {
    val digest = md5Hex(seed)
    return aesHex(
        plain,
        digest.toByteArray(StandardCharsets.US_ASCII),
        digest.takeLast(16).toByteArray(StandardCharsets.US_ASCII),
        uppercase = true,
    )
}

private fun aesHex(plain: String, key: ByteArray, iv: ByteArray, uppercase: Boolean = false): String {
    val result = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        doFinal(plain.toByteArray(StandardCharsets.UTF_8))
    }.toByteString().hex()
    return if (uppercase) result.uppercase() else result
}

private fun aesDecrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
    Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        doFinal(ciphertext)
    }

internal fun liteRsaPkcs1Encrypt(input: ByteArray): ByteArray =
    Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(
            X509EncodedKeySpec(requireNotNull(LITE_RSA_PUBLIC_KEY_BASE64.decodeBase64()).toByteArray()),
        )
        init(Cipher.ENCRYPT_MODE, publicKey)
        doFinal(input)
    }

/** Provider-specific zero-padded RSA proof for Lite 3116; never reuse Standard's key. */
internal fun liteRawRsaNoPaddingProof(input: ByteArray): ByteArray = rawRsaNoPadding(input)

private fun rawRsaNoPadding(input: ByteArray): ByteArray {
    val publicKey = KeyFactory.getInstance("RSA").generatePublic(
        X509EncodedKeySpec(requireNotNull(LITE_RSA_PUBLIC_KEY_BASE64.decodeBase64()).toByteArray()),
    ) as RSAPublicKey
    val length = (publicKey.modulus.bitLength() + 7) / 8
    require(input.size <= length)
    // Official Concept copies the clear bytes at the beginning and zero-fills the RSA block.
    val block = ByteArray(length).also { input.copyInto(it) }
    return Cipher.getInstance("RSA/ECB/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, publicKey)
        doFinal(block)
    }
}

private fun md5Hex(value: String): String = md5Bytes(value).toByteString().hex()
private fun md5Bytes(value: String): ByteArray = MessageDigest.getInstance("MD5").digest(value.toByteArray(StandardCharsets.UTF_8))
private fun String.hexBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun MainlandChinaPhone.maskedForProvider(): String = digits.take(3) + "*****" + digits.takeLast(3)

private const val LITE_APP_ID = "3116"
private const val LITE_QR_OUTER_APP_ID = "1001"
private const val LITE_SOURCE_APP_ID = "2919"
private const val LITE_QR_CLIENT_VERSION = "11440"
private const val LITE_PAIR_CLIENT_VERSION = "11590"
private const val LITE_LISTENING_RANK_URL = "https://listenservice.kugou.com/v3/get_list"
private const val LITE_LISTENING_RANK_PLATFORM = "1070"
private const val LITE_COLLECTION_ROOT_PATH = "/cloudlist.service/v8/get_all_list"
private const val LITE_COLLECTION_MEMBERS_PATH = "/cloudlist.service/v3/get_list_all_file"
private const val LITE_COLLECTION_MAX_RESPONSE_BYTES = 1_048_576L
private const val LITE_LISTENING_RANK_MAX_RESPONSE_BYTES = 1_048_576L
private const val LITE_GIT_VERSION = "257ad25"
private const val LITE_APP_KEY = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
private const val LITE_QR_CREATE_URL = "https://login-user.kugou.com/v2/qrcode"
private const val LITE_QR_POLL_URL = "https://login-user.kugou.com/v2/get_userinfo_qrcode"
private const val LITE_QR_DISPLAY_BASE = "https://h5.kugou.com/apps/loginQRCode/html/index.html"
private const val LITE_PAIR_URL = "https://gateway.kugou.com/v5/login_by_token"
private const val LITE_PAIR_ROUTER = "login.user.kugou.com"
private const val LITE_SMS_SEND_URL = "https://gateway.kugou.com/v8/send_mobile_code"
private const val LITE_SMS_SEND_ROUTER = "loginservice.kugou.com"
private const val LITE_SMS_VERIFY_URL = "https://loginserviceretry.kugou.com/v7/login_by_verifycode"
private const val LITE_PROFILE_URL = "https://gateway.kugou.com/v3/get_my_info"
private const val LITE_PROFILE_ROUTER = "usercenter.kugou.com"
private const val LITE_QR_USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
private const val LITE_DEFAULT_MAC = "02:00:00:00:00:00"
private const val LITE_LEGACY_BAD_ANDROID_ID = "9774d56d682e549c"
private const val MAX_RESPONSE_BYTES = 65_536
private val LITE_SAFE_PROVIDER_RESPONSE_HEADERS = setOf("ssa-code", "ssaCode", "eventid", "event-id")
internal const val LITE_RSA_PUBLIC_KEY_BASE64 = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
private val LITE_P3_KEY = "c24f74ca2820225badc01946dba4fdf7".toByteArray(StandardCharsets.US_ASCII)
private val LITE_P3_IV = "adc01946dba4fdf7".toByteArray(StandardCharsets.US_ASCII)
private val LITE_T1_KEY = "5e4ef500e9597fe004bd09a46d8add98".toByteArray(StandardCharsets.US_ASCII)
private val LITE_T1_IV = "04bd09a46d8add98".toByteArray(StandardCharsets.US_ASCII)
private val LITE_T2_KEY = "fd14b35e3f81af3817a20ae7adae7020".toByteArray(StandardCharsets.US_ASCII)
private val LITE_T2_IV = "17a20ae7adae7020".toByteArray(StandardCharsets.US_ASCII)
private val JSON = "application/json; charset=utf-8".toMediaType()
