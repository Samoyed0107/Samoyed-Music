package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString

data class KugouEncryptedLoginPayload(
    val params: String,
    val pk: String,
    val responseDecryptToken: String? = null,
)

data class KugouEncryptedDeviceRegistration(
    val body: String,
    val p: String,
    val responseDecryptToken: String,
)

enum class AuthCryptoWireAcceptance {
    Unresolved,
    EvidenceBacked,
}

interface KugouAuthCrypto {
    val wireAcceptance: AuthCryptoWireAcceptance
        get() = AuthCryptoWireAcceptance.Unresolved

    fun encryptLoginPayload(plaintextJson: String, clientTimeMillis: Long): KugouEncryptedLoginPayload
    fun encryptSmsSendPayload(plaintextJson: String, clientTimeSeconds: Long): KugouEncryptedLoginPayload =
        throw UnacceptedAuthProviderWireException("Standard V8 SMS send crypto is unavailable.")
    fun encryptDeviceRegistration(
        plaintextJson: String,
        accountIdentity: String?,
        token: String?,
    ): KugouEncryptedDeviceRegistration

    fun decryptResponse(ciphertext: String, responseDecryptToken: String): String? = null
    fun decryptDeviceRegistrationResponse(ciphertext: ByteArray, responseDecryptToken: String): String? = null
}

/**
 * Evidence-backed Standard Android interactive-auth crypto.
 */
class JcaKugouAuthCrypto(
    rsaPublicKeyBase64: String = STANDARD_RSA_PUBLIC_KEY_BASE64,
    override val wireAcceptance: AuthCryptoWireAcceptance = AuthCryptoWireAcceptance.EvidenceBacked,
    private val random: SecureRandom = SecureRandom(),
    private val loginTempKeyProvider: () -> String = { randomLowercaseAlphaNumeric(random, 16) },
    private val deviceAesKeyProvider: () -> String = { randomLowercaseAlphaNumeric(random, 6) },
    private val gson: Gson = AUTH_WIRE_GSON,
    private val smsSendSeedProvider: () -> String = {
        ByteArray(16).also(random::nextBytes).toByteString().hex().uppercase()
    },
) : KugouAuthCrypto {
    private val publicKey: PublicKey = KeyFactory.getInstance("RSA").generatePublic(
        X509EncodedKeySpec(
            requireNotNull(rsaPublicKeyBase64.filterNot(Char::isWhitespace).decodeBase64()) {
                "Invalid RSA public key material."
            }.toByteArray(),
        ),
    )

    override fun encryptLoginPayload(
        plaintextJson: String,
        clientTimeMillis: Long,
    ): KugouEncryptedLoginPayload {
        val tempKey = loginTempKeyProvider().also(::requireLoginTempKey)
        return encryptExchangePayload(plaintextJson, clientTimeMillis, tempKey)
    }

    override fun encryptSmsSendPayload(
        plaintextJson: String,
        clientTimeSeconds: Long,
    ): KugouEncryptedLoginPayload {
        // Native V8 exchange uses a 16-byte random seed represented as 32 uppercase hex digits.
        val seed = smsSendSeedProvider().also { require(it.matches(Regex("[0-9A-F]{32}"))) }
        return encryptExchangePayload(plaintextJson, clientTimeSeconds, seed)
    }

    private fun encryptExchangePayload(
        plaintextJson: String,
        clientTime: Long,
        tempKey: String,
    ): KugouEncryptedLoginPayload {
        val (key, iv) = loginAesMaterial(tempKey)
        val params = aesCbcEncrypt(plaintextJson.toByteArray(StandardCharsets.UTF_8), key, iv).hexLower()
        val pkJson = gson.toJson(
            linkedMapOf<String, Any>(
                "clienttime_ms" to clientTime,
                "key" to tempKey,
            ),
        )
        return KugouEncryptedLoginPayload(
            params = params,
            pk = rsaNoPadding(pkJson.toByteArray(StandardCharsets.UTF_8)).hexLower().uppercase(),
            responseDecryptToken = tempKey,
        )
    }

    override fun encryptDeviceRegistration(
        plaintextJson: String,
        accountIdentity: String?,
        token: String?,
    ): KugouEncryptedDeviceRegistration {
        val aesSeed = deviceAesKeyProvider().also(::requireDeviceAesSeed)
        val (deviceKey, deviceIv) = playlistAesMaterial(aesSeed)
        val body = aesCbcEncrypt(plaintextJson.toByteArray(StandardCharsets.UTF_8), deviceKey, deviceIv).base64()
        val pJson = gson.toJson(
            linkedMapOf<String, Any>(
                "aes" to aesSeed,
                "uid" to (accountIdentity?.toLongOrNull() ?: 0L),
                "token" to (token ?: ""),
            ),
        )
        return KugouEncryptedDeviceRegistration(
            body = body,
            p = rsaPkcs1Encrypt(pJson.toByteArray(StandardCharsets.UTF_8), publicKey).hexLower(),
            responseDecryptToken = aesSeed,
        )
    }

    override fun decryptResponse(ciphertext: String, responseDecryptToken: String): String? = runCatching {
        if (!responseDecryptToken.matches(Regex("[0-9A-F]{32}"))) {
            requireLoginTempKey(responseDecryptToken)
        }
        val (key, iv) = loginAesMaterial(responseDecryptToken)
        val encrypted = ciphertext.hexToBytes()
        String(aesCbcDecrypt(encrypted, key, iv), StandardCharsets.UTF_8)
    }.getOrNull()

    override fun decryptDeviceRegistrationResponse(
        ciphertext: ByteArray,
        responseDecryptToken: String,
    ): String? = runCatching {
        requireDeviceAesSeed(responseDecryptToken)
        val (key, iv) = playlistAesMaterial(responseDecryptToken)
        String(aesCbcDecrypt(ciphertext, key, iv), StandardCharsets.UTF_8)
    }.getOrNull()

    private fun rsaNoPadding(input: ByteArray): ByteArray = rawRsaNoPaddingProof(input, publicKey)

    private fun ByteArray.base64(): String = toByteString().base64()
    private fun ByteArray.hexLower(): String = toByteString().hex()
}

