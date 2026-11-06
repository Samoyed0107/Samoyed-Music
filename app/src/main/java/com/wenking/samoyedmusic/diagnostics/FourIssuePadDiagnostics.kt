package com.wenking.samoyedmusic.diagnostics

import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Coroutine-local correlation for one Listening Rank request. Never leaves the process. */
internal class RankPadDiagnosticAttempt(
    val attemptId: Long,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RankPadDiagnosticAttempt>
}

internal enum class RankPadParseOutcome {
    SUCCESS,
    STALE,
    NETWORK,
    HTTP_FAILURE,
    INVALID_RESPONSE,
    PROVIDER_FAILURE,
    OTHER_FAILURE,
}

internal enum class DownloadPadParseOutcome {
    SUCCESS,
    NO_CURRENT_CONTEXT,
    RESPONSE_REJECTED,
    INVALID_RESPONSE,
    PROVIDER_FAILURE,
    RELATE_GOODS_UNEXPECTED,
    RENDITION_HASH_INVALID,
    QUALITY_MISMATCH,
}

internal enum class DownloadMismatchSubtype { NO_EXACT_TIER, SAME_TIER_SIGNATURE_CONFLICT }
internal enum class DownloadMismatchSignatureMatch { TRUE, FALSE, NOT_COMPARABLE }
internal enum class DownloadMismatchRelation { SAME, DIFFERENT, MISSING }
internal enum class DownloadTopQualityCategory { STANDARD, HQ, SQ, HIRES, MISSING }
internal enum class DownloadProviderLevelCategory {
    STANDARD_LEVEL_1,
    STANDARD_LEVEL_2,
    HQ_LEVEL_4,
    SQ_LEVEL_5,
    HIRES_LEVEL_6,
    MISSING,
    OTHER,
}

internal data class DownloadQualityMismatchDiagnostic(
    val subtype: DownloadMismatchSubtype,
    val topQualityCategory: DownloadTopQualityCategory,
    val topProviderLevelCategory: DownloadProviderLevelCategory,
    val exactChildCount: Int,
    val sameTierRowCount: Int,
    val distinctProviderLevelCount: Int,
    val sameTierSignatureMatch: DownloadMismatchSignatureMatch,
    val hashRelation: DownloadMismatchRelation,
    val albumAudioIdRelation: DownloadMismatchRelation,
    val contentGrantRelation: DownloadMismatchRelation,
    val rawPrivilegeTupleRelation: DownloadMismatchRelation,
    val sameTierTargetHashMatchCount: Int,
    val topHashVsTarget: DownloadMismatchRelation,
    val targetRowsAlbumAudioIdRelation: DownloadMismatchRelation,
    val targetRowsContentGrantRelation: DownloadMismatchRelation,
    val targetRowsRawPrivilegeTupleRelation: DownloadMismatchRelation,
)

/**
 * Debug-only, closed-field diagnostics for the four-issue Pad capture.
 *
 * Never pass raw IDs, hashes, URLs, provider messages, account identity, tokens, signatures, or
 * response bodies to this sink.
 */
internal object FourIssuePadDiagnostics {
    private const val TAG = "FourIssuePadDiag"
    private val rankSequence = AtomicLong(0L)
    private val downloadSequence = AtomicLong(0L)
    private val playerSequence = AtomicLong(0L)
    private val occurrenceSequence = AtomicLong(0L)
    private val occurrenceTokens = ConcurrentHashMap<String, Long>()
    private val expectingNavRestore = AtomicBoolean(false)
    @Volatile private var testObserver: ((String) -> Unit)? = null

    internal fun setObserverForTesting(observer: ((String) -> Unit)?) {
        testObserver = observer
    }

    private data class QueueSnapshot(
        val playerInstance: Long,
        val queueSize: Int,
        val currentIndex: Int,
        val occurrenceToken: String,
        val playWhenReady: Boolean,
        val positionBucket: String,
        val phase: String,
    )

    @Volatile
    private var lastQueueSnapshot: QueueSnapshot? = null

