package com.wenking.samoyedmusic.feature.video.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.SongVideoRelationIdentity
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouVideoRelationRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouVideoSourceRequestFactory
import com.wenking.samoyedmusic.feature.video.ResolvedVideoSource
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import okhttp3.Request

internal class KugouVideoRelationResponseParser {
    fun parse(body: String, requestedSongs: List<RemoteCatalogRef>): RemoteDataResult<VideoRelationBatch> {
        val root = parseObject(body) ?: return invalidRemote()
        val errorCode = root.intOrNull("error_code")
        if (errorCode != null && errorCode != 0) {
            return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, root.stringOrNull("errmsg")))
        }
        if (root.intOrNull("status") != 1) return invalidRemote()
        val data = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return invalidRemote()
        if (data.size() > requestedSongs.size) return invalidRemote()

        val relations = linkedMapOf<RemoteCatalogRef, List<SongVideoRelation>>()
        val renditions = linkedMapOf<RemoteCatalogRef, MutableList<VideoRendition>>()
        val videos = linkedMapOf<RemoteCatalogRef, Video>()
        val rawArtworkByRelation = linkedMapOf<SongVideoRelationIdentity, String>()
        requestedSongs.forEachIndexed { songIndex, songRef ->
            val slot = data.getOrNull(songIndex)
            val entries = slot?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: JsonArray()
            val relationsByVideo = linkedMapOf<RemoteCatalogRef, SongVideoRelation>()
            entries.forEachIndexed { providerOrder, element ->
                val item = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@forEachIndexed
                val videoId = item.stringOrNull("video_id") ?: return@forEachIndexed
                val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, videoId)
                val recommendation = item.booleanFlagOrNull("is_recommend")
                val existingRelation = relationsByVideo[videoRef]
                relationsByVideo[videoRef] = if (existingRelation == null) {
                    val relation = SongVideoRelation(
                        songRef = songRef,
                        videoRef = videoRef,
                        isRecommend = recommendation,
                        providerOrder = providerOrder,
                    )
                    item.stringOrNull("hdpic")?.let { hdpic ->
                        rawArtworkByRelation[relation.identity] = hdpic
                    }
                    relation
                } else {
                    existingRelation.copy(
                        isRecommend = mergeRecommendationTruth(existingRelation.isRecommend, recommendation),
                    )
                }
                item.stringOrNull("mv_name")?.let { title ->
                    videos.putIfAbsent(
                        videoRef,
                        Video(
                            remoteRef = videoRef,
                            title = title,
                            durationMs = item.longOrNull("duration")?.takeIf { it >= 0L },
                            artistDisplayNames = item.stringOrNull("singer")?.let(::listOf).orEmpty(),
                        ),
                    )
                }
                parseRenditions(item, videoRef).forEach { rendition ->
                    renditions.getOrPut(videoRef, ::mutableListOf).add(rendition)
                }
            }
            relations[songRef] = relationsByVideo.values.toList()
        }
        return RemoteDataResult.Success(
            VideoRelationBatch(
                relationsBySong = relations,
                renditionsByVideo = renditions.mapValues { (_, values) -> values.distinct() },
                videosByRef = videos,
                rawArtworkByRelation = rawArtworkByRelation,
            ),
        )
    }

    private fun parseRenditions(item: JsonObject, videoRef: RemoteCatalogRef): List<VideoRendition> = buildList {
        parseFamily(item, "h264", "AVC_H264", videoRef, this)
        parseFamily(item, "h265", "HEVC_H265", videoRef, this)
    }

    private fun parseFamily(
        item: JsonObject,
        familyKey: String,
        codec: String,
        videoRef: RemoteCatalogRef,
        output: MutableList<VideoRendition>,
    ) {
        val family = item.get(familyKey)?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return
        for (tier in listOf("qhd", "fhd", "hd", "sd", "ld")) {
            val hash = family.rawNonBlankStringOrNull("${tier}_hash") ?: continue
            output += VideoRendition(
                videoRef = videoRef,
                providerFamily = RemoteCatalogProvider.Kugou,
                codecFamily = codec,
                providerTier = tier,
                width = family.intOrNull("${tier}_width")?.takeIf { it >= 0 },
                height = family.intOrNull("${tier}_height")?.takeIf { it >= 0 },
                bitrate = family.longOrNull("${tier}_bitrate")?.takeIf { it >= 0L },
                filesize = family.longOrNull("${tier}_filesize")?.takeIf { it >= 0L },
                providerHash = hash,
            )
        }
    }
}

private fun mergeRecommendationTruth(first: Boolean?, later: Boolean?): Boolean? = when {
    first == true || later == true -> true
    first == false || later == false -> false
    else -> null
}