private const val STANDARD_ANDROID_SIGNATURE_SALT = "OIlwieks28dk2k092lksi2UIkp"
private const val WEB_SIGNATURE_SALT = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
private const val STANDARD_RSA_PUBLIC_KEY_BASE64 =
    "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXngpeIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB"
private val AUTH_WIRE_GSON: Gson = GsonBuilder().disableHtmlEscaping().create()

internal fun standardSignParamsKey(
    appId: String,
    clientVersion: String,
    data: String,
): String = md5Hex("$appId$STANDARD_ANDROID_SIGNATURE_SALT$clientVersion$data")

internal fun standardRawRsaNoPaddingProof(input: ByteArray): ByteArray =
    rawRsaNoPaddingProof(input, standardRsaPublicKey())

internal fun standardRsaPkcs1Encrypt(input: ByteArray): ByteArray =
    rsaPkcs1Encrypt(input, standardRsaPublicKey())

internal fun standardCloudAesEncrypt(input: ByteArray, seed: String): ByteArray {
    requireCloudAesSeed(seed)
    val (key, iv) = playlistAesMaterial(seed)
    return aesCbcEncrypt(input, key, iv)
}

internal fun standardCloudAesDecrypt(input: ByteArray, seed: String): ByteArray? = runCatching {
    requireCloudAesSeed(seed)
    val (key, iv) = playlistAesMaterial(seed)
    aesCbcDecrypt(input, key, iv)
}.getOrNull()

internal fun standardAccountDeleteAesEncrypt(input: ByteArray, seed: String): ByteArray {
    requireAccountDeleteAesSeed(seed)
    val (key, iv) = playlistAesMaterial(seed)
    return aesCbcEncrypt(input, key, iv)
}

internal fun standardAccountDeleteAesDecrypt(input: ByteArray, seed: String): ByteArray? = runCatching {
    requireAccountDeleteAesSeed(seed)
    val (key, iv) = playlistAesMaterial(seed)
    aesCbcDecrypt(input, key, iv)
}.getOrNull()

internal fun standardV4ModifyListAesEncrypt(input: ByteArray, seed: String): ByteArray {
    requireV4ModifyListSeed(seed)
    val (key, iv) = playlistAesMaterial(seed)
    return aesCbcEncrypt(input, key, iv)
}

internal fun standardV4ModifyListAesDecrypt(input: ByteArray, seed: String): ByteArray? = runCatching {
    requireV4ModifyListSeed(seed)
    val (key, iv) = playlistAesMaterial(seed)
    aesCbcDecrypt(input, key, iv)
}.getOrNull()

