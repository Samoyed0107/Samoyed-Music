package com.wenking.samoyedmusic.feature.video.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouVideoSourceRequestFactory
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRetryReason
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRetryScheduling
import com.wenking.samoyedmusic.feature.video.download.executionRetryPolicy
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouVideoSourceRemoteDataSourceTest {
    @Test
    fun requestUsesSelectedRenditionHashAndFrozenTrackerContract() {
        val rendition = rendition()
        val request = KugouVideoSourceRequestFactory(
            context = KugouAnonymousContext(mid = "mid", uuid = "uuid", dfid = "dfid", userId = "0"),
            clockSeconds = { 1_760_000_000L },
        ).create(rendition)

        assertEquals("/v2/interface/index", request.url.encodedPath)
        assertEquals("trackermv.kugou.com", request.header("x-router"))
        assertEquals(rendition.providerHash, request.url.queryParameter("hash"))
        assertEquals("mp4", request.url.queryParameter("ext"))
        assertEquals("123", request.url.queryParameter("cmd"))
        assertEquals("1", request.url.queryParameter("backupdomain"))
        assertTrue(request.url.queryParameter("key")?.isNotBlank() == true)
        assertTrue(request.url.queryParameter("signature")?.isNotBlank() == true)
    }

    @Test
    fun parserKeepsPrimaryBackupsAndSourceErrorSeparateFromVideoIdentity() {
        val rendition = rendition()
        val success = KugouVideoSourceResponseParser().parse(
            """{"status":1,"data":{"${rendition.providerHash!!.lowercase()}":{"downurl":"http://fsmvpc.tx.kugou.com/a/${rendition.providerHash}.mp4","backupdownurl":["http://fsmvpc.kugou.com/b/${rendition.providerHash}.mp4"],"filesize":62437796}}}""",
            rendition,
        ) as VideoSourceResolutionResult.Success

        assertEquals(rendition.videoRef, success.source.videoRef)
        assertEquals(rendition, success.source.rendition)
        assertEquals(62_437_796L, success.source.expectedFileSize)
        assertEquals(1, success.source.backupUrls.size)
        assertEquals("mp4", success.source.containerFamily)
        assertTrue(success.source.primaryUrl.startsWith("http://fsmvpc.tx.kugou.com/"))

        val missing = KugouVideoSourceResponseParser().parse(
            """{"status":0,"errcode":40002,"error":"Not found"}""",
            rendition,
        )
        assertTrue(missing is VideoSourceResolutionResult.Failure)
        assertTrue((missing as VideoSourceResolutionResult.Failure).reason is VideoSourceResolutionFailure.SourceUnavailable)
    }

    @Test
    fun sourceHttpStatusMappingPreservesTransientServerCodesAsTypedProviderFailures() = runBlocking {
        listOf(500, 502, 503, 504).forEach { status ->
            val result = dataSource(status).resolve(rendition())
            val failure = result as VideoSourceResolutionResult.Failure
            val transport = failure.reason as VideoSourceResolutionFailure.Transport
            val provider = transport.error as RemoteDataError.ProviderFailure
            val policy = failure.reason.executionRetryPolicy()

            assertEquals(status, provider.code)
            assertEquals(VideoDownloadRetryReason.TransientServerFailure, policy?.reason)
            assertEquals(VideoDownloadRetryScheduling.ImmediateEligible, policy?.scheduling)
        }
    }

    @Test
    fun sourceHttpStatusMappingRetainsExplicitAuthAccessNotFoundAndRateLimitTruth() = runBlocking {
        val expected = listOf(
            401 to RemoteDataError.AuthRequired,
            403 to RemoteDataError.AccessDenied,
            404 to RemoteDataError.NotFound,
            429 to RemoteDataError.RateLimited,
        )

        expected.forEach { (status, error) ->
            val result = dataSource(status).resolve(rendition())
            val failure = result as VideoSourceResolutionResult.Failure
            val transport = failure.reason as VideoSourceResolutionFailure.Transport
            assertEquals(error, transport.error)
            val policy = failure.reason.executionRetryPolicy()
            if (status == 429) {
                assertEquals(VideoDownloadRetryReason.RateLimited, policy?.reason)
                assertEquals(VideoDownloadRetryScheduling.DeferredBackoffRequired, policy?.scheduling)
                assertNull(policy?.retryAfterMillis)
            } else {
                assertNull(policy)
            }
        }
    }

    private fun dataSource(statusCode: Int) = KugouVideoSourceRemoteDataSource(
        requestFactory = KugouVideoSourceRequestFactory(KugouAnonymousContext()),
        executeRequest = { RemoteDataResult.Success(KugouHttpResponse(statusCode, "")) },
    )

    private fun rendition() = VideoRendition(
        videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "17737761"),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        providerHash = "BF743B9D631F8E0F920E0B42A3EB3C3C",
    )
}
