package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.toByteString

/**
 * Concept/Lite Cloud write policies. These are deliberately separate from Standard Cloud-W:
 * they reuse only provider-neutral logical purposes while owning Lite credential, signing,
 * RSA/AES and V3 add-files authority at this boundary.
 */
internal fun productionLiteCloudWriteAuthenticatedPolicies(): Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> =
    mapOf(
        CLOUD_WRITE_UPLOAD_AUTH_PURPOSE to KugouLiteCloudWriteUploadAuthPolicy(),
        CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE to KugouLiteCloudWriteUploadInitiatePolicy(),
        CLOUD_WRITE_UPLOAD_PART_PURPOSE to KugouLiteCloudWriteUploadPartPolicy(),
        CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE to KugouLiteCloudWriteUploadCompletePolicy(),
        CLOUD_WRITE_ADD_FILES_PURPOSE to KugouLiteCloudWriteAddFilesPolicy(),
        CLOUD_WRITE_DELETE_PURPOSE to KugouLiteCloudWriteDeletePolicy(),
    )

internal class KugouLiteCloudWriteUploadAuthPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : LiteCloudWritePolicy() {
    override fun prepareLite(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedLiteRequest(request, CLOUD_WRITE_UPLOAD_AUTH_PURPOSE, CLOUD_WRITE_UPLOAD_AUTH_URL, "GET")
        requireLiteNoBody(request, "Lite Cloud-W upload-auth")
        requireLiteExactKeys(request.query, setOf("filename"), operation = "Lite Cloud-W upload-auth")
        val filename = liteRequireMd5(request.query.getValue("filename"), "filename")
        val query = liteBssBase(credential, device, clockSeconds()).apply {
            put("bucket", LITE_CLOUD_BUCKET)
            put("filename", filename)
            put("method", "POST")
            put("loginType", "1")
            put("buVerifyCode", liteBssVerifyCode())
            put("extranet", "1")
        }.liteSigned()
        return KugouPreparedAuthenticatedRequest(
            request = Request.Builder().url(CLOUD_WRITE_UPLOAD_AUTH_URL.withLiteQuery(query)).get().build(),
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::liteSuccessfulHttp)?.body?.let(::liteParseUploadAuthorization)
            },
        )
    }
}

internal class KugouLiteCloudWriteUploadInitiatePolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : LiteCloudWritePolicy() {
    override fun prepareLite(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedLiteRequest(request, CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE, CLOUD_WRITE_UPLOAD_INITIATE_URL, "POST")
        if (request.body != null) rejectLiteCloudWrite("Lite Cloud-W initiate accepts binary tail only.")
        requireLiteExactKeys(
            request.query,
            setOf("filename", "extendname", "filesize", "authorization"),
            setOf("source_hash"),
            "Lite Cloud-W initiate",
        )
        val filename = liteRequireMd5(request.query.getValue("filename"), "filename")
        val extension = liteRequireExtension(request.query.getValue("extendname"))
        val fileSize = liteRequirePositiveDecimal(request.query.getValue("filesize"), "filesize")
        val authorization = liteRequireCapability(request.query.getValue("authorization"))
        val sourceHash = request.query["source_hash"]?.also { liteRequireBounded(it, "source_hash") }
        val tail = request.binaryBody?.takeIf(ByteArray::isNotEmpty)
            ?: rejectLiteCloudWrite("Lite Cloud-W initiate requires the provider V4 file-tail body.")
        if (tail.size > LITE_CLOUD_INITIATE_TAIL_BYTES) {
            rejectLiteCloudWrite("Lite Cloud-W initiate file-tail body exceeds 64 KiB.")
        }
        val query = liteBssBase(credential, device, clockSeconds()).apply {
            put("bucket", LITE_CLOUD_BUCKET)
            put("filename", filename)
            put("ssl", "1")
            put("extendname", extension)
            put("filesize", fileSize)
            put("authorization", authorization)
            put("body_empty", "1")
            sourceHash?.let { put("source_hash", it) }
        }.liteSigned()
        val url = CLOUD_WRITE_UPLOAD_INITIATE_URL.withLiteQuery(query)
        return KugouPreparedAuthenticatedRequest(
            request = liteMutationRequest(url)
                .header("Authorization", authorization)
                .post(tail.toRequestBody(LITE_OCTET_STREAM))
                .build(),
            responseBodyTransformer = { response ->
                RuntimeClosureDiagnostics.cloudWriteInitiateWireShape(KugouBackend.LITE, response.statusCode, response.body)
                response.takeIf(KugouAuthHttpResponse::liteSuccessfulHttp)?.body?.let(::liteParseInitiateCapability)
            },
        )
    }
}

internal class KugouLiteCloudWriteUploadPartPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : LiteCloudWritePolicy() {
    override fun prepareLite(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedLiteRequest(
            request,
            CLOUD_WRITE_UPLOAD_PART_PURPOSE,
            CLOUD_WRITE_UPLOAD_PART_LOGICAL_ENDPOINT,
            "POST",
        )
        if (request.body != null) rejectLiteCloudWrite("Lite Cloud-W part accepts binary bytes only.")
        requireLiteExactKeys(
            request.query,
            setOf("external_host", "authorization", "filename", "partnumber", "upload_id"),
            operation = "Lite Cloud-W part",
        )
        val host = liteRequireExternalHost(request.query.getValue("external_host"))
        val authorization = liteRequireCapability(request.query.getValue("authorization"))
        val filename = liteRequireMd5(request.query.getValue("filename"), "filename")
        val partNumber = liteRequirePositiveDecimal(request.query.getValue("partnumber"), "partnumber")
        val uploadId = liteRequireProviderCapability(request.query.getValue("upload_id"), "upload_id")
        val bytes = request.binaryBody?.takeIf(ByteArray::isNotEmpty)
            ?: rejectLiteCloudWrite("Lite Cloud-W part requires a non-empty binary payload.")
        if (bytes.size > CLOUD_WRITE_CLIENT_PART_SIZE_BYTES) {
            rejectLiteCloudWrite("Lite Cloud-W part exceeds the bounded client part size.")
        }
        val query = liteBssBase(credential, device, clockSeconds()).apply {
            put("bucket", LITE_CLOUD_BUCKET)
            put("authorization", authorization)
            put("filename", filename)
            put("partnumber", partNumber)
            put("upload_id", uploadId)
            put("body_empty", "1")
        }.liteSigned()
        val url = liteDynamicUploadUrl(host, LITE_UPLOAD_PART_PATH, query)
        return KugouPreparedAuthenticatedRequest(
            request = liteMutationRequest(url)
                .header("Host", host)
                .header("Authorization", authorization)
                .post(bytes.toRequestBody(LITE_OCTET_STREAM))
                .build(),
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::liteSuccessfulHttp)?.body?.let(::liteParsePartAck)
            },
        )
    }
}

internal class KugouLiteCloudWriteUploadCompletePolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : LiteCloudWritePolicy() {
    override fun prepareLite(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedLiteRequest(
            request,
            CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE,
            CLOUD_WRITE_UPLOAD_COMPLETE_LOGICAL_ENDPOINT,
            "POST",
        )
        requireLiteNoBody(request, "Lite Cloud-W complete")
        requireLiteExactKeys(
            request.query,
            setOf("external_host", "authorization", "filename", "partnumber", "upload_id"),
            operation = "Lite Cloud-W complete",
        )
        val host = liteRequireExternalHost(request.query.getValue("external_host"))
        val authorization = liteRequireCapability(request.query.getValue("authorization"))
        val filename = liteRequireMd5(request.query.getValue("filename"), "filename")
        val partNumber = liteRequirePositiveDecimal(request.query.getValue("partnumber"), "partnumber")
        val uploadId = liteRequireProviderCapability(request.query.getValue("upload_id"), "upload_id")
        val query = liteBssBase(credential, device, clockSeconds()).apply {
            put("bucket", LITE_CLOUD_BUCKET)
            put("authorization", authorization)
            put("filename", filename)
            put("partnumber", partNumber)
            put("upload_id", uploadId)
            put("md5", filename)
            put("is_audio", "0")
            put("if_id3", "1")
        }.liteSigned()
        val url = liteDynamicUploadUrl(host, LITE_UPLOAD_COMPLETE_PATH, query)
        return KugouPreparedAuthenticatedRequest(
            request = liteMutationRequest(url)
                .header("Host", host)
                .header("Authorization", authorization)
                .post(ByteArray(0).toRequestBody())
                .build(),
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::liteSuccessfulHttp)?.body?.let(::liteParseCompleteAck)
            },
        )
    }
}

internal class KugouLiteCloudWriteAddFilesPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : LiteCloudWritePolicy() {
    override fun prepareLite(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedLiteRequest(request, CLOUD_WRITE_ADD_FILES_PURPOSE, CLOUD_WRITE_ADD_FILES_URL, "POST")
        if (request.query.isNotEmpty() || request.binaryBody != null) {
            rejectLiteCloudWrite("Lite Cloud-W add_files accepts only semantic JSON.")
        }
        val logicalBody = request.body ?: rejectLiteCloudWrite("Lite Cloud-W add_files body is required.")
        val root = liteValidateAddFilesBody(logicalBody)
        root.addProperty("userid", credential.accountIdentity.nativeUserId)
        root.addProperty("token", credential.token)
        val providerBody = LITE_CLOUD_WRITE_GSON.toJson(root)
        val query = liteSignedApiBase(device, clockSeconds()).apply {
            put("signature", KugouSigningProfile.LITE_ANDROID.sign(this, providerBody))
        }
        return KugouPreparedAuthenticatedRequest(
            request = liteMutationRequest(LITE_CLOUD_ADD_FILES_V3_URL.withLiteQuery(query))
                .post(providerBody.toRequestBody(LITE_JSON_MEDIA_TYPE))
                .build(),
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::liteSuccessfulHttp)?.body?.let(::liteProviderAddFilesCommitAck)
            },
        )
    }
}

internal class KugouLiteCloudWriteDeletePolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val seedProvider: () -> String = SecureRandom().let { random ->
        { buildString(LITE_CLOUD_SEED_LENGTH) { repeat(LITE_CLOUD_SEED_LENGTH) { append(('a'.code + random.nextInt(26)).toChar()) } } }
    },
) : LiteCloudWritePolicy() {
    override fun prepareLite(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedLiteRequest(request, CLOUD_WRITE_DELETE_PURPOSE, CLOUD_WRITE_DELETE_URL, "POST")
        if (request.query.isNotEmpty() || request.binaryBody != null) {
            rejectLiteCloudWrite("Lite Cloud-W del_files accepts only semantic JSON.")
        }
        val logicalBody = request.body ?: rejectLiteCloudWrite("Lite Cloud-W del_files body is required.")
        val providerBody = litePrepareDeleteBody(logicalBody)
        val userId = credential.accountIdentity.nativeUserId.toLongOrNull()?.takeIf { it > 0L }
            ?: rejectLiteCloudWrite("Lite Cloud-W userid must be a positive numeric provider id.")
        val seed = seedProvider().also(::liteRequireSeed)
        val clientTime = clockSeconds().also {
            if (it < 0L) rejectLiteCloudWrite("Lite Cloud-W clienttime must be non-negative.")
        }.toString()
        val proof = liteRsaPkcs1Encrypt(
            buildCloudProofPlaintext(seed, userId, credential.token).toByteArray(StandardCharsets.UTF_8),
        )
        if (proof.size != LITE_CLOUD_RSA_BYTES) rejectLiteCloudWrite("Lite Cloud-W RSA proof width is invalid.")
        val encryptedBody = standardCloudAesEncrypt(providerBody.toByteArray(StandardCharsets.UTF_8), seed)
        val query = linkedMapOf(
            "clienttime" to clientTime,
            "mid" to device.mid,
            "key" to liteCloudSignParamsKey(LITE_CLOUD_APP_ID_VALUE, LITE_CLOUD_CLIENT_VERSION_VALUE, clientTime),
            "clientver" to LITE_CLOUD_CLIENT_VERSION_VALUE,
            "appid" to LITE_CLOUD_APP_ID_VALUE,
            "p" to proof.joinToString("") { "%02X".format(it.toInt() and 0xff) },
        )
        return KugouPreparedAuthenticatedRequest(
            request = liteMutationRequest(CLOUD_WRITE_DELETE_URL.withLiteQuery(query))
                .post(encryptedBody.toRequestBody())
                .build(),
            responseBodyTransformer = { response ->
                val encrypted = response.bodyBytes
                val plaintext = if (!response.liteSuccessfulHttp()) {
                    null
                } else {
                    encrypted
                        ?.let { standardCloudAesDecrypt(it, seed) }
                        ?.let { String(it, StandardCharsets.UTF_8) }
                }
                RuntimeClosureDiagnostics.cloudWriteDeleteWire(
                    backend = KugouBackend.LITE,
                    httpStatus = response.statusCode,
                    rawBodyBytes = encrypted?.size,
                    decryptSucceeded = plaintext != null,
                    plaintext = plaintext,
                )
                plaintext?.let(::liteProviderCommitAck)
            },
        )
    }
}

