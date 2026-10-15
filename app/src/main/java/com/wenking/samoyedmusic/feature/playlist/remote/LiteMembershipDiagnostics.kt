package com.wenking.samoyedmusic.feature.playlist.remote

import android.util.Log
import com.wenking.samoyedmusic.BuildConfig
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** No provider identifiers or free-form messages are admitted into this channel. */
internal class LiteMembershipDiagnosticSink(
    private val enabled: Boolean = BuildConfig.DEBUG,
    private val output: (String) -> Unit = { line -> runCatching { Log.d("SAMOYED_MEMBERSHIP_DIAG", line) }; Unit },
) {
    fun emit(attempt: Long, page: Int, stage: Stage, begin: Int? = null, size: Int? = null,
             total: Int? = null, raw: Int? = null, mapped: Int? = null, code: Int? = null,
             httpStatus: Int? = null, providerStatus: Int? = null) {
        if (!enabled) return
        fun number(value: Int?): String = value?.takeIf { it in 0..1_000_000 }?.toString() ?: "NA"
        runCatching {
            output("attempt=$attempt page=$page stage=${stage.name} beginIndex=${number(begin)} " +
                "pageSize=${number(size)} returnedTotal=${number(total)} rawRowCount=${number(raw)} " +
                "mappedRowCount=${number(mapped)} skippedRowCount=${number(if (raw != null && mapped != null && raw >= mapped) raw - mapped else null)} providerCode=${number(code)} " +
                "httpStatus=${number(httpStatus)} providerStatus=${number(providerStatus)}")
        }
    }

    enum class Stage {
        SELECTED_START, REQUEST_CONSTRUCTION, TRANSPORT_FAILURE, TRANSPORT_NETWORK,
        TRANSPORT_TIMEOUT, TRANSPORT_OTHER, HTTP_STATUS, PAGE_PARSED, PROVIDER_ENVELOPE,
        PROVIDER_FAILURE, ENVELOPE_SCHEMA, INVALID_PAGE_FIELDS, ROW_MAPPING_REJECTION,
        IDENTITYLESS_ROWS, RAW_MAPPED_MISMATCH, PARTIAL_ROWS_ACCEPTED, NO_USABLE_IDENTITIES, BEGIN_SIZE_MISMATCH, TOTAL_DRIFT,
        INCOMPLETE_PAGE, DUPLICATE_SONG_ID, INVALID_SONG_ID, SOURCE_ACCEPTED,
        VERIFIED_EMPTY, SOURCE_UNAVAILABLE, REPOSITORY_VALIDATION,
        SELECTED_ACCEPTED, SELECTED_UNAVAILABLE, ROW_SCHEMA_EXCEPTION,
        SOURCE_EXCEPTION, SELECTED_EXCEPTION
    }
}

internal class LiteMembershipAttempt(
    val id: Long = ids.incrementAndGet(),
    val sink: LiteMembershipDiagnosticSink = productionSink,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<LiteMembershipAttempt> {
        private val ids = AtomicLong()
        val productionSink = LiteMembershipDiagnosticSink()
    }

    fun emit(page: Int, stage: LiteMembershipDiagnosticSink.Stage,
             begin: Int? = null, size: Int? = null, total: Int? = null,
             raw: Int? = null, mapped: Int? = null, code: Int? = null,
             httpStatus: Int? = null, providerStatus: Int? = null) =
        sink.emit(id, page, stage, begin, size, total, raw, mapped, code, httpStatus, providerStatus)
}
