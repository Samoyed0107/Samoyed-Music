package com.wenking.samoyedmusic.diagnostics

import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality
import java.net.URI
import java.util.LinkedHashMap

/** Closed-vocabulary, Debug-only trace. Never pass raw provider or Media3 input as a field. */
internal object LiteAudioPlaybackDiagnostics {
    private val CHARGED_TRANSPORT = setOf(
        "HTTP_2XX", "HTTP_401", "HTTP_403", "HTTP_429", "HTTP_5XX",
        "NETWORK", "TIMEOUT", "OTHER_HTTP",
    )
    private val CHARGED_PARSE = setOf(
        "JSON_INVALID", "ROOT_INVALID", "PROTECTED_DUPLICATE_FIELD", "STATUS_INVALID",
        "URL_FIELD_INVALID", "BACKUP_URL_FIELD_INVALID", "URL_CARDINALITY_INVALID",
        "HASH_INVALID", "STANDARD_HASH_INVALID", "FAIL_PROCESS_INVALID", "HASH_OFFSET_INVALID",
        "OTHER_PARSE_INVALID",
    )
    private val CHARGED_HASH_STATE = setOf("MATCH", "MISSING", "CONFLICT")
    private val CHARGED_CONTAINER_STATE = setOf("MATCH", "COMPATIBLE", "MISSING", "CONFLICT")
    private val CHARGED_URI_STATE = setOf("URI_NONE", "URI_PRESENT_SAFE", "URI_PRESENT_REJECTED")
    private val CHARGED_URI_REJECT = setOf("NONE", "SCHEME", "HOST", "PORT", "PATH", "EXTENSION", "FORMAT")
    private val CHARGED_DECISION = setOf("CANDIDATE_CONTINUE", "TERMINAL_FAILURE")
    private val CHARGED_REJECT_REASON = setOf(
        "STALE_SESSION",
        "TRANSPORT_401", "TRANSPORT_403", "TRANSPORT_429", "TRANSPORT_5XX",
        "TRANSPORT_NETWORK", "TRANSPORT_TIMEOUT", "TRANSPORT_OTHER_HTTP",
        "PARSE_JSON_INVALID", "PARSE_ROOT_INVALID", "PARSE_PROTECTED_DUPLICATE_FIELD",
        "PARSE_STATUS_INVALID", "PARSE_URL_FIELD_INVALID", "PARSE_BACKUP_URL_FIELD_INVALID",
        "PARSE_URL_CARDINALITY_INVALID", "PARSE_HASH_INVALID", "PARSE_STANDARD_HASH_INVALID",
        "PARSE_FAIL_PROCESS_INVALID", "PARSE_HASH_OFFSET_INVALID", "PARSE_OTHER_PARSE_INVALID",
        "CONTENT_AUTH_REQUIRED", "RETURNED_HASH_CONFLICT", "RETURNED_HASH_MISSING",
        "STANDARD_HASH_CONFLICT", "CONTAINER_CONFLICT", "CONTAINER_MISSING",
        "URI_REJECTED", "QUALITY_DENIAL_35002", "NEED_PROCESS_STATUS_2_NO_SOURCE",
        "QUALITY_DENIAL_STATUS_3", "SOURCE_URL_EMPTY", "PROVIDER_CODE_20018",
        "PROVIDER_CODE_OTHER", "PROVIDER_STATUS_OTHER", "RENDITION_EVIDENCE_MISMATCH",
    )
    private val SAFE_DETAILS = setOf(
        "NONE", "SONGS", "ALBUM", "PLAYLIST", "OTHER", "LITE", "STANDARD", "UNKNOWN",
        "AVAILABLE", "RESTORING", "LOGGED_OUT", "REAUTH_REQUIRED", "TRANSIENT_FAILURE",
        "NAMESPACE_MISMATCH", "NOT_CURRENT", "CURRENT",
        "HTTP_ERROR", "LOCAL_POLICY_REJECT", "PROVIDER_HTTP_ERROR", "NETWORK", "TIMEOUT", "RATE_LIMITED", "ACCESS_DENIED",
        "PARSE_ERROR", "PROVIDER_ERROR", "STALE_RESPONSE",
        "SUCCESS", "FAILURE", "FREE_LISTEN_AUTH",
        "ROOT_STRUCTURE", "TOP_STATUS", "DATA_STRUCTURE", "DATA_CARDINALITY",
        "RELATE_GOODS_STRUCTURE", "QUALITY_LEVEL", "RESOURCE_FIELDS", "OTHER_STRUCTURE",
        "TOP_ROW_UNKNOWN_QUALITY", "TOP_ROW_UNSUPPORTED_LEVEL", "TOP_ROW_QUALITY_LEVEL_CONFLICT",
        "TOP_ROW_INVALID_QUALITY_TYPE", "TOP_ROW_INVALID_LEVEL_TYPE",
        "CHILD_ROW_UNKNOWN_QUALITY", "CHILD_ROW_UNSUPPORTED_LEVEL", "CHILD_ROW_QUALITY_LEVEL_CONFLICT",
        "CHILD_ROW_INVALID_QUALITY_TYPE", "CHILD_ROW_INVALID_LEVEL_TYPE",
        "HASH_MISMATCH", "STD_HASH_MISMATCH", "EXT_MISMATCH", "HASH_OFFSET",
        "SOURCE_PARSE_ERROR", "SOURCE_STATUS_3", "SOURCE_STATUS_OTHER",
        "SOURCE_BUSINESS_ERROR", "SOURCE_FAIL_PROCESS",
        "PURCHASED_CANDIDATE",
        "URI_EMPTY", "URI_FORMAT", "URI_SCHEME", "URI_PORT", "URI_HOST", "URI_PATH",
        "URI_EXTENSION", "SESSION_STALE", "FREE_TERMINAL",
        "FAIL_WRONG_BACKEND", "FAIL_INVALID_IDENTITY", "FAIL_RESTORING", "FAIL_LOGGED_OUT",
        "FAIL_REAUTH_REQUIRED", "FAIL_DEVICE_VALIDATION", "FAIL_NETWORK", "FAIL_TIMEOUT",
        "FAIL_RATE_LIMITED", "FAIL_ACCESS_DENIED", "FAIL_TRANSIENT_AUTH", "FAIL_STALE_SESSION",
        "FAIL_INSUFFICIENT_ENTITLEMENT", "FAIL_MISSING_AUTHORIZATION", "FAIL_UNSUPPORTED_PAGE",
        "FAIL_IDENTITY_HYDRATION", "FAIL_SOURCE_UNAVAILABLE", "FAIL_MEDIA_URI_REJECTED",
        "FAIL_INVALID_PROVIDER_RESPONSE", "FAIL_PROVIDER",
        "CANONICAL_IDENTITY_SUCCESS", "CANONICAL_IDENTITY_CONFLICT", "RENDITION_LOCAL_MISMATCH", "RENDITION_LOCAL_MALFORMED",
        "HTTP_200", "HTTP_AUTH_DENIED", "HTTP_OTHER_2XX", "HTTP_OTHER",
        "JSON_ROOT_VALID", "JSON_ROOT_INVALID",
        "STATUS_0", "STATUS_1", "STATUS_2", "STATUS_OTHER", "STATUS_MISSING", "STATUS_INVALID_TYPE",
        "ERROR_NONE", "ERROR_ZERO", "ERROR_NONZERO", "ERROR_CONFLICTING", "ERROR_INVALID_TYPE",
        "URL_MISSING", "URL_ARRAY", "URL_INVALID_TYPE",
        "URL_ZERO", "URL_ONE_TO_FOUR", "URL_MANY", "URL_CARDINALITY_NOT_ARRAY",
        "FAIL_PROCESS_MISSING", "FAIL_PROCESS_ARRAY", "FAIL_PROCESS_INVALID_TYPE",
        "FAIL_PROCESS_NONE", "FAIL_PROCESS_PKG_BUY", "FAIL_PROCESS_OTHER", "FAIL_PROCESS_INVALID_MEMBERS",
        "PRIV_STATUS_ONE", "PRIV_STATUS_ZERO", "PRIV_STATUS_OTHER", "PRIV_STATUS_MISSING", "PRIV_STATUS_INVALID_TYPE",
        "HASH_PRESENT", "HASH_MISSING", "HASH_INVALID_TYPE",
        "HASH_MATCH", "HASH_MISMATCH", "HASH_NOT_COMPARABLE",
        "STD_HASH_PRESENT", "STD_HASH_MISSING", "STD_HASH_INVALID_TYPE",
        "STD_HASH_MATCH", "STD_HASH_MISMATCH", "STD_HASH_NOT_COMPARABLE",
        "EXT_MP3", "EXT_OGG", "EXT_OTHER", "EXT_MISSING", "EXT_INVALID_TYPE",
        "BITRATE_128", "BITRATE_OTHER", "BITRATE_MISSING", "BITRATE_INVALID_TYPE",
        "FAVORITE_PRESENT", "FAVORITE_TOP_PRESENT", "FAVORITE_LEVEL2_PRESENT",
        "FAVORITE_SELECTED_EQ_TOP", "FAVORITE_SELECTED_EQ_LEVEL2", "FAVORITE_TOP_EQ_LEVEL2",
        "SEARCH_PRESENT", "SEARCH_EQ_FAVORITE_TOP", "SEARCH_EQ_FAVORITE_LEVEL2",
        "REQUEST_EQ_FAVORITE_TOP", "REQUEST_EQ_FAVORITE_LEVEL2", "REQUEST_EQ_SEARCH",
        "RETURNED_HASH_EQ_REQUEST", "RETURNED_STD_HASH_EQ_REQUEST", "RETURNED_HASH_EQ_STD_HASH",
        "RETURNED_HASH_EQ_FAVORITE_TOP", "RETURNED_HASH_EQ_FAVORITE_LEVEL2", "RETURNED_HASH_EQ_SEARCH",
        "RETURNED_STD_HASH_EQ_FAVORITE_TOP", "RETURNED_STD_HASH_EQ_FAVORITE_LEVEL2",
        "RETURNED_STD_HASH_EQ_SEARCH",
        "RIGHTS_FREE", "RIGHTS_VIP", "RIGHTS_VERIFICATION", "RIGHTS_UNAUTHORIZED", "RIGHTS_SOURCE_MISSING", "RIGHTS_UNKNOWN",
        "FINAL_PLAYABLE", "FINAL_PAYWALL", "FINAL_VERIFICATION_REQUIRED", "FINAL_UNAUTHORIZED",
        "FINAL_HTTP_INVALID", "FINAL_EXPECTED_HASH_INVALID", "FINAL_UTF8_INVALID", "FINAL_JSON_INVALID",
        "FINAL_STATUS_INVALID", "FINAL_STATUS_UNAVAILABLE", "FINAL_BUSINESS_ERROR",
        "FINAL_URL_SHAPE_INVALID", "FINAL_URL_CARDINALITY_INVALID", "FINAL_URL_ITEM_INVALID",
        "FINAL_FAIL_PROCESS_INVALID", "FINAL_SOURCE_MISSING", "FINAL_URI_REJECTED",
        "FINAL_RESOURCE_FIELDS_INVALID", "FINAL_RESOURCE_REDIRECT", "FINAL_AUTH_THROUGH_INVALID", "FINAL_UNEXPECTED_FAIL_PROCESS",
        "MEDIA_SOURCE_RELEASE", "QUEUE_OCCURRENCE_RETIRED", "GENERATION_REPLACED",
        "SESSION_STALE", "LEASE_EXPIRED", "SOURCE_REPLACED", "EXPLICIT_INVALIDATION", "UNKNOWN",
        "NETWORK_DNS", "NETWORK_CONNECT", "NETWORK_TIMEOUT", "NETWORK_SSL", "NETWORK_RESET", "NETWORK_OTHER",
        "PREMATURE_EOF", "SOURCE_CLOSED", "IO_OTHER",
    )