    fun nextRankAttemptId(): Long = rankSequence.incrementAndGet()

    fun nextDownloadQueryId(): Long = downloadSequence.incrementAndGet()

    fun nextPlayerInstanceId(): Long = playerSequence.incrementAndGet()

    fun rankRequestStart(attemptId: Long, backend: KugouBackend, listType: Int) {
        emit(
            "RANK_REQUEST_START",
            "attempt_id" to attemptId,
            "backend" to backend.name,
            "list_type" to listType,
        )
    }

    fun rankHttpResult(attemptId: Long, backend: KugouBackend, listType: Int, httpStatus: Int?) {
        emit(
            "RANK_HTTP_RESULT",
            "attempt_id" to attemptId,
            "backend" to backend.name,
            "list_type" to listType,
            "http_status" to safeHttpStatus(httpStatus),
        )
    }

    /** Structural-only inspection. It does not participate in provider parsing or acceptance. */
    fun rankProviderEnvelope(attemptId: Long, backend: KugouBackend, listType: Int, body: String) {
        if (!BuildConfig.DEBUG) return
        val parsed = runCatching { JsonParser.parseString(body) }.getOrNull()
        if (parsed == null) {
            emitRankProviderStatus(attemptId, backend, listType, null, null)
            emitRankShape(attemptId, backend, listType, "INVALID_JSON", null)
            return
        }
        if (!parsed.isJsonObject) {
            emitRankProviderStatus(attemptId, backend, listType, null, null)
            emitRankShape(attemptId, backend, listType, "ROOT_NON_OBJECT", null)
            return
        }
        val root = parsed.asJsonObject
        val providerStatus = root.safeInt("status")
        val providerCode = root.safeInt("error_code") ?: root.safeInt("err_code")
        emitRankProviderStatus(attemptId, backend, listType, providerStatus, providerCode)

        val data = root.get("data")
        val rootLists = root.get("lists")
        val shape = when {
            data != null && !data.isJsonObject -> "DATA_NON_OBJECT"
            data?.isJsonObject == true && data.asJsonObject.get("lists")?.isJsonArray == true -> "DATA_LISTS_ARRAY"
            data?.isJsonObject == true && data.asJsonObject.has("lists") -> "DATA_LISTS_NON_ARRAY"
            data?.isJsonObject == true -> "DATA_OBJECT_NO_LISTS"
            rootLists?.isJsonArray == true -> "ROOT_LISTS_ARRAY"
            root.has("lists") -> "ROOT_LISTS_NON_ARRAY"
            else -> "LISTS_ABSENT"
        }
        val rowCount = when {
            data?.isJsonObject == true && data.asJsonObject.get("lists")?.isJsonArray == true ->
                data.asJsonObject.getAsJsonArray("lists").size()
            rootLists?.isJsonArray == true -> rootLists.asJsonArray.size()
            else -> null
        }
        emitRankShape(attemptId, backend, listType, shape, rowCount)
    }

    fun rankParseResult(
        attemptId: Long,
        backend: KugouBackend,
        listType: Int,
        outcome: RankPadParseOutcome,
        parsedRows: Int? = null,
        failure: RemoteDataError? = null,
    ) {
        emit(
            "RANK_PARSE_RESULT",
            "attempt_id" to attemptId,
            "backend" to backend.name,
            "list_type" to listType,
            "outcome" to outcome.name,
            "parsed_rows" to (parsedRows?.coerceAtLeast(0) ?: -1),
            "failure_category" to remoteFailureCategory(failure),
        )
    }

    fun rankStateResult(
        attemptId: Long,
        backend: KugouBackend,
        listType: Int,
        state: String,
        currentness: String,
    ) {
        val safeState = state.takeIf {
            it in setOf("LOADING", "CONTENT", "EMPTY", "ERROR", "IDLE", "STALE_DROPPED", "LOGIN_REQUIRED")
        } ?: "OTHER"
        val safeCurrentness = currentness.takeIf { it in setOf("CURRENT", "STALE", "UNKNOWN") } ?: "UNKNOWN"
        emit(
            "RANK_STATE_RESULT",
            "attempt_id" to attemptId,
            "backend" to backend.name,
            "list_type" to listType,
            "state" to safeState,
            "currentness" to safeCurrentness,
        )
    }

