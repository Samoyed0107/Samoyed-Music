package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.toByteString

internal val CLOUD_WRITE_UPLOAD_AUTH_PURPOSE = AuthenticatedRequestPurpose("cloud-write-upload-auth")
internal val CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE = AuthenticatedRequestPurpose("cloud-write-upload-initiate")
internal val CLOUD_WRITE_UPLOAD_PART_PURPOSE = AuthenticatedRequestPurpose("cloud-write-upload-part")
internal val CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE = AuthenticatedRequestPurpose("cloud-write-upload-complete")
internal val CLOUD_WRITE_ADD_FILES_PURPOSE = AuthenticatedRequestPurpose("cloud-write-add-files")
internal val CLOUD_WRITE_DELETE_PURPOSE = AuthenticatedRequestPurpose("cloud-write-delete")

internal const val CLOUD_WRITE_UPLOAD_AUTH_URL = "https://gateway.kugou.com/bsstrackercdngz/v1/upload/auth"
internal const val CLOUD_WRITE_UPLOAD_INITIATE_URL = "https://bssulbig.service.kugou.com/v4/multipart/musicclound/initiate"
internal const val CLOUD_WRITE_UPLOAD_PART_LOGICAL_ENDPOINT = "kugou-cloud-write:upload-part"
internal const val CLOUD_WRITE_UPLOAD_COMPLETE_LOGICAL_ENDPOINT = "kugou-cloud-write:upload-complete"
internal const val CLOUD_WRITE_ADD_FILES_URL = "https://mcloudservice.kugou.com/v1/add_files"
internal const val CLOUD_WRITE_DELETE_URL = "https://mcloudservice.kugou.com/v1/del_files"

/** CLIENT IMPLEMENTATION DETAIL: bounded V1 in-memory part size, not a provider protocol limit. */
internal const val CLOUD_WRITE_CLIENT_PART_SIZE_BYTES = 1024 * 1024

/** Marker consumed by [OkHttpKugouAuthTransport] to disable automatic replay/redirect behavior. */
internal object KugouNoAutomaticReplay

internal class KugouCloudWriteUploadAuthPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedRequest(request, CLOUD_WRITE_UPLOAD_AUTH_PURPOSE, CLOUD_WRITE_UPLOAD_AUTH_URL, "GET")
        requireNoTextOrBinaryBody(request, "Cloud-W upload-auth")
        requireExactQueryKeys(request.query, setOf("filename"), "Cloud-W upload-auth")
        val filename = requireMd5(request.query.getValue("filename"), "Cloud-W upload-auth filename")
        val query = bssBaseQuery(credential, device, clockSeconds()).apply {
            put("bucket", CLOUD_BUCKET)
            put("filename", filename)
            put("method", "POST")
            put("loginType", "1")
            put("buVerifyCode", bssVerifyCode())
            put("extranet", "1")
        }.signed()
        val providerUrl = CLOUD_WRITE_UPLOAD_AUTH_URL.withQuery(query)
        return KugouPreparedAuthenticatedRequest(
            request = Request.Builder().url(providerUrl).get().build(),
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::isSuccessfulHttp)?.body?.let(::parseUploadAuthorization)
            },
        )
    }
}

internal class KugouCloudWriteUploadInitiatePolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedRequest(request, CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE, CLOUD_WRITE_UPLOAD_INITIATE_URL, "POST")
        if (request.body != null) rejectCloudWrite("Cloud-W upload-initiate accepts binary tail only.")
        requireExactQueryKeys(
            request.query,
            required = setOf("filename", "extendname", "filesize", "authorization"),
            optional = setOf("source_hash"),
            operation = "Cloud-W upload-initiate",
        )
        val filename = requireMd5(request.query.getValue("filename"), "Cloud-W upload-initiate filename")
        val extension = requireExtension(request.query.getValue("extendname"))
        val fileSize = requirePositiveDecimal(request.query.getValue("filesize"), "Cloud-W upload-initiate filesize")
        val authorization = requireCapability(request.query.getValue("authorization"))
        val sourceHash = request.query["source_hash"]?.also { requireBoundedValue(it, "source_hash") }
        val tail = request.binaryBody?.takeIf(ByteArray::isNotEmpty)
            ?: rejectCloudWrite("Cloud-W upload-initiate requires the Standard V4 file-tail body.")
        if (tail.size > STANDARD_CLOUD_INITIATE_TAIL_BYTES) {
            rejectCloudWrite("Cloud-W upload-initiate file-tail body exceeds 64 KiB.")
        }
        val query = bssBaseQuery(credential, device, clockSeconds()).apply {
            remove("uuid")
            put("bucket", CLOUD_BUCKET)
            put("filename", filename)
            put("extendname", extension)
            put("filesize", fileSize)
            put("body_empty", "1")
            sourceHash?.let { put("source_hash", it) }
        }.signed()
        val providerUrl = CLOUD_WRITE_UPLOAD_INITIATE_URL.withQuery(query)
        return KugouPreparedAuthenticatedRequest(
            request = mutationRequestBuilder(providerUrl)
                .header("Authorization", authorization)
                .post(tail.toRequestBody())
                .build(),
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::isSuccessfulHttp)?.body?.let { body ->
                    RuntimeClosureDiagnostics.cloudWriteInitiateWireShape(KugouBackend.STANDARD, response.statusCode, body)
                    parseInitiateCapability(body)
                }
            },
        )
    }
}

internal class KugouCloudWriteUploadPartPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedRequest(request, CLOUD_WRITE_UPLOAD_PART_PURPOSE, CLOUD_WRITE_UPLOAD_PART_LOGICAL_ENDPOINT, "POST")
        if (request.body != null) rejectCloudWrite("Cloud-W upload-part accepts only the binary body surface.")
        requireExactQueryKeys(
            request.query,
            setOf("external_host", "authorization", "filename", "partnumber", "upload_id"),
            "Cloud-W upload-part",
        )
        val externalHost = requireProviderHostCapability(request.query.getValue("external_host"))
        val authorization = requireCapability(request.query.getValue("authorization"))
        val filename = requireMd5(request.query.getValue("filename"), "Cloud-W upload-part filename")
        val partNumber = requirePositiveDecimal(request.query.getValue("partnumber"), "Cloud-W upload-part partnumber")
        val uploadId = requireProviderCapabilityToken(request.query.getValue("upload_id"), "upload_id")
        val binaryBody = request.binaryBody?.takeIf(ByteArray::isNotEmpty)
            ?: rejectCloudWrite("Cloud-W upload-part requires a non-empty binary payload.")
        if (binaryBody.size > CLOUD_WRITE_CLIENT_PART_SIZE_BYTES) {
            rejectCloudWrite("Cloud-W upload-part exceeds the bounded client implementation part size.")
        }
        val query = bssBaseQuery(credential, device, clockSeconds()).apply {
            put("bucket", CLOUD_BUCKET)
            put("authorization", authorization)
            put("filename", filename)
            put("partnumber", partNumber)
            put("upload_id", uploadId)
            put("body_empty", "1")
        }.signed()
        val providerUrl = dynamicUploadUrl(externalHost, UPLOAD_PART_PATH, query)
        return KugouPreparedAuthenticatedRequest(
            request = mutationRequestBuilder(providerUrl)
                .header("Host", externalHost)
                .header("Authorization", authorization)
                .post(binaryBody.toRequestBody(OCTET_STREAM_MEDIA_TYPE))
                .build(),
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::isSuccessfulHttp)?.body
                    ?.let { parseSimpleProviderAck(it, "provider_part_accepted") }
            },
        )
    }
}

internal class KugouCloudWriteUploadCompletePolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedRequest(request, CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE, CLOUD_WRITE_UPLOAD_COMPLETE_LOGICAL_ENDPOINT, "POST")
        requireNoTextOrBinaryBody(request, "Cloud-W upload-complete")
        requireExactQueryKeys(
            request.query,
            setOf("external_host", "authorization", "filename", "partnumber", "upload_id"),
            "Cloud-W upload-complete",
        )
        val externalHost = requireProviderHostCapability(request.query.getValue("external_host"))
        val authorization = requireCapability(request.query.getValue("authorization"))
        val filename = requireMd5(request.query.getValue("filename"), "Cloud-W upload-complete filename")
        val partNumber = requirePositiveDecimal(request.query.getValue("partnumber"), "Cloud-W upload-complete partnumber")
        val uploadId = requireProviderCapabilityToken(request.query.getValue("upload_id"), "upload_id")
        val query = bssBaseQuery(credential, device, clockSeconds()).apply {
            put("bucket", CLOUD_BUCKET)
            put("authorization", authorization)
            put("filename", filename)
            put("partnumber", partNumber)
            put("upload_id", uploadId)
            put("md5", filename)
            put("if_id3", "1")
        }.signed()
        val providerUrl = dynamicUploadUrl(externalHost, UPLOAD_COMPLETE_PATH, query)
        return KugouPreparedAuthenticatedRequest(
            request = mutationRequestBuilder(providerUrl)
                .header("Host", externalHost)
                .header("Authorization", authorization)
                .post(EMPTY_REQUEST_BODY)
                .build(),
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::isSuccessfulHttp)?.body?.let(::parseCompleteAck)
            },
        )
    }
}