internal abstract class LiteCloudWritePolicy : KugouAuthenticatedRequestPolicy {
    final override val backend: KugouBackend = KugouBackend.LITE

    final override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (
            request.backend != KugouBackend.LITE ||
            credential.accountIdentity.provider != AccountProvider.KUGOU ||
            credential.protocolProfile != LITE_CREDENTIAL_PROFILE
        ) {
            rejectLiteCloudWrite("Lite Cloud-W backend/profile contradicts Lite authority.")
        }
        if (credential.token.isBlank() || credential.token.length > LITE_MAX_VALUE || credential.token.any(Char::isISOControl)) {
            rejectLiteCloudWrite("Lite Cloud-W token is outside the accepted provider representation.")
        }
        if (credential.accountIdentity.nativeUserId.isBlank()) rejectLiteCloudWrite("Lite Cloud-W userid is blank.")
        return prepareLite(request, credential, device)
    }

    protected abstract fun prepareLite(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest
}

private fun liteBssBase(
    credential: AccountCredentialEnvelope,
    device: InstallDeviceIdentity,
    now: Long,
): LinkedHashMap<String, String> {
    if (now < 0L) rejectLiteCloudWrite("Lite Cloud-W clienttime must be non-negative.")
    return linkedMapOf(
        "userid" to credential.accountIdentity.nativeUserId,
        "token" to credential.token,
        "version" to LITE_CLOUD_CLIENT_VERSION_VALUE,
        "dfid" to (device.dfid ?: "-"),
        "mid" to device.mid,
        "uuid" to device.uuid,
        "appid" to LITE_CLOUD_APP_ID_VALUE,
        "clientver" to LITE_CLOUD_CLIENT_VERSION_VALUE,
        "clienttime" to now.toString(),
    )
}

private fun liteSignedApiBase(device: InstallDeviceIdentity, now: Long): LinkedHashMap<String, String> {
    if (now < 0L) rejectLiteCloudWrite("Lite Cloud-W clienttime must be non-negative.")
    return linkedMapOf(
        "dfid" to (device.dfid ?: "-"),
        "appid" to LITE_CLOUD_APP_ID_VALUE,
        "mid" to device.mid,
        "uuid" to device.uuid,
        "clientver" to LITE_CLOUD_CLIENT_VERSION_VALUE,
        "clienttime" to now.toString(),
    )
}

private fun LinkedHashMap<String, String>.liteSigned(): LinkedHashMap<String, String> = apply {
    if ("signature" in this) rejectLiteCloudWrite("Lite Cloud-W signature must be auth-owned.")
    put("signature", KugouSigningProfile.LITE_ANDROID.sign(this))
}

private fun requireClosedLiteRequest(
    request: AuthenticatedRequest,
    purpose: AuthenticatedRequestPurpose,
    endpoint: String,
    method: String,
) {
    if (request.purpose != purpose || request.endpoint != endpoint || request.method != method) {
        rejectLiteCloudWrite("Lite Cloud-W logical request is outside its closed operation.")
    }
}

private fun requireLiteNoBody(request: AuthenticatedRequest, operation: String) {
    if (request.body != null || request.binaryBody != null) rejectLiteCloudWrite("$operation does not accept a body.")
}

private fun requireLiteExactKeys(
    query: Map<String, String>,
    required: Set<String>,
    optional: Set<String> = emptySet(),
    operation: String,
) {
    if (!query.keys.containsAll(required) || query.keys.any { it !in required && it !in optional }) {
        rejectLiteCloudWrite("$operation contains missing or unexpected semantic keys.")
    }
}

private fun liteRequireMd5(value: String, name: String): String {
    val normalized = value.lowercase()
    if (!LITE_MD5.matches(normalized)) rejectLiteCloudWrite("Lite Cloud-W $name must be MD5 hex.")
    return normalized
}