    fun downloadQueryStart(queryId: Long) {
        emit(
            "DOWNLOAD_CAP_QUERY_START",
            "query_id" to queryId,
            "backend" to "LITE",
            "tier_count" to 4,
        )
    }

    fun downloadTierStart(queryId: Long, tierIndex: Int, quality: AudioQuality) {
        emit(
            "DOWNLOAD_CAP_TIER_START",
            "query_id" to queryId,
            "backend" to "LITE",
            "tier_index" to tierIndex,
            "requested_quality" to qualityName(quality),
        )
    }

    fun downloadTierResult(
        queryId: Long,
        tierIndex: Int,
        quality: AudioQuality,
        httpStatus: Int?,
        providerStatus: Int?,
        providerErrorCode: Int?,
        parseOutcome: DownloadPadParseOutcome,
        access: DownloadAccess?,
        failure: RemoteDataError?,
        currentness: String,
    ) {
        emit(
            "DOWNLOAD_CAP_TIER_RESULT",
            "query_id" to queryId,
            "backend" to "LITE",
            "tier_index" to tierIndex,
            "requested_quality" to qualityName(quality),
            "http_status" to safeHttpStatus(httpStatus),
            "provider_status" to safeProviderInt(providerStatus),
            "provider_error_code" to safeProviderInt(providerErrorCode),
            "parse_category" to parseOutcome.name,
            "access" to downloadAccessCategory(access),
            "failure_category" to remoteFailureCategory(failure),
            "currentness" to safeCurrentness(currentness),
        )
    }

    fun downloadQualityMismatch(
        queryId: Long,
        tierIndex: Int,
        quality: AudioQuality,
        diagnostic: DownloadQualityMismatchDiagnostic,
    ) {
        emit(
            "DOWNLOAD_QUALITY_MISMATCH",
            "query_id" to queryId,
            "tier_index" to tierIndex.coerceAtLeast(0),
            "requested_quality" to qualityName(quality),
            "mismatch_subtype" to diagnostic.subtype.name,
            "top_quality_category" to diagnostic.topQualityCategory.name,
            "top_provider_level_category" to diagnostic.topProviderLevelCategory.name,
            "exact_child_count" to diagnostic.exactChildCount.coerceAtLeast(0),
            "same_tier_row_count" to diagnostic.sameTierRowCount.coerceAtLeast(0),
            "distinct_provider_level_count" to diagnostic.distinctProviderLevelCount.coerceAtLeast(0),
            "same_tier_signature_match" to diagnostic.sameTierSignatureMatch.name,
            "hash_relation" to diagnostic.hashRelation.name,
            "album_audio_id_relation" to diagnostic.albumAudioIdRelation.name,
            "content_grant_relation" to diagnostic.contentGrantRelation.name,
            "raw_privilege_tuple_relation" to diagnostic.rawPrivilegeTupleRelation.name,
            "same_tier_target_hash_match_count" to diagnostic.sameTierTargetHashMatchCount.coerceAtLeast(0),
            "top_hash_vs_target" to diagnostic.topHashVsTarget.name,
            "target_rows_album_audio_id_relation" to diagnostic.targetRowsAlbumAudioIdRelation.name,
            "target_rows_content_grant_relation" to diagnostic.targetRowsContentGrantRelation.name,
            "target_rows_raw_privilege_tuple_relation" to diagnostic.targetRowsRawPrivilegeTupleRelation.name,
        )
    }

