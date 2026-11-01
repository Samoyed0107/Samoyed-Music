package com.wenking.samoyedmusic.diagnostics

import android.util.Log
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory

internal enum class RuntimeIdentityType { MIX_SONG_ID, ALBUM_AUDIO_ID, NONE }
internal enum class RuntimeParserOutcome { SUCCESS, PROVIDER_FAILURE, INVALID_RESPONSE, TRANSPORT_FAILURE, NOT_RUN }
internal enum class RuntimeFinalState { READY, EMPTY, ERROR, REJECTED, CANCELLED }
internal enum class RuntimeCloudDeletePreflightState {
    AUTHORITY_MISMATCH,
    PRE_READ_FAILURE,
    SNAPSHOT_INVALID,
    TARGET_ABSENT,
    TARGET_DUPLICATE,
    READY_TO_MUTATE,
}

/** Debug-only, closed-vocabulary diagnostics. No identifiers, URLs, credentials, or bodies. */
internal object RuntimeClosureDiagnostics {
    private const val TAG = "RuntimeClosureR1"
    @Volatile private var observer: ((String) -> Unit)? = null

    fun setObserverForTesting(value: ((String) -> Unit)?) { observer = value }

    fun rankSynthetic599(attempt: PlaybackDiagnosticAttempt?, category: AuthFailureDiagnosticCategory) {
        if (attempt?.sourceKind != PlaybackDiagnosticSourceKind.RANK) return
        emit("RANK_SYNTHETIC_599", "category=${category.name}")
    }

    fun rankSynthetic599ForPadRank(attempt: RankPadDiagnosticAttempt?, category: AuthFailureDiagnosticCategory) {
        if (attempt == null) return
        emit("RANK_SYNTHETIC_599", "attempt_id=${attempt.attemptId} category=${category.name}")
    }

    /** Closed-vocabulary diagnostics; never records response bodies or IDs. */
    fun commentsWireShape(stage: String, backend: KugouBackend, httpStatus: Int?, body: String) {
        if (!BuildConfig.DEBUG && observer == null) return
        val trimmed = body.trim()
        val parsed = runCatching { JsonParser.parseString(trimmed) }.getOrNull()
        val root = parsed?.takeIf { it.isJsonObject }?.asJsonObject
        val data = root?.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
        val rootType = when {
            trimmed.isEmpty() -> "EMPTY"
            root != null -> "OBJECT"
            parsed == null -> "UNPARSEABLE"
            parsed.isJsonArray -> "ARRAY"
            else -> "OTHER_JSON"
        }
        emit("COMMENTS_WIRE_SHAPE",
            "stage=${safeToken(stage)} backend=${backend.name} http_status=${safeStatus(httpStatus)} " +
            "root_type=$rootType root_status=${root?.has("status") == true} " +
            "root_code=${root?.has("err_code") == true || root?.has("error_code") == true} " +
            "data_object=${data != null} resource_root=${root?.has("childrenid") == true || root?.has("special_child_id") == true} " +
            "resource_data=${data?.has("childrenid") == true || data?.has("special_child_id") == true} " +
            "list_root=${root?.get("list")?.isJsonArray == true} list_data=${data?.get("list")?.isJsonArray == true}")
    }

    /** Cloud-write runtime diagnostics: structural facts only, never values/IDs/URLs/bodies. */
    fun cloudWriteRequest(
        stage: String,
        backend: KugouBackend,
        method: String,
        binaryBytes: Int?,
        fileSizeBytes: Long?,
        extension: String?,
        sessionNamespaceMatchesGeneration: Boolean,
    ) = emit(
        "CLOUD_WRITE_REQUEST",
        "stage=${safeToken(stage)} backend=${backend.name} method=${safeToken(method)} " +
            "endpoint_class=PROVIDER_POLICY_OWNED query_keys=POLICY_CLOSED " +
            "binary_present=${binaryBytes != null} binary_bytes=${binaryBytes ?: 0} " +
            "file_size=${fileSizeBytes ?: -1L} extension=${extension?.let(::safeToken) ?: "NONE"} " +
            "session_namespace_match=$sessionNamespaceMatchesGeneration",
    )

