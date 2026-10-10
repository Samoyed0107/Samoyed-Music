package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchAlbumRequestFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouSearchAlbumRemoteDataSourceTest {
    @Test
    fun repositoryBuildsPageOneRequest_andMapsSuccessfulPayload() = runBlocking {
        var captured: Request? = null
        val repository = repository { request ->
            captured = request
            RemoteDataResult.Success(
                KugouHttpResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":1,"total":1,"lists":[{"albumid":"a1","albumname":"Album"}]}}""",
                ),
            )
        }

        val result = repository.searchAlbums("Q")

        assertTrue(result is RemoteDataResult.Success)
        assertEquals("Q", captured?.url?.queryParameter("keyword"))
        assertEquals("1", captured?.url?.queryParameter("page"))
        assertEquals("30", captured?.url?.queryParameter("pagesize"))
    }

    @Test
    fun transportAndHttpFailuresUseExistingRemoteDataErrors() = runBlocking {
        val network = repository { RemoteDataResult.Failure(RemoteDataError.Network) }.searchAlbums("Q")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Network), network)

        val auth = repository { RemoteDataResult.Success(KugouHttpResponse(401, "ignored")) }.searchAlbums("Q")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AuthRequired), auth)
    }

    @Test
    fun duplicateMappedIdsFromHttp200_areTypedInvalidResponse() = runBlocking {
        val result = repository {
            RemoteDataResult.Success(
                KugouHttpResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"albumid":7,"albumname":"A"},{"albumid":"7","albumname":"B"}]}}""",
                ),
            )
        }.searchAlbums("Q")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), result)
    }

    private fun repository(
        execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    ) = KugouSearchAlbumRemoteDataSource(
        requestFactory = KugouSearchAlbumRequestFactory(
            context = KugouAnonymousContext(mid = "123"),
            clockSeconds = { 1_760_000_000L },
        ),
        executeRequest = execute,
    )
}
