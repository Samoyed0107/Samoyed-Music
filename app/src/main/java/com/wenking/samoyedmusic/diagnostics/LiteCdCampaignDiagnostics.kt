package com.wenking.samoyedmusic.diagnostics

import android.util.Log
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAdmissionOutcome
import com.wenking.samoyedmusic.feature.download.ManagedDownloadBatchResult
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Observation-only, Debug-only B/C/D campaign trace.
 * Raw provider identities and hashes are kept only in ephemeral memory for equality comparisons;
 * none are emitted to Logcat or persisted. Never use these observations to authorize a resource.
 */
internal object LiteCdCampaignDiagnostics {
    private const val TAG = "LiteCdCampaignDiag"
    private val sequence = AtomicLong(0)
    private val downloadRequests = ConcurrentHashMap<String, Long>()
    private const val MAX_DOWNLOAD_KEYS = 64
    @Volatile private var testObserver: ((String) -> Unit)? = null

    private data class Entry(
        val nativeId: String?,
        val baseHash: String?,
        val albumId: String?,
        val albumAudioId: String?,
        val backend: String,
    )
    private val lastFavorite = AtomicReference<Entry?>(null)
    private val lastSearch = AtomicReference<Entry?>(null)

    fun setObserverForTesting(observer: ((String) -> Unit)?) {
        testObserver = observer
    }

    fun nextDownloadAttempt(): Long = if (BuildConfig.DEBUG) sequence.incrementAndGet() else -1

    fun downloadStart(id: Long, quality: AudioQuality, count: Int, rootReady: Boolean) {
        emit("DOWNLOAD_CONFIRM", "id" to id, "quality" to qualityCode(quality),
            "count" to count.coerceIn(0, 100), "root_ready" to rootReady)
    }

    fun downloadStage(id: Long, stage: String, result: String) {
        val safeStage = stage.takeIf {
            it in setOf("ROOT", "QUALITY", "PREPARE", "CONTROLLER", "TRANSFER", "PUBLICATION")
        } ?: "UNKNOWN"
        val safeResult = result.takeIf {
            it in setOf("START", "ACCEPTED", "ACCESS_RESTRICTED", "REJECTED", "NOT_READY",
                "NOT_REQUESTABLE", "ADMITTED", "ALREADY_DOWNLOADED", "ALREADY_MANAGED",
                "FAILED", "NOT_ENTERED", "TRANSFER_START", "TRANSFER_COMPLETE",
                "TRANSFER_PENDING", "TRANSFER_FAILED", "PUBLISHING", "COMPLETED",
                "UNVERIFIED", "MISSING", "NOT_COMPLETED", "SESSION_CHANGED",
                "INVALID_SOURCE", "OTHER")
        } ?: "OTHER"
        emit("DOWNLOAD_STAGE", "id" to id, "stage" to safeStage, "result" to safeResult)
    }

    fun downloadEnd(id: Long, result: ManagedDownloadBatchResult) {
        emit("DOWNLOAD_BATCH_END", "id" to id, "requested" to result.requestedCount.coerceIn(0, 100),
            "admitted" to result.newlyAdmittedCount.coerceIn(0, 100),
            "downloaded" to result.alreadyDownloadedCount.coerceIn(0, 100),
            "managed" to result.alreadyManagedCount.coerceIn(0, 100),
            "not_requestable" to result.notRequestableCount.coerceIn(0, 100),
            "not_ready" to result.notReadyCount.coerceIn(0, 100),
            "failed" to result.admissionFailedCount.coerceIn(0, 100))
    }

    fun registerTransfer(requestKey: String, id: Long) {
        if (!BuildConfig.DEBUG) return
        if (downloadRequests.size >= MAX_DOWNLOAD_KEYS) downloadRequests.clear()
        downloadRequests[requestKey] = id
    }

    fun transferStage(requestKey: String, stage: String, result: String, terminal: Boolean = false) {
        if (!BuildConfig.DEBUG) return
        val id = downloadRequests[requestKey] ?: return
        downloadStage(id, stage, result)
        if (terminal) downloadRequests.remove(requestKey, id)
    }

    fun admissionCode(result: ManagedDownloadAdmissionOutcome): String = when (result) {
        ManagedDownloadAdmissionOutcome.Admitted -> "ADMITTED"
        ManagedDownloadAdmissionOutcome.AlreadyDownloaded -> "ALREADY_DOWNLOADED"
        ManagedDownloadAdmissionOutcome.AlreadyManaged -> "ALREADY_MANAGED"
        ManagedDownloadAdmissionOutcome.NotReady -> "NOT_READY"
        ManagedDownloadAdmissionOutcome.NotRequestable -> "NOT_REQUESTABLE"
        is ManagedDownloadAdmissionOutcome.Failed -> "FAILED"
    }