    fun downloadQueryEnd(
        queryId: Long,
        result: String,
        firstFailingTier: Int?,
        capabilityCount: Int,
        failure: RemoteDataError? = null,
        currentness: String = "CURRENT",
    ) {
        val safeResult = result.takeIf { it in setOf("SUCCESS", "FAILURE") } ?: "FAILURE"
        emit(
            "DOWNLOAD_CAP_QUERY_END",
            "query_id" to queryId,
            "backend" to "LITE",
            "result" to safeResult,
            "first_failing_tier" to (firstFailingTier ?: -1),
            "capability_count" to capabilityCount.coerceAtLeast(0),
            "failure_category" to remoteFailureCategory(failure),
            "currentness" to safeCurrentness(currentness),
        )
    }

    fun downloadPickerState(backend: String, state: String, selectedCount: Int, optionCount: Int) {
        val safeBackend = backend.takeIf { it in setOf("LITE", "STANDARD", "UNKNOWN") } ?: "UNKNOWN"
        val safeState = state.takeIf { it in setOf("IDLE", "LOADING", "CONTENT", "EMPTY", "ERROR") } ?: "ERROR"
        emit(
            "DOWNLOAD_PICKER_STATE",
            "backend" to safeBackend,
            "state" to safeState,
            "selected_count" to selectedCount.coerceAtLeast(0),
            "option_count" to optionCount.coerceAtLeast(0),
        )
    }

    /** Closed-field Standard download latency stages. Never pass IDs, hashes, URLs or account data. */
    fun standardDownloadStage(
        operationId: Long,
        stage: String,
        quality: AudioQuality? = null,
        result: String? = null,
        requestCount: Int? = null,
    ) {
        val safeStage = stage.takeIf { it in setOf("D0", "D1", "D2", "D3", "D4", "D5", "D6", "D7", "D8", "D9") }
            ?: return
        val safeResult = result?.uppercase()?.takeIf {
            it in setOf("START", "VISIBLE", "SUCCESS", "FAILURE", "AUTHORIZED", "RESTRICTED", "UNRESOLVED", "ABSENT")
        } ?: "NONE"
        emit(
            "STANDARD_DOWNLOAD_STAGE",
            "operation_id" to operationId.coerceAtLeast(0L),
            "backend" to "STANDARD",
            "stage" to safeStage,
            "requested_quality" to (quality?.let(::qualityName) ?: "NONE"),
            "result" to safeResult,
            "request_count" to (requestCount?.coerceAtLeast(0) ?: -1),
        )
    }

    fun activityCreate(recreated: Boolean) {
        expectingNavRestore.set(recreated)
        emit("ACTIVITY_CREATE", "recreated" to recreated)
        if (recreated) emitQueueSnapshot("QUEUE_AFTER_RECREATE", lastQueueSnapshot)
    }

    fun activityDestroy(changingConfigurations: Boolean) {
        if (changingConfigurations) emitQueueSnapshot("QUEUE_BEFORE_RECREATE", lastQueueSnapshot)
        emit("ACTIVITY_DESTROY", "changing_configurations" to changingConfigurations)
    }

    fun navDestinationObserved(routeTemplate: String?) {
        if (!BuildConfig.DEBUG || !expectingNavRestore.compareAndSet(true, false)) return
        emit(
            "NAV_DESTINATION_RESTORED",
            "destination" to safeDestination(routeTemplate),
        )
    }

    fun queueReplacementRequest(
        playerInstance: Long,
        oldQueueSize: Int,
        oldIndex: Int,
        oldOccurrenceId: String?,
        newQueueSize: Int,
        newIndex: Int,
        playWhenReady: Boolean,
        positionMs: Long,
    ) {
        emit(
            "QUEUE_REPLACEMENT_REQUEST",
            "player_instance" to playerInstance,
            "old_queue_size" to oldQueueSize.coerceAtLeast(0),
            "old_index" to oldIndex,
            "old_occurrence" to occurrenceToken(oldOccurrenceId),
            "new_queue_size" to newQueueSize.coerceAtLeast(0),
            "new_index" to newIndex,
            "play_when_ready" to playWhenReady,
            "position_bucket" to positionBucket(positionMs),
        )
    }

