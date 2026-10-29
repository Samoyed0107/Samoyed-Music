package com.wenking.samoyedmusic.diagnostics

import android.util.Log
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.BuildConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal enum class PlaybackDiagnosticSourceKind { SEARCH_FREE, SEARCH_RESTRICTED, RANK }
internal enum class PlaybackHashFormat { MD5_32, OTHER, NONE }
internal enum class PlaybackHashAlias { SONG_HASH, RANK_HASH, NONE }
internal enum class PlaybackDiagnosticAccess { FREE, VIP_REQUIRED, UNAVAILABLE, UNRESOLVED }
internal enum class PlaybackSessionProfile { STANDARD, LITE, UNKNOWN }
internal enum class PlaybackSigningFamily { STANDARD_ANDROID, LITE_ANDROID, UNKNOWN }
internal enum class PlaybackDeviceRegisteredState { MISSING, PRESENT_UNVERIFIED, REGISTERED, CHALLENGED, STALE }
internal enum class PlaybackDiagnosticFailureClass {
    NONE,
    MISSING_DFID,
    STALE_SESSION,
    AUTH_REQUIRED,
    ACCESS_DENIED,
    RATE_LIMITED,
    DEVICE_CHALLENGED,
    TRANSPORT,
    INVALID_RESPONSE,
    SOURCE_MISSING,
    PROTOCOL,
    PROVIDER,
    URI_INVALID,
    UNKNOWN,
}
internal enum class PlaybackPreFinalInvalidReason {
    RENDITION_LOCAL_HASH_INVALID,
    RENDITION_LOCAL_HASH_CONFLICT,
    IDENTITY_RESPONSE_STRUCTURE,
    IDENTITY_STATUS,
    IDENTITY_PROVIDER_ERROR,
    IDENTITY_ALBUM_AUDIO_ID,
    IDENTITY_LOCATOR_CONFLICT,
    IDENTITY_ALBUM_CONFLICT,
    IDENTITY_STANDARD_HASH_CONFLICT,
    IDENTITY_QUALITY_HASH_CONFLICT,
    IDENTITY_DUPLICATE_KEY,
    TRACKER_ALBUM_AUDIO_ID_NORMALIZATION,
    TRACKER_ALBUM_ID_NORMALIZATION,
    TRACKER_HASH_NORMALIZATION,
    USER_VERIFY_PARSE,
    TRACK_AUTH_PARSE,
    OTHER_PRE_FINAL_INVALID,
}
internal enum class PlaybackPrivilegeBackend { STANDARD, LITE }
internal enum class PlaybackPrivilegeQualityCategory { STANDARD, HQ, SQ, HIRES, OTHER, MISSING }
internal enum class PlaybackPrivilegeStatusCategory {
    STATUS_0, STATUS_1, STATUS_2, STATUS_OTHER, STATUS_MISSING,
}
internal enum class PlaybackPrivilegeValueCategory {
    PRIVILEGE_0, PRIVILEGE_8, PRIVILEGE_10, PRIVILEGE_OTHER, PRIVILEGE_MISSING,
}
internal enum class PlaybackPrivilegeFailProcessTupleCategory {
    FAIL_PROCESS_NONE,
    FAIL_PROCESS_0,
    FAIL_PROCESS_4,
    FAIL_PROCESS_12,
    FAIL_PROCESS_PKG,
    FAIL_PROCESS_BUY,
    FAIL_PROCESS_PKG_BUY,
    FAIL_PROCESS_OTHER,
    FAIL_PROCESS_MISSING,
}
internal enum class PlaybackPrivilegePayTypeCategory {
    PAY_TYPE_0, PAY_TYPE_1, PAY_TYPE_2, PAY_TYPE_3, PAY_TYPE_OTHER, PAY_TYPE_MISSING,
}
internal enum class PlaybackFailProcessCategory { VIP, PKG, BUY, OTHER }
internal enum class PlaybackTrackerStage { USER_VERIFY, TRACK_AUTH, FINAL_SOURCE }
internal enum class PlaybackDiagnosticMediaState { IDLE, PREPARING, READY, BUFFERING, ENDED, ERROR, UNKNOWN }
internal enum class PlaybackMedia3ErrorClass { NONE, PLAYBACK_EXCEPTION, IO_EXCEPTION, RUNTIME_EXCEPTION, OTHER }
internal enum class PlaybackMedia3ErrorCode { NONE, IO, DECODING, AUDIO_TRACK, PARSING, DRM, TIMEOUT, OTHER }
internal enum class RankJsonType { ABSENT, NULL, STRING, NUMBER, BOOLEAN, OBJECT, ARRAY, OTHER }
internal enum class RankDurationUnit { ABSENT, SECONDS, MILLISECONDS, AMBIGUOUS, NON_NUMERIC }