private fun liteRequireExtension(value: String): String {
    val normalized = value.removePrefix(".")
    if (!LITE_EXTENSION.matches(normalized)) rejectLiteCloudWrite("Lite Cloud-W extension is invalid.")
    return normalized
}

private fun liteRequirePositiveDecimal(value: String, name: String): String {
    if (!LITE_POSITIVE.matches(value) || value.toLongOrNull() == null) {
        rejectLiteCloudWrite("Lite Cloud-W $name must be a positive decimal.")
    }
    return value
}

private fun liteRequireCapability(value: String): String = value.also { liteRequireBounded(it, "authorization") }

private fun liteRequireProviderCapability(value: String, name: String): String {
    val normalized = value.trim()
    if (normalized.isEmpty() || normalized.length > LITE_MAX_VALUE || normalized.any(Char::isISOControl)) {
        rejectLiteCloudWrite("Lite Cloud-W Provider $name capability is invalid.")
    }
    return normalized
}

private fun liteRequireBounded(value: String, name: String) {
    if (value.isBlank() || value.length > LITE_MAX_VALUE || value.any(Char::isISOControl)) {
        rejectLiteCloudWrite("Lite Cloud-W $name is invalid.")
    }
}

private fun liteRequireExternalHost(value: String): String {
    val normalized = value.trim()
    if (normalized.isEmpty() || normalized.length > 512 || normalized.any { it.isWhitespace() || it.isISOControl() }) {
        rejectLiteCloudWrite("Lite Cloud-W external_host capability is invalid.")
    }
    val authority = when {
        normalized.startsWith("https://", ignoreCase = true) -> normalized.substring(8)
        normalized.startsWith("http://", ignoreCase = true) -> normalized.substring(7)
        normalized.contains("://") -> rejectLiteCloudWrite("Lite Cloud-W external_host capability scheme is unsupported.")
        else -> normalized
    }.removeSuffix("/")
    if (authority.isEmpty() || authority.any { it == '/' || it == '\\' || it == '?' || it == '#' || it == '@' }) {
        rejectLiteCloudWrite("Lite Cloud-W external_host capability contains unsafe URL structure.")
    }
    return authority
}

private fun liteValidateAddFilesBody(body: String): JsonObject {
    val root = liteStrictObject(body, "add_files")
    if (root.keySet() != setOf("data", "list_ver")) rejectLiteCloudWrite("Lite Cloud-W add_files top-level keys are invalid.")
    root.liteNonnegativeLong("list_ver")
    val data = root["data"]?.takeIf(JsonElement::isJsonArray)?.asJsonArray
        ?: rejectLiteCloudWrite("Lite Cloud-W add_files data must be an array.")
    if (data.size() != 1) rejectLiteCloudWrite("Lite Cloud-W add_files requires exactly one asset.")
    val row = data[0].takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: rejectLiteCloudWrite("Lite Cloud-W add_files row must be an object.")
    val required = setOf(
        "name", "ext", "author_name", "hash", "hash_std", "audio_id",
        "bitrate", "album_audio_id", "size", "timelen",
    )
    if (!row.keySet().containsAll(required) || row.keySet().any { it !in required && it != "receipt" }) {
        rejectLiteCloudWrite("Lite Cloud-W add_files row keys are invalid.")
    }
    row.liteString("name", true)
    row.liteString("ext", true)
    row.liteString("author_name", false)
    liteRequireMd5(row.liteString("hash", true), "hash")
    val hashStd = row.liteString("hash_std", false)
    if (hashStd.isNotEmpty()) liteRequireMd5(hashStd, "hash_std")
    row.liteNonnegativeLong("audio_id")
    row.liteNonnegativeLong("bitrate")
    row.liteNonnegativeLong("album_audio_id")
    if (row.liteNonnegativeLong("size") <= 0L) rejectLiteCloudWrite("Lite Cloud-W add_files size must be positive.")
    row.liteNonnegativeLong("timelen")
    if (row.has("receipt")) row.liteString("receipt", true)
    return root.deepCopy()
}

