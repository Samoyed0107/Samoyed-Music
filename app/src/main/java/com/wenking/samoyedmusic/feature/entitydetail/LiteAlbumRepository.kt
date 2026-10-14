package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumLeafRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumRealResponse
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumLeafWire
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumParsed
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongPage
import com.wenking.samoyedmusic.data.remote.kugou.newKugouLiteAlbumAnonymousContext
import java.util.UUID
import okhttp3.Request

internal sealed interface LiteAlbumLoad {
    data class Content(
        val detail: LiteAlbumDetail,
        val songPage: LiteAlbumSongPage,
    ) : LiteAlbumLoad

    data class DetailOnly(
        val detail: LiteAlbumDetail,
        val songListFailure: LiteAlbumFailure,
    ) : LiteAlbumLoad

    data class Unavailable(val reason: String) : LiteAlbumLoad
    data class Error(val failure: LiteAlbumFailure) : LiteAlbumLoad
}

internal sealed interface LiteAlbumFailure {
    data class Transport(val reason: String) : LiteAlbumFailure
    data class Http(val statusCode: Int) : LiteAlbumFailure
    data class Provider(val status: Int?, val errorCode: Int?, val message: String?) : LiteAlbumFailure
    data class InvalidResponse(val reason: String) : LiteAlbumFailure
}

internal fun interface LiteAlbumRepository {
    suspend fun loadAlbum(albumId: LiteAlbumId): LiteAlbumLoad
}

internal class KugouLiteAlbumRepository(
    private val execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val guidSeed: () -> String = { UUID.randomUUID().toString() },
) : LiteAlbumRepository {
    override suspend fun loadAlbum(albumId: LiteAlbumId): LiteAlbumLoad {
        val context = runCatching { newKugouLiteAlbumAnonymousContext(guidSeed()) }
            .getOrElse { return LiteAlbumLoad.Unavailable("Lite Album request context unavailable") }
        // Preserve one accepted anonymous context across Detail -> SongList.
        val requests = KugouLiteAlbumLeafRequestFactory(context)

        val detailResponse = when (val result = execute(requests.detail(albumId))) {
            is RemoteDataResult.Failure ->
                return LiteAlbumLoad.Error(LiteAlbumFailure.Transport(result.error.toString()))
            is RemoteDataResult.Success -> result.value
        }
        val detail = when (
            val parsed = KugouLiteAlbumRealResponse.detail(
                albumId,
                detailResponse.statusCode,
                detailResponse.body,
            )
        ) {
            is LiteAlbumParsed.Success -> parsed.value
            is LiteAlbumParsed.Unavailable -> return LiteAlbumLoad.Unavailable(parsed.reason)
            else -> return LiteAlbumLoad.Error(parsed.toFailure())
        }

        val page = LiteAlbumLeafWire.DEFAULT_PAGE
        val pageSize = LiteAlbumLeafWire.DEFAULT_PAGE_SIZE
        val songResponse = when (val result = execute(requests.songs(albumId, page, pageSize))) {
            is RemoteDataResult.Failure -> return LiteAlbumLoad.DetailOnly(
                detail,
                LiteAlbumFailure.Transport(result.error.toString()),
            )
            is RemoteDataResult.Success -> result.value
        }
        return when (
            val parsed = KugouLiteAlbumRealResponse.songs(
                albumId,
                page,
                pageSize,
                songResponse.statusCode,
                songResponse.body,
            )
        ) {
            is LiteAlbumParsed.Success -> {
                val songPage = parsed.value
                val declaredTotals = listOfNotNull(songPage.rootTotal, songPage.dataTotal)
                val count = songPage.members.size.toLong()
                if (declaredTotals.any { it != count } || count > pageSize.toLong()) {
                    LiteAlbumLoad.DetailOnly(
                        detail,
                        LiteAlbumFailure.InvalidResponse(
                            "Page-1 membership is incomplete or contradictory",
                        ),
                    )
                } else {
                    LiteAlbumLoad.Content(detail, songPage)
                }
            }
            is LiteAlbumParsed.Unavailable -> LiteAlbumLoad.DetailOnly(
                detail,
                LiteAlbumFailure.InvalidResponse(parsed.reason),
            )
            else -> LiteAlbumLoad.DetailOnly(detail, parsed.toFailure())
        }
    }
}

internal fun defaultLiteAlbumRepository(): LiteAlbumRepository {
    val client = KugouHttpClient()
    return KugouLiteAlbumRepository(client::execute)
}

private fun LiteAlbumParsed<*>.toFailure(): LiteAlbumFailure = when (this) {
    is LiteAlbumParsed.HttpError -> LiteAlbumFailure.Http(statusCode)
    is LiteAlbumParsed.ProviderBusinessError -> LiteAlbumFailure.Provider(status, errorCode, message)
    is LiteAlbumParsed.SchemaMismatch -> LiteAlbumFailure.InvalidResponse(reason)
    is LiteAlbumParsed.IdentityMismatch -> LiteAlbumFailure.InvalidResponse("Native album_id mismatch")
    is LiteAlbumParsed.MalformedNativeIdentity ->
        LiteAlbumFailure.InvalidResponse("Malformed native identity at " + path)
    is LiteAlbumParsed.TransportError -> LiteAlbumFailure.Transport(reason)
    is LiteAlbumParsed.Unavailable -> LiteAlbumFailure.InvalidResponse(reason)
    is LiteAlbumParsed.Success<*> -> error("Success is not a failure")
}