    fun cloudWriteResult(
        stage: String,
        backend: KugouBackend,
        httpStatus: Int?,
        transportCategory: AuthFailureDiagnosticCategory?,
        transformedBodyPresent: Boolean,
        exceptionType: String? = null,
    ) = emit(
        "CLOUD_WRITE_RESULT",
        "stage=${safeToken(stage)} backend=${backend.name} http_status=${safeStatus(httpStatus)} " +
            "transport_category=${transportCategory?.name ?: "NONE"} " +
            "transformed_body=$transformedBodyPresent exception_type=${exceptionType?.let(::safeToken) ?: "NONE"}",
    )

    fun cloudDeletePreflight(
        backend: KugouBackend,
        state: RuntimeCloudDeletePreflightState,
        itemCount: Int? = null,
        targetMatches: Int? = null,
    ) = emit(
        "CLOUD_DELETE_PREFLIGHT",
        "backend=${backend.name} state=${state.name} items=${itemCount ?: -1} target_matches=${targetMatches ?: -1}",
    )

    fun cloudWriteInitiateWireShape(backend: KugouBackend, httpStatus: Int?, body: String) {
        if (!BuildConfig.DEBUG && observer == null) return
        val trimmed = body.trim()
        val parsed = runCatching { JsonParser.parseString(trimmed) }.getOrNull()
        val root = parsed?.takeIf { it.isJsonObject }?.asJsonObject
        val data = root?.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
        val status = root?.get("status")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
            ?.takeIf { it.isNumber }?.asInt
        val errorCode = (root?.get("error_code") ?: root?.get("errcode"))
            ?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
            ?.takeIf { it.isNumber }?.asInt
        val uploadIdPrimitive = data?.get("upload_id")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
        val uploadIdType = when {
            uploadIdPrimitive == null -> "MISSING"
            uploadIdPrimitive.isNumber -> "NUMBER"
            uploadIdPrimitive.isString -> "STRING"
            uploadIdPrimitive.isBoolean -> "BOOLEAN"
            else -> "OTHER"
        }
        val host = data?.get("external_host")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
            ?.takeIf { it.isString }?.asString
        val hostShape = when {
            host == null -> "MISSING"
            host.startsWith("https://", ignoreCase = true) -> "ABS_HTTPS"
            host.contains("://") -> "OTHER_SCHEME"
            host.any { it == '/' || it == '?' || it == '#' || it == '@' } -> "NON_AUTHORITY"
            else -> "AUTHORITY"
        }
        val rootType = when {
            trimmed.isEmpty() -> "EMPTY"
            root != null -> "OBJECT"
            parsed == null -> "UNPARSEABLE"
            parsed.isJsonArray -> "ARRAY"
            else -> "OTHER_JSON"
        }
        emit(
            "CLOUD_WRITE_INITIATE_WIRE",
            "backend=${backend.name} http_status=${safeStatus(httpStatus)} root_type=$rootType " +
                "business_status=${status ?: "NONE"} error_code=${errorCode ?: "NONE"} data_object=${data != null} " +
                "upload_id_present=${data?.has("upload_id") == true} upload_id_type=$uploadIdType external_host_shape=$hostShape " +
                "provider_filename_present=${data?.has("x-bss-filename") == true} receipt_present=${data?.has("receipt") == true}",
        )
    }