    fun queueReplacementResult(
        playerInstance: Long,
        success: Boolean,
        queueSize: Int,
        currentIndex: Int,
        occurrenceId: String?,
        playWhenReady: Boolean,
        positionMs: Long,
    ) {
        emit(
            "QUEUE_REPLACEMENT_RESULT",
            "player_instance" to playerInstance,
            "success" to success,
            "queue_size" to queueSize.coerceAtLeast(0),
            "current_index" to currentIndex,
            "occurrence" to occurrenceToken(occurrenceId),
            "play_when_ready" to playWhenReady,
            "position_bucket" to positionBucket(positionMs),
        )
    }

    fun media3Prepare(playWhenReady: Boolean) {
        emit("MEDIA3_PREPARE", "play_when_ready" to playWhenReady)
    }

    fun updateQueueSnapshot(
        playerInstance: Long,
        queueSize: Int,
        currentIndex: Int,
        occurrenceId: String?,
        playWhenReady: Boolean,
        positionMs: Long,
        phase: String,
    ) {
        if (!BuildConfig.DEBUG) return
        val next = QueueSnapshot(
            playerInstance = playerInstance,
            queueSize = queueSize.coerceAtLeast(0),
            currentIndex = currentIndex,
            occurrenceToken = occurrenceToken(occurrenceId),
            playWhenReady = playWhenReady,
            positionBucket = positionBucket(positionMs),
            phase = safePhase(phase),
        )
        val previous = lastQueueSnapshot
        lastQueueSnapshot = next
        if (previous != null && previous.occurrenceToken != next.occurrenceToken) {
            emit(
                "PLAYBACK_OCCURRENCE_CHANGED",
                "player_instance" to playerInstance,
                "previous_occurrence" to previous.occurrenceToken,
                "current_occurrence" to next.occurrenceToken,
                "previous_index" to previous.currentIndex,
                "current_index" to next.currentIndex,
                "queue_size" to next.queueSize,
                "play_when_ready" to next.playWhenReady,
                "position_bucket" to next.positionBucket,
            )
        }
    }

    private fun emitRankProviderStatus(
        attemptId: Long,
        backend: KugouBackend,
        listType: Int,
        status: Int?,
        errorCode: Int?,
    ) {
        emit(
            "RANK_PROVIDER_STATUS",
            "attempt_id" to attemptId,
            "backend" to backend.name,
            "list_type" to listType,
            "provider_status" to safeProviderInt(status),
            "provider_error_code" to safeProviderInt(errorCode),
        )
    }

    private fun emitRankShape(
        attemptId: Long,
        backend: KugouBackend,
        listType: Int,
        shape: String,
        rowCount: Int?,
    ) {
        emit(
            "RANK_RESPONSE_SHAPE",
            "attempt_id" to attemptId,
            "backend" to backend.name,
            "list_type" to listType,
            "shape" to shape,
            "row_count" to (rowCount?.coerceAtLeast(0) ?: -1),
        )
    }

    private fun emitQueueSnapshot(event: String, snapshot: QueueSnapshot?) {
        emit(
            event,
            "player_instance" to (snapshot?.playerInstance ?: -1L),
            "queue_size" to (snapshot?.queueSize ?: -1),
            "current_index" to (snapshot?.currentIndex ?: -1),
            "occurrence" to (snapshot?.occurrenceToken ?: "NONE"),
            "play_when_ready" to (snapshot?.playWhenReady ?: false),
            "position_bucket" to (snapshot?.positionBucket ?: "UNKNOWN"),
            "phase" to (snapshot?.phase ?: "UNKNOWN"),
            "snapshot_available" to (snapshot != null),
        )
    }

    private fun emit(event: String, vararg fields: Pair<String, Any?>) {
        if (!BuildConfig.DEBUG) return
        val line = buildString {
            append("event=").append(event)
            fields.forEach { (key, value) ->
                append(' ').append(key).append('=').append(value ?: "NONE")
            }
        }
        runCatching { testObserver?.invoke(line) }
        runCatching { Log.d(TAG, line) }
    }

