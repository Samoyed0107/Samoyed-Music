package com.wenking.samoyedmusic.feature.discover.remote

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouDiscoverPlaylistRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.discover.DiscoverPlaylistRecommendation
import com.wenking.samoyedmusic.feature.discover.DiscoverPlaylistRecommendationRepository
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

private data class KugouDiscoverPlaylistEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    val data: KugouDiscoverPlaylistDataDto?,
)

private data class KugouDiscoverPlaylistDataDto(
    @SerializedName("has_next") val hasNext: JsonElement?,
    @SerializedName("special_list") val specialList: List<KugouDiscoverPlaylistItemDto>?,
)

private data class KugouDiscoverPlaylistItemDto(
    @SerializedName("global_collection_id") val globalCollectionId: String?,
    val specialname: String?,
    val imgurl: String?,
    val intro: String?,
    @SerializedName("play_count") val playCount: Long?,
    val nickname: String?,
    val suid: String?,
)

internal class KugouDiscoverPlaylistResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<List<DiscoverPlaylistRecommendation>> {
        val envelope = try {
            gson.fromJson(body, KugouDiscoverPlaylistEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            null
        } catch (_: RuntimeException) {
            null
        } ?: return invalid()

        val errorCode = envelope.errorCode ?: return invalid()
        if (errorCode != 0) {
            return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, null))
        }
        if (envelope.status != 1) return invalid()
        val data = envelope.data ?: return invalid()
        if (data.hasNext == null) return invalid()
        val rows = data.specialList ?: return invalid()
        val mapped = ArrayList<DiscoverPlaylistRecommendation>(rows.size)
        for (row in rows) {
            val nativeId = row.globalCollectionId?.trim()?.takeIf(String::isNotEmpty) ?: continue
            val title = row.specialname?.trim()?.takeIf(String::isNotEmpty) ?: return invalid()
            if (row.playCount != null && row.playCount < 0L) return invalid()
            val canonicalId = RemoteCatalogRef(
                provider = RemoteCatalogProvider.Kugou,
                entityKind = RemoteCatalogEntityKind.Playlist,
                nativeId = nativeId,
            ).canonicalId()
            val description = row.intro?.trim()?.takeIf(String::isNotEmpty)
            mapped += DiscoverPlaylistRecommendation(
                playlist = PlaylistSummary(
                    id = canonicalId,
                    title = title,
                    songCount = null,
                    description = description,
                    origin = PlaylistOrigin.RemoteCatalog,
                    writeOwnership = PlaylistWriteOwnership.ReadOnly,
                ),
                artworkUrl = normalizeKugouDiscoverPlaylistArtwork(row.imgurl),
                creatorName = row.nickname?.trim()?.takeIf(String::isNotEmpty),
                creatorId = row.suid?.trim()?.takeIf(String::isNotEmpty),
                playCount = row.playCount,
            )
        }
        return RemoteDataResult.Success(mapped)
    }
}

internal class KugouDiscoverPlaylistRepository(
    private val requestFactory: KugouDiscoverPlaylistRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouDiscoverPlaylistResponseParser = KugouDiscoverPlaylistResponseParser(),
) : DiscoverPlaylistRecommendationRepository {
    override suspend fun loadRecommendations(): RemoteDataResult<List<DiscoverPlaylistRecommendation>> =
        when (val transport = executeRequest(requestFactory.create())) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapHttpResponse(transport.value)
        }

    private fun mapHttpResponse(response: KugouHttpResponse): RemoteDataResult<List<DiscoverPlaylistRecommendation>> =
        when (response.statusCode) {
            in 200..299 -> parser.parse(response.body)
            401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
            404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
            429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
            else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
        }
}

internal fun defaultKugouDiscoverPlaylistRepository(): DiscoverPlaylistRecommendationRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouDiscoverPlaylistRepository(
        requestFactory = KugouDiscoverPlaylistRequestFactory(context),
        executeRequest = httpClient::execute,
    )
}

private fun normalizeKugouDiscoverPlaylistArtwork(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val sized = source.replace("{size}", "400")
    val url = sized.toHttpUrlOrNull() ?: return null
    return when {
        url.isHttps -> url.toString()
        url.host.equals("imge.kugou.com", ignoreCase = true) -> url.newBuilder().scheme("https").build().toString()
        else -> null
    }
}

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
