package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal object KugouLitePublicRankWire {
    const val APP_ID = "3116"
    const val CLIENT_VERSION = "11440"
    const val LIST_ENDPOINT = "https://gateway.kugou.com/ocean/v6/rank/list"
    const val INFO_ENDPOINT = "https://gateway.kugou.com/ocean/v6/rank/info"
    const val AUDIO_ENDPOINT = "https://gateway.kugou.com/openapi/kmr/v2/rank/audio"
    const val AUDIO_TID = "369"
    const val DEFAULT_PAGE_SIZE = 30
}

internal data class KugouLitePublicRankRef(
    val rankId: String,
    val rankCid: String? = null,
    val name: String,
    val coverUrl: String? = null,
    val category: String? = null,
    val updateText: String? = null,
) {
    init {
        require(rankId.isNotBlank())
        require(name.isNotBlank())
    }
}

internal data class KugouLitePublicRankInfo(
    val rankId: String,
    val rankCid: String?,
    val name: String?,
    val coverUrl: String?,
    val description: String?,
    val updateText: String?,
)

internal data class KugouLitePublicRankSong(
    val providerAlbumAudioId: String?,
    val providerAudioId: String?,
    val providerAlbumId: String?,
    val providerHash: String?,
    val identityConflict: Boolean,
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationMs: Long?,
) {
    val playbackQualified: Boolean
        get() = !identityConflict &&
            providerAlbumAudioId?.toLongOrNull()?.let { value -> value > 0L } == true &&
            providerHash?.matches(Regex("[0-9A-Fa-f]{32}")) == true
}

internal data class KugouLitePublicRankPage(
    val rankId: String,
    val rankCid: String?,
    val page: Int,
    val pageSize: Int,
    val total: Int?,
    val songs: List<KugouLitePublicRankSong>,
    val endReached: Boolean,
)

internal fun KugouLitePublicRankSong.toPlaybackQueueEntryOrNull(
    rankId: String,
    rankCid: String?,
    ordinal: Int,
): PlaybackQueueEntry? {
    if (!playbackQualified) return null
    val albumAudioId = requireNotNull(providerAlbumAudioId)
    val hash = requireNotNull(providerHash).uppercase()
    val key = buildString {
        append("rank:")
        append(rankId)
        append(":cid:")
        append(rankCid ?: "0")
        append(":ordinal:")
        append(ordinal)
        append(":kugou-album-audio:")
        append(albumAudioId)
        append(":hash:")
        append(hash)
    }
    return PlaybackQueueEntry(
        song = null,
        source = PlaybackQueueSource.ProviderNativeRemote,
        sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
            providerAlbumAudioId = albumAudioId,
            providerAudioId = providerAudioId,
            providerAlbumId = providerAlbumId,
            providerHash = hash,
            rankIdentityKey = key,
        ),
        remoteBinding = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(KugouBackend.LITE),
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, albumAudioId),
        ),
        presentation = PlaybackPresentation(
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artworkUrl,
            durationMs = durationMs,
            playbackAccess = PlaybackAccess.Unresolved,
            artworkSeed = key,
        ),
        rankIdentityKey = key,
    )
}

