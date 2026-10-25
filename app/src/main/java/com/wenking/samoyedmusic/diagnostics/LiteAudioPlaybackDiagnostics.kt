package com.wenking.samoyedmusic.diagnostics

import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality

/** Closed-vocabulary, Debug-only trace. Never pass raw provider or Media3 input as a field. */
internal object LiteAudioPlaybackDiagnostics {
    private val SAFE_DETAILS = setOf(
        "NONE", "SONGS", "ALBUM", "PLAYLIST", "OTHER", "LITE", "STANDARD", "UNKNOWN",
        "AVAILABLE", "RESTORING", "LOGGED_OUT", "REAUTH_REQUIRED", "TRANSIENT_FAILURE",
        "NAMESPACE_MISMATCH", "NOT_CURRENT", "CURRENT",
        "HTTP_ERROR", "NETWORK", "TIMEOUT", "RATE_LIMITED", "ACCESS_DENIED",
        "PARSE_ERROR", "PROVIDER_ERROR", "STALE_RESPONSE",
        "SUCCESS", "FAILURE",
        "ROOT_STRUCTURE", "TOP_STATUS", "DATA_STRUCTURE", "DATA_CARDINALITY",
        "RELATE_GOODS_STRUCTURE", "QUALITY_LEVEL", "RESOURCE_FIELDS", "OTHER_STRUCTURE",
        "TOP_ROW_UNKNOWN_QUALITY", "TOP_ROW_UNSUPPORTED_LEVEL", "TOP_ROW_QUALITY_LEVEL_CONFLICT",
        "TOP_ROW_INVALID_QUALITY_TYPE", "TOP_ROW_INVALID_LEVEL_TYPE",
        "CHILD_ROW_UNKNOWN_QUALITY", "CHILD_ROW_UNSUPPORTED_LEVEL", "CHILD_ROW_QUALITY_LEVEL_CONFLICT",
        "CHILD_ROW_INVALID_QUALITY_TYPE", "CHILD_ROW_INVALID_LEVEL_TYPE",
        "HASH_MISMATCH", "STD_HASH_MISMATCH", "EXT_MISMATCH", "HASH_OFFSET",
        "SOURCE_PARSE_ERROR", "SOURCE_STATUS_3", "SOURCE_STATUS_OTHER",
        "SOURCE_BUSINESS_ERROR", "SOURCE_FAIL_PROCESS",
        "URI_EMPTY", "URI_FORMAT", "URI_SCHEME", "URI_PORT", "URI_HOST", "URI_PATH",
        "URI_EXTENSION", "SESSION_STALE", "FREE_TERMINAL",
        "FAIL_WRONG_BACKEND", "FAIL_INVALID_IDENTITY", "FAIL_RESTORING", "FAIL_LOGGED_OUT",
        "FAIL_REAUTH_REQUIRED", "FAIL_DEVICE_VALIDATION", "FAIL_NETWORK", "FAIL_TIMEOUT",
        "FAIL_RATE_LIMITED", "FAIL_ACCESS_DENIED", "FAIL_TRANSIENT_AUTH", "FAIL_STALE_SESSION",
        "FAIL_INSUFFICIENT_ENTITLEMENT", "FAIL_MISSING_AUTHORIZATION", "FAIL_UNSUPPORTED_PAGE",
        "FAIL_IDENTITY_HYDRATION", "FAIL_SOURCE_UNAVAILABLE", "FAIL_MEDIA_URI_REJECTED",
        "FAIL_INVALID_PROVIDER_RESPONSE", "FAIL_PROVIDER",
    )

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
        VIP_RESOLVER_EXCEPTION,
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