private fun litePrepareDeleteBody(body: String): String {
    val root = liteStrictObject(body, "del_files")
    if (root.keySet() != setOf("data")) rejectLiteCloudWrite("Lite Cloud-W del_files top-level keys are invalid.")
    val data = root["data"]?.takeIf(JsonElement::isJsonArray)?.asJsonArray
        ?: rejectLiteCloudWrite("Lite Cloud-W del_files data must be an array.")
    if (data.size() != 1) rejectLiteCloudWrite("Lite Cloud-W del_files requires exactly one membership.")
    val row = data[0].takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: rejectLiteCloudWrite("Lite Cloud-W del_files row must be an object.")
    if (row.keySet() != setOf("kv_id", "album_audio_id")) rejectLiteCloudWrite("Lite Cloud-W del_files row keys are invalid.")
    val kvIdRaw = row.liteString("kv_id", true)
    val kvId = kvIdRaw.takeIf(LITE_POSITIVE::matches)?.toLongOrNull()?.takeIf { it > 0L }
        ?: rejectLiteCloudWrite("Lite Cloud-W kv_id must be a positive provider integer.")
    row.liteNonnegativeLong("album_audio_id")
    row.addProperty("kv_id", kvId)
    return LITE_CLOUD_WRITE_GSON.toJson(root)
}

private fun liteStrictObject(body: String, operation: String): JsonObject {
    val reader = JsonReader(StringReader(body)).apply { strictness = Strictness.STRICT }
    val parsed = try {
        JsonParser.parseReader(reader).also {
            if (reader.peek() != JsonToken.END_DOCUMENT) rejectLiteCloudWrite("Lite Cloud-W $operation has trailing JSON.")
        }
    } catch (error: UnacceptedAuthProviderWireException) {
        throw error
    } catch (_: Exception) {
        rejectLiteCloudWrite("Lite Cloud-W $operation JSON is invalid.")
    }
    return parsed.takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: rejectLiteCloudWrite("Lite Cloud-W $operation must be an object.")
}

private fun JsonObject.liteString(name: String, nonblank: Boolean): String {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isString } ?: rejectLiteCloudWrite("Lite Cloud-W $name must be a string.")
    val value = primitive.asString
    if ((nonblank && value.isBlank()) || value.length > LITE_MAX_VALUE || value.any(Char::isISOControl)) {
        rejectLiteCloudWrite("Lite Cloud-W $name is invalid.")
    }
    return value
}

private fun JsonObject.liteNonnegativeLong(name: String): Long {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?.takeIf { it.isNumber } ?: rejectLiteCloudWrite("Lite Cloud-W $name must be an integer.")
    val raw = primitive.asString
    if (!LITE_NONNEGATIVE.matches(raw)) rejectLiteCloudWrite("Lite Cloud-W $name must be non-negative.")
    return raw.toLongOrNull() ?: rejectLiteCloudWrite("Lite Cloud-W $name is outside range.")
}

private fun liteParseUploadAuthorization(body: String): String? {
    val root = liteProviderObject(body) ?: return null
    if (!root.liteProviderSucceeded()) return null
    val authorization = root["data"]?.takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?.liteProviderString("authorization")?.takeIf(String::isNotBlank) ?: return null
    return LITE_CLOUD_WRITE_GSON.toJson(mapOf("authorization" to authorization))
}