internal class KugouLitePublicRankRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun rankList(withSongs: Boolean = false): Request {
        val specific = linkedMapOf(
            "plat" to "2",
            "withsong" to if (withSongs) "1" else "0",
            "parentid" to "0",
        )
        return signedGet(KugouLitePublicRankWire.LIST_ENDPOINT, specific)
    }

    fun rankInfo(rankId: String, rankCid: String? = null, zone: String = ""): Request {
        require(rankId.isNotBlank())
        val specific = linkedMapOf(
            "rankid" to rankId,
            "rank_cid" to rankCid?.takeIf(String::isNotBlank).orEmpty().ifBlank { "0" },
            "with_album_img" to "1",
            "zone" to zone,
        )
        return signedGet(KugouLitePublicRankWire.INFO_ENDPOINT, specific)
    }

    fun rankAudio(
        rankId: String,
        rankCid: String? = null,
        page: Int = 1,
        pageSize: Int = KugouLitePublicRankWire.DEFAULT_PAGE_SIZE,
    ): Request {
        require(rankId.isNotBlank())
        require(page >= 1)
        require(pageSize in 1..100)
        val body = gson.toJson(
            KugouLiteRankAudioBody(
                rankId = rankId,
                rankCid = rankCid?.takeIf(String::isNotBlank) ?: "0",
                page = page,
                pagesize = pageSize,
            ),
        )
        val clientTime = clockSeconds().also { value -> require(value >= 0L) }.toString()
        val params = commonParameters(clientTime)
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params, body)
        val url = KugouLitePublicRankWire.AUDIO_ENDPOINT.toHttpUrl().newBuilder().apply {
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(context = context, clientTime = clientTime)
            .header("kg-tid", KugouLitePublicRankWire.AUDIO_TID)
            .build()
    }

    private fun signedGet(endpoint: String, specific: LinkedHashMap<String, String>): Request {
        val clientTime = clockSeconds().also { value -> require(value >= 0L) }.toString()
        val params = commonParameters(clientTime).apply { putAll(specific) }
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)
        val url = endpoint.toHttpUrl().newBuilder().apply {
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        return Request.Builder()
            .url(url)
            .get()
            .kugouAndroidHeaders(context = context, clientTime = clientTime)
            .build()
    }

    private fun commonParameters(clientTime: String): LinkedHashMap<String, String> = linkedMapOf(
        "appid" to KugouLitePublicRankWire.APP_ID,
        "clientver" to KugouLitePublicRankWire.CLIENT_VERSION,
        "clienttime" to clientTime,
        "mid" to context.mid,
        "dfid" to context.dfid,
        "uuid" to context.uuid,
        "userid" to context.userId,
    )
}

private data class KugouLiteRankAudioBody(
    @SerializedName("show_portrait_mv") val showPortraitMv: Int = 1,
    @SerializedName("show_type_total") val showTypeTotal: Int = 1,
    @SerializedName("filter_original_remarks") val filterOriginalRemarks: Int = 1,
    @SerializedName("area_code") val areaCode: Int = 1,
    val pagesize: Int,
    @SerializedName("rank_cid") val rankCid: String,
    val type: Int = 1,
    val page: Int,
    @SerializedName("rank_id") val rankId: String,
)

internal class KugouLitePublicRankParser {
    fun parseRankList(body: String): RemoteDataResult<List<KugouLitePublicRankRef>> {
        val root = parseRoot(body) ?: return invalid()
        providerError(root)?.let { failure -> return failure }
        val data = root.objectMember("data") ?: return invalid()
        val rows = data.arrayMember("info", "list", "rank_list", "ranklist") ?: return invalid()
        val result = rows.mapNotNull { element ->
            val row = element.asObjectOrNull() ?: return@mapNotNull null
            val rankId = row.stringMember("rankid", "rank_id", "id")?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val name = row.stringMember("rankname", "rank_name", "name", "title")?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            KugouLitePublicRankRef(
                rankId = rankId,
                rankCid = row.stringMember("rank_cid", "rankcid", "cid")?.takeIf { value -> value.isNotBlank() && value != "0" },
                name = name,
                coverUrl = row.stringMember("imgurl", "banner7url", "cover", "cover_url")?.takeIf(String::isNotBlank),
                category = row.stringMember("classify", "classify_name", "category")?.takeIf(String::isNotBlank),
                updateText = row.stringMember("update_frequency", "update_time", "update_text")?.takeIf(String::isNotBlank),
            )
        }.distinctBy { rank -> rank.rankId + ":" + rank.rankCid.orEmpty() }
        return RemoteDataResult.Success(result)
    }

