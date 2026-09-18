package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.video.remote.defaultKugouVideoRelationRepository
import com.wenking.samoyedmusic.feature.video.remote.defaultKugouVideoSourceRepository

data class VideoRelationBatch(
    val relationsBySong: Map<RemoteCatalogRef, List<SongVideoRelation>>,
    val renditionsByVideo: Map<RemoteCatalogRef, List<VideoRendition>>,
    val videosByRef: Map<RemoteCatalogRef, Video> = emptyMap(),
) {
    fun relationsFor(songRef: RemoteCatalogRef): List<SongVideoRelation> = relationsBySong[songRef].orEmpty()
    fun renditionsFor(videoRef: RemoteCatalogRef): List<VideoRendition> = renditionsByVideo[videoRef].orEmpty()
    fun videoFor(videoRef: RemoteCatalogRef): Video? = videosByRef[videoRef]
}

fun interface VideoRelationRepository {
    suspend fun loadRelations(songRefs: List<RemoteCatalogRef>): RemoteDataResult<VideoRelationBatch>
}

internal fun defaultVideoRelationRepository(): VideoRelationRepository = defaultKugouVideoRelationRepository()

data class ResolvedVideoSource(
    val videoRef: RemoteCatalogRef,
    val rendition: VideoRendition,
    val primaryUrl: String,
    val backupUrls: List<String>,
    val expectedFileSize: Long?,
    val containerFamily: String?,
) {
    init {
        require(videoRef == rendition.videoRef)
        require(primaryUrl.isNotBlank())
        require(backupUrls.all(String::isNotBlank))
        require(expectedFileSize == null || expectedFileSize >= 0L)
    }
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
}

internal fun defaultVideoSourceRepository(): VideoSourceRepository = defaultKugouVideoSourceRepository()
