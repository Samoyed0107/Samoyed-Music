package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError

/** Download capability is intentionally independent from PlaybackAccess. */
sealed interface DownloadAccess {
    data object Free : DownloadAccess
    data object VipRequired : DownloadAccess
    data object AuthRequired : DownloadAccess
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
    val songRef: RemoteCatalogRef,
    val requestedQuality: AudioQuality,
    providerContentKey: String,
) {
    val providerContentKey: String = providerContentKey.trim().lowercase()

    init {
        require(songRef.entityKind == RemoteCatalogEntityKind.Song) {
            "A Download request requires a canonical Song reference."
        }
        require(requestedQuality.isProviderRequestable) {
            "A Download request requires a provider-requestable quality."
        }
        require(this.providerContentKey.isNotEmpty()) {
            "A Download request requires a stable provider content key."
        }
    }

    val stableId: String
        get() = "${songRef.canonicalId()}|${requestedQuality.name}|$providerContentKey"

    override fun equals(other: Any?): Boolean =
        this === other ||
            other is DownloadRequestIdentity &&
            songRef == other.songRef &&
            requestedQuality == other.requestedQuality &&
            providerContentKey == other.providerContentKey

    override fun hashCode(): Int {
        var result = songRef.hashCode()
        result = 31 * result + requestedQuality.hashCode()
        result = 31 * result + providerContentKey.hashCode()
        return result
    }

    override fun toString(): String =
        "DownloadRequestIdentity(songRef=$songRef, requestedQuality=$requestedQuality, providerContentKey=$providerContentKey)"
}

enum class DownloadContainerFamily {
    Mp3,
    Flac,
    Unknown,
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
    val providerHashIsVerifiedChecksum: Boolean = false,
) {
    init {
        require(requestedQuality == requestIdentity.requestedQuality) {
            "Descriptor requested quality must match Download request identity."
        }
        require(resolvedQuality != AudioQuality.Unknown || providerFallback) {
            "An unknown resolved rendition must remain explicitly fallback/unresolved."
        }
        require(providerRenditionHash.isNotBlank()) { "Resolved provider rendition hash must be nonblank." }
        require(extension.isNotBlank()) { "Resolved extension must be nonblank." }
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