    fun parseRankInfo(body: String, expectedRankId: String): RemoteDataResult<KugouLitePublicRankInfo> {
        val root = parseRoot(body) ?: return invalid()
        providerError(root)?.let { failure -> return failure }
        val data = root.objectMember("data") ?: return invalid()
        val info = data.objectMember("info") ?: data
        val rankId = info.stringMember("rankid", "rank_id", "id")?.takeIf(String::isNotBlank) ?: expectedRankId
        if (rankId != expectedRankId) return invalid()
        return RemoteDataResult.Success(
            KugouLitePublicRankInfo(
                rankId = rankId,
                rankCid = info.stringMember("rank_cid", "rankcid", "cid")?.takeIf { value -> value.isNotBlank() && value != "0" },
                name = info.stringMember("rankname", "rank_name", "name", "title")?.takeIf(String::isNotBlank),
                coverUrl = info.stringMember("imgurl", "banner7url", "cover", "cover_url")?.takeIf(String::isNotBlank),
                description = info.stringMember("intro", "description", "desc")?.takeIf(String::isNotBlank),
                updateText = info.stringMember("update_frequency", "update_time", "update_text")?.takeIf(String::isNotBlank),
            ),
        )
    }

    fun parseRankAudio(
        body: String,
        rankId: String,
        requestedRankCid: String?,
        page: Int,
        pageSize: Int,
    ): RemoteDataResult<KugouLitePublicRankPage> {
        val root = parseRoot(body) ?: return invalid()
        providerError(root)?.let { failure -> return failure }
        val data = root.objectMember("data") ?: return invalid()
        val rows = data.arrayMember("songlist", "songs", "list") ?: return invalid()
        val total = data.intMember("total", "total_count", "count")?.takeIf { value -> value >= 0 }
        val responseCid = data.stringMember("rank_cid", "rankcid", "cid")
            ?.takeIf { value -> value.isNotBlank() && value != "0" }
            ?: requestedRankCid?.takeIf(String::isNotBlank)
        val songs = rows.mapNotNull { element -> parseSong(element.asObjectOrNull() ?: return@mapNotNull null) }
        val consumed = ((page - 1) * pageSize) + songs.size
        val endReached = songs.size < pageSize || (total != null && consumed >= total)
        return RemoteDataResult.Success(
            KugouLitePublicRankPage(
                rankId = rankId,
                rankCid = responseCid,
                page = page,
                pageSize = pageSize,
                total = total,
                songs = songs,
                endReached = endReached,
            ),
        )
    }

    private fun parseSong(row: JsonObject): KugouLitePublicRankSong? {
        val title = row.stringMember("songname", "song_name", "audio_name", "name", "filename")
            ?.takeIf(String::isNotBlank) ?: return null
        val deprecatedHash = row.objectMember("deprecated")?.stringMember("hash")?.normalizeHash()
        val audioHash = row.objectMember("audio_info")?.stringMember("hash_128")?.normalizeHash()
        val conflict = deprecatedHash != null && audioHash != null && deprecatedHash != audioHash
        val providerHash = if (conflict) null else deprecatedHash ?: audioHash
        val artist = row.stringMember("singername", "singer_name", "author_name", "artist")
            ?.takeIf(String::isNotBlank)
            ?: row.arrayMember("authors")?.mapNotNull { author ->
                author.asObjectOrNull()?.stringMember("author_name", "name")?.takeIf(String::isNotBlank)
            }?.joinToString(" / ").orEmpty()
        return KugouLitePublicRankSong(
            providerAlbumAudioId = row.positiveId("album_audio_id", "mixsongid"),
            providerAudioId = row.positiveId("audio_id"),
            providerAlbumId = row.positiveId("album_id"),
            providerHash = providerHash,
            identityConflict = conflict,
            title = title,
            artist = artist,
            album = row.stringMember("album_name", "albumname")?.takeIf(String::isNotBlank),
            artworkUrl = row.stringMember("album_img", "album_cover", "sizable_cover", "cover")?.takeIf(String::isNotBlank),
            durationMs = row.longMember("duration", "duration_ms", "timelen")?.takeIf { value -> value >= 0L },
        )
    }

    private fun parseRoot(body: String): JsonObject? = try {
        JsonParser.parseString(body).asObjectOrNull()
    } catch (_: RuntimeException) {
        null
    }

    private fun providerError(root: JsonObject): RemoteDataResult.Failure? {
        val errorCode = root.intMember("error_code", "errorcode")
        if (errorCode != null && errorCode != 0) {
            return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, null))
        }
        val status = root.intMember("status")
        return if (status != null && status != 1) RemoteDataResult.Failure(RemoteDataError.InvalidResponse) else null
    }
}