    /** Low frequency release evidence. Closed labels and numeric fields contain no user/source data. */
    fun recovery(event: String, trigger: String, category: String, generation: Long, attempt: Long, used: Int,
        intendedPlay: Boolean, positionMs: Long) {
        if (event !in setOf("RECOVERY_WAITING", "RECOVERY_ATTEMPT", "RECOVERY_SUCCESS",
                "RECOVERY_EXHAUSTED", "RECOVERY_CANCELLED")) return
        if (trigger !in setOf("TERMINAL", "TIMER", "NETWORK", "ERROR_RECHECK", "EXPIRED_REOPEN", "PROGRESS", "INTENT", "AUTHORITY")) return
        if (category !in setOf("Network", "Timeout", "ExpiredUrl", "HttpAccessRejected", "StaleGuard", "HeaderEof", "Permanent", "None")) return
        runCatching {
            android.util.Log.i("SamoyedRecovery", "$event trigger=$trigger category=$category generation=$generation " +
                "attempt=$attempt used=$used/2 intent=$intendedPlay position_ms=$positionMs")
        }
    }

    enum class Stage {
        QUEUE_ACCEPTED, QUEUE_REJECTED, IDENTITY_VALID, IDENTITY_INVALID,
        CREDENTIAL_AVAILABLE, CREDENTIAL_MISSING, REQUEST_BUILT, REQUEST_REJECTED,
        TRANSPORT_RESPONSE, TRANSPORT_TIMEOUT, TRANSPORT_NETWORK, RESPONSE_INVALID,
        PROVIDER_ACCEPTED, PROVIDER_VIP, PROVIDER_VERIFICATION, PROVIDER_RIGHTS,
        PROVIDER_MISSING, PROVIDER_UNAVAILABLE, URI_ADMITTED, URI_REJECTED,
        LEASE_VALID, LEASE_EXPIRED, SOURCE_ACCEPTED, SOURCE_REJECTED,
        MEDIA_PREPARING, MEDIA_READY, MEDIA_BUFFERING, MEDIA_ENDED, MEDIA_ERROR,
        PLAYBACK_PROGRESS,
        VIP_RESOLVER_ENTERED, VIP_AUTH_AVAILABILITY, VIP_NAMESPACE_CURRENTNESS,
        VIP_ENTITLEMENT_RESULT, VIP_PRIVILEGE_RESULT, VIP_PRIVILEGE_PARSE_REASON, VIP_RENDITION_SELECTION,
        VIP_IDENTITY_HYDRATION, VIP_CONTENT_GRANT_CLASS, VIP_CHARGED_REQUEST,
        VIP_CHARGED_RESPONSE, VIP_URI_ADMISSION, VIP_SOURCE_RESULT,
        SHORT_PATH_ENTERED, SHORT_PATH_NOT_ENTERED, SONG_AUTH_RESULT, AUTH_URL_RESULT, AUTHORIZATION_ADMISSION,
        SOURCE_IDENTITY_ADMISSION, SOURCE_READY, SOURCE_FAILURE,
        FREE_HTTP_STATUS_CLASS, FREE_JSON_ROOT_VALIDITY, FREE_STATUS_CLASS, FREE_ERROR_CODE_CLASS,
        FREE_URL_FIELD_SHAPE, FREE_URL_CARDINALITY, FREE_FAIL_PROCESS_SHAPE, FREE_FAIL_PROCESS_CATEGORY,
        FREE_PRIV_STATUS_CLASS, FREE_HASH_PRESENCE, FREE_HASH_MATCH_CLASS,
        FREE_STD_HASH_PRESENCE, FREE_STD_HASH_MATCH_CLASS, FREE_EXT_CLASS, FREE_BITRATE_CLASS,
        FREE_HASH_IDENTITY_RELATION,
        FREE_RESOURCE_RIGHTS_CATEGORY, FREE_FINAL_ADMISSION_REASON,
        VIP_RESOLVER_EXCEPTION,
        GUARD_CREATED, GUARD_ACTIVATE_START, GUARD_ACTIVATE_SUCCESS, GUARD_ACTIVATE_REJECTED,
        GUARD_OPEN_CHECK_CURRENT, GUARD_OPEN_CHECK_STALE,
        GUARD_READ_CHECK_CURRENT, GUARD_READ_CHECK_STALE, GUARD_RETIRED,
        GUARD_STALE_BEFORE_OPEN,
        SOURCE_OPEN_START,
        DATASPEC_URI_MISMATCH, DATASPEC_METHOD_REJECTED, DATASPEC_BODY_REJECTED,
        DATASPEC_HEADER_REJECTED, DATASPEC_RANGE_INVALID,
        NETWORK_DNS, NETWORK_CONNECT, NETWORK_TIMEOUT, NETWORK_SSL, NETWORK_RESET, NETWORK_OTHER,
        PRE_RESPONSE_HEADER_EOF, AUTO_FRESH_SOURCE_RETRY, AUTO_FRESH_SOURCE_RETRY_EXHAUSTED,
        HTTP_200, HTTP_206, HTTP_3XX, HTTP_401, HTTP_403, HTTP_404, HTTP_429, HTTP_5XX, HTTP_OTHER,
        BODY_MISSING, CONTENT_RANGE_INVALID, RANGE_IGNORED, PREMATURE_EOF,
        SOURCE_OPEN_SUCCESS, FIRST_BYTE_SUCCESS, FIRST_BYTE_FAILURE,
    }

