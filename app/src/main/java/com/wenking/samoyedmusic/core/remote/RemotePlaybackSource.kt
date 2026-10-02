package com.wenking.samoyedmusic.core.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef

data class RemotePlaybackSourceRequest(
    val catalogRef: RemoteCatalogRef,
    val fileHash: String?,
    val playbackAccess: PlaybackAccess,
    val requestedQuality: AudioQuality? = null,
    val albumAudioId: String? = null,
    val albumId: String? = null,
)

data class RemotePlayableSource(
    val uri: String,
    val resolvedQuality: AudioQuality?,
    val favoriteWriteMetadata: RemoteFavoriteWriteMetadata? = null,
)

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
    data class Transport(val error: RemoteDataError) : RemotePlaybackSourceFailure
    data object DeviceValidationRequired : RemotePlaybackSourceFailure
    data object AuthRequired : RemotePlaybackSourceFailure
    data object VipRequired : RemotePlaybackSourceFailure
    data object AccessDenied : RemotePlaybackSourceFailure
    data class Unavailable(val reason: String? = null) : RemotePlaybackSourceFailure
    data object SourceMissing : RemotePlaybackSourceFailure
    data class InvalidSource(val detail: String? = null) : RemotePlaybackSourceFailure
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
