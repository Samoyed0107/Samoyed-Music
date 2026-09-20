package com.wenking.samoyedmusic.feature.comments.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouCommentsProtocolTest {
    @Test fun anonymousSongRequestUsesFrozenCodeCanonicalMixsongAndNoAuth() {
        val request = KugouSongCommentsRequestFactory(KugouAnonymousContext(mid = "mid", dfid = "dfid", uuid = "uuid"), clockSeconds = { 100L }).create("mix-1", CommentSortMode.Hot, 2, 20)
        assertEquals("POST", request.method)
        assertEquals("/mcomment/v1/cmtlist", request.url.encodedPath)
        assertEquals("mix-1", request.bodyText()["mixsongid"])
        assertEquals(KUGOU_SONG_COMMENT_CODE, request.bodyText()["code"])
        assertEquals("0", request.bodyText()["userid"])
        assertEquals("2", request.bodyText()["p"])
        assertTrue(request.headers.names().none { it.equals("Authorization", true) })
    }

    @Test fun rankedRequestsPreserveProviderHotLatestEndpointsAndOneBasedPaging() {
        val factory = KugouSongCommentsRequestFactory(KugouAnonymousContext(mid = "mid", dfid = "dfid", uuid = "uuid"), clockSeconds = { 100L })
        val hot = factory.createRanked(com.wenking.samoyedmusic.feature.comments.CommentResourceRef("child"), CommentSortMode.Hot, 1, 20)
        val latest = factory.createRanked(com.wenking.samoyedmusic.feature.comments.CommentResourceRef("child"), CommentSortMode.Latest, 2, 20)

        assertEquals("/mcomment/r/v1/rank/topliked", hot.url.encodedPath)
        assertEquals("/mcomment/r/v1/rank/newest", latest.url.encodedPath)
        assertEquals("1", hot.bodyText()["p"])
        assertEquals("2", latest.bodyText()["p"])
        assertEquals("child", hot.bodyText()["childrenid"])
        assertEquals(null, hot.bodyText()["mixsongid"])
    }

    @Test fun parserRejectsBusinessFailureMalformedRowsAndHiddenText() {
        val parser = KugouSongCommentsResponseParser()
        assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(10002, null)), parser.parse("{\"status\":0,\"err_code\":10002}"))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse("not json"))
        val result = parser.parse("{\"status\":1,\"err_code\":0,\"childrenid\":\"c\",\"count\":1,\"list\":[{\"id\":\"x\",\"is_hidden_cmt\":1,\"content\":\"secret\",\"addtime\":\"2026\",\"user_id\":\"u\",\"user_name\":\"n\"}]}") as RemoteDataResult.Success<CommentsPage>
        assertEquals(null, result.value.comments.single().body)
    }

    @Test fun parserMapsRequiredRowMetadataAndDropsOnlyMalformedRows() {
        val result = KugouSongCommentsResponseParser().parse(
            """{"status":1,"err_code":0,"childrenid":"c","count":2,"list":[
                {"id":"valid","user_id":"u","user_name":"name","reply_num":4,"like":{"count":3},"addtime":"now","content":"visible"},
                {"user_id":"broken","content":"missing stable id"}
            ]}""".trimIndent(),
        ) as RemoteDataResult.Success<CommentsPage>

        val row = result.value.comments.single()
        assertEquals("valid", row.key.providerCommentId)
        assertEquals("u", row.author.providerUserId)
        assertEquals("name", row.author.displayName)
        assertEquals(null, row.author.avatarUrl)
        assertEquals(3, row.likeCount)
        assertEquals(4, row.replyCount)
        assertEquals("visible", row.body)
    }

    @Test fun parserRejectsMissingEnvelopeAndAllMalformedNonemptyRows() {
        val parser = KugouSongCommentsResponseParser()

        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse("{\"status\":1,\"err_code\":0}"))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse("{\"status\":1,\"err_code\":0,\"childrenid\":\"c\",\"list\":[{\"content\":\"no id\"}]}"))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse("{\"status\":0,\"err_code\":0,\"childrenid\":\"c\",\"list\":[]}"))
    }

    @Test fun remoteSourceMapsHttp429And5xxWithoutPretendingTheyAreEmpty() = runBlocking {
        val rateLimited = sourceForStatus(429).load("mix", CommentSortMode.Hot, 1, 20)
        val serverFailure = sourceForStatus(503).load("mix", CommentSortMode.Hot, 1, 20)

        assertEquals(RemoteDataResult.Failure(RemoteDataError.RateLimited), rateLimited)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP 503")), serverFailure)
    }

    @Test fun remoteSourceMapsOtherHttpNonSuccessAndExecutesLookupThenRankedSuccess() = runBlocking {
        assertEquals(RemoteDataResult.Failure(RemoteDataError.NotFound), sourceForStatus(404).load("mix", CommentSortMode.Hot, 1, 20))

        val paths = mutableListOf<String>()
        val responses = ArrayDeque(
            listOf(
                """{"status":1,"err_code":0,"childrenid":"child","list":[]}""",
                """{"status":1,"err_code":0,"childrenid":"child","count":1,"list":[{"id":"row","user_id":"u","user_name":"name"}]}""",
            ),
        )
        val source = KugouSongCommentsRemoteSource(
            httpClient = KugouHttpClient(
                OkHttpClient.Builder().addInterceptor { chain ->
                    paths += chain.request().url.encodedPath
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(responses.removeFirst().toResponseBody(null)).build()
                }.build(),
            ),
            factory = KugouSongCommentsRequestFactory(KugouAnonymousContext(mid = "mid", dfid = "dfid", uuid = "uuid"), clockSeconds = { 100L }),
        )

        val result = source.load("mix", CommentSortMode.Hot, 1, 20) as RemoteDataResult.Success<CommentsPage>
        assertEquals(listOf("/mcomment/v1/cmtlist", "/mcomment/r/v1/rank/topliked"), paths)
        assertEquals(listOf("row"), result.value.comments.map { it.key.providerCommentId })
    }

    private fun sourceForStatus(status: Int): KugouSongCommentsRemoteSource = KugouSongCommentsRemoteSource(
        httpClient = KugouHttpClient(
            OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("fixture").body("{}".toResponseBody(null)).build()
            }.build(),
        ),
        factory = KugouSongCommentsRequestFactory(KugouAnonymousContext(mid = "mid", dfid = "dfid", uuid = "uuid"), clockSeconds = { 100L }),
    )
}
