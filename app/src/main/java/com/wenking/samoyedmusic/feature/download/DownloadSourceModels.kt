package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration

/** Album membership/source locator, deliberately independent of canonical MixSongID. */
data class ProviderNativeAlbumDownloadIdentity(
    val albumId: Long?,
    val albumAudioId: Long,
    val audioId: Long?,
) {
    val provenance: KugouBackendProvenance = KugouBackendProvenance.Known(KugouBackend.LITE)
    init { require((albumId == null || albumId > 0) && albumAudioId > 0 && (audioId == null || audioId > 0)) }
    // Existing fully populated durable keys remain backward compatible. Absent optional IDs
    // have an explicit distinct representation; they must never be inferred or fabricated.
    val stableKey: String get() = "lite-album:${albumId ?: "-"}:$albumAudioId:${audioId ?: "-"}"
}

/** Durable identity for one private-cloud membership/file; no catalog Song identity is invented. */
data class ProviderNativeCloudDownloadIdentity(
    val backend: KugouBackend,
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val providerKvId: String,
    val providerHash: String,
    val fileName: String?,
    val expectedFileSize: Long?,
    val audioId: String?,
    val albumAudioId: String?,
    val durationMs: Long?,
    val bitrate: Int?,
) {
    val provenance: KugouBackendProvenance = KugouBackendProvenance.Known(backend)
    val sessionNamespace: KugouSessionNamespace get() = sessionGeneration.namespace

    init {
        val expectedNamespace = when (backend) {
            KugouBackend.STANDARD -> KugouSessionNamespace.STANDARD
            KugouBackend.LITE -> KugouSessionNamespace.LITE
        }
        require(sessionGeneration.namespace == expectedNamespace)
        require(providerKvId.isNotBlank())
        require(providerHash.trim().lowercase().matches(Regex("[0-9a-f]{32}")))
        require(expectedFileSize == null || expectedFileSize > 0L)
        require(durationMs == null || durationMs >= 0L)
        require(bitrate == null || bitrate >= 0)
        require(fileName == null || fileName.isNotBlank())
        require(audioId == null || audioId.isNotBlank())
        require(albumAudioId == null || albumAudioId.isNotBlank())
    }

    val normalizedProviderHash: String get() = providerHash.trim().lowercase()
    val stableSourceKey: String
        get() = buildString {
            append("cloud:v1|").append(backend.name)
            append('|').append(accountIdentity.provider.name)
            append('|').append(accountIdentity.nativeUserId.length).append(':').append(accountIdentity.nativeUserId)
            append('|').append(sessionNamespace.storageToken)
            append('|').append(providerKvId.length).append(':').append(providerKvId)
        }
    val generationKey: String
        get() = "${sessionGeneration.namespace.storageToken}:${sessionGeneration.value}:${sessionGeneration.runtimeIncarnation.value}"
}

/** Download capability is intentionally independent from PlaybackAccess. */
sealed interface DownloadAccess {
    data object Free : DownloadAccess
    data object VipRequired : DownloadAccess
    data object AuthRequired : DownloadAccess
    /**
     * Exact Provider rendition exists, but fee metadata alone is not final authorization.
     * Selection is allowed only so the current source/entitlement authority can decide at submit time.
     */
    data object ExactSourceCandidate : DownloadAccess
    data class Unavailable(val reason: String? = null) : DownloadAccess
    data object Unresolved : DownloadAccess
}

/** Provider-advertised truth for one concrete audio Download rendition. */
data class DownloadQualityCapability(
    val quality: AudioQuality,
    val providerRenditionHash: String,
    val access: DownloadAccess,
) {
    init {
        require(quality.isProviderRequestable) { "A Download quality capability requires a provider-requestable tier." }
        require(providerRenditionHash.isNotBlank()) { "A Download quality capability requires a rendition hash." }
    }
}