/** Coroutine-local diagnostic identity. It is never added to a provider request. */
internal class PlaybackDiagnosticAttempt(
    val attemptId: Long,
    @Volatile var sourceKind: PlaybackDiagnosticSourceKind? = null,
) : AbstractCoroutineContextElement(Key) {
    @Volatile var privilegeEmitted: Boolean = false
    @Volatile var finalAttempted: Boolean = false
    @Volatile var finalNetworkStarted: Boolean = false
    @Volatile var finalHttpStatus: Int? = null
    @Volatile var finalProviderStatus: Int? = null
    @Volatile var finalProviderErrorCode: Int? = null
    @Volatile var finalAuthPresent: Boolean = false
    @Volatile var finalOpenTimePresent: Boolean = false
    @Volatile var liteAudioProgressReported: Boolean = false
    private var progressBaselineMs: Long? = null
    private var progressDiscontinuityGeneration: Long? = null

    /** Observes two eligible samples in one uninterrupted playing interval. Never infers from an initial position. */
    @Synchronized
    fun observeLiteAudioProgress(positionMs: Long, eligible: Boolean, discontinuityGeneration: Long): Boolean {
        if (liteAudioProgressReported) return false
        if (!eligible || progressDiscontinuityGeneration != discontinuityGeneration) {
            progressBaselineMs = if (eligible) positionMs else null
            progressDiscontinuityGeneration = discontinuityGeneration
            return false
        }
        val previous = progressBaselineMs
        progressBaselineMs = positionMs
        if (previous == null || positionMs <= previous) return false
        liteAudioProgressReported = true
        return true
    }
    @Volatile private var activeTrackerStage: PlaybackTrackerStage? = null
    private val trackerWire = ConcurrentHashMap<PlaybackTrackerStage, PlaybackTrackerWireObservation>()
    @Volatile private var lastMedia3Signature: String? = null

    init {
        require(attemptId >= 0L)
    }

    companion object Key : CoroutineContext.Key<PlaybackDiagnosticAttempt>

    fun beginTrackerStage(stage: PlaybackTrackerStage) {
        activeTrackerStage = stage
        if (stage == PlaybackTrackerStage.FINAL_SOURCE) finalAttempted = true
        trackerWire.putIfAbsent(stage, PlaybackTrackerWireObservation())
    }

    fun markActiveTrackerNetworkStarted() {
        activeTrackerStage?.let { stage ->
            trackerWire.compute(stage) { _, current -> (current ?: PlaybackTrackerWireObservation()).copy(networkStarted = true) }
        }
    }

    fun recordTrackerResponse(stage: PlaybackTrackerStage, httpStatus: Int?, providerStatus: Int?, providerErrorCode: Int?) {
        trackerWire.compute(stage) { _, current ->
            (current ?: PlaybackTrackerWireObservation()).copy(
                httpStatus = httpStatus,
                providerStatus = providerStatus,
                providerErrorCode = providerErrorCode,
            )
        }
    }

    fun trackerObservation(stage: PlaybackTrackerStage): PlaybackTrackerWireObservation =
        trackerWire[stage] ?: PlaybackTrackerWireObservation()

    @Synchronized
    fun shouldEmitMedia3(signature: String): Boolean {
        if (lastMedia3Signature == signature) return false
        lastMedia3Signature = signature
        return true
    }
}

internal data class PlaybackTrackerWireObservation(
    val networkStarted: Boolean = false,
    val httpStatus: Int? = null,
    val providerStatus: Int? = null,
    val providerErrorCode: Int? = null,
)