internal class KugouCloudWriteAddFilesPolicy(
    private val cloudWireFactory: KugouCloudEncryptedWireFactory = KugouCloudEncryptedWireFactory(),
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedRequest(request, CLOUD_WRITE_ADD_FILES_PURPOSE, CLOUD_WRITE_ADD_FILES_URL, "POST")
        if (request.query.isNotEmpty() || request.binaryBody != null) {
            rejectCloudWrite("Cloud-W add_files accepts only its strict logical JSON body.")
        }
        val body = request.body ?: rejectCloudWrite("Cloud-W add_files logical JSON body is required.")
        validateAddFilesBody(body)
        val prepared = cloudWireFactory.prepare(KugouCloudEncryptedOperation.AddFiles, body, credential, device)
        return prepared.copy(
            responseBodyTransformer = { response ->
                response.takeIf(KugouAuthHttpResponse::isSuccessfulHttp)
                    ?.let(prepared.responseBodyTransformer)
                    ?.let(::parseProviderAddFilesCommit)
            },
        )
    }
}

internal class KugouCloudWriteDeletePolicy(
    private val cloudWireFactory: KugouCloudEncryptedWireFactory = KugouCloudEncryptedWireFactory(),
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        requireClosedRequest(request, CLOUD_WRITE_DELETE_PURPOSE, CLOUD_WRITE_DELETE_URL, "POST")
        if (request.query.isNotEmpty() || request.binaryBody != null) {
            rejectCloudWrite("Cloud-W del_files accepts only its strict logical JSON body.")
        }
        val body = request.body ?: rejectCloudWrite("Cloud-W del_files logical JSON body is required.")
        validateDeleteBody(body)
        val prepared = cloudWireFactory.prepare(KugouCloudEncryptedOperation.Delete, body, credential, device)
        return prepared.copy(
            responseBodyTransformer = { response ->
                if (!response.isSuccessfulHttp()) {
                    null
                } else {
                    val plaintext = prepared.responseBodyTransformer(response)
                    RuntimeClosureDiagnostics.cloudWriteDeleteWire(
                        backend = KugouBackend.STANDARD,
                        httpStatus = response.statusCode,
                        rawBodyBytes = response.bodyBytes?.size,
                        decryptSucceeded = plaintext != null,
                        plaintext = plaintext,
                    )
                    plaintext?.let(::parseProviderCommitAccepted)
                }
            },
        )
    }
}

private fun KugouAuthHttpResponse.isSuccessfulHttp(): Boolean = statusCode in 200..299

private fun bssBaseQuery(
    credential: AccountCredentialEnvelope,
    device: InstallDeviceIdentity,
    clientTimeSeconds: Long,
): LinkedHashMap<String, String> {
    if (credential.accountIdentity.provider != AccountProvider.KUGOU) {
        rejectCloudWrite("Cloud-W requires a KuGou credential.")
    }
    if (clientTimeSeconds < 0L) rejectCloudWrite("Cloud-W clienttime must be non-negative Unix seconds.")
    val userId = credential.accountIdentity.nativeUserId.takeIf(String::isNotBlank)
        ?: rejectCloudWrite("Cloud-W userid must be nonblank.")
    if (credential.token.isBlank()) rejectCloudWrite("Cloud-W token must be nonblank.")
    return linkedMapOf(
        "userid" to userId,
        "token" to credential.token,
        "version" to KUGOU_CLIENT_VERSION,
        "dfid" to (device.dfid ?: "-"),
        "mid" to device.mid,
        "uuid" to device.uuid,
        "appid" to KUGOU_APP_ID,
        "clientver" to KUGOU_CLIENT_VERSION,
        "clienttime" to clientTimeSeconds.toString(),
    )
}

private fun LinkedHashMap<String, String>.signed(): LinkedHashMap<String, String> = apply {
    if (containsKey("signature")) rejectCloudWrite("Cloud-W signature must be Auth owned.")
    put("signature", standardAndroidSignature(this))
}