    fun cloudWriteDeleteWire(
        backend: KugouBackend,
        httpStatus: Int?,
        rawBodyBytes: Int?,
        decryptSucceeded: Boolean,
        plaintext: String?,
    ) {
        if (!BuildConfig.DEBUG && observer == null) return
        val trimmed = plaintext?.trim().orEmpty()
        val parsed = plaintext?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }
        val root = parsed?.takeIf { it.isJsonObject }?.asJsonObject
        val statusPrimitive = root?.get("status")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
        val errorPrimitive = (root?.get("error_code") ?: root?.get("errcode"))
            ?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
        fun primitiveType(value: com.google.gson.JsonPrimitive?): String = when {
            value == null -> "MISSING"
            value.isNumber -> "NUMBER"
            value.isString -> "STRING"
            value.isBoolean -> "BOOLEAN"
            else -> "OTHER"
        }
        val rootType = when {
            plaintext == null -> "NOT_DECRYPTED"
            trimmed.isEmpty() -> "EMPTY"
            root != null -> "OBJECT"
            parsed == null -> "UNPARSEABLE"
            parsed.isJsonArray -> "ARRAY"
            else -> "OTHER_JSON"
        }
        val rawSize = rawBodyBytes ?: 0
        emit(
            "CLOUD_WRITE_DELETE_WIRE",
            "backend=${backend.name} http_status=${safeStatus(httpStatus)} " +
                "raw_bytes_present=${rawBodyBytes != null} raw_bytes=$rawSize " +
                "block_aligned=${rawBodyBytes != null && rawBodyBytes > 0 && rawBodyBytes % 16 == 0} " +
                "decrypt_success=$decryptSucceeded root_type=$rootType " +
                "status_type=${primitiveType(statusPrimitive)} business_status=${statusPrimitive?.asString?.toLongOrNull() ?: "NONE"} " +
                "error_code_type=${primitiveType(errorPrimitive)} error_code=${errorPrimitive?.asString?.toLongOrNull() ?: "NONE"}",
        )
    }

    fun cloudWriteInitiateParser(
        backend: KugouBackend,
        uploadIdAccepted: Boolean,
        externalHostPresent: Boolean,
        externalHostAccepted: Boolean,
    ) = emit(
        "CLOUD_WRITE_INITIATE_PARSER",
        "backend=${backend.name} upload_id_accepted=$uploadIdAccepted " +
            "external_host_present=$externalHostPresent external_host_accepted=$externalHostAccepted",
    )

    fun cloudUploadReconcileSnapshot(
        backend: KugouBackend,
        itemCount: Int,
        hashMatches: Int,
        sizeMatches: Int,
        filenameMatches: Int,
        hashSizeMatches: Int,
        filenameSizeMatches: Int,
        listVersionPresent: Boolean,
    ) = emit(
        "CLOUD_UPLOAD_RECONCILE_SNAPSHOT",
        "backend=${backend.name} items=$itemCount hash_matches=$hashMatches size_matches=$sizeMatches " +
            "filename_matches=$filenameMatches hash_size_matches=$hashSizeMatches " +
            "filename_size_matches=$filenameSizeMatches list_ver_present=$listVersionPresent",
    )

    fun comments(
        stage: String,
        backend: KugouBackend,
        targetValid: Boolean,
        identityType: RuntimeIdentityType,
        discovery: Boolean,
        ranked: Boolean,
        httpStatus: Int?,
        businessStatus: Int?,
        parserOutcome: RuntimeParserOutcome,
        finalState: RuntimeFinalState,
    ) = emit(
        "COMMENTS",
        "stage=${safeToken(stage)} backend=${backend.name} target_valid=$targetValid " +
            "identity_type=${identityType.name} discovery=$discovery ranked=$ranked " +
            "http_status=${safeStatus(httpStatus)} business_status=${businessStatus ?: "NONE"} " +
            "parser_outcome=${parserOutcome.name} final_state=${finalState.name}",
    )

    private fun emit(event: String, fields: String) {
        val line = "event=$event $fields"
        runCatching { observer?.invoke(line) }
        if (BuildConfig.DEBUG) runCatching { Log.d(TAG, line) }
    }

    private fun safeStatus(value: Int?): String = value?.takeIf { it in 100..599 }?.toString() ?: "NONE"
    private fun safeToken(value: String): String = value.uppercase().replace(Regex("[^A-Z0-9_]{1,40}"), "_").take(40)
}
