package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.search.SearchArtistRepository
import com.wenking.samoyedmusic.feature.search.SearchArtistResult
import com.wenking.samoyedmusic.feature.search.SearchArtistResults
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

internal class KugouSearchArtistResponseParser {
    fun parse(body: String, requestedPage: Int = 1): RemoteDataResult<SearchArtistResults> = try {
        val envelope = JsonParser.parseString(body).asJsonObject
        val errorCode = envelope["error_code"].integer()
        val status = envelope["status"].integer()
        if (status == 0 || (errorCode != null && errorCode != 0)) {
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, envelope["error_msg"].text()))
        } else if (status != 1) {
            invalidArtistResponse()
        } else {
            val data = envelope.getAsJsonObject("data")
            val total = data["total"].integer()?.takeIf { it >= 0 }
            val page = data["page"].integer() ?: requestedPage
            val pageSize = data["pagesize"].integer() ?: KUGOU_SEARCH_ARTIST_PAGE_SIZE
            val rows = data.getAsJsonArray("lists")
            if (total == null || page != requestedPage || pageSize !in 1..100 || rows == null) {
                invalidArtistResponse()
            } else {
                val artists = rows.mapNotNull { element ->
                    val row = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    // Read the numeric lexeme directly; author IDs must never pass through Double.
                    val id = row["AuthorId"].scalar()?.takeIf {
                        it.isNotEmpty() && it.all { char -> char in '0'..'9' } && it.any { char -> char != '0' }
                    } ?: return@mapNotNull null
                    val name = row["AuthorName"].text() ?: return@mapNotNull null
                    SearchArtistResult(
                        artist = ArtistRef(
                            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, id).canonicalId(),
                            name,
                        ),
                        artworkUrl = normalizeArtistArtwork(row["Avatar"].text()),
                        followerCount = row["FansNum"].scalar()?.toLongOrNull()?.takeIf { it >= 0 },
                    )
                }.distinctBy { it.artist.id }
                if (rows.size() > 0 && artists.isEmpty()) {
                    invalidArtistResponse()
                } else {
                    RemoteDataResult.Success(SearchArtistResults(
                        artists, total, page, pageSize, rows.size(),
                        from = data["from"].integer()?.takeIf { it >= 0 } ?: (page - 1) * pageSize,
                        size = data["size"].integer()?.takeIf { it >= 0 } ?: rows.size(),
                    ))
                }
            }
        }
    } catch (_: RuntimeException) {
        invalidArtistResponse()
    }
}

private fun JsonElement?.scalar(): String? = this?.takeIf { it.isJsonPrimitive }
    ?.asJsonPrimitive?.takeIf { it.isNumber || it.isString }?.asString?.trim()
private fun JsonElement?.integer(): Int? = scalar()?.toIntOrNull()
private fun JsonElement?.text(): String? = this?.takeIf { it.isJsonPrimitive }
    ?.asJsonPrimitive?.takeIf { it.isString }?.asString?.trim()?.takeIf(String::isNotEmpty)
private fun invalidArtistResponse() = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

private fun normalizeArtistArtwork(raw: String?): String? {
    val url = raw?.replace("{size}", "240")?.toHttpUrlOrNull() ?: return null
    return when {
        url.isHttps -> url.toString()
        url.host == "singerimg.kugou.com" -> url.newBuilder().scheme("https").build().toString()
        else -> null
    }
}

internal class KugouSearchArtistRemoteDataSource(
    private val requestFactory: KugouSearchArtistRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouSearchArtistResponseParser = KugouSearchArtistResponseParser(),
) : SearchArtistRepository {
    override suspend fun searchArtists(query: String, page: Int): RemoteDataResult<SearchArtistResults> =
        when (val response = executeRequest(requestFactory.create(query, page))) {
            is RemoteDataResult.Failure -> response
            is RemoteDataResult.Success -> when (response.value.statusCode) {
                in 200..299 -> parser.parse(response.value.body, page)
                401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
                403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
                404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
                429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
                else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.value.statusCode}"))
            }
        }
}

internal fun defaultKugouSearchArtistRepository(profile: KugouRequestProfile): SearchArtistRepository {
    val client = KugouHttpClient()
    return KugouSearchArtistRemoteDataSource(KugouSearchArtistRequestFactory(profile), client::execute)
}