private fun String.withQuery(query: Map<String, String>): HttpUrl = toHttpUrl().newBuilder().apply {
    query.forEach { (name, value) -> addQueryParameter(name, value) }
}.build()

private fun dynamicUploadUrl(
    externalHost: String,
    fixedPath: String,
    query: Map<String, String>,
): HttpUrl = "https://$externalHost".toHttpUrl().newBuilder()
    .encodedPath(fixedPath)
    .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
    .build()

private fun mutationRequestBuilder(url: HttpUrl): Request.Builder = Request.Builder()
    .url(url)
    .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)

private fun requireClosedRequest(
    request: AuthenticatedRequest,
    purpose: AuthenticatedRequestPurpose,
    endpoint: String,
    method: String,
) {
    if (request.purpose != purpose) rejectCloudWrite("Cloud-W purpose mismatch.")
    if (request.endpoint != endpoint) rejectCloudWrite("Cloud-W endpoint is outside the accepted closed operation.")
    if (request.method != method) rejectCloudWrite("Cloud-W method is outside the accepted closed operation.")
}

private fun requireNoTextOrBinaryBody(request: AuthenticatedRequest, operation: String) {
    if (request.body != null || request.binaryBody != null) {
        rejectCloudWrite("$operation does not accept a feature supplied body.")
    }
}

private fun requireExactQueryKeys(query: Map<String, String>, required: Set<String>, operation: String) =
    requireExactQueryKeys(query, required, emptySet(), operation)

private fun requireExactQueryKeys(
    query: Map<String, String>,
    required: Set<String>,
    optional: Set<String>,
    operation: String,
) {
    val keys = query.keys
    if (!keys.containsAll(required) || keys.any { it !in required && it !in optional }) {
        rejectCloudWrite("$operation logical query contains missing or unexpected semantic keys.")
    }
}

private fun requireMd5(value: String, name: String): String {
    val normalized = value.lowercase()
    if (!LOWER_MD5.matches(normalized)) rejectCloudWrite("$name must be a 32-character hexadecimal MD5.")
    return normalized
}

private fun requireExtension(value: String): String {
    val normalized = value.removePrefix(".")
    if (!EXTENSION.matches(normalized)) rejectCloudWrite("Cloud-W extendname is invalid.")
    return normalized
}

private fun requirePositiveDecimal(value: String, name: String): String {
    if (!POSITIVE_DECIMAL.matches(value) || value.toLongOrNull() == null) {
        rejectCloudWrite("$name must be a positive decimal integer.")
    }
    return value
}

private fun requireCapability(value: String): String {
    requireBoundedValue(value, "authorization")
    return value
}

private fun requireBoundedValue(value: String, name: String) {
    if (value.isBlank() || value.length > 4_096 || value.any { it.isISOControl() }) {
        rejectCloudWrite("Cloud-W $name is invalid.")
    }
}

private fun requireProviderCapabilityToken(value: String, name: String): String {
    val normalized = value.trim()
    if (normalized.isEmpty() || normalized.length > 4_096 || normalized.any(Char::isISOControl)) {
        rejectCloudWrite("Cloud-W Provider $name capability is invalid.")
    }
    return normalized
}

private fun requireProviderHostCapability(value: String): String {
    val normalized = value.trim()
    if (normalized.isEmpty() || normalized.length > 512 || normalized.any { it.isWhitespace() || it.isISOControl() }) {
        rejectCloudWrite("Cloud-W external_host capability is invalid.")
    }
    val authority = when {
        normalized.startsWith("https://", ignoreCase = true) -> normalized.substring(8)
        normalized.startsWith("http://", ignoreCase = true) -> normalized.substring(7)
        normalized.contains("://") -> rejectCloudWrite("Cloud-W external_host capability scheme is unsupported.")
        else -> normalized
    }.removeSuffix("/")
    if (authority.isEmpty() || authority.any { it == '/' || it == '\\' || it == '?' || it == '#' || it == '@' }) {
        rejectCloudWrite("Cloud-W external_host capability contains unsafe URL structure.")
    }
    return authority
}

private fun parseUploadAuthorization(body: String): String? {
    val root = parseProviderObject(body) ?: return null
    if (!providerSucceeded(root)) return null
    val authorization = root.objectOrNull("data")?.strictStringOrNull("authorization")?.takeIf(String::isNotBlank)
        ?: return null
    return CLOUD_WRITE_GSON.toJson(linkedMapOf("authorization" to authorization))
}