internal data class PlaybackDiagnosticRecord(
    val event: String,
    val attempt: PlaybackDiagnosticAttempt? = null,
    private val fields: List<Pair<String, String>> = emptyList(),
) {
    fun render(): String = buildString {
        append("event=").append(event)
        attempt?.let {
            append(" attempt_id=").append(it.attemptId)
            it.sourceKind?.let { kind -> append(" source_kind=").append(kind.name) }
        }
        fields.forEach { (key, value) -> append(' ').append(key).append('=').append(value) }
    }
}

internal class PlaybackVipRankDiagnosticSink(
    private val enabled: Boolean,
    private val sink: (String) -> Unit,
) {
    fun emit(record: PlaybackDiagnosticRecord) {
        if (enabled) sink(record.render())
    }
}

internal object PlaybackVipRankDiagnostics {
    private const val TAG = "PlaybackVipRankDiag"
    @Volatile private var testObserver: ((PlaybackDiagnosticRecord) -> Unit)? = null

    internal fun setObserverForTesting(observer: ((PlaybackDiagnosticRecord) -> Unit)?) {
        testObserver = observer
    }

    fun emit(record: PlaybackDiagnosticRecord) {
        runCatching { testObserver?.invoke(record) }
        if (BuildConfig.DEBUG) runCatching { Log.d(TAG, record.render()) }
    }
}

internal object PlaybackDiagnosticAttemptRegistry {
    private val byOccurrence = ConcurrentHashMap<String, PlaybackDiagnosticAttempt>()
    private val sequence = AtomicLong(0L)

    fun newAttempt(sourceKind: PlaybackDiagnosticSourceKind? = null): PlaybackDiagnosticAttempt =
        PlaybackDiagnosticAttempt(sequence.incrementAndGet(), sourceKind)

    fun register(occurrenceId: String, attempt: PlaybackDiagnosticAttempt) {
        byOccurrence[occurrenceId] = attempt
    }

    fun find(occurrenceId: String?): PlaybackDiagnosticAttempt? = occurrenceId?.let(byOccurrence::get)

    fun remove(occurrenceId: String) {
        byOccurrence.remove(occurrenceId)
    }

    fun clear() {
        byOccurrence.clear()
    }
}

internal object PlaybackDiagnosticRecords {
    fun resolveStart(attempt: PlaybackDiagnosticAttempt) = record("PLAYBACK_RESOLVE_START", attempt)

    fun hash(
        attempt: PlaybackDiagnosticAttempt,
        present: Boolean,
        format: PlaybackHashFormat,
        alias: PlaybackHashAlias,
    ) = record("HASH_PRESENT", attempt, "present" to present, "format" to format, "source_alias" to alias)

    fun albumAudioId(attempt: PlaybackDiagnosticAttempt, present: Boolean) =
        record("ALBUM_AUDIO_ID_PRESENT", attempt, "present" to present)

    fun albumId(attempt: PlaybackDiagnosticAttempt, present: Boolean) =
        record("ALBUM_ID_PRESENT", attempt, "present" to present)

    fun privilege(
        attempt: PlaybackDiagnosticAttempt,
        attempted: Boolean,
        httpStatus: Int?,
        providerStatus: Int?,
        providerErrorCode: Int?,
        access: PlaybackDiagnosticAccess,
        failProcess: Set<PlaybackFailProcessCategory>,
        failureClass: PlaybackDiagnosticFailureClass,
    ) = record(
        "PRIVILEGE_RESULT",
        attempt,
        "attempted" to attempted,
        "http_status" to httpStatus,
        "provider_status" to providerStatus,
        "provider_error_code" to providerErrorCode,
        "resolved_access" to access,
        "fail_process" to failProcess.sortedBy { it.name }.joinToString(",") { it.name }.ifEmpty { "NONE" },
        "failure_class" to failureClass,
    )

    fun privilegeTuple(
        attempt: PlaybackDiagnosticAttempt,
        backend: PlaybackPrivilegeBackend,
        quality: PlaybackPrivilegeQualityCategory,
        status: PlaybackPrivilegeStatusCategory,
        privilege: PlaybackPrivilegeValueCategory,
        failProcess: PlaybackPrivilegeFailProcessTupleCategory,
        payType: PlaybackPrivilegePayTypeCategory,
    ) = record(
        "PRIVILEGE_TUPLE",
        attempt,
        "backend" to backend,
        "quality" to quality,
        "status_category" to status,
        "privilege_category" to privilege,
        "fail_process_category" to failProcess,
        "pay_type_category" to payType,
    )

