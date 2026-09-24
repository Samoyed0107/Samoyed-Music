package com.wenking.samoyedmusic.feature.discover.remote

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouDiscoverAlbumRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.discover.DiscoverAlbumProviderItem
import com.wenking.samoyedmusic.feature.discover.DiscoverAlbumRepository
import okhttp3.Request

private data class KugouDiscoverAlbumEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: KugouDiscoverAlbumRegionsDto?,
    val chn: List<KugouDiscoverAlbumRowDto>?,
    val eur: List<KugouDiscoverAlbumRowDto>?,
    val jpn: List<KugouDiscoverAlbumRowDto>?,
    val kor: List<KugouDiscoverAlbumRowDto>?,
)

private data class KugouDiscoverAlbumRegionsDto(
    val chn: List<KugouDiscoverAlbumRowDto>?,
    val eur: List<KugouDiscoverAlbumRowDto>?,
    val jpn: List<KugouDiscoverAlbumRowDto>?,
    val kor: List<KugouDiscoverAlbumRowDto>?,
)

private data class KugouDiscoverAlbumRowDto(
    val albumid: JsonElement?,
    val albumname: String?,
    val singerid: JsonElement?,
    val singername: String?,
    val publishtime: String?,
    val imgurl: String?,
    val intro: String?,
    val songcount: Int?,
)

internal class KugouDiscoverAlbumResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<List<DiscoverAlbumProviderItem>> {
        val envelope = parseJson<KugouDiscoverAlbumEnvelopeDto>(body) ?: return discoverProviderInvalid()
        envelope.errorCode?.takeIf { it != 0 }?.let { code ->
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(code, envelope.errorMessage?.trim()?.takeIf(String::isNotEmpty)),
            )
        }
        if (envelope.status != 1) return discoverProviderInvalid()

        val regionalLists = listOf(
            envelope.data?.chn ?: envelope.chn,
            envelope.data?.eur ?: envelope.eur,
            envelope.data?.jpn ?: envelope.jpn,
            envelope.data?.kor ?: envelope.kor,
        )
        if (regionalLists.all { it == null }) return discoverProviderInvalid()
        val mapped = ArrayList<DiscoverAlbumProviderItem>()
        for (row in regionalLists.filterNotNull().flatten()) {
            val nativeId = row.albumid.opaqueId() ?: return discoverProviderInvalid()
            val title = row.albumname?.trim()?.takeIf(String::isNotEmpty) ?: return discoverProviderInvalid()
            val songCount = row.songcount?.also { if (it < 0) return discoverProviderInvalid() }
            val artist = row.singername?.trim()?.takeIf(String::isNotEmpty)
            mapped += DiscoverAlbumProviderItem(
                id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, nativeId).canonicalId(),
                title = title,
                artist = artist,
                artistRef = kugouDiscoverArtistRef(row.singerid.opaqueId(), artist),
                artworkUrl = normalizeKugouDiscoverArtwork(row.imgurl),
                releaseLabel = row.publishtime?.trim()?.takeIf(String::isNotEmpty),
                description = row.intro?.trim()?.takeIf(String::isNotEmpty),
                songCount = songCount,
            )
        }
        return RemoteDataResult.Success(mapped)
    }

    private inline fun <reified T> parseJson(body: String): T? = try {
        gson.fromJson(body, T::class.java)
    } catch (_: JsonParseException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

internal class KugouDiscoverAlbumRepository(
    private val requestFactory: KugouDiscoverAlbumRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouDiscoverAlbumResponseParser = KugouDiscoverAlbumResponseParser(),
) : DiscoverAlbumRepository {
    override suspend fun loadAlbums(): RemoteDataResult<List<DiscoverAlbumProviderItem>> =
        when (val transport = executeRequest(requestFactory.create())) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapDiscoverHttpResponse(transport.value, parser::parse)
        }
}

internal fun defaultKugouDiscoverAlbumRepository(): DiscoverAlbumRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouDiscoverAlbumRepository(KugouDiscoverAlbumRequestFactory(context), httpClient::execute)
}

internal fun <T> mapDiscoverHttpResponse(
    response: KugouHttpResponse,
    parse: (String) -> RemoteDataResult<T>,
): RemoteDataResult<T> = when (response.statusCode) {
    in 200..299 -> parse(response.body)
    401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
    403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
    404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
    429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
    else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
}

internal fun JsonElement?.opaqueId(): String? {
    if (this == null || isJsonNull || !isJsonPrimitive) return null
    val primitive = asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) return null
    return primitive.asString.trim().takeIf(String::isNotEmpty)
}

internal fun <T> discoverProviderInvalid(): RemoteDataResult<T> =
    RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
