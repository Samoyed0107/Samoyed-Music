package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchVideoRequestFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouSearchVideoRemoteDataSourceTest {
    @Test
    fun parserMapsMvIdToCanonicalVideo_andNormalizesSearchDurationSeconds() {
        val result = KugouSearchVideoResponseParser().parse(
            """{"status":1,"error_code":0,"data":{"pagesize":30,"page":1,"from":0,"size":1,"total":1,"lists":[{"MvID":17737761,"MvName":"西西里","SingerName":"周杰伦","SingerID":[3520],"Singers":[{"name":"周杰伦","id":3520}],"Duration":233,"Pic":"cover.jpg","MvHash":"0ADF","MixSongID":"855700298"}]}}""",
        )

        val success = result as RemoteDataResult.Success<com.wenking.samoyedmusic.feature.search.SearchVideoResults>
        val item = success.value.videos.single()
        assertEquals(RemoteCatalogProvider.Kugou, item.video.remoteRef.provider)
        assertEquals(RemoteCatalogEntityKind.Video, item.video.remoteRef.entityKind)
        assertEquals("17737761", item.video.providerVideoId)
        assertEquals(233_000L, item.video.durationMs)
        assertEquals("周杰伦", item.video.artistDisplayNames.single())
        assertEquals("3520", RemoteCatalogRef.parseCanonicalId(item.video.artistRefs.single().id)?.nativeId)
        assertEquals("855700298", item.relatedSongRef?.nativeId)
        assertEquals("cover.jpg", item.artworkToken)
        assertEquals("0ADF", item.searchMvHash)
    }

    @Test
    fun malformedRowsAreSkipped_withoutFabricatingVideoIdentity() {
        val result = KugouSearchVideoResponseParser().parse(
            """{"status":1,"error_code":0,"data":{"pagesize":30,"page":1,"from":0,"size":2,"total":2,"lists":[{"MvID":60479,"MvName":"海阔天空","Duration":329},{"MvID":null,"MvName":"broken","Duration":1}]}}""",
        ) as RemoteDataResult.Success<com.wenking.samoyedmusic.feature.search.SearchVideoResults>

        assertEquals(1, result.value.videos.size)
        assertEquals("60479", result.value.videos.single().video.providerVideoId)
        assertNull(result.value.videos.single().relatedSongRef)
    }

    @Test
    fun repositoryUsesFrozenSearchMvEndpointRouterAndTruthfulHttpErrors() = runBlocking {
        var captured: Request? = null
        val repository = KugouSearchVideoRemoteDataSource(
            requestFactory = KugouSearchVideoRequestFactory(
                context = KugouAnonymousContext(mid = "123"),
                clockSeconds = { 1_760_000_000L },
            ),
            executeRequest = { request ->
                captured = request
                RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"pagesize":30,"page":1,"from":0,"size":0,"total":0,"lists":[]}}""",
                    ),
                )
            },
        )

        val success = repository.searchVideos("周杰伦")
        assertTrue(success is RemoteDataResult.Success)
        assertEquals("https", captured?.url?.scheme)
        assertEquals("gateway.kugou.com", captured?.url?.host)
        assertEquals("/v1/search/mv", captured?.url?.encodedPath)
        assertEquals("complexsearch.kugou.com", captured?.header("x-router"))
        assertEquals("周杰伦", captured?.url?.queryParameter("keyword"))
        assertEquals("30", captured?.url?.queryParameter("pagesize"))
        assertTrue(captured?.url?.queryParameter("signature")?.isNotBlank() == true)

        val denied = KugouSearchVideoRemoteDataSource(
            requestFactory = KugouSearchVideoRequestFactory(KugouAnonymousContext(mid = "123")),
            executeRequest = { RemoteDataResult.Success(KugouHttpResponse(403, "ignored")) },
        ).searchVideos("Q")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AccessDenied), denied)
    }
}