private fun rsaPkcs1Encrypt(input: ByteArray, publicKey: PublicKey): ByteArray =
    Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        init(Cipher.ENCRYPT_MODE, publicKey)
        doFinal(input)
    }

private fun aesCbcEncrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
    Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        doFinal(input)
    }

private fun aesCbcDecrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
    Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        doFinal(input)
    }

private fun rawRsaNoPaddingProof(input: ByteArray, publicKey: PublicKey): ByteArray {
    val rsaKey = publicKey as RSAPublicKey
    val keyLength = (rsaKey.modulus.bitLength() + 7) / 8
    require(input.size <= keyLength) { "Standard raw RSA proof payload exceeds RSA block size." }
    val padded = ByteArray(keyLength)
    input.copyInto(padded, destinationOffset = 0)
    return Cipher.getInstance("RSA/ECB/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, publicKey)
        doFinal(padded)
    }
}

private fun standardRsaPublicKey(): PublicKey = KeyFactory.getInstance("RSA").generatePublic(
    X509EncodedKeySpec(
        requireNotNull(STANDARD_RSA_PUBLIC_KEY_BASE64.decodeBase64()) { "Invalid Standard RSA public key material." }
            .toByteArray(),
    ),
)

internal fun webAuthSignature(params: Map<String, String>, body: String = ""): String {
    val canonical = params.entries.map { (key, value) -> "$key=$value" }.sorted().joinToString(separator = "")
    return md5Hex(WEB_SIGNATURE_SALT + canonical + body + WEB_SIGNATURE_SALT)
}

private fun md5Hex(value: String): String =
    MessageDigest.getInstance("MD5").digest(value.toByteArray(StandardCharsets.UTF_8)).toByteString().hex()

private fun loginAesMaterial(tempKey: String): Pair<ByteArray, ByteArray> {
    val digest = md5Hex(tempKey)
    return digest.toByteArray(StandardCharsets.US_ASCII) to digest.takeLast(16).toByteArray(StandardCharsets.US_ASCII)
}

private fun playlistAesMaterial(seed: String): Pair<ByteArray, ByteArray> {
    val digest = md5Hex(seed)
    return digest.take(16).toByteArray(StandardCharsets.US_ASCII) to
        digest.takeLast(16).toByteArray(StandardCharsets.US_ASCII)
}

private fun requireLoginTempKey(value: String) {
    require(value.length == 16 && value.all { it in 'a'..'z' || it in '0'..'9' })
}

private fun requireDeviceAesSeed(value: String) {
    require(value.length == 6 && value.all { it in 'a'..'z' || it in '0'..'9' })
}

private fun requireCloudAesSeed(value: String) {
    require(value.length == 6 && value.all { it in 'a'..'z' }) { "Cloud AES seed must be six lowercase letters." }
}

private fun requireAccountDeleteAesSeed(value: String) {
    require(value.length == 6 && value.all { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }) {
        "Account DELETE_LIST AES seed must be six alphanumeric ASCII characters."
    }
}

private fun requireV4ModifyListSeed(value: String) {
    require(value.length == 6 && value.all { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }) {
        "Standard V4 modify_list AES seed must be six alphanumeric ASCII characters."
    }
}

private fun randomLowercaseAlphaNumeric(random: SecureRandom, length: Int): String {
    val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
    return buildString(length) {
        repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
    }
}

private fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0 && all { it.digitToIntOrNull(16) != null }) { "Invalid hex ciphertext." }
    return ByteArray(length / 2) { index -> substring(index * 2, index * 2 + 2).toInt(16).toByte() }
}

data class KugouPreparedAuthRequest(
    val request: Request,
    val responseDecryptToken: String? = null,
)

enum class AuthPlatformFlavor {
    StandardAndroid,
    LiteAndroid,
}

internal val AuthPlatformFlavor.kugouBackend: KugouBackend
    get() = when (this) {
        AuthPlatformFlavor.StandardAndroid -> KugouBackend.STANDARD
        AuthPlatformFlavor.LiteAndroid -> KugouBackend.LITE
    }

enum class AuthFingerprintMode {
    StandardT1T2T3,
    LiteDeviceFingerprint,
}

sealed interface AuthRequestKeyProvider {
    fun requestKey(clientTimeMillis: Long): String?