private fun parseInitiateCapability(body: String): String? {
    val root = parseProviderObject(body) ?: return null
    if (!providerSucceeded(root)) return null
    val data = root.objectOrNull("data") ?: return null
    val rawUploadId = data.providerPrimitiveTextOrNull("upload_id")
    val rawHost = data.strictStringOrNull("external_host")
    val providerFilename = data.strictStringOrNull("x-bss-filename")?.trim().orEmpty()
    val secondUpload = rawUploadId.orEmpty().trim().isEmpty() && rawHost.orEmpty().trim().isEmpty() && providerFilename.isNotEmpty()
    if (secondUpload) {
        RuntimeClosureDiagnostics.cloudWriteInitiateParser(
            backend = KugouBackend.STANDARD,
            uploadIdAccepted = true,
            externalHostPresent = rawHost != null,
            externalHostAccepted = true,
        )
        val result = linkedMapOf<String, Any>(
            "multipart_required" to false,
            "x-bss-filename" to providerFilename,
        )
        data.strictStringOrNull("x-bss-hash")?.takeIf(String::isNotBlank)?.let { result["x-bss-hash"] = it }
        data.strictStringOrNull("receipt")?.takeIf(String::isNotBlank)?.let { result["receipt"] = it }
        return CLOUD_WRITE_GSON.toJson(result)
    }
    val uploadId = data.providerCapabilityTokenOrNull("upload_id")
    val externalHost = rawHost?.let { runCatching { requireProviderHostCapability(it) }.getOrNull() }
    RuntimeClosureDiagnostics.cloudWriteInitiateParser(
        backend = KugouBackend.STANDARD,
        uploadIdAccepted = uploadId != null,
        externalHostPresent = rawHost != null,
        externalHostAccepted = externalHost != null,
    )
    if (uploadId == null || externalHost == null) return null
    val result = linkedMapOf<String, Any>(
        "multipart_required" to true,
        "upload_id" to uploadId,
        "external_host" to externalHost,
    )
    providerFilename.takeIf(String::isNotEmpty)?.let { result["x-bss-filename"] = it }
    data.strictStringOrNull("x-bss-hash")?.takeIf(String::isNotBlank)?.let { result["x-bss-hash"] = it }
    data.strictStringOrNull("receipt")?.takeIf(String::isNotBlank)?.let { result["receipt"] = it }
    return CLOUD_WRITE_GSON.toJson(result)
}

private fun parseSimpleProviderAck(body: String, fieldName: String): String? {
    val root = parseProviderObject(body) ?: return null
    if (!providerSucceeded(root)) return null
    return CLOUD_WRITE_GSON.toJson(linkedMapOf(fieldName to true))
}

private fun parseCompleteAck(body: String): String? {
    val root = parseProviderObject(body) ?: return null
    if (!providerSucceeded(root)) return null
    val result = linkedMapOf<String, Any>("provider_complete_accepted" to true)
    root.objectOrNull("data")?.strictStringOrNull("x-bss-filename")
        ?.takeIf(String::isNotBlank)
        ?.let { result["x-bss-filename"] = it }
    return CLOUD_WRITE_GSON.toJson(result)
}

private fun parseProviderCommitAccepted(body: String): String? {
    val root = parseProviderObject(body) ?: return null
    if (!providerSucceeded(root)) return null
    return PROVIDER_COMMIT_ACCEPTED_JSON
}

private fun parseProviderAddFilesCommit(body: String): String? {
    val root = parseProviderObject(body) ?: return null
    if (!providerSucceeded(root)) return null
    val result = linkedMapOf<String, Any>("provider_commit_accepted" to true)
    val data = root.objectOrNull("data")
    data?.providerNonnegativeLongOrNull("list_ver")?.let { result["provider_list_ver"] = it }
    data?.providerNonnegativeLongOrNull("list_count")?.let { result["provider_list_count"] = it }
    val providerKvId = data
        ?.get("list")
        ?.takeIf(JsonElement::isJsonArray)
        ?.asJsonArray
        ?.takeIf { it.size() == 1 }
        ?.get(0)
        ?.takeIf(JsonElement::isJsonObject)
        ?.asJsonObject
        ?.providerCapabilityTokenOrNull("kv_id")
    providerKvId?.let { result["provider_kv_id"] = it }
    return CLOUD_WRITE_GSON.toJson(result)
}