    fun prepareCode(failure: DownloadSourceFailure): String =
        if (failure is DownloadSourceFailure.AccessRestricted) "ACCESS_RESTRICTED" else "REJECTED"

    fun freePathDecision(
        failure: RemotePlaybackSourceFailure,
        playbackAccessVip: Boolean,
        eligible: Boolean,
        hasShortResolver: Boolean,
        sessionCurrent: Boolean,
    ) {
        val code = when (failure) {
            RemotePlaybackSourceFailure.SourceMissing -> "SOURCE_MISSING"
            RemotePlaybackSourceFailure.VipRequired -> "VIP_REQUIRED"
            RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired -> "FREE_LISTEN_AUTH_REQUIRED"
            RemotePlaybackSourceFailure.ResourceRedirect -> "RESOURCE_REDIRECT"
            RemotePlaybackSourceFailure.InvalidResponse -> "INVALID_RESPONSE"
            is RemotePlaybackSourceFailure.Unavailable -> "UNAVAILABLE"
            RemotePlaybackSourceFailure.AccessDenied -> "ACCESS_DENIED"
            else -> "OTHER"
        }
        emit("FREE_ROUTING_DECISION", "free_failure" to code, "vip_badge" to playbackAccessVip,
            "eligible" to eligible, "short_resolver" to hasShortResolver,
            "session_current" to sessionCurrent,
            "next" to if (eligible) "SHORT_OR_VIP" else "FREE_TERMINAL")
    }

    fun canonicalRebind(result: String) {
        val safeResult = result.takeIf {
            it in setOf("CANDIDATE", "REQUERY_PROVEN", "REQUERY_REJECTED")
        } ?: "REQUERY_REJECTED"
        emit("HQ_CANONICAL_REBIND", "result" to safeResult)
    }

    /** Closed raw privilege tuple for one requested quality; never provider/account identity. */
    fun downloadPrivilegeTuple(
        quality: AudioQuality,
        status: Int?,
        privilege: Int?,
        failProcess: Int?,
        payType: Int?,
    ) {
        fun bounded(value: Int?): Int = value?.takeIf { it in -1..127 } ?: -999
        emit(
            "DOWNLOAD_PRIVILEGE_TUPLE",
            "quality" to qualityCode(quality),
            "status" to bounded(status),
            "privilege" to bounded(privilege),
            "fail_process" to bounded(failProcess),
            "pay_type" to bounded(payType),
        )
    }

    /** HTTP status only; never entitlement URL/query/account/response body. */
    fun downloadEntitlementHttp(statusCode: Int) {
        val safe = statusCode.takeIf { it in 100..599 } ?: -1
        val category = when (statusCode) {
            in 200..299 -> "SUCCESS"
            401 -> "AUTH_REQUIRED"
            403 -> "ACCESS_DENIED"
            404 -> "NOT_FOUND"
            408 -> "TIMEOUT"
            429 -> "RATE_LIMITED"
            599 -> "NETWORK"
            in 500..599 -> "SERVER_ERROR"
            else -> "OTHER"
        }
        emit("DOWNLOAD_ENTITLEMENT_HTTP", "http_status" to safe, "category" to category)
    }

    fun downloadCandidateResolution(quality: AudioQuality, outcome: String) {
        val safeOutcome = outcome.takeIf {
            it in setOf("FREE_SOURCE", "ESCALATE_PROTECTED", "PROTECTED_SOURCE", "REJECTED")
        } ?: "REJECTED"
        emit(
            "DOWNLOAD_CANDIDATE_RESOLUTION",
            "quality" to qualityCode(quality),
            "outcome" to safeOutcome,
        )
    }

    /** Emit only closed permission stages, never account or provider identity. */
    fun downloadProof(stage: String, result: String) {
        val safeStage = stage.takeIf {
            it in setOf("CONTEXT", "PRIVILEGE", "ENTITLEMENT_HTTP", "ENTITLEMENT_PARSE",
                "ENTITLEMENT_PERMIT", "CONTENT_GRANT", "CONTENT_GRANT_HYDRATION",
                "IDENTITY_HYDRATION", "CANONICAL_REBIND",
                "SOURCE_HTTP", "SOURCE_PARSE", "SOURCE_BUSINESS", "SOURCE_IDENTITY",
                "SOURCE_QUALITY", "SOURCE_CONTAINER", "SOURCE_URI")
        } ?: "UNKNOWN"
        val safeResult = result.takeIf {
            it in setOf("AVAILABLE", "UNAVAILABLE", "SUCCESS", "FAILURE", "FREE",
                "VIP_REQUIRED", "AUTH_REQUIRED", "UNRESOLVED", "OTHER", "PERMITTED",
                "DENIED", "STALE", "NETWORK", "INVALID", "MISSING")
        } ?: "OTHER"
        emit("DOWNLOAD_RIGHTS_PROOF", "stage" to safeStage, "result" to safeResult)
    }