    data object Unresolved : AuthRequestKeyProvider {
        override fun requestKey(clientTimeMillis: Long): String? = null
    }

    class Accepted(
        private val producer: (Long) -> String,
    ) : AuthRequestKeyProvider {
        override fun requestKey(clientTimeMillis: Long): String =
            producer(clientTimeMillis).trim().also {
                require(it.isNotEmpty()) { "Accepted auth request-key provider returned a blank key." }
            }
    }
}

class UnacceptedAuthProviderWireException(message: String) : IllegalStateException(message)

data class AuthPlatformProfile(
    val id: String,
    val flavor: AuthPlatformFlavor,
    val appId: String,
    val clientVersion: String,
    val fingerprintMode: AuthFingerprintMode,
    val requestKeyProvider: AuthRequestKeyProvider,
    val standardT3: String? = null,
) {
    init {
        require(id.isNotBlank())
        require(appId.isNotBlank())
        require(clientVersion.isNotBlank())
        if (fingerprintMode == AuthFingerprintMode.StandardT1T2T3) {
            require(!standardT3.isNullOrBlank())
        }
    }

    val isProviderWireAccepted: Boolean
        get() = requestKeyProvider is AuthRequestKeyProvider.Accepted

    fun requireAccepted(endpointName: String) {
        if (!isProviderWireAccepted) {
            throw UnacceptedAuthProviderWireException(
                "$endpointName is disabled until provider wire evidence is accepted for auth profile $id.",
            )
        }
    }

    fun requireRequestKey(clientTimeMillis: Long, endpointName: String): String =
        requestKeyProvider.requestKey(clientTimeMillis)
            ?: throw UnacceptedAuthProviderWireException(
                "$endpointName requires provider request-key/signing evidence for auth profile $id.",
            )

    companion object {
        private const val STANDARD_T3 = "MCwwLDAsMCwwLDAsMCwwLDA="

        fun standardAndroid(
            appId: String,
            clientVersion: String,
            requestKeyProvider: AuthRequestKeyProvider,
        ): AuthPlatformProfile = AuthPlatformProfile(
            id = "kugou-standard-android",
            flavor = AuthPlatformFlavor.StandardAndroid,
            appId = appId,
            clientVersion = clientVersion,
            fingerprintMode = AuthFingerprintMode.StandardT1T2T3,
            requestKeyProvider = requestKeyProvider,
            standardT3 = STANDARD_T3,
        )

        fun repositoryStandardUnaccepted(): AuthPlatformProfile = standardAndroid(
            appId = KUGOU_APP_ID,
            clientVersion = KUGOU_CLIENT_VERSION,
            requestKeyProvider = AuthRequestKeyProvider.Unresolved,
        )

        fun repositoryStandardEvidenceBacked(): AuthPlatformProfile = standardAndroid(
            appId = KUGOU_APP_ID,
            clientVersion = KUGOU_CLIENT_VERSION,
            requestKeyProvider = AuthRequestKeyProvider.Accepted { clientTimeMillis ->
                standardSignParamsKey(KUGOU_APP_ID, KUGOU_CLIENT_VERSION, clientTimeMillis.toString())
            },
        )
    }
}

internal val AuthPlatformProfile.kugouBackend: KugouBackend
    get() = flavor.kugouBackend

