package com.wenking.samoyedmusic.diagnostics

import android.util.Log
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory

internal enum class RuntimeIdentityType { MIX_SONG_ID, ALBUM_AUDIO_ID, NONE }
internal enum class RuntimeParserOutcome { SUCCESS, PROVIDER_FAILURE, INVALID_RESPONSE, TRANSPORT_FAILURE, NOT_RUN }
internal enum class RuntimeFinalState { READY, EMPTY, ERROR, REJECTED, CANCELLED }

/** Debug-only, closed-vocabulary diagnostics. No identifiers, URLs, credentials, or bodies. */
internal object RuntimeClosureDiagnostics {
    private const val TAG = "RuntimeClosureR1"
    @Volatile private var observer: ((String) -> Unit)? = null

    fun setObserverForTesting(value: ((String) -> Unit)?) { observer = value }

    fun rankSynthetic599(attempt: PlaybackDiagnosticAttempt?, category: AuthFailureDiagnosticCategory) {
        if (attempt?.sourceKind != PlaybackDiagnosticSourceKind.RANK) return
        emit("RANK_SYNTHETIC_599", "category=${category.name}")
    }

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