internal interface LitePublicRankRepository {
    suspend fun loadRankList(): RemoteDataResult<List<KugouLitePublicRankRef>>
    suspend fun loadRankInfo(rank: KugouLitePublicRankRef): RemoteDataResult<KugouLitePublicRankInfo>
    suspend fun loadRankPage(
        rank: KugouLitePublicRankRef,
        page: Int,
        pageSize: Int = KugouLitePublicRankWire.DEFAULT_PAGE_SIZE,
    ): RemoteDataResult<KugouLitePublicRankPage>
}

internal class KugouLitePublicRankRepository(
    private val requestFactory: KugouLitePublicRankRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouLitePublicRankParser = KugouLitePublicRankParser(),
) : LitePublicRankRepository {
    override suspend fun loadRankList(): RemoteDataResult<List<KugouLitePublicRankRef>> =
        executeAndMap(requestFactory.rankList(), parser::parseRankList)

    override suspend fun loadRankInfo(rank: KugouLitePublicRankRef): RemoteDataResult<KugouLitePublicRankInfo> =
        executeAndMap(requestFactory.rankInfo(rank.rankId, rank.rankCid)) { body ->
            parser.parseRankInfo(body, rank.rankId)
        }

    override suspend fun loadRankPage(
        rank: KugouLitePublicRankRef,
        page: Int,
        pageSize: Int,
    ): RemoteDataResult<KugouLitePublicRankPage> =
        executeAndMap(requestFactory.rankAudio(rank.rankId, rank.rankCid, page, pageSize)) { body ->
            parser.parseRankAudio(body, rank.rankId, rank.rankCid, page, pageSize)
        }

    private suspend fun <T> executeAndMap(
        request: Request,
        parse: (String) -> RemoteDataResult<T>,
    ): RemoteDataResult<T> = when (val response = executeRequest(request)) {
        is RemoteDataResult.Failure -> response
        is RemoteDataResult.Success -> when (response.value.statusCode) {
            in 200..299 -> parse(response.value.body)
            401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
            404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
            429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
            else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP " + response.value.statusCode))
        }
    }
}

internal fun defaultKugouLitePublicRankRepository(): KugouLitePublicRankRepository {
    val context = KugouAnonymousContext()
    val client = KugouHttpClient()
    return KugouLitePublicRankRepository(
        requestFactory = KugouLitePublicRankRequestFactory(context),
        executeRequest = client::execute,
    )
}

private fun JsonElement.asObjectOrNull(): JsonObject? =
    runCatching { if (isJsonObject) asJsonObject else null }.getOrNull()

private fun JsonObject.objectMember(vararg names: String): JsonObject? =
    names.firstNotNullOfOrNull { name -> get(name)?.asObjectOrNull() }

private fun JsonObject.arrayMember(vararg names: String): JsonArray? =
    names.firstNotNullOfOrNull { name ->
        runCatching {
            val element = get(name)
            if (element != null && element.isJsonArray) element.asJsonArray else null
        }.getOrNull()
    }

private fun JsonObject.stringMember(vararg names: String): String? =
    names.firstNotNullOfOrNull { name ->
        runCatching {
            val element = get(name) ?: return@runCatching null
            if (element.isJsonNull || element.isJsonObject || element.isJsonArray) null else element.asString.trim()
        }.getOrNull()
    }

private fun JsonObject.longMember(vararg names: String): Long? =
    names.firstNotNullOfOrNull { name ->
        runCatching {
            val element = get(name) ?: return@runCatching null
            when {
                element.isJsonPrimitive && element.asJsonPrimitive.isNumber -> element.asLong
                element.isJsonPrimitive -> element.asString.trim().toLongOrNull()
                else -> null
            }
        }.getOrNull()
    }

private fun JsonObject.intMember(vararg names: String): Int? =
    longMember(*names)?.takeIf { value -> value in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

private fun JsonObject.positiveId(vararg names: String): String? =
    stringMember(*names)?.takeIf { value -> value.toLongOrNull()?.let { parsed -> parsed > 0L } == true }

private fun String.normalizeHash(): String? =
    trim().takeIf { value -> value.matches(Regex("[0-9A-Fa-f]{32}")) }?.uppercase()

private fun <T> invalid(): RemoteDataResult<T> =
    RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
