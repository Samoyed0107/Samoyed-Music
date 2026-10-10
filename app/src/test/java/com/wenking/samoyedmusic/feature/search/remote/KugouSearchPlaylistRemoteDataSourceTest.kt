package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchPlaylistRequestFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouSearchPlaylistRemoteDataSourceTest {
    @Test
    fun repositoryBuildsOneBoundedPageOneRequest_andMapsSuccessfulPayload() = runBlocking {
        var captured: Request? = null
        val repository = repository { request ->
            captured = request
            RemoteDataResult.Success(
                KugouHttpResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":1,"total":1,"lists":[{"gid":"g-1","specialname":"Playlist"}]}}""",
                ),
            )
        }

        val result = repository.searchPlaylists("Q")

        assertTrue(result is RemoteDataResult.Success)
        assertEquals("Q", captured?.url?.queryParameter("keyword"))
        assertEquals("1", captured?.url?.queryParameter("page"))
        assertEquals("30", captured?.url?.queryParameter("pagesize"))
    }

    @Test
    fun transportAndHttpFailuresUseExistingRemoteDataErrors() = runBlocking {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.Timeout),
            repository { RemoteDataResult.Failure(RemoteDataError.Timeout) }.searchPlaylists("Q"),
        )
        mapOf(
            401 to RemoteDataError.AuthRequired,
            403 to RemoteDataError.AccessDenied,
            404 to RemoteDataError.NotFound,
            429 to RemoteDataError.RateLimited,
        ).forEach { (status, error) ->
            assertEquals(
                RemoteDataResult.Failure(error),
                repository { RemoteDataResult.Success(KugouHttpResponse(status, "ignored")) }.searchPlaylists("Q"),
            )
        }
    }

    @Test
    fun duplicateMappedIdsFromHttp200_areTypedInvalidResponse() = runBlocking {
        val result = repository {
            RemoteDataResult.Success(
                KugouHttpResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"gid":"7","specialname":"A"},{"gid":"7","specialname":"B"}]}}""",
                ),
            )
        }.searchPlaylists("Q")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), result)
    }

    private fun repository(
        execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    ) = KugouSearchPlaylistRemoteDataSource(
        requestFactory = KugouSearchPlaylistRequestFactory(
            context = KugouAnonymousContext(mid = "123"),
            clockSeconds = { 1_760_000_000L },
        ),
        executeRequest = execute,
    )
}