    /** Closed Provider Download business signal; never print response bodies or account data. */
    fun downloadSourceBusiness(status: Int, errorCodes: List<Int>) {
        val statusBucket = when (status) {
            1 -> "STATUS_1"
            2 -> "STATUS_2"
            3 -> "STATUS_3"
            else -> "STATUS_OTHER"
        }
        val errorBucket = when {
            errorCodes.isEmpty() -> "NONE"
            errorCodes.all { it == 0 } -> "ZERO"
            errorCodes.any { it == 35002 } -> "QUALITY_DENIAL_35002"
            errorCodes.any { it == 20018 } -> "PROVIDER_20018"
            else -> "NONZERO_OTHER"
        }
        emit("DOWNLOAD_SOURCE_BUSINESS", "status" to statusBucket, "error" to errorBucket)
    }

    /** A bounded Provider status bucket, not a license to route into VIP source resolution. */
    fun freeUnavailableStatus(status: Int, errorCodes: List<Int>) {
        val code = when (status) {
            0 -> "STATUS_0"
            3 -> "STATUS_3"
            4 -> "STATUS_4"
            else -> "STATUS_OTHER"
        }
        val error = when {
            errorCodes.isEmpty() -> "NONE"
            errorCodes.all { it == 0 } -> "ZERO"
            errorCodes.any { it == 20018 } -> "CODE_20018"
            errorCodes.any { it == 20028 } -> "CODE_20028"
            else -> "NONZERO_OTHER"
        }
        emit("FREE_UNAVAILABLE_STATUS", "status" to code, "error" to error)
    }

    fun playbackSelection(origin: String, entry: PlaybackQueueEntry) {
        if (!BuildConfig.DEBUG || origin !in setOf("FAVORITES", "SEARCH")) return
        val song = entry.song ?: return
        val binding = entry.remoteBinding
        val native = binding?.nativeIdentity?.value
            ?: RemoteCatalogRef.parseCanonicalId(song.id)?.nativeId
        val backend = when (val p = binding?.provenance) {
            is KugouBackendProvenance.Known -> when (p.backend) {
                KugouBackend.LITE -> "LITE"
                KugouBackend.STANDARD -> "STANDARD"
            }
            else -> "UNKNOWN"
        }
        val current = Entry(native, song.hash, song.providerAlbumId, song.providerAlbumAudioId, backend)
        if (origin == "FAVORITES") lastFavorite.set(current) else lastSearch.set(current)
        emit("PLAYBACK_ENTRY", "origin" to origin, "backend" to backend,
            "native_present" to !native.isNullOrBlank(),
            "base_hash_present" to !song.hash.isNullOrBlank(),
            "album_id_present" to !song.providerAlbumId.isNullOrBlank(),
            "album_audio_id_present" to !song.providerAlbumAudioId.isNullOrBlank())
        val favorite = lastFavorite.get()
        val search = lastSearch.get()
        if (favorite != null && search != null) {
            emit("FAVORITE_SEARCH_IDENTITY",
                "native_mix_song" to equality(favorite.nativeId, search.nativeId),
                "base_hash" to equality(favorite.baseHash, search.baseHash, ignoreCase = true),
                "album_id" to equality(favorite.albumId, search.albumId),
                "album_audio_id" to equality(favorite.albumAudioId, search.albumAudioId),
                "backend" to equality(favorite.backend, search.backend),
                "membership_fileid" to "NOT_OBSERVED",
                "session_generation" to "NOT_OBSERVED")
        }
    }

    private fun equality(left: String?, right: String?, ignoreCase: Boolean = false): String = when {
        left.isNullOrBlank() || right.isNullOrBlank() -> "MISSING"
        left.equals(right, ignoreCase) -> "SAME"
        else -> "DIFFERENT"
    }

    private fun qualityCode(quality: AudioQuality): String = when (quality) {
        AudioQuality.Standard -> "STANDARD"
        AudioQuality.HighQuality -> "HQ"
        AudioQuality.SuperQuality -> "SQ"
        AudioQuality.HiRes -> "HIRES"
        AudioQuality.Unknown -> "UNKNOWN"
    }

    private fun emit(event: String, vararg fields: Pair<String, Any>) {
        if (!BuildConfig.DEBUG) return
        val line = buildString {
            append("event=").append(event)
            for ((key, value) in fields) append(' ').append(key).append('=').append(value)
        }
        runCatching { testObserver?.invoke(line) }
        runCatching { Log.d(TAG, line) }
    }

    fun clearForTesting() {
        lastFavorite.set(null)
        lastSearch.set(null)
        downloadRequests.clear()
        testObserver = null
    }
}