    fun sessionProfile(
        attempt: PlaybackDiagnosticAttempt,
        profile: PlaybackSessionProfile,
        appId: Int?,
        clientVersion: Int?,
        signingFamily: PlaybackSigningFamily,
        currentGeneration: Boolean,
        tokenPresent: Boolean,
    ) = record(
        "SESSION_PROFILE",
        attempt,
        "profile" to profile,
        "appid" to appId,
        "clientver" to clientVersion,
        "signing_family" to signingFamily,
        "current_generation" to currentGeneration,
        "token_present" to tokenPresent,
    )

    fun dfid(attempt: PlaybackDiagnosticAttempt, present: Boolean) =
        record("DFID_PRESENT", attempt, "present" to present)

    fun deviceState(attempt: PlaybackDiagnosticAttempt, state: PlaybackDeviceRegisteredState) =
        record("DEVICE_REGISTERED_STATE", attempt, "state" to state)

    fun preFinalInvalid(
        attempt: PlaybackDiagnosticAttempt,
        reason: PlaybackPreFinalInvalidReason,
    ) = record("PRE_FINAL_INVALID", attempt, "reason" to reason)

    fun identityObservation(
        attempt: PlaybackDiagnosticAttempt,
        category: Enum<*>,
    ) = record("IDENTITY_OBSERVATION", attempt, "category" to category)

    fun identityReject(
        attempt: PlaybackDiagnosticAttempt,
        reason: Enum<*>,
    ) = record("IDENTITY_REJECT", attempt, "reason" to reason)

    fun identityHydrationRelation(
        attempt: PlaybackDiagnosticAttempt,
        requestedQuality: PlaybackPrivilegeQualityCategory,
        baseHashPresent: Enum<*>,
        privilegeTopHashVsBase: Enum<*>,
        selectedPrivilegeAlbumAudioIdPresent: Enum<*>,
        privilegeTopAlbumAudioIdPresent: Enum<*>,
        hydratedKmrAlbumAudioIdPresent: Enum<*>,
        selectedPrivilegeAlbumAudioIdVsKmr: Enum<*>,
        privilegeTopAlbumAudioIdVsSelected: Enum<*>,
        kmrStandardHashVsBase: Enum<*>,
        requestedAlbumVsHydratedAlbum: Enum<*>,
        selectedRenditionHashPresent: Enum<*>,
        kmrRequestedQualityHashPresent: Enum<*>,
        kmrRequestedQualityHashVsSelectedPrivilege: Enum<*>,
        hydrationFailure: Enum<*>?,
    ) = record(
        "LITE_IDENTITY_HYDRATION_RELATION",
        attempt,
        "playback_attempt_id" to attempt.attemptId,
        "requested_quality" to requestedQuality,
        "identity_route" to "CANONICAL_KMR_HYDRATION",
        "base_hash_present" to baseHashPresent,
        "privilege_top_hash_vs_base" to privilegeTopHashVsBase,
        "selected_privilege_aai_present" to selectedPrivilegeAlbumAudioIdPresent,
        "privilege_top_aai_present" to privilegeTopAlbumAudioIdPresent,
        "hydrated_kmr_aai_present" to hydratedKmrAlbumAudioIdPresent,
        "selected_privilege_aai_vs_kmr" to selectedPrivilegeAlbumAudioIdVsKmr,
        "privilege_top_aai_vs_selected" to privilegeTopAlbumAudioIdVsSelected,
        "kmr_standard_hash_vs_base" to kmrStandardHashVsBase,
        "requested_album_vs_hydrated_album" to requestedAlbumVsHydratedAlbum,
        "selected_rendition_hash_present" to selectedRenditionHashPresent,
        "kmr_requested_quality_hash_present" to kmrRequestedQualityHashPresent,
        "kmr_requested_quality_hash_vs_selected_privilege_hash" to kmrRequestedQualityHashVsSelectedPrivilege,
        "hydration_final_reason" to (hydrationFailure?.name ?: "SUCCESS"),
    )

    fun renditionLocalReject(
        attempt: PlaybackDiagnosticAttempt,
        quality: Enum<*>,
        reason: Enum<*>,
    ) = record("RENDITION_LOCAL_REJECT", attempt, "quality" to quality, "reason" to reason)

