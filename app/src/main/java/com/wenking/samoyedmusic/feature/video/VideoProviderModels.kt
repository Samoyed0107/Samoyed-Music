package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.SongVideoRelationIdentity
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.video.remote.defaultKugouVideoDetailRepository
import com.wenking.samoyedmusic.feature.video.remote.defaultKugouVideoRelationRepository
import com.wenking.samoyedmusic.feature.video.remote.defaultKugouVideoSourceRepository

data class VideoRelationBatch(
    val relationsBySong: Map<RemoteCatalogRef, List<SongVideoRelation>>,
    val renditionsByVideo: Map<RemoteCatalogRef, List<VideoRendition>>,
    val videosByRef: Map<RemoteCatalogRef, Video> = emptyMap(),
    /** Raw provider artwork evidence keyed by exact Song+Video relation identity. */
    val rawArtworkByRelation: Map<SongVideoRelationIdentity, String> = emptyMap(),
) {
    fun relationsFor(songRef: RemoteCatalogRef): List<SongVideoRelation> = relationsBySong[songRef].orEmpty()

    fun rawArtworkFor(relation: SongVideoRelation): String? = rawArtworkByRelation[relation.identity]

    /** Full provider evidence for consumers that own semantic reconciliation. */
    fun renditionCandidatesFor(videoRef: RemoteCatalogRef): List<VideoRendition> =
        renditionsByVideo[videoRef].orEmpty()

    /** Playback-compatible presentation retaining the provider parser's former trimmed-hash view. */
    fun renditionsFor(videoRef: RemoteCatalogRef): List<VideoRendition> =
        renditionCandidatesFor(videoRef)
            .map { rendition ->
                val trimmedHash = rendition.providerHash?.trim()
                if (trimmedHash == rendition.providerHash) rendition else rendition.copy(providerHash = trimmedHash)
            }
            .distinctBy { rendition ->
                PlaybackRenditionPresentationKey(
                    codecFamily = rendition.codecFamily,
                    providerHash = rendition.providerHash,
                )
            }

    fun videoFor(videoRef: RemoteCatalogRef): Video? = videosByRef[videoRef]
}

private data class PlaybackRenditionPresentationKey(
    val codecFamily: String?,
    val providerHash: String?,
)

fun interface VideoRelationRepository {
    suspend fun loadRelations(songRefs: List<RemoteCatalogRef>): RemoteDataResult<VideoRelationBatch>
}

data class StandardVideoDetail(
    val video: Video,
    val renditionCandidates: List<VideoRendition>,
)

fun interface VideoDetailRepository {
    suspend fun loadDetail(videoRef: RemoteCatalogRef): RemoteDataResult<StandardVideoDetail>
}

internal fun defaultVideoRelationRepository(): VideoRelationRepository = defaultKugouVideoRelationRepository()

internal fun defaultVideoDetailRepository(): VideoDetailRepository = defaultKugouVideoDetailRepository()

data class ResolvedVideoSource(
    val videoRef: RemoteCatalogRef,
    val rendition: VideoRendition,
    val primaryUrl: String,
    val backupUrls: List<String>,
    val expectedFileSize: Long?,
    val containerFamily: String?,
    val remoteTransportPolicy: VideoRemoteTransportPolicy = VideoRemoteTransportPolicy.SharedDefault,
    /** Bound to this response's authority, so a newer session cannot revive an older source. */
    val isCurrentAuthority: () -> Boolean = { true },
) {
    init {
        require(videoRef == rendition.videoRef)
        require(primaryUrl.isNotBlank())
        require(backupUrls.all(String::isNotBlank))
        require(expectedFileSize == null || expectedFileSize >= 0L)
    }
}

/**
 * Transport behavior belongs to source authority, not a global player setting.
 * Standard/shared sources retain their existing behavior; Lite may opt into a stricter executor.
 */
enum class VideoRemoteTransportPolicy {
    SharedDefault,
    LiteZeroRedirectNoCredentials,
}

sealed interface VideoSourceResolutionFailure {
    data class Transport(val error: RemoteDataError) : VideoSourceResolutionFailure
    data class SourceUnavailable(val providerCode: Int?, val providerMessage: String?) : VideoSourceResolutionFailure
    data object InvalidResponse : VideoSourceResolutionFailure
}

sealed interface VideoSourceResolutionResult {
    data class Success(val source: ResolvedVideoSource) : VideoSourceResolutionResult
    data class Failure(val reason: VideoSourceResolutionFailure) : VideoSourceResolutionResult
}

fun interface VideoSourceRepository {
    suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult

    /** Ephemeral execution fence. This capability never enters durable download state. */
    fun isCurrentSourceAuthority(rendition: VideoRendition): Boolean = true
}

internal fun defaultVideoSourceRepository(): VideoSourceRepository = defaultKugouVideoSourceRepository()