/** Stable request identity. Ephemeral source URLs never participate in this identity. */
class DownloadRequestIdentity(
    val songRef: RemoteCatalogRef?,
    val requestedQuality: AudioQuality,
    providerContentKey: String,
    val nativeAlbum: ProviderNativeAlbumDownloadIdentity? = null,
    val nativeCloud: ProviderNativeCloudDownloadIdentity? = null,
    val backendProvenance: KugouBackendProvenance =
        nativeAlbum?.provenance ?: nativeCloud?.provenance ?: KugouBackendProvenance.Known(KugouBackend.STANDARD),
    canonicalBaseContentKey: String? = null,
) {
    val providerContentKey: String = providerContentKey.trim().lowercase()
    val canonicalBaseContentKey: String? =
        canonicalBaseContentKey?.trim()?.lowercase()
            ?: providerContentKey.trim().lowercase().takeIf {
                nativeAlbum != null && requestedQuality == AudioQuality.Standard
            }

    init {
        require(listOf(songRef, nativeAlbum, nativeCloud).count { it != null } == 1) {
            "A Download request requires exactly one canonical or provider-native source identity."
        }
        require(songRef == null || songRef.entityKind == RemoteCatalogEntityKind.Song)
        require(nativeAlbum == null || backendProvenance == KugouBackendProvenance.Known(KugouBackend.LITE)) {
            "Provider-native Album downloads require Known(LITE) authority."
        }
        require(nativeAlbum == null || this.providerContentKey.matches(Regex("[0-9a-f]{32}")))
        require(nativeCloud == null || this.providerContentKey == nativeCloud.normalizedProviderHash)
        require(nativeCloud == null || backendProvenance == nativeCloud.provenance)
        require(this.canonicalBaseContentKey == null ||
            this.canonicalBaseContentKey.matches(Regex("[0-9a-f]{32}"))) {
            "Canonical base content key must be a 32-hex provider hash when present."
        }
        require(nativeAlbum == null || requestedQuality == AudioQuality.Standard ||
            this.canonicalBaseContentKey != null) {
            "Provider-native high-tier Download requires a canonical Standard/base hash anchor."
        }
        require(if (nativeCloud != null) requestedQuality == AudioQuality.Unknown else requestedQuality.isProviderRequestable) {
            "Cloud provider files use Unknown/Provider File quality; catalog requests require a provider tier."
        }
        require(this.providerContentKey.isNotEmpty()) {
            "A Download request requires a stable provider content key."
        }
    }

    val sourceKey: String
        get() = songRef?.canonicalId() ?: nativeAlbum?.stableKey ?: requireNotNull(nativeCloud).stableSourceKey

    /**
     * One durable ownership lane. Backend and requested quality are intentionally part of the
     * ownership key so Standard/Lite and different quality tiers never suppress each other.
     * The provider rendition hash remains a stricter request/source authority below this lane.
     */
    val ownershipKey: String
        get() = when (backendProvenance) {
            KugouBackendProvenance.UnknownLegacy -> "LEGACY|$sourceKey"
            is KugouBackendProvenance.Known ->
                "${backendStableKey()}|$sourceKey|${requestedQuality.name}"
        }

    val stableId: String
        get() = if (nativeCloud != null) {
            "${backendStableKey()}|$sourceKey|${requestedQuality.name}|$providerContentKey|${nativeCloud.generationKey}"
        } else when (backendProvenance) {
            KugouBackendProvenance.UnknownLegacy ->
                "$sourceKey|${requestedQuality.name}|$providerContentKey"
            is KugouBackendProvenance.Known ->
                "${backendStableKey()}|$sourceKey|${requestedQuality.name}|$providerContentKey"
        }

    override fun equals(other: Any?): Boolean =
        this === other ||
            other is DownloadRequestIdentity &&
            songRef == other.songRef &&
            nativeAlbum == other.nativeAlbum &&
            nativeCloud == other.nativeCloud &&
            backendProvenance == other.backendProvenance &&
            requestedQuality == other.requestedQuality &&
            providerContentKey == other.providerContentKey &&
            canonicalBaseContentKey == other.canonicalBaseContentKey

    override fun hashCode(): Int {
        var result = songRef?.hashCode() ?: nativeAlbum?.hashCode() ?: requireNotNull(nativeCloud).hashCode()
        result = 31 * result + backendProvenance.hashCode()
        result = 31 * result + requestedQuality.hashCode()
        result = 31 * result + providerContentKey.hashCode()
        result = 31 * result + (canonicalBaseContentKey?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "DownloadRequestIdentity(songRef=$songRef, nativeAlbum=$nativeAlbum, nativeCloud=$nativeCloud, backendProvenance=$backendProvenance, requestedQuality=$requestedQuality, providerContentKey=$providerContentKey, canonicalBaseContentKey=$canonicalBaseContentKey)"

    private fun backendStableKey(): String = when (val provenance = backendProvenance) {
        KugouBackendProvenance.UnknownLegacy -> "LEGACY"
        is KugouBackendProvenance.Known -> provenance.backend.name
    }
}

/**
 * Structural UI requests may not yet know the persisted canonical base anchor. That absence must
 * not hide an otherwise exact managed rendition, while two known conflicting anchors remain a
 * hard mismatch.
 */
internal fun DownloadRequestIdentity.matchesManagedProjection(other: DownloadRequestIdentity): Boolean =
    songRef == other.songRef &&
        nativeAlbum == other.nativeAlbum &&
        nativeCloud == other.nativeCloud &&
        backendProvenance == other.backendProvenance &&
        requestedQuality == other.requestedQuality &&
        providerContentKey == other.providerContentKey &&
        (canonicalBaseContentKey == null ||
            other.canonicalBaseContentKey == null ||
            canonicalBaseContentKey == other.canonicalBaseContentKey)

/**
 * Fallback after exact stable-id lookup: a structural row may not know which already-managed
 * quality/rendition is active. A single same-source operation may project its state; the caller
 * fails closed when more than one rendition remains. Known base anchors must still agree.
 */
internal fun DownloadRequestIdentity.matchesManagedSourceProjection(other: DownloadRequestIdentity): Boolean =
    sourceKey == other.sourceKey &&
        nativeCloud?.accountIdentity == other.nativeCloud?.accountIdentity &&
        nativeCloud?.sessionNamespace == other.nativeCloud?.sessionNamespace &&
        backendProvenance == other.backendProvenance &&
        (canonicalBaseContentKey == null ||
            other.canonicalBaseContentKey == null ||
            canonicalBaseContentKey == other.canonicalBaseContentKey)

/**
 * Pre-chooser projection for one canonical Song. It deliberately carries no requested quality:
 * metadata Highest Known quality is not download request intent.
 */
internal fun DownloadRequestIdentity.matchesManagedSourceProjection(
    song: Song,
    backend: KugouBackendProvenance,
): Boolean {
    val ref = RemoteCatalogRef.parseCanonicalId(song.id) ?: return false
    val baseHash = song.hash?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: return false
    if (songRef != ref || nativeAlbum != null || nativeCloud != null || backendProvenance != backend) return false
    return canonicalBaseContentKey?.equals(baseHash, ignoreCase = true)
        ?: providerContentKey.equals(baseHash, ignoreCase = true)
}

/** Optional native IDs are evidence, not prerequisites or wildcard guesses for known conflicts.
 * A sparse Lite row may match one fuller persisted operation on AAI + compatible base hash;
 * multiple compatible operations must still be rejected by the caller as ambiguous. */
internal fun DownloadRequestIdentity.matchesProviderNativeTarget(target: LiteAlbumDownloadCandidate): Boolean {
    val persisted = nativeAlbum ?: return false
    val current = target.identity
    return backendProvenance == KugouBackendProvenance.Known(KugouBackend.LITE) &&
        persisted.albumAudioId == current.albumAudioId &&
        (persisted.albumId == null || current.albumId == null || persisted.albumId == current.albumId) &&
        (persisted.audioId == null || current.audioId == null || persisted.audioId == current.audioId) &&
        (canonicalBaseContentKey == null ||
            canonicalBaseContentKey == target.candidateHash.trim().lowercase())
}

enum class DownloadContainerFamily {
    Mp3,
    Flac,
    /** Provider-native/original audio container; extension remains part of the exact descriptor. */
    ProviderOriginal,
    Unknown,
}

enum class DownloadSourceAuthorityScope {
    PublicSource,
    CurrentAccountSession,
}

sealed interface DownloadSessionSideEffectResult<out T> {
    data class Current<T>(val value: T) : DownloadSessionSideEffectResult<T>
    data object Stale : DownloadSessionSideEffectResult<Nothing>
}

interface DownloadSessionSideEffectLease {
    fun isCurrent(): Boolean
    fun <T> runIfCurrent(action: () -> T): DownloadSessionSideEffectResult<T>
}

/**
 * One resolved provider rendition. Source candidates are deliberately ephemeral capabilities rather
 * than durable identity. providerRenditionHash is provider rendition identity evidence only; it is
 * not asserted to be a checksum of downloaded bytes.
 */
data class DownloadSourceDescriptor(
    val requestIdentity: DownloadRequestIdentity,
    val requestedQuality: AudioQuality,
    val resolvedQuality: AudioQuality,
    val providerRenditionHash: String,
    val containerFamily: DownloadContainerFamily,
    val extension: String,
    val bitrate: Int?,
    val expectedFileSize: Long?,
    val durationMs: Long?,
    val sourceCandidates: List<String>,
    val providerFallback: Boolean,
    val authorityScope: DownloadSourceAuthorityScope = DownloadSourceAuthorityScope.PublicSource,
    val providerHashIsVerifiedChecksum: Boolean = false,
    /** Transient generation fence for the resolved source; never persisted. */
    val transferSessionCurrent: (() -> Boolean)? = null,
    /** Production-only linearization lease for writes/publication side effects. Never persisted. */
    val transferSessionLease: DownloadSessionSideEffectLease? = null,
) {
    init {
        require(requestedQuality == requestIdentity.requestedQuality) {
            "Descriptor requested quality must match Download request identity."
        }
        require(resolvedQuality != AudioQuality.Unknown || providerFallback) {
            "An unknown resolved rendition must remain explicitly fallback/unresolved."
        }
        require(providerRenditionHash.isNotBlank()) { "Resolved provider rendition hash must be nonblank." }
        require(extension.isNotBlank() || containerFamily == DownloadContainerFamily.Unknown) {
            "Resolved extension must be nonblank."
        }
        require(bitrate == null || bitrate >= 0) { "Resolved bitrate must be null or non-negative." }
        require(expectedFileSize == null || expectedFileSize >= 0L) {
            "Expected file size must be null or non-negative."
        }
        require(durationMs == null || durationMs >= 0L) { "Duration must be null or non-negative." }
        require(sourceCandidates.isNotEmpty() && sourceCandidates.all(String::isNotBlank)) {
            "A resolved Download source requires at least one nonblank ephemeral source candidate."
        }
        require(!providerHashIsVerifiedChecksum) {
            "The current provider hash is rendition identity evidence, not a proven content checksum."
        }
    }
}

sealed interface DownloadSourceFailure {
    data class Transport(val error: RemoteDataError) : DownloadSourceFailure
    data class AccessRestricted(val access: DownloadAccess) : DownloadSourceFailure
    data object RiskVerificationRequired : DownloadSourceFailure
    data object SourceMissing : DownloadSourceFailure
    data class InvalidSource(val detail: String? = null) : DownloadSourceFailure
    data object InvalidResponse : DownloadSourceFailure
    data class ProviderFailure(val detail: String? = null) : DownloadSourceFailure
}

sealed interface DownloadSourceResult {
    data class Success(val descriptor: DownloadSourceDescriptor) : DownloadSourceResult
    data class Failure(val failure: DownloadSourceFailure) : DownloadSourceResult
}

fun interface DownloadSourceRepository {
    suspend fun resolve(request: DownloadRequestIdentity): DownloadSourceResult
}