    fun trackerStage(
        attempt: PlaybackDiagnosticAttempt,
        stage: PlaybackTrackerStage,
        attempted: Boolean,
        networkStarted: Boolean,
        httpStatus: Int?,
        providerStatus: Int?,
        providerErrorCode: Int?,
        failureClass: PlaybackDiagnosticFailureClass,
        authPresent: Boolean,
        openTimePresent: Boolean,
    ) = record(
        stage.name,
        attempt,
        "attempted" to attempted,
        "network_started" to networkStarted,
        "http_status" to httpStatus,
        "provider_status" to providerStatus,
        "provider_error_code" to providerErrorCode,
        "failure_class" to failureClass,
        "auth_present" to authPresent,
        "open_time_present" to openTimePresent,
    )

    fun finalSource(
        attempt: PlaybackDiagnosticAttempt,
        attempted: Boolean,
        networkStarted: Boolean,
        httpStatus: Int?,
        providerStatus: Int?,
        providerErrorCode: Int?,
        failureClass: PlaybackDiagnosticFailureClass,
        authPresent: Boolean,
        openTimePresent: Boolean,
        failProcess: Set<PlaybackFailProcessCategory>,
        urlCandidateCount: Int,
        safeCandidateCount: Int,
        selectedUri: Boolean,
        requestedQuality: PlaybackPrivilegeQualityCategory = PlaybackPrivilegeQualityCategory.MISSING,
        effectiveQuality: PlaybackPrivilegeQualityCategory = PlaybackPrivilegeQualityCategory.MISSING,
        authIdentityType: RuntimeIdentityType = RuntimeIdentityType.NONE,
    ) = record(
        "FINAL_SOURCE",
        attempt,
        "attempted" to attempted,
        "network_started" to networkStarted,
        "http_status" to httpStatus,
        "provider_status" to providerStatus,
        "provider_error_code" to providerErrorCode,
        "failure_class" to failureClass,
        "auth_present" to authPresent,
        "open_time_present" to openTimePresent,
        "fail_process" to failProcess.sortedBy { it.name }.joinToString(",") { it.name }.ifEmpty { "NONE" },
        "url_candidate_count" to urlCandidateCount.coerceAtLeast(0),
        "safe_candidate_count" to safeCandidateCount.coerceAtLeast(0),
        "selected_uri" to selectedUri,
        "requested_quality" to requestedQuality,
        "effective_quality" to effectiveQuality,
        "auth_identity_type" to authIdentityType,
    )

    fun media3(
        attempt: PlaybackDiagnosticAttempt,
        attempted: Boolean,
        attached: Boolean,
        playbackState: PlaybackDiagnosticMediaState,
        errorClass: PlaybackMedia3ErrorClass,
        errorCode: PlaybackMedia3ErrorCode,
        exactErrorCodeName: String? = null,
    ) = record(
        "MEDIA3_ATTACH",
        attempt,
        "attempted" to attempted,
        "attached" to attached,
        "playback_state" to playbackState,
        "error_class" to errorClass,
        "error_code_name" to safeMedia3CodeName(exactErrorCodeName, errorCode),
    )

    private fun record(event: String, attempt: PlaybackDiagnosticAttempt? = null, vararg fields: Pair<String, Any?>): PlaybackDiagnosticRecord =
        PlaybackDiagnosticRecord(event, attempt, fields.map { (key, value) -> key to safeValue(value) })

    private fun safeValue(value: Any?): String = when (value) {
        null -> "NONE"
        is Boolean, is Int, is Long -> value.toString()
        is Enum<*> -> value.name
        is String -> value
        else -> "UNSUPPORTED"
    }

    private fun safeMedia3CodeName(raw: String?, fallback: PlaybackMedia3ErrorCode): String =
        raw?.takeIf { MEDIA3_CODE_NAME.matches(it) } ?: fallback.name

    private val MEDIA3_CODE_NAME = Regex("ERROR_CODE_[A-Z0-9_]{1,80}")
}

internal fun privilegeStatusCategory(value: Int?): PlaybackPrivilegeStatusCategory = when (value) {
    null -> PlaybackPrivilegeStatusCategory.STATUS_MISSING
    0 -> PlaybackPrivilegeStatusCategory.STATUS_0
    1 -> PlaybackPrivilegeStatusCategory.STATUS_1
    2 -> PlaybackPrivilegeStatusCategory.STATUS_2
    else -> PlaybackPrivilegeStatusCategory.STATUS_OTHER
}