private fun liteParseInitiateCapability(body: String): String? {
    val root = liteProviderObject(body) ?: return null
    if (!root.liteProviderSucceeded()) return null
    val data = root["data"]?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null
    val rawUploadId = data.liteProviderPrimitiveText("upload_id")
    val rawHost = data.liteProviderString("external_host")
    val providerFilename = data.liteProviderString("x-bss-filename")?.trim().orEmpty()
    val uploadIdZeroOrBlank = rawUploadId.orEmpty().trim().let { it.isEmpty() || it == "0" }
    val secondUpload = uploadIdZeroOrBlank && providerFilename.isNotEmpty()
    if (secondUpload) {
        RuntimeClosureDiagnostics.cloudWriteInitiateParser(
            backend = KugouBackend.LITE,
            uploadIdAccepted = true,
            externalHostPresent = rawHost != null,
            externalHostAccepted = true,
        )
        val result = linkedMapOf<String, Any>(
            "multipart_required" to false,
            "x-bss-filename" to providerFilename,
        )
        data.liteProviderString("x-bss-hash")?.takeIf(String::isNotBlank)?.let { result["x-bss-hash"] = it }
        data.liteProviderString("receipt")?.takeIf(String::isNotBlank)?.let { result["receipt"] = it }
        return LITE_CLOUD_WRITE_GSON.toJson(result)
    }
    val uploadId = data.liteProviderCapability("upload_id")
    val host = rawHost?.let { runCatching { liteRequireExternalHost(it) }.getOrNull() }
    RuntimeClosureDiagnostics.cloudWriteInitiateParser(
        backend = KugouBackend.LITE,
        uploadIdAccepted = uploadId != null,
        externalHostPresent = rawHost != null,
        externalHostAccepted = host != null,
    )
    if (uploadId == null || host == null) return null
    val result = linkedMapOf<String, Any>(
        "multipart_required" to true,
        "upload_id" to uploadId,
        "external_host" to host,
    )
    providerFilename.takeIf(String::isNotEmpty)?.let { result["x-bss-filename"] = it }
    data.liteProviderString("x-bss-hash")?.takeIf(String::isNotBlank)?.let { result["x-bss-hash"] = it }
    data.liteProviderString("receipt")?.takeIf(String::isNotBlank)?.let { result["receipt"] = it }
    return LITE_CLOUD_WRITE_GSON.toJson(result)
}

private fun liteParsePartAck(body: String): String? {
    val root = liteProviderObject(body) ?: return null
    if (!root.liteProviderSucceeded()) return null
    val data = root["data"]?.takeIf(JsonElement::isJsonObject)?.asJsonObject
    val result = linkedMapOf<String, Any>("provider_part_accepted" to true)
    data?.liteProviderPositiveLong("partnumber")?.let { result["partnumber"] = it }
    data?.liteProviderNonnegativeLong("total_length")?.let { result["total_length"] = it }
    return LITE_CLOUD_WRITE_GSON.toJson(result)
}

private fun liteParseCompleteAck(body: String): String? {
    val root = liteProviderObject(body) ?: return null
    if (!root.liteProviderSucceeded()) return null
    val result = linkedMapOf<String, Any>("provider_complete_accepted" to true)
    root["data"]?.takeIf(JsonElement::isJsonObject)?.asJsonObject?.let { data ->
        data.liteProviderString("x-bss-filename")?.takeIf(String::isNotBlank)?.let { result["x-bss-filename"] = it }
        data.liteProviderString("receipt")?.takeIf(String::isNotBlank)?.let { result["receipt"] = it }
    }
    return LITE_CLOUD_WRITE_GSON.toJson(result)
}

private fun liteProviderCommitAck(body: String): String? {
    val root = liteProviderObject(body) ?: return null
    return if (root.liteProviderSucceeded()) LITE_PROVIDER_COMMIT_ACK else null
}

private fun liteProviderAddFilesCommitAck(body: String): String? {
    val root = liteProviderObject(body) ?: return null
    if (!root.liteProviderSucceeded()) return null
    val result = linkedMapOf<String, Any>("provider_commit_accepted" to true)
    val data = root["data"]?.takeIf(JsonElement::isJsonObject)?.asJsonObject
    data?.liteProviderNonnegativeLong("list_ver")?.let { result["provider_list_ver"] = it }
    data?.liteProviderNonnegativeLong("list_count")?.let { result["provider_list_count"] = it }
    val providerKvId = data
        ?.get("list")
        ?.takeIf(JsonElement::isJsonArray)
        ?.asJsonArray
        ?.takeIf { it.size() == 1 }
        ?.get(0)
        ?.takeIf(JsonElement::isJsonObject)
        ?.asJsonObject
        ?.liteProviderCapability("kv_id")
    providerKvId?.let { result["provider_kv_id"] = it }
    return LITE_CLOUD_WRITE_GSON.toJson(result)
}

private fun liteProviderObject(body: String): JsonObject? = runCatching {
    val reader = JsonReader(StringReader(body)).apply { strictness = Strictness.STRICT }
    val parsed = JsonParser.parseReader(reader)
    if (reader.peek() == JsonToken.END_DOCUMENT && parsed.isJsonObject) parsed.asJsonObject else null
}.getOrNull()