private fun providerSucceeded(root: JsonObject): Boolean {
    val status = root.providerNonnegativeLongOrNull("status") ?: return false
    if (status != 1L) return false
    val errorCode = root.get("error_code") ?: root.get("errcode")
    if (errorCode != null && !errorCode.isJsonNull) {
        val primitive = errorCode.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return false
        if (primitive.providerNonnegativeLongOrNull() != 0L) return false
    }
    return true
}

private fun validateAddFilesBody(body: String) {
    val root = parseStrictLogicalObject(body, "Cloud-W add_files")
    if (root.keySet() != setOf("data", "list_ver")) rejectCloudWrite("Cloud-W add_files contains unexpected top-level keys.")
    root.requireNonnegativeJsonLong("list_ver", "Cloud-W add_files list_ver")
    val data = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
        ?: rejectCloudWrite("Cloud-W add_files data must be an array.")
    if (data.size() != 1) rejectCloudWrite("Cloud-W add_files V1 requires exactly one selected asset.")
    val row = data[0].takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: rejectCloudWrite("Cloud-W add_files row must be an object.")
    if (!row.keySet().containsAll(ADD_FILES_ROW_KEYS) || row.keySet().any { it !in ADD_FILES_ROW_KEYS && it != "receipt" }) {
        rejectCloudWrite("Cloud-W add_files row contains missing or unexpected keys.")
    }
    row.requireJsonString("name", nonblank = true)
    row.requireJsonString("ext", nonblank = true)
    row.requireJsonString("author_name", nonblank = false)
    row.requireJsonString("hash", nonblank = true)
    row.requireJsonString("hash_std", nonblank = false)
    row.requireNonnegativeJsonLong("audio_id", "Cloud-W add_files audio_id")
    row.requireNonnegativeJsonLong("bitrate", "Cloud-W add_files bitrate")
    row.requireNonnegativeJsonLong("album_audio_id", "Cloud-W add_files album_audio_id")
    if (row.requireNonnegativeJsonLong("size", "Cloud-W add_files size") <= 0L) {
        rejectCloudWrite("Cloud-W add_files size must be positive.")
    }
    row.requireNonnegativeJsonLong("timelen", "Cloud-W add_files timelen")
    if (row.has("receipt")) row.requireJsonString("receipt", nonblank = true)
}

private fun validateDeleteBody(body: String) {
    val root = parseStrictLogicalObject(body, "Cloud-W del_files")
    if (root.keySet() != setOf("data")) rejectCloudWrite("Cloud-W del_files contains unexpected top-level keys.")
    val data = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
        ?: rejectCloudWrite("Cloud-W del_files data must be an array.")
    if (data.size() != 1) rejectCloudWrite("Cloud-W del_files V1 requires exactly one target membership.")
    val row = data[0].takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: rejectCloudWrite("Cloud-W del_files row must be an object.")
    if (row.keySet() != setOf("kv_id", "album_audio_id")) rejectCloudWrite("Cloud-W del_files row contains missing or unexpected keys.")
    val kvId = row.get("kv_id")?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
        ?: rejectCloudWrite("Cloud-W del_files kv_id must be a provider scalar.")
    when {
        kvId.isString -> row.requireJsonString("kv_id", nonblank = true)
        kvId.isNumber -> {
            val raw = kvId.asString
            val numeric = raw.toLongOrNull()?.takeIf { it > 0L }
                ?: rejectCloudWrite("Cloud-W del_files numeric kv_id must be a positive provider integer.")
            if (numeric.toString() != raw) rejectCloudWrite("Cloud-W del_files numeric kv_id must use canonical integer syntax.")
        }
        else -> rejectCloudWrite("Cloud-W del_files kv_id must be a string or positive integer.")
    }
    row.requireNonnegativeJsonLong("album_audio_id", "Cloud-W del_files album_audio_id")
}

private fun parseStrictLogicalObject(body: String, operation: String): JsonObject {
    val reader = JsonReader(StringReader(body)).apply { strictness = Strictness.STRICT }
    val root = try {
        val parsed = JsonParser.parseReader(reader)
        if (reader.peek() != JsonToken.END_DOCUMENT) rejectCloudWrite("$operation body must contain exactly one JSON value.")
        parsed
    } catch (error: UnacceptedAuthProviderWireException) {
        throw error
    } catch (_: Exception) {
        rejectCloudWrite("$operation body is invalid JSON.")
    }
    return root.takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: rejectCloudWrite("$operation body must be a top-level object.")
}

