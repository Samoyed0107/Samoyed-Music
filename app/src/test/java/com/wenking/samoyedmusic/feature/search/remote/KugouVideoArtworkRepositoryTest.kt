package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.video.remote.KugouVideoArtworkRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class KugouVideoArtworkRepositoryTest {
    @Test fun providerVerificationHeaderCannotCreateANegativeCacheEntry() = runBlocking {
        var calls = 0
        val repo = KugouVideoArtworkRepository(execute = {
            calls++
            RemoteDataResult.Success(if (calls == 1)
                KugouHttpResponse(200, """{"status":1,"error_code":0,"data":[{"video_id":"1"}]}""", providerVerificationRequired = true)
            else KugouHttpResponse(200, """{"status":1,"error_code":0,"data":[{"video_id":"1","cover":"https://img.example/ok.jpg"}]}"""))
        })
        assertTrue(repo.loadPosters(listOf("1")).isEmpty())
        assertEquals("https://img.example/ok.jpg", repo.loadPosters(listOf("1"))["1"])
        assertEquals(2, calls)
    }

    @Test fun providerRejectionAndMissingStatusNeverPoisonNegativeCache() = runBlocking {
        val responses = ArrayDeque(listOf(
            """{"status":1,"error_code":0,"errcode":20018,"data":[{"video_id":"1"}]}""",
            """{"data":[{"video_id":"1"}]}""",
            """{"status":1,"error_code":0,"data":[{"video_id":"1","cover":"https://img.example/ok.jpg"}]}""",
        ))
        val repo = KugouVideoArtworkRepository(execute = {
            RemoteDataResult.Success(KugouHttpResponse(200, responses.removeFirst()))
        })
        assertTrue(repo.loadPosters(listOf("1")).isEmpty())
        assertTrue(repo.loadPosters(listOf("1")).isEmpty())
        assertEquals("https://img.example/ok.jpg", repo.loadPosters(listOf("1"))["1"])
        assertTrue(responses.isEmpty())
    }

    @Test fun malformedOrUnexpectedRowsDoNotDiscardOtherExactUnambiguousPosters() = runBlocking {
        val repo = KugouVideoArtworkRepository(execute = {
            RemoteDataResult.Success(KugouHttpResponse(200, """{"status":1,"error_code":0,"data":[{"video_id":"999","cover":"https://img.example/wrong.jpg"},{"video_id":"1","cover":"https://img.example/one.jpg"},{"video_id":"2","deleted":{},"cover":"https://img.example/two.jpg"},{"video_id":"3","cover":"https://img.example/three.jpg"},{"video_id":"3","cover":"https://img.example/conflict.jpg"}]}"""))
        })
        assertEquals(mapOf("1" to "https://img.example/one.jpg"), repo.loadPosters(listOf("1", "2", "3")))
    }

    @Test fun transientFailureDoesNotBecomePermanentNoArtwork() = runBlocking {
        var calls = 0
        val repo = KugouVideoArtworkRepository(execute = {
            calls++
            if (calls == 1) RemoteDataResult.Failure(com.wenking.samoyedmusic.core.remote.RemoteDataError.Network)
            else RemoteDataResult.Success(KugouHttpResponse(200, """{"status":1,"error_code":0,"data":[{"video_id":"1","cover":"https://imge.kugou.com/recovered.jpg"}]}"""))
        })
        assertTrue(repo.loadPosters(listOf("1")).isEmpty())
        assertEquals("https://imge.kugou.com/recovered.jpg", repo.loadPosters(listOf("1"))["1"])
        assertEquals(2, calls)
    }

    @Test fun exactDetailIdsAndBoundedBatchDeduplicateAndCache() = runBlocking {
        val calls = mutableListOf<okhttp3.Request>()
        val repo = KugouVideoArtworkRepository(execute = { request ->
            calls += request
            val buffer = okio.Buffer(); request.body!!.writeTo(buffer)
            val body = com.google.gson.JsonParser.parseString(buffer.readUtf8()).asJsonObject
            assertEquals("", body["token"].asString)
            val ids = body["data"].asJsonArray.map { it.asJsonObject["video_id"].asString }
            assertTrue(ids.size <= 20)
            RemoteDataResult.Success(KugouHttpResponse(200, """{"status":1,"error_code":0,"data":[${ids.joinToString(",") { """{"video_id":"$it","hdpic":"relative.jpg","cover":"https://img.example/$it.jpg"}""" }}]}"""))
        })
        val ids = (1..45).map(Int::toString)
        val images = repo.loadPosters(ids + ids)
        assertEquals(3, calls.size)
        assertEquals(45, images.size)
        assertEquals("https://img.example/21.jpg", images["21"])
        assertEquals(images, repo.loadPosters(ids))
        assertEquals(3, calls.size)
    }

    @Test fun exactSuccessfulNoPictureIsCachedButAnUnsupportedFieldCanRecover() = runBlocking {
        var calls = 0
        val repo = KugouVideoArtworkRepository(execute = {
            calls++
            val body = if (calls == 1) """{"status":1,"error_code":0,"data":[{"video_id":"1"},{"video_id":"2","cover":"relative.jpg"}]}"""
            else """{"status":1,"error_code":0,"data":[{"video_id":"2","cover":"https://img.example/ok.jpg"}]}"""
            RemoteDataResult.Success(KugouHttpResponse(200, body))
        })
        assertTrue(repo.loadPosters(listOf("1","2")).isEmpty())
        assertEquals(mapOf("2" to "https://img.example/ok.jpg"), repo.loadPosters(listOf("1","2")))
        assertEquals(2, calls)
    }

    @Test fun mismatchedOrMissingDetailCannotDonateCoverAndFailureIsOptional() = runBlocking {
        val repo = KugouVideoArtworkRepository(execute = {
            RemoteDataResult.Success(KugouHttpResponse(200, """{"status":1,"error_code":0,"data":[{"video_id":"999","cover":"https://img.example/wrong.jpg"}]}"""))
        })
        assertTrue(repo.loadPosters(listOf("1")).isEmpty())
        val failed = KugouVideoArtworkRepository(execute = { RemoteDataResult.Failure(com.wenking.samoyedmusic.core.remote.RemoteDataError.Network) })
        assertTrue(failed.loadPosters(listOf("1")).isEmpty())
    }
}