internal class KugouVideoRelationRemoteDataSource(
    private val requestFactory: KugouVideoRelationRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouVideoRelationResponseParser = KugouVideoRelationResponseParser(),
) : VideoRelationRepository {
    override suspend fun loadRelations(songRefs: List<RemoteCatalogRef>): RemoteDataResult<VideoRelationBatch> =
        when (val transport = executeRequest(requestFactory.create(songRefs))) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapHttp(transport.value) { parser.parse(it, songRefs) }
        }
}

internal class KugouVideoSourceResponseParser {
    fun parse(body: String, rendition: VideoRendition): VideoSourceResolutionResult {
        val root = parseObject(body) ?: return invalidSource()
        if (root.intOrNull("status") != 1) {
            return VideoSourceResolutionResult.Failure(
                VideoSourceResolutionFailure.SourceUnavailable(
                    providerCode = root.intOrNull("errcode"),
                    providerMessage = root.stringOrNull("error"),
                ),
            )
        }
        val hash = rendition.providerHash?.trim()?.takeIf(String::isNotEmpty) ?: return invalidSource()
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalidSource()
        val item = sequenceOf(hash.lowercase(), hash, hash.uppercase())
            .mapNotNull { key -> data.get(key)?.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .firstOrNull() ?: return invalidSource()
        val primary = item.stringOrNull("downurl") ?: return invalidSource()
        val backups = item.get("backupdownurl")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?.mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty()
        val size = item.longOrNull("filesize")?.takeIf { it >= 0L }
        return VideoSourceResolutionResult.Success(
            ResolvedVideoSource(
                videoRef = rendition.videoRef,
                rendition = rendition,
                primaryUrl = primary,
                backupUrls = backups,
                expectedFileSize = size,
                containerFamily = "mp4",
            ),
        )
    }
}

internal class KugouVideoSourceRemoteDataSource(
    private val requestFactory: KugouVideoSourceRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouVideoSourceResponseParser = KugouVideoSourceResponseParser(),
) : VideoSourceRepository {
    override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult =
        when (val transport = executeRequest(requestFactory.create(rendition))) {
            is RemoteDataResult.Failure -> VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.Transport(transport.error))
            is RemoteDataResult.Success -> when (transport.value.statusCode) {
                in 200..299 -> parser.parse(transport.value.body, rendition)
                401 -> sourceTransportFailure(RemoteDataError.AuthRequired)
                403 -> sourceTransportFailure(RemoteDataError.AccessDenied)
                404 -> sourceTransportFailure(RemoteDataError.NotFound)
                429 -> sourceTransportFailure(RemoteDataError.RateLimited)
                else -> sourceTransportFailure(RemoteDataError.ProviderFailure(transport.value.statusCode, null))
            }
        }
}

internal fun defaultKugouVideoRelationRepository(): VideoRelationRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouVideoRelationRemoteDataSource(KugouVideoRelationRequestFactory(context), httpClient::execute)
}

internal fun defaultKugouVideoSourceRepository(): VideoSourceRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouVideoSourceRemoteDataSource(KugouVideoSourceRequestFactory(context), httpClient::execute)
}

private fun <T> mapHttp(response: KugouHttpResponse, parse: (String) -> RemoteDataResult<T>): RemoteDataResult<T> = when (response.statusCode) {
    in 200..299 -> parse(response.body)
    401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
    403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
    404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
    429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
    else -> RemoteDataResult.Failure(RemoteDataError.ProviderFailure(response.statusCode, null))
}

private fun sourceTransportFailure(error: RemoteDataError) =
    VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.Transport(error))

private fun invalidSource() = VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
private fun <T> invalidRemote(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

private fun parseObject(body: String): JsonObject? = try {
    JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
} catch (_: RuntimeException) {
    null
}

private fun JsonArray.getOrNull(index: Int): JsonElement? = if (index in 0 until size()) get(index) else null
private fun JsonObject.stringOrNull(key: String): String? = try {
    get(key)?.takeUnless(JsonElement::isJsonNull)?.asString?.trim()?.takeIf(String::isNotEmpty)
} catch (_: RuntimeException) { null }
private fun JsonObject.rawNonBlankStringOrNull(key: String): String? = try {
    get(key)?.takeUnless(JsonElement::isJsonNull)?.asString?.takeIf(String::isNotBlank)
} catch (_: RuntimeException) { null }
private fun JsonObject.intOrNull(key: String): Int? = try {
    get(key)?.takeUnless(JsonElement::isJsonNull)?.asInt
} catch (_: RuntimeException) { null }
private fun JsonObject.longOrNull(key: String): Long? = try {
    get(key)?.takeUnless(JsonElement::isJsonNull)?.asLong
} catch (_: RuntimeException) { null }
private fun JsonObject.booleanFlagOrNull(key: String): Boolean? = when (intOrNull(key)) {
    1 -> true
    0 -> false
    else -> null
}
