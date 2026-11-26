package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteVideoSearchRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.newKugouLiteVideoSearchHttpClient
import com.wenking.samoyedmusic.feature.search.SearchVideoRepository
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchVideoResults
import okhttp3.Request

internal class KugouLiteVideoSearchAdapter {
    fun map(page: KugouLiteVideoSearchPageDto): RemoteDataResult<SearchVideoResults> = try {
        val videos = page.rows.map { row ->
            val durationMs = row.durationSeconds?.let { Math.multiplyExact(it, 1_000L) }
            val ref = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Video,
                row.mvId,
            )
            SearchVideoResult(
                video = Video(
                    remoteRef = ref,
                    title = row.mvName,
                    durationMs = durationMs,
                    artistDisplayNames = listOfNotNull(row.singerName),
                ),
                relatedSongRef = null,
                // Keep raw Pic evidence separate from the optional, source-verified display URL.
                artworkToken = row.picFilename?.takeIf { it.matches(Regex("[A-Za-z0-9._-]+")) },
                relationArtworkUrl = liteSearchMvArtwork(row.picFilename),
                searchMvHash = row.mvHash,
            )
        }
        RemoteDataResult.Success(SearchVideoResults(page.total, videos))
    } catch (_: RuntimeException) {
        RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
    }
}

/**
 * MoeKoeMusic 007d1017 MvGrid.vue resolves numeric Search Pic filenames under mvhdpic.
 * Verified with public exact-row images (117613, 592096, 579265, 758538); no Detail request.
 * Complete URLs retain the existing normalization path and priority. Unknown paths stay absent.
 */
private fun liteSearchMvArtwork(pic: String?): String? {
    normalizeKugouArtwork(pic)?.let { return it }
    if (pic == null || !pic.matches(Regex("[0-9]{14,}\\.jpg"))) return null
    return normalizeKugouArtwork("https://imge.kugou.com/mvhdpic/480/${pic.take(8)}/$pic")
}

/** Injectable transport keeps SEARCH2 independent of shared registry and SEARCH1. */
internal class KugouLiteVideoSearchRemoteDataSource(
    private val requestFactory: KugouLiteVideoSearchRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouLiteVideoSearchResponseParser = KugouLiteVideoSearchResponseParser(),
    private val adapter: KugouLiteVideoSearchAdapter = KugouLiteVideoSearchAdapter(),
) : SearchVideoRepository {
    override suspend fun searchVideos(query: String): RemoteDataResult<SearchVideoResults> = searchVideos(query, 1)

    override suspend fun searchVideos(query: String, page: Int): RemoteDataResult<SearchVideoResults> {
        val request = requestFactory.create(query, page)
        return when (val response = executeRequest(request)) {
            is RemoteDataResult.Failure -> response
            is RemoteDataResult.Success -> when (response.value.statusCode) {
                in 200..299 -> {
                    val parsed = if (page == 1) {
                        parser.parse(response.value.body)
                    } else {
                        parser.parse(response.value.body, page)
                    }
                    when (parsed) {
                        is RemoteDataResult.Failure -> parsed
                        is RemoteDataResult.Success -> adapter.map(parsed.value)
                    }
                }
                401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
                403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
                404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
                429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
                else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.value.statusCode}"))
            }
        }
    }
}

internal fun defaultKugouLiteVideoSearchRepository(): SearchVideoRepository {
    val client = newKugouLiteVideoSearchHttpClient()
    return KugouLiteVideoSearchRemoteDataSource(
        requestFactory = KugouLiteVideoSearchRequestFactory(),
        executeRequest = client::execute,
    )
}
