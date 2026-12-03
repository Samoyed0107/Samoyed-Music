package com.wenking.samoyedmusic.core.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef

sealed interface RemotePlaybackSourceIdentity {
    data class CanonicalCatalog(
        val catalogRef: RemoteCatalogRef,
        val albumAudioId: String? = null,
        val albumId: String? = null,
    ) : RemotePlaybackSourceIdentity {
        init { require(catalogRef.entityKind == RemoteCatalogEntityKind.Song) }
    }

    data class KugouProviderNative(
        val albumAudioId: String,
        val albumId: String? = null,
    ) : RemotePlaybackSourceIdentity {
        val provider: RemoteCatalogProvider get() = RemoteCatalogProvider.Kugou

        init {
            require(albumAudioId.toLongOrNull()?.let { it > 0L } == true) {
                "Provider-native Kugou playback identity requires a positive AlbumAudioID."
            }
        }
    }
}

/** Resolution policy travels with the source request, never inferred from quality alone. */
enum class RemotePlaybackQualityIntent { PREFERENCE_WITH_FALLBACK, EXACT_MANUAL }

data class RemotePlaybackSourceRequest(
    val identity: RemotePlaybackSourceIdentity,
    val fileHash: String?,
    val playbackAccess: PlaybackAccess,
    val requestedQuality: AudioQuality? = null,
    val remoteBinding: KugouRemoteBinding? = null,
    val qualityIntent: RemotePlaybackQualityIntent = RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK,
) {
    /** Keeps the pre-B JVM constructor available for frozen independent static probes. */
    constructor(
        identity: RemotePlaybackSourceIdentity,
        fileHash: String?,
        playbackAccess: PlaybackAccess,
        requestedQuality: AudioQuality?,
        remoteBinding: KugouRemoteBinding?,
    ) : this(
        identity = identity,
        fileHash = fileHash,
        playbackAccess = playbackAccess,
        requestedQuality = requestedQuality,
        remoteBinding = remoteBinding,
        qualityIntent = RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK,
    )

    constructor(
        catalogRef: RemoteCatalogRef,
        fileHash: String?,
        playbackAccess: PlaybackAccess,
        requestedQuality: AudioQuality? = null,
        albumAudioId: String? = null,
        albumId: String? = null,
        remoteBinding: KugouRemoteBinding? = null,
        qualityIntent: RemotePlaybackQualityIntent = RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK,
    ) : this(
        identity = RemotePlaybackSourceIdentity.CanonicalCatalog(catalogRef, albumAudioId, albumId),
        fileHash = fileHash,
        playbackAccess = playbackAccess,
        requestedQuality = requestedQuality,
        remoteBinding = remoteBinding,
        qualityIntent = qualityIntent,
    )

    val albumAudioId: String?
        get() = when (val value = identity) {
            is RemotePlaybackSourceIdentity.CanonicalCatalog -> value.albumAudioId
            is RemotePlaybackSourceIdentity.KugouProviderNative -> value.albumAudioId
        }

    val albumId: String?
        get() = when (val value = identity) {
            is RemotePlaybackSourceIdentity.CanonicalCatalog -> value.albumId
            is RemotePlaybackSourceIdentity.KugouProviderNative -> value.albumId
        }
}

data class RemotePlayableSource(
    val uri: String,
    val resolvedQuality: AudioQuality?,
    val favoriteWriteMetadata: RemoteFavoriteWriteMetadata? = null,
    /** Ephemeral authority, never part of Song, queue serialization or durable history. */
    val guard: RemotePlaybackSourceGuard? = null,
)

interface RemotePlaybackSourceGuard {
    val exactUri: String
    fun isCurrent(): Boolean
    /**
     * Called exactly when a deferred source is about to become an active Media3 child.
     * Guards with an admission deadline may promote that admitted source into an active
     * playback lifetime here. Existing guards keep their historical currentness semantics.
     */
    fun activateForPlayback(): Boolean = isCurrent()
    /**
     * Permanently fences the authority when the owning media source/queue occurrence is
     * invalidated. Implementations that do not retain extra authority need no action.
     */
    fun retire() = Unit
}

data class RemoteFavoriteWriteMetadata(
    val providerHash: String,
    val timelenMs: Long,
    val sizeBytes: Long,
    val providerBitrate: Int,
) {
    init {
        require(providerHash.isNotBlank())
        require(timelenMs >= 0L)
        require(sizeBytes > 0L)
        require(providerBitrate >= 0)
    }
}

sealed interface RemotePlaybackSourceFailure {
    data class Transport(
        val error: RemoteDataError,
        /** Set only by a transport that still has the concrete failure evidence. */
        val automaticRecoveryAllowed: Boolean = false,
    ) : RemotePlaybackSourceFailure
    data object DeviceValidationRequired : RemotePlaybackSourceFailure
    data object AuthRequired : RemotePlaybackSourceFailure
    data object VipRequired : RemotePlaybackSourceFailure
    data object AccessDenied : RemotePlaybackSourceFailure
    /**
     * Provider-confirmed catalog source restriction (for example status=2 + BUY/PKG).
     * This is not account/auth denial and must not revoke independently owned personal Cloud media.
     */
    data object CatalogRestricted : RemotePlaybackSourceFailure
    data class Unavailable(val reason: String? = null) : RemotePlaybackSourceFailure
    data object SourceMissing : RemotePlaybackSourceFailure
    data object AuthenticatedFreeListenRequired : RemotePlaybackSourceFailure
    data class InvalidSource(val detail: String? = null) : RemotePlaybackSourceFailure
    data object ResourceRedirect : RemotePlaybackSourceFailure
    data object InvalidResponse : RemotePlaybackSourceFailure
    data class ProtocolFailure(val detail: String? = null) : RemotePlaybackSourceFailure
    data class Unknown(val detail: String? = null) : RemotePlaybackSourceFailure
}

sealed interface RemotePlaybackSourceResult {
    data class Success(val source: RemotePlayableSource) : RemotePlaybackSourceResult
    data class Failure(val failure: RemotePlaybackSourceFailure) : RemotePlaybackSourceResult
}

fun interface RemotePlaybackSourceRepository {
    suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult
}

/** Closed transport proof. Opaque IOException, TLS, protocol errors and cancellation are not proof. */
internal fun Throwable.isTransientRemoteTransportFailure(
    callTimeoutNanos: Long = 0L, elapsedNanos: Long = 0L,
): Boolean {
    var transient = false
    for (cause in generateSequence(this) { it.cause }) {
        when (cause) {
            is javax.net.ssl.SSLException, is java.net.ProtocolException,
            is java.io.EOFException, is java.util.concurrent.CancellationException -> return false
            is java.net.SocketTimeoutException -> transient = true
            is java.io.InterruptedIOException -> {
                // OkHttp 5.4.0 emits this exact outer exception when its call deadline wins.
                // Require the transport's elapsed configured deadline; generic interruption
                // and cancellation remain ineligible, including any nested TLS/protocol cause.
                if (cause === this && cause.message == "timeout" && callTimeoutNanos > 0L &&
                    elapsedNanos >= callTimeoutNanos) transient = true else return false
            }
            is java.net.SocketException, is java.net.UnknownHostException -> transient = true
        }
    }
    return transient
}