private fun parseProviderObject(body: String): JsonObject? = runCatching {
    val reader = JsonReader(StringReader(body)).apply { strictness = Strictness.STRICT }
    val parsed = JsonParser.parseReader(reader)
    if (reader.peek() != JsonToken.END_DOCUMENT || !parsed.isJsonObject) null else parsed.asJsonObject
}.getOrNull()

private fun JsonObject.objectOrNull(name: String): JsonObject? =
    get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.strictStringOrNull(name: String): String? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    return primitive.takeIf { it.isString }?.asString
}

private fun JsonObject.providerPrimitiveTextOrNull(name: String): String? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    if (!primitive.isNumber && !primitive.isString) return null
    return primitive.asString
}

private fun JsonObject.providerCapabilityTokenOrNull(name: String): String? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    if (!primitive.isNumber && !primitive.isString) return null
    val raw = primitive.asString.trim()
    return raw.takeIf { it.isNotEmpty() && it.length <= 4_096 && it.none(Char::isISOControl) }
}

private fun JsonObject.providerNonnegativeLongOrNull(name: String): Long? =
    get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.providerNonnegativeLongOrNull()

private fun com.google.gson.JsonPrimitive.providerNonnegativeLongOrNull(): Long? {
    if (!isNumber && !isString) return null
    val raw = asString.trim()
    if (!NONNEGATIVE_JSON_INTEGER.matches(raw)) return null
    return raw.toLongOrNull()
}

private fun JsonObject.strictPositiveJsonLongOrNull(name: String): Long? =
    strictJsonLongOrNull(name)?.takeIf { it > 0L }

private fun JsonObject.strictJsonLongOrNull(name: String): Long? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    if (!primitive.isNumber) return null
    val raw = primitive.asString
    if (!NONNEGATIVE_JSON_INTEGER.matches(raw)) return null
    return raw.toLongOrNull()
}

private fun JsonObject.requireJsonString(name: String, nonblank: Boolean): String {
    val value = strictStringOrNull(name) ?: rejectCloudWrite("Cloud-W $name must be a JSON string.")
    if ((nonblank && value.isBlank()) || value.length > MAX_LOGICAL_STRING_LENGTH || value.any(Char::isISOControl)) {
        rejectCloudWrite("Cloud-W $name is invalid.")
    }
    return value
}

private fun JsonObject.requireNonnegativeJsonLong(name: String, description: String): Long =
    strictJsonLongOrNull(name) ?: rejectCloudWrite("$description must be a non-negative JSON integer.")

private fun bssVerifyCode(): String = md5Hex("${KUGOU_APP_ID}${CLOUD_BUCKET}${BSS_VERIFY_SALT}")

private fun md5Hex(value: String): String = MessageDigest.getInstance("MD5")
    .digest(value.toByteArray(StandardCharsets.UTF_8))
    .toByteString()
    .hex()

private fun rejectCloudWrite(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private const val STANDARD_CLOUD_INITIATE_TAIL_BYTES = 64 * 1024
private const val CLOUD_BUCKET = "musicclound"
private const val BSS_VERIFY_SALT = "8ae10344e9738dcb"
private const val UPLOAD_PART_PATH = "/v4/multipart/musicclound/upload_part"
private const val UPLOAD_COMPLETE_PATH = "/v4/multipart/musicclound/complete"
private const val PROVIDER_COMMIT_ACCEPTED_JSON = "{\"provider_commit_accepted\":true}"
private const val MAX_LOGICAL_STRING_LENGTH = 8_192
private val EMPTY_REQUEST_BODY = ByteArray(0).toRequestBody()
private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()
private val LOWER_MD5 = Regex("[0-9a-f]{32}")
private val EXTENSION = Regex("[A-Za-z0-9]{1,16}")
private val POSITIVE_DECIMAL = Regex("[1-9][0-9]*")
private val NONNEGATIVE_JSON_INTEGER = Regex("0|[1-9][0-9]*")
private val ADD_FILES_ROW_KEYS = setOf(
    "name",
    "ext",
    "author_name",
    "hash",
    "hash_std",
    "audio_id",
    "bitrate",
    "album_audio_id",
    "size",
    "timelen",
)
private val CLOUD_WRITE_GSON: Gson = GsonBuilder().disableHtmlEscaping().create()
