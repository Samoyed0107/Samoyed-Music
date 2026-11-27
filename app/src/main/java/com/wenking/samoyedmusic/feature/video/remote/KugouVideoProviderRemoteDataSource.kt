package com.wenking.samoyedmusic.feature.video.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.SongVideoRelationIdentity
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestSigner
import com.wenking.samoyedmusic.data.remote.kugou.KugouVideoRelationRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouVideoSourceRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.standardSignParamsKey
import com.wenking.samoyedmusic.feature.video.ResolvedVideoSource
import com.wenking.samoyedmusic.feature.video.StandardVideoDetail
import com.wenking.samoyedmusic.feature.video.VideoDetailRepository
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import java.security.MessageDigest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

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
        val primaryCandidate = item.stringOrNull("downurl")
        val backupCandidates = item.get("backupdownurl")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?.mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty()
        val allCandidates = (listOfNotNull(primaryCandidate) + backupCandidates).distinct()
        val primary = allCandidates.firstOrNull() ?: return invalidSource()
        val backups = allCandidates.drop(1)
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

internal class KugouVideoDetailRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(videoRef: RemoteCatalogRef): Request {
        val time = clockSeconds().toString()
        val dfid = context.dfid.trim().takeIf(String::isNotEmpty) ?: "-"
        val uuid = detailMd5Hex(dfid + context.mid)
        val body = """{"appid":$KUGOU_APP_ID,"clientver":$KUGOU_CLIENT_VERSION,"clienttime":$time,"mid":"${context.mid}","uuid":"$uuid","dfid":"$dfid","token":"","key":"${standardSignParamsKey(KUGOU_APP_ID, KUGOU_CLIENT_VERSION, time)}","show_resolution":1,"data":[{"video_id":"${videoRef.nativeId}"}]}"""
        return Request.Builder()
            .url("https://gateway.kugou.com/v1/video?signature=${KugouRequestSigner.sign(emptyMap(), body)}")
            .header("x-router", "kmr.service.kugou.com")
            .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
            .header("mid", context.mid)
            .header("dfid", dfid)
            .header("clienttime", time)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
    }
}

internal class KugouVideoDetailResponseParser {
    fun parse(body: String, videoRef: RemoteCatalogRef): RemoteDataResult<StandardVideoDetail> {
        val root = parseObject(body) ?: return invalidRemote()
        val errorCode = root.intOrNull("error_code") ?: root.intOrNull("errcode")
        if (errorCode != null && errorCode != 0) {
            return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, root.stringOrNull("errmsg")))
        }
        if (root.intOrNull("status") != 1) return invalidRemote()
        val rows = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return invalidRemote()
        val item = rows.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .firstOrNull { it.stringOrNull("video_id") == videoRef.nativeId }
            ?: return RemoteDataResult.Failure(RemoteDataError.NotFound)
        if (item.intOrNull("deleted") == 1 || item.intOrNull("is_publish") == 0) {
            return RemoteDataResult.Failure(RemoteDataError.NotFound)
        }
        val title = item.stringOrNull("video_name") ?: item.stringOrNull("mv_name") ?: return invalidRemote()
        val structuredArtists = item.get("authors")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?.mapNotNull { authorEl ->
                val author = authorEl.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
                val name = author.stringOrNull("author_name") ?: return@mapNotNull null
                val authorId = author.stringOrNull("author_id")?.takeIf { it != "0" }
                    ?: return@mapNotNull null
                ArtistRef(
                    RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, authorId).canonicalId(),
                    name,
                )
            }.orEmpty().distinctBy(ArtistRef::id)
        val displayNames = buildList {
            item.get("authors")?.takeIf(JsonElement::isJsonArray)?.asJsonArray?.forEach { authorEl ->
                authorEl.takeIf(JsonElement::isJsonObject)?.asJsonObject
                    ?.stringOrNull("author_name")?.let(::add)
            }
            if (isEmpty()) {
                (item.stringOrNull("author_name") ?: item.stringOrNull("singer"))?.let(::add)
            }
        }.distinct()
        val durationMs = (item.longOrNull("timelength") ?: item.longOrNull("duration"))?.takeIf { it > 0L }
        val renditions = parseDetailRenditions(item, videoRef).distinct()
        return RemoteDataResult.Success(
            StandardVideoDetail(
                video = Video(
                    remoteRef = videoRef,
                    title = title,
                    durationMs = durationMs,
                    artistRefs = structuredArtists,
                    artistDisplayNames = displayNames,
                ),
                renditionCandidates = renditions,
            ),
        )
    }

    private fun parseDetailRenditions(item: JsonObject, videoRef: RemoteCatalogRef): List<VideoRendition> = buildList {
        val tiers = listOf("qhd", "fhd", "hd", "sd", "ld")
        for (tier in tiers) {
            parseFlatAsset(item, tier, "", "AVC_H264", videoRef, this)
            if (tier != "ld") {
                parseFlatAsset(item, tier, "_265", "HEVC_H265", videoRef, this)
            }
        }
        for ((familyKey, codec) in listOf("h264" to "AVC_H264", "h265" to "HEVC_H265")) {
            val family = item.get(familyKey)?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: continue
            for (tier in tiers) {
                parseFlatAsset(family, tier, "", codec, videoRef, this)
            }
        }
    }

    private fun parseFlatAsset(
        source: JsonObject,
        tier: String,
        suffix: String,
        codec: String,
        videoRef: RemoteCatalogRef,
        output: MutableList<VideoRendition>,
    ) {
        val hash = source.rawNonBlankStringOrNull("${tier}_hash$suffix") ?: return
        output += VideoRendition(
            videoRef = videoRef,
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = codec,
            providerTier = tier,
            width = source.intOrNull("${tier}_width$suffix")?.takeIf { it > 0 },
            height = source.intOrNull("${tier}_height$suffix")?.takeIf { it > 0 },
            bitrate = source.longOrNull("${tier}_bitrate$suffix")?.takeIf { it > 0L },
            filesize = source.longOrNull("${tier}_filesize$suffix")?.takeIf { it > 0L },
            providerHash = hash,
        )
    }
}

internal class KugouVideoDetailRemoteDataSource(
    private val requestFactory: KugouVideoDetailRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouVideoDetailResponseParser = KugouVideoDetailResponseParser(),
) : VideoDetailRepository {
    override suspend fun loadDetail(videoRef: RemoteCatalogRef): RemoteDataResult<StandardVideoDetail> {
        if (videoRef.provider != RemoteCatalogProvider.Kugou || videoRef.entityKind != RemoteCatalogEntityKind.Video) {
            return invalidRemote()
        }
        return when (val transport = executeRequest(requestFactory.create(videoRef))) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapHttp(transport.value) { parser.parse(it, videoRef) }
        }
    }
}

internal fun defaultKugouVideoDetailRepository(): VideoDetailRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouVideoDetailRemoteDataSource(KugouVideoDetailRequestFactory(context), httpClient::execute)
}

private fun detailMd5Hex(value: String): String =
    MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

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