internal fun privilegeValueCategory(value: Int?): PlaybackPrivilegeValueCategory = when (value) {
    null -> PlaybackPrivilegeValueCategory.PRIVILEGE_MISSING
    0 -> PlaybackPrivilegeValueCategory.PRIVILEGE_0
    8 -> PlaybackPrivilegeValueCategory.PRIVILEGE_8
    10 -> PlaybackPrivilegeValueCategory.PRIVILEGE_10
    else -> PlaybackPrivilegeValueCategory.PRIVILEGE_OTHER
}

internal fun privilegeFailProcessTupleCategory(value: Int?): PlaybackPrivilegeFailProcessTupleCategory = when (value) {
    null -> PlaybackPrivilegeFailProcessTupleCategory.FAIL_PROCESS_MISSING
    0 -> PlaybackPrivilegeFailProcessTupleCategory.FAIL_PROCESS_0
    4 -> PlaybackPrivilegeFailProcessTupleCategory.FAIL_PROCESS_4
    12 -> PlaybackPrivilegeFailProcessTupleCategory.FAIL_PROCESS_12
    else -> PlaybackPrivilegeFailProcessTupleCategory.FAIL_PROCESS_OTHER
}

internal fun privilegePayTypeCategory(value: Int?): PlaybackPrivilegePayTypeCategory = when (value) {
    null -> PlaybackPrivilegePayTypeCategory.PAY_TYPE_MISSING
    0 -> PlaybackPrivilegePayTypeCategory.PAY_TYPE_0
    1 -> PlaybackPrivilegePayTypeCategory.PAY_TYPE_1
    2 -> PlaybackPrivilegePayTypeCategory.PAY_TYPE_2
    3 -> PlaybackPrivilegePayTypeCategory.PAY_TYPE_3
    else -> PlaybackPrivilegePayTypeCategory.PAY_TYPE_OTHER
}

internal fun privilegeProviderQualityCategory(value: String?): PlaybackPrivilegeQualityCategory = when (value?.lowercase()) {
    null -> PlaybackPrivilegeQualityCategory.MISSING
    "128" -> PlaybackPrivilegeQualityCategory.STANDARD
    "320" -> PlaybackPrivilegeQualityCategory.HQ
    "flac" -> PlaybackPrivilegeQualityCategory.SQ
    "high" -> PlaybackPrivilegeQualityCategory.HIRES
    else -> PlaybackPrivilegeQualityCategory.OTHER
}

internal object RankPlaybackDiagnosticRegistry {
    private val rankOccurrenceIds = ConcurrentHashMap.newKeySet<String>()

    fun markOccurrence(occurrenceId: String) {
        rankOccurrenceIds += occurrenceId
    }

    fun containsOccurrence(occurrenceId: String): Boolean = occurrenceId in rankOccurrenceIds

    fun removeOccurrence(occurrenceId: String) {
        rankOccurrenceIds.remove(occurrenceId)
    }

    fun retainOccurrences(activeOccurrenceIds: Set<String>) {
        rankOccurrenceIds.retainAll(activeOccurrenceIds)
    }
}

internal fun rankRowStructuralFingerprint(row: JsonObject): PlaybackDiagnosticRecord {
    val info = row.get("info")?.takeIf { it.isJsonObject }?.asJsonObject
    val fields = mutableListOf<Pair<String, String>>("source_kind" to PlaybackDiagnosticSourceKind.RANK.name)
    IDENTITY_ALIASES.forEach { alias -> fields += alias to typeAcross(row, info, alias).name }
    HASH_ALIASES.forEach { alias -> fields += alias to typeAcross(row, info, alias).name }
    fields += "hq_resource_hash_present" to presentAcross(row, info, HQ_HASH_ALIASES).toString()
    fields += "sq_resource_hash_present" to presentAcross(row, info, SQ_HASH_ALIASES).toString()
    ALBUM_ALIASES.forEach { alias -> fields += alias to typeAcross(row, info, alias).name }
    DURATION_ALIASES.forEach { alias ->
        fields += alias to typeAcross(row, info, alias).name
        fields += "${alias}_unit" to durationUnitAcross(row, info, alias).name
    }
    fields += "privilege_present" to presentAcross(row, info, PRIVILEGE_ALIASES).toString()
    fields += "info_nesting" to jsonType(row.get("info")).name
    fields += "row_has_identity" to IDENTITY_ALIASES.any(row::has).toString()
    fields += "info_has_identity" to (info?.let { nested -> IDENTITY_ALIASES.any(nested::has) } == true).toString()
    return PlaybackDiagnosticRecord(
        event = "RANK_ROW_FINGERPRINT",
        attempt = null,
        fields = fields,
    )
}