class KugouAuthRequestFactory(
    private val crypto: KugouAuthCrypto,
    val profile: AuthPlatformProfile = AuthPlatformProfile.repositoryStandardEvidenceBacked(),
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val gson: Gson = AUTH_WIRE_GSON,
) {
    fun createQrChallenge(device: InstallDeviceIdentity): Request {
        requireStandardProfile("/v2/qrcode")
        val params = baseQuery(device, clockMillis()).toMutableMap().apply {
            this["appid"] = QR_OUTER_APP_ID
            this["srcappid"] = SOURCE_APP_ID
            this["plat"] = "4"
            this["type"] = "1"
            this["qrcode_txt"] = "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=${profile.appId}&"
        }
        params["signature"] = webAuthSignature(params)
        val url = QR_CREATE_URL.toHttpUrl().newBuilder().addQuery(params).build()
        return Request.Builder().url(url).get().secureAuthHeaders(device).build()
    }

    fun pollQrChallenge(qrKey: String, device: InstallDeviceIdentity): Request {
        require(qrKey.isNotBlank())
        requireStandardProfile("/v2/get_userinfo_qrcode")
        val params = baseQuery(device, clockMillis()).toMutableMap().apply {
            this["appid"] = profile.appId
            this["srcappid"] = SOURCE_APP_ID
            this["plat"] = "4"
            this["qrcode"] = qrKey
        }
        params["signature"] = webAuthSignature(params)
        val url = QR_POLL_URL.toHttpUrl().newBuilder().addQuery(params).build()
        return Request.Builder().url(url).get().secureAuthHeaders(device).build()
    }

    fun sendSms(phone: MainlandChinaPhone, device: InstallDeviceIdentity): Request =
        prepareSendSms(phone, device).request

    fun prepareSendSms(phone: MainlandChinaPhone, device: InstallDeviceIdentity): KugouPreparedAuthRequest {
        requireStandardProfile("/v8/send_mobile_code")
        requireAcceptedCrypto("/v8/send_mobile_code")
        val now = clockMillis()
        val seconds = now / 1_000L
        val encrypted = crypto.encryptSmsSendPayload(
            gson.toJson(mapOf("mobile" to phone.digits)),
            seconds,
        )
        val bodyJson = gson.toJson(linkedMapOf(
            "plat" to "1",
            "businessid" to 5,
            "clienttime_ms" to seconds,
            "pk" to encrypted.pk,
            "mobile" to (phone.digits.take(3) + "*****" + phone.digits.takeLast(3)),
            "params" to encrypted.params,
        ))
        val query = baseQuery(device, now).toMutableMap()
        query["signature"] = standardAndroidSignature(query, bodyJson)
        val url = SMS_SEND_URL.toHttpUrl().newBuilder().addQuery(query).build()
        return KugouPreparedAuthRequest(
            request = Request.Builder()
                .url(url)
                .post(OneShotSmsRequestBody(bodyJson.toRequestBody(JSON_MEDIA_TYPE)))
                .secureAuthHeaders(device)
                .header("Accept", "application/json")
                .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
                .build(),
            responseDecryptToken = encrypted.responseDecryptToken,
        )
    }

    fun smsLogin(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
        continuationUserId: String? = null,
    ): Request = prepareSmsLogin(phone, verificationCode, device, continuationUserId).request

    fun prepareSmsLogin(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
        continuationUserId: String? = null,
    ): KugouPreparedAuthRequest {
        require(verificationCode.isNotBlank())
        requireStandardProfile("/v7/login_by_verifycode")
        val clientTimeMs = clockMillis()
        val requestKey = profile.requireRequestKey(clientTimeMs, "/v7/login_by_verifycode")
        requireAcceptedCrypto("/v7/login_by_verifycode")
        val encrypted = crypto.encryptLoginPayload(
            gson.toJson(mapOf("mobile" to phone.digits, "code" to verificationCode)),
            clientTimeMs,
        )
        val bodyFields = linkedMapOf<String, Any>(
            "plat" to 1,
            "support_multi" to 1,
            "t1" to 0,
            "t2" to 0,
            "t3" to requireNotNull(profile.standardT3),
            "clienttime_ms" to clientTimeMs,
            "mobile" to maskLoginPhone(phone.digits),
            "key" to requestKey,
            "params" to encrypted.params,
            "pk" to encrypted.pk,
        )
        continuationUserId?.trim()?.takeIf(String::isNotEmpty)?.let { bodyFields["userid"] = it }
        val bodyJson = gson.toJson(bodyFields)
        val query = baseQuery(device, clientTimeMs).toMutableMap()
        query["signature"] = standardAndroidSignature(query, bodyJson)
        val url = SMS_LOGIN_URL.toHttpUrl().newBuilder().addQuery(query).build()
        return KugouPreparedAuthRequest(
            request = Request.Builder()
                .url(url)
                .post(OneShotSmsRequestBody(bodyJson.toRequestBody(JSON_MEDIA_TYPE)))
                .secureAuthHeaders(device)
                .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
                .build(),
            responseDecryptToken = encrypted.responseDecryptToken,
        )
    }

    fun deviceRegistration(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): Request = prepareDeviceRegistration(device, credential).request

    fun prepareDeviceRegistration(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): KugouPreparedAuthRequest {
        requireStandardProfile("/risk/v2/r_register_dev")
        profile.requireAccepted("/risk/v2/r_register_dev")
        requireAcceptedCrypto("/risk/v2/r_register_dev")
        val deviceJson = gson.toJson(
            linkedMapOf(
                "uuid" to device.uuid,
                "device" to device.deviceCode,
                "clientver" to profile.clientVersion,
            ),
        )
        val encrypted = crypto.encryptDeviceRegistration(
            deviceJson,
            credential?.accountIdentity?.nativeUserId,
            credential?.token,
        )
        val query = baseQuery(device, clockMillis()).toMutableMap().apply {
            this["part"] = "1"
            this["platid"] = "1"
            this["p"] = encrypted.p
        }
        query["signature"] = standardAndroidSignature(query, encrypted.body)
        val url = DEVICE_REGISTER_URL.toHttpUrl().newBuilder().addQuery(query).build()
        return KugouPreparedAuthRequest(
            request = Request.Builder()
                .url(url)
                .post(encrypted.body.toRequestBody(TEXT_MEDIA_TYPE))
                .secureAuthHeaders(device)
                .build(),
            responseDecryptToken = encrypted.responseDecryptToken,
        )
    }

    private fun baseQuery(device: InstallDeviceIdentity, clientTimeMs: Long): LinkedHashMap<String, String> =
        linkedMapOf(
            "dfid" to (device.dfid ?: "-"),
            "mid" to device.mid,
            "uuid" to device.uuid,
            "appid" to profile.appId,
            "clientver" to profile.clientVersion,
            "clienttime" to (clientTimeMs / 1_000L).toString(),
        )

    private fun okhttp3.HttpUrl.Builder.addQuery(params: Map<String, String>): okhttp3.HttpUrl.Builder = apply {
        params.forEach { (key, value) -> addQueryParameter(key, value) }
    }

    private fun requireStandardProfile(endpointName: String) {
        if (profile.flavor != AuthPlatformFlavor.StandardAndroid ||
            profile.appId != KUGOU_APP_ID ||
            profile.clientVersion != KUGOU_CLIENT_VERSION
        ) {
            throw UnacceptedAuthProviderWireException(
                "$endpointName is accepted only for KUGOU_ANDROID_STANDARD_1005_20489.",
            )
        }
    }

    private fun Request.Builder.secureAuthHeaders(device: InstallDeviceIdentity): Request.Builder =
        header("User-Agent", STANDARD_ANDROID_USER_AGENT)
            .header("mid", device.mid)
            .header("dfid", device.dfid ?: "-")
            .header("support-calm", "1")

    private fun requireAcceptedCrypto(endpointName: String) {
        if (crypto.wireAcceptance != AuthCryptoWireAcceptance.EvidenceBacked) {
            throw UnacceptedAuthProviderWireException(
                "$endpointName is disabled until RSA/AES auth material is evidence-backed.",
            )
        }
    }

    private fun maskLoginPhone(phone: String): String = phone.take(2) + "*****" + phone.takeLast(1)

    private companion object {
        const val DEVICE_REGISTER_URL = "https://userservice.kugou.com/risk/v2/r_register_dev"
        const val QR_CREATE_URL = "https://login-user.kugou.com/v2/qrcode"
        const val QR_POLL_URL = "https://login-user.kugou.com/v2/get_userinfo_qrcode"
        const val SMS_SEND_URL = "https://loginservice.kugou.com/v8/send_mobile_code"
        const val SMS_LOGIN_URL = "https://loginserviceretry.kugou.com/v7/login_by_verifycode"
        const val QR_OUTER_APP_ID = "1001"
        const val SOURCE_APP_ID = "2919"
        const val STANDARD_ANDROID_USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val TEXT_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
    }
}

private class OneShotSmsRequestBody(private val delegate: RequestBody) : RequestBody() {
    override fun contentType() = delegate.contentType()
    override fun contentLength() = delegate.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
}

sealed interface KugouAuthFailure {
    data object SessionExpired : KugouAuthFailure
    data class RiskVerificationRequired(val eventId: String?) : KugouAuthFailure
    data class ProviderFailure(val code: Int?, val message: String?) : KugouAuthFailure
}

fun mapKugouAuthFailure(code: Int?, message: String?, eventId: String?): KugouAuthFailure = when (code) {
    20017 -> KugouAuthFailure.SessionExpired
    20028 -> KugouAuthFailure.RiskVerificationRequired(eventId)
    else -> KugouAuthFailure.ProviderFailure(code, message)
}