    private fun JsonObject.safeInt(key: String): Int? =
        runCatching {
            get(key)
                ?.takeIf { it.isJsonPrimitive }
                ?.asJsonPrimitive
                ?.asString
                ?.toIntOrNull()
        }.getOrNull()

    private fun safeHttpStatus(status: Int?): String =
        status?.takeIf { it in 100..599 }?.toString() ?: "NONE"

    private fun safeProviderInt(value: Int?): String =
        value?.takeIf { it in -999_999..999_999 }?.toString() ?: "NONE"

    private fun qualityName(quality: AudioQuality): String = when (quality) {
        AudioQuality.Standard -> "STANDARD"
        AudioQuality.HighQuality -> "HQ"
        AudioQuality.SuperQuality -> "SQ"
        AudioQuality.HiRes -> "HIRES"
        AudioQuality.Unknown -> "UNKNOWN"
    }

    private fun downloadAccessCategory(access: DownloadAccess?): String = when (access) {
        DownloadAccess.Free -> "FREE"
        DownloadAccess.VipRequired -> "VIP_REQUIRED"
        DownloadAccess.AuthRequired -> "AUTH_REQUIRED"
        DownloadAccess.ExactSourceCandidate -> "EXACT_SOURCE_CANDIDATE"
        is DownloadAccess.Unavailable -> "UNAVAILABLE"
        DownloadAccess.Unresolved -> "UNRESOLVED"
        null -> "NONE"
    }

    private fun remoteFailureCategory(error: RemoteDataError?): String = when (error) {
        RemoteDataError.Network -> "NETWORK"
        RemoteDataError.Timeout -> "TIMEOUT"
        RemoteDataError.AuthRequired -> "AUTH_REQUIRED"
        RemoteDataError.AccessDenied -> "ACCESS_DENIED"
        RemoteDataError.NotFound -> "NOT_FOUND"
        RemoteDataError.RateLimited -> "RATE_LIMITED"
        RemoteDataError.InvalidResponse -> "INVALID_RESPONSE"
        is RemoteDataError.ProviderFailure -> "PROVIDER_FAILURE"
        is RemoteDataError.Unknown -> "UNKNOWN"
        null -> "NONE"
    }

    private fun safeCurrentness(value: String): String =
        value.takeIf { it in setOf("CURRENT", "STALE", "UNKNOWN") } ?: "UNKNOWN"

    private fun occurrenceToken(raw: String?): String {
        if (raw.isNullOrBlank()) return "NONE"
        val id = occurrenceTokens.computeIfAbsent(raw) { occurrenceSequence.incrementAndGet() }
        return "O$id"
    }

    private fun positionBucket(positionMs: Long): String = when {
        positionMs < 0L -> "UNKNOWN"
        positionMs == 0L -> "ZERO"
        positionMs < 1_000L -> "LT_1S"
        positionMs < 10_000L -> "LT_10S"
        positionMs < 60_000L -> "LT_1M"
        else -> "GE_1M"
    }

    private fun safePhase(phase: String): String =
        phase.uppercase().takeIf { it in setOf("IDLE", "PREPARING", "READY", "BUFFERING", "ENDED", "ERROR") }
            ?: "UNKNOWN"

    private fun safeDestination(routeTemplate: String?): String {
        val route = routeTemplate?.lowercase().orEmpty()
        return when {
            "favorite" in route -> "FAVORITES"
            "playlist" in route -> "PLAYLIST"
            "album" in route -> "ALBUM"
            "listening" in route && "rank" in route -> "LISTENING_RANK"
            "rank" in route -> "RANKING"
            "search" in route -> "SEARCH"
            "player" in route -> "PLAYER"
            "profile" in route || "account" in route -> "ACCOUNT"
            "download" in route -> "DOWNLOAD"
            "setting" in route -> "SETTINGS"
            "discover" in route || "home" in route -> "DISCOVER"
            "local" in route -> "LOCAL"
            "login" in route -> "LOGIN"
            route.isBlank() -> "UNKNOWN"
            else -> "OTHER"
        }
    }
}