    private data class EphemeralSourceObservation(
        val attemptId: Long,
        val uri: String,
    )

    private val sourceRelationLock = Any()
    private val sourceByOccurrence = object : LinkedHashMap<String, EphemeralSourceObservation>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, EphemeralSourceObservation>?,
        ): Boolean = size > 64
    }

    /**
     * Debug-only, process-local equality relation. Raw URIs never leave this in-memory map and the
     * map is intentionally bounded. Repeated materialization within one attempt is ignored.
     */
    fun emitSourceRelation(
        attempt: PlaybackDiagnosticAttempt?,
        occurrenceKey: String,
        sourceUri: String,
    ) {
        if (!BuildConfig.DEBUG || attempt == null) return
        val previous = synchronized(sourceRelationLock) {
            val current = sourceByOccurrence[occurrenceKey]
            if (current?.attemptId == attempt.attemptId) return
            sourceByOccurrence[occurrenceKey] = EphemeralSourceObservation(attempt.attemptId, sourceUri)
            current
        }
        val relation = when {
            previous == null -> "NONE"
            previous.uri == sourceUri -> "TRUE"
            else -> "FALSE"
        }
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "SOURCE_RELATION",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "scope" to "OCCURRENCE",
                    "same_as_previous_for_song" to relation,
                ),
            ),
        )
    }

    /** Emits only a closed structural view of the URI; never the host, path, query, or URI itself. */
    fun emitSourceUriStructure(attempt: PlaybackDiagnosticAttempt?, sourceUri: String) {
        if (!BuildConfig.DEBUG || attempt == null) return
        val parsed = runCatching { URI(sourceUri) }.getOrNull()
        val scheme = when (parsed?.scheme?.lowercase()) {
            "http" -> "HTTP"
            "https" -> "HTTPS"
            else -> "OTHER"
        }
        val host = parsed?.host?.lowercase()
        val hostCategory = if (host == "kugou.com" || host?.endsWith(".kugou.com") == true) {
            "TRUSTED_KUGOU_CDN"
        } else {
            "OTHER"
        }
        val portCategory = when {
            parsed == null || parsed.port == -1 -> "DEFAULT"
            scheme == "HTTP" && parsed.port == 80 -> "EXPLICIT_ALLOWED"
            scheme == "HTTPS" && parsed.port == 443 -> "EXPLICIT_ALLOWED"
            else -> "OTHER"
        }
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "SOURCE_URI_STRUCTURE",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "scheme" to scheme,
                    "host_category" to hostCategory,
                    "port_category" to portCategory,
                ),
            ),
        )
    }

    internal fun clearEphemeralSourceRelationsForTesting() {
        synchronized(sourceRelationLock) { sourceByOccurrence.clear() }
    }

    fun emitQualityNegotiation(attempt: PlaybackDiagnosticAttempt?, preferred: AudioQuality, effective: AudioQuality) {
        if (!BuildConfig.DEBUG || attempt == null) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "QUALITY_NEGOTIATION", attempt,
                listOf(
                    "preferred" to preferred.name,
                    "backend" to "LITE",
                    "effective" to effective.name,
                    "reason" to "BACKEND_CAPABILITY",
                ),
            ),
        )
    }
    fun emitRenditionDecision(
        attempt: PlaybackDiagnosticAttempt?,
        requested: AudioQuality,
        candidate: AudioQuality?,
        effective: AudioQuality?,
        result: String,
    ) {
        if (!BuildConfig.DEBUG || attempt == null) return
        if (result !in setOf(
                "CANDIDATE_ATTEMPT",
                "CANDIDATE_REJECTED",
                "RENDITION_LOCAL_MISMATCH",
                "RENDITION_LOCAL_MALFORMED",
                "SOURCE_UNAVAILABLE",
                "HIGH_TIER_EXHAUSTED",
                "STANDARD_FALLBACK_ENTERED",
                "SUCCESS",
            )
        ) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "LITE_QUALITY_RENDITION",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "requested" to requested.name,
                    "candidate" to (candidate?.name ?: "NONE"),
                    "effective" to (effective?.name ?: "NONE"),
                    "result" to result,
                ),
            ),
        )
    }

    fun emitChargedTransport(
        attempt: PlaybackDiagnosticAttempt?,
        candidate: AudioQuality,
        category: String,
        httpStatus: Int?,
    ) {
        if (!BuildConfig.DEBUG || attempt == null || category !in CHARGED_TRANSPORT) return
        val safeStatus = httpStatus?.takeIf { it in 100..599 }
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "VIP_CHARGED_RESPONSE",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "candidate" to chargedQuality(candidate),
                    "category" to category,
                    "http_status" to (safeStatus?.toString() ?: "NONE"),
                ),
            ),
        )
    }

    fun emitChargedParseReject(
        attempt: PlaybackDiagnosticAttempt?,
        candidate: AudioQuality,
        reason: String,
    ) {
        if (!BuildConfig.DEBUG || attempt == null || reason !in CHARGED_PARSE) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "VIP_CHARGED_PARSE_REJECT",
                attempt,
                listOf("backend" to "LITE", "candidate" to chargedQuality(candidate), "reason" to reason),
            ),
        )
    }

    fun emitChargedBusiness(
        attempt: PlaybackDiagnosticAttempt?,
        candidate: AudioQuality,
        status: Int,
        errcode: Int?,
        errorCode: Int?,
    ) {
        if (!BuildConfig.DEBUG || attempt == null) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "VIP_CHARGED_BUSINESS",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "candidate" to chargedQuality(candidate),
                    "status" to status.toString(),
                    "errcode" to (errcode?.toString() ?: "NONE"),
                    "error_code" to (errorCode?.toString() ?: "NONE"),
                ),
            ),
        )
    }

    fun emitChargedContentAuth(
        attempt: PlaybackDiagnosticAttempt?,
        candidate: AudioQuality,
        failProcessPresent: Boolean,
        hashOffsetPresent: Boolean,
    ) {
        if (!BuildConfig.DEBUG || attempt == null) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "VIP_CHARGED_CONTENT_AUTH",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "candidate" to chargedQuality(candidate),
                    "fail_process" to if (failProcessPresent) "FAIL_PROCESS_PRESENT" else "FAIL_PROCESS_EMPTY",
                    "hash_offset" to if (hashOffsetPresent) "HASH_OFFSET_PRESENT" else "HASH_OFFSET_ABSENT",
                ),
            ),
        )
    }

    fun emitChargedIdentity(
        attempt: PlaybackDiagnosticAttempt?,
        candidate: AudioQuality,
        returnedHash: String,
        standardHash: String,
        container: String,
    ) {
        if (!BuildConfig.DEBUG || attempt == null) return
        if (returnedHash !in CHARGED_HASH_STATE || standardHash !in CHARGED_HASH_STATE ||
            container !in CHARGED_CONTAINER_STATE
        ) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "VIP_CHARGED_IDENTITY",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "candidate" to chargedQuality(candidate),
                    "returned_hash" to "RETURNED_HASH_$returnedHash",
                    "standard_hash" to "STANDARD_HASH_$standardHash",
                    "container" to "CONTAINER_$container",
                ),
            ),
        )
    }

    fun emitChargedUri(
        attempt: PlaybackDiagnosticAttempt?,
        candidate: AudioQuality,
        state: String,
        rejection: String = "NONE",
    ) {
        if (!BuildConfig.DEBUG || attempt == null || state !in CHARGED_URI_STATE || rejection !in CHARGED_URI_REJECT) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "VIP_CHARGED_URI",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "candidate" to chargedQuality(candidate),
                    "state" to state,
                    "rejection" to rejection,
                ),
            ),
        )
    }

    fun emitChargedReject(
        attempt: PlaybackDiagnosticAttempt?,
        candidate: AudioQuality,
        reason: String,
        decision: String,
        providerCode: Int? = null,
    ) {
        if (!BuildConfig.DEBUG || attempt == null || reason !in CHARGED_REJECT_REASON || decision !in CHARGED_DECISION) return
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord(
                "VIP_CHARGED_REJECT",
                attempt,
                listOf(
                    "backend" to "LITE",
                    "candidate" to chargedQuality(candidate),
                    "reason" to reason,
                    "decision" to decision,
                    "provider_code" to (providerCode?.toString() ?: "NONE"),
                ),
            ),
        )
    }

    private fun chargedQuality(quality: AudioQuality): String = when (quality) {
        AudioQuality.Standard -> "STANDARD"
        AudioQuality.HighQuality -> "HQ"
        AudioQuality.SuperQuality -> "SQ"
        AudioQuality.HiRes -> "HIRES"
        AudioQuality.Unknown -> "UNKNOWN"
    }

    fun emit(attempt: PlaybackDiagnosticAttempt?, stage: Stage, detail: String = "NONE", httpStatus: Int? = null) {
        if (!BuildConfig.DEBUG || attempt == null) return
        // Detail must be a hard-coded category selected from this fixed vocabulary.
        if (detail !in SAFE_DETAILS) return
        val safeStatus = httpStatus?.takeIf { it in 100..599 }
        PlaybackVipRankDiagnostics.emit(
            PlaybackDiagnosticRecord("LITE_AUDIO_STAGE", attempt,
                listOf("backend" to "LITE", "stage" to stage.name, "category" to detail, "http_status" to (safeStatus?.toString() ?: "NONE"))),
        )
    }
}