internal fun classifyHash(value: String?): PlaybackHashFormat = when {
    value.isNullOrBlank() -> PlaybackHashFormat.NONE
    MD5_32.matches(value.trim()) -> PlaybackHashFormat.MD5_32
    else -> PlaybackHashFormat.OTHER
}

internal fun privilegeFailProcessCategories(value: Int?): Set<PlaybackFailProcessCategory> = when (value) {
    null, 0 -> emptySet()
    12 -> setOf(PlaybackFailProcessCategory.VIP)
    else -> setOf(PlaybackFailProcessCategory.OTHER)
}

internal fun sourceFailProcessCategories(values: List<String>): Set<PlaybackFailProcessCategory> =
    values.mapTo(linkedSetOf()) { value ->
        when (value.trim().lowercase()) {
            "vip" -> PlaybackFailProcessCategory.VIP
            "pkg", "package" -> PlaybackFailProcessCategory.PKG
            "buy", "purchase", "pay" -> PlaybackFailProcessCategory.BUY
            else -> PlaybackFailProcessCategory.OTHER
        }
    }

private fun typeAcross(row: JsonObject, info: JsonObject?, key: String): RankJsonType = when {
    row.has(key) -> jsonType(row.get(key))
    info?.has(key) == true -> jsonType(info.get(key))
    else -> RankJsonType.ABSENT
}

private fun presentAcross(row: JsonObject, info: JsonObject?, keys: List<String>): Boolean =
    keys.any(row::has) || (info?.let { nested -> keys.any(nested::has) } == true)

private fun durationUnitAcross(row: JsonObject, info: JsonObject?, key: String): RankDurationUnit {
    val element = when {
        row.has(key) -> row.get(key)
        info?.has(key) == true -> info.get(key)
        else -> return RankDurationUnit.ABSENT
    }
    if (!element.isJsonPrimitive) return RankDurationUnit.NON_NUMERIC
    val value = runCatching { element.asString.trim().toLong() }.getOrNull() ?: return RankDurationUnit.NON_NUMERIC
    if (value < 0) return RankDurationUnit.AMBIGUOUS
    return when {
        value in 0..86_400 -> RankDurationUnit.SECONDS
        value >= 100_000 -> RankDurationUnit.MILLISECONDS
        else -> RankDurationUnit.AMBIGUOUS
    }
}

private fun jsonType(element: JsonElement?): RankJsonType = when {
    element == null -> RankJsonType.ABSENT
    element.isJsonNull -> RankJsonType.NULL
    element.isJsonObject -> RankJsonType.OBJECT
    element.isJsonArray -> RankJsonType.ARRAY
    element.isJsonPrimitive -> when {
        element.asJsonPrimitive.isString -> RankJsonType.STRING
        element.asJsonPrimitive.isNumber -> RankJsonType.NUMBER
        element.asJsonPrimitive.isBoolean -> RankJsonType.BOOLEAN
        else -> RankJsonType.OTHER
    }
    else -> RankJsonType.OTHER
}

private val IDENTITY_ALIASES = listOf("mixsongid", "MixSongID", "album_audio_id", "ID")
private val HASH_ALIASES = listOf("FileHash", "Hash", "hash")
private val HQ_HASH_ALIASES = listOf("HQFileHash", "HQHash", "hq_hash", "hqhash")
private val SQ_HASH_ALIASES = listOf("SQFileHash", "SQHash", "sq_hash", "sqhash")
private val ALBUM_ALIASES = listOf("AlbumID", "album_id")
private val DURATION_ALIASES = listOf("Duration", "duration", "timelen", "timelength")
private val PRIVILEGE_ALIASES = listOf("Privilege", "privilege", "privilege_status", "priv_status")
private val MD5_32 = Regex("(?i)[0-9a-f]{32}")