private fun JsonObject.liteProviderSucceeded(): Boolean {
    val status = liteProviderNonnegativeLong("status") ?: return false
    if (status != 1L) return false
    val error = get("error_code") ?: get("errcode")
    if (error != null && !error.isJsonNull) {
        val primitive = error.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return false
        if (primitive.liteProviderNonnegativeLongOrNull() != 0L) return false
    }
    return true
}

private fun JsonObject.liteProviderString(name: String): String? =
    get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.takeIf { it.isString }?.asString

private fun JsonObject.liteProviderPrimitiveText(name: String): String? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    if (!primitive.isNumber && !primitive.isString) return null
    return primitive.asString
}

private fun JsonObject.liteProviderCapability(name: String): String? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    if (!primitive.isNumber && !primitive.isString) return null
    val raw = primitive.asString.trim()
    return raw.takeIf { it.isNotEmpty() && it.length <= LITE_MAX_VALUE && it.none(Char::isISOControl) }
}

private fun JsonObject.liteProviderPositiveLong(name: String): Long? =
    liteProviderNonnegativeLong(name)?.takeIf { it > 0L }

private fun JsonObject.liteProviderNonnegativeLong(name: String): Long? =
    get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.liteProviderNonnegativeLongOrNull()

private fun com.google.gson.JsonPrimitive.liteProviderNonnegativeLongOrNull(): Long? {
    if (!isNumber && !isString) return null
    val raw = asString
    if (!LITE_NONNEGATIVE.matches(raw)) return null
    return raw.toLongOrNull()
}

private fun String.withLiteQuery(query: Map<String, String>): HttpUrl = toHttpUrl().newBuilder().apply {
    query.forEach { (name, value) -> addQueryParameter(name, value) }
}.build()

private fun liteDynamicUploadUrl(host: String, path: String, query: Map<String, String>): HttpUrl =
    "https://$host".toHttpUrl().newBuilder().encodedPath(path).apply {
        query.forEach { (name, value) -> addQueryParameter(name, value) }
    }.build()

private fun liteMutationRequest(url: HttpUrl): Request.Builder = Request.Builder()
    .url(url)
    .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)

private fun liteBssVerifyCode(): String = MessageDigest.getInstance("MD5")
    .digest("$LITE_CLOUD_APP_ID_VALUE$LITE_CLOUD_BUCKET$LITE_BSS_VERIFY_SALT".toByteArray(StandardCharsets.UTF_8))
    .toByteString()
    .hex()

private fun liteRequireSeed(seed: String) {
    if (seed.length != LITE_CLOUD_SEED_LENGTH || seed.any { it !in 'a'..'z' }) {
        rejectLiteCloudWrite("Lite Cloud-W AES seed must be six lowercase letters.")
    }
}

private fun KugouAuthHttpResponse.liteSuccessfulHttp(): Boolean = statusCode in 200..299

private fun rejectLiteCloudWrite(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private const val LITE_CLOUD_APP_ID_VALUE = "3116"
private const val LITE_CLOUD_CLIENT_VERSION_VALUE = "11590"
private const val LITE_CLOUD_BUCKET = "musicclound"
private const val LITE_BSS_VERIFY_SALT = "8ae10344e9738dcb"
private const val LITE_CLOUD_ADD_FILES_V3_URL = "https://gateway.kugou.com/mcloudservice/v3/add_files"
private const val LITE_UPLOAD_PART_PATH = "/v4/multipart/musicclound/upload_part"
private const val LITE_UPLOAD_COMPLETE_PATH = "/v4/multipart/musicclound/complete"
private const val LITE_CLOUD_INITIATE_TAIL_BYTES = 64 * 1024
private const val LITE_CLOUD_SEED_LENGTH = 6
private const val LITE_CLOUD_RSA_BYTES = 128
private const val LITE_MAX_VALUE = 8_192
private const val LITE_PROVIDER_COMMIT_ACK = "{\"provider_commit_accepted\":true}"
private val LITE_JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private val LITE_OCTET_STREAM = "application/octet-stream".toMediaType()
private val LITE_MD5 = Regex("[0-9a-f]{32}")
private val LITE_EXTENSION = Regex("[A-Za-z0-9]{1,16}")
private val LITE_POSITIVE = Regex("[1-9][0-9]*")
private val LITE_NONNEGATIVE = Regex("0|[1-9][0-9]*")
private val LITE_CLOUD_WRITE_GSON: Gson = GsonBuilder().disableHtmlEscaping().create()
