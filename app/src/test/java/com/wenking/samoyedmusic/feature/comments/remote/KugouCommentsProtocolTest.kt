package com.wenking.samoyedmusic.feature.comments.remote

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.feature.comments.CommentResourceRef
import com.wenking.samoyedmusic.feature.comments.CommentSongLocator
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import com.wenking.samoyedmusic.feature.comments.CommentsTarget
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.Request

class KugouCommentsProtocolTest {
    private val factory = KugouSongCommentsRequestFactory(
        KugouAnonymousContext(mid = "mid", dfid = "dfid", uuid = "uuid"),
        clockSeconds = { 100L },
    )

    @Test
    fun standardAndLiteUseEndpointSpecificProfilesAndNoAuthHeader() {
        val standard = factory.create(target(KugouBackend.STANDARD, CommentSongLocator.MixSongId("101")), 1, 20)
        val lite = factory.create(target(KugouBackend.LITE, CommentSongLocator.MixSongId("101")), 1, 20)

        assertEquals("1005", standard.queryParams()["appid"])
        assertEquals("20489", standard.queryParams()["clientver"])
        assertEquals("3116", lite.queryParams()["appid"])
        assertEquals("11590", lite.queryParams()["clientver"])
        assertEquals("101", standard.queryParams()["mixsongid"])
        assertEquals("101", lite.queryParams()["mixsongid"])
        assertEquals("6", standard.queryParams()["ver"])
        assertEquals("6", lite.queryParams()["ver"])
        assertEquals("1", standard.queryParams()["need_show_image"])
        assertEquals("1", lite.queryParams()["need_show_image"])
        assertEquals("1", standard.queryParams()["show_classify"])
        assertEquals("1", lite.queryParams()["show_hotword_list"])
        assertEquals("0", standard.queryParams()["extdata"])
        assertEquals("0", lite.queryParams()["extdata"])
        for (unsupported in listOf("userid", "kugouid", "clienttoken", "key", "show_weightlist", "show_admin_tags")) {
            assertFalse(standard.queryParams().containsKey(unsupported))
            assertFalse(lite.queryParams().containsKey(unsupported))
        }
        assertFalse(standard.headers.names().any { it.equals("Authorization", ignoreCase = true) })
        assertFalse(lite.headers.names().any { it.equals("Authorization", ignoreCase = true) })
        assertFalse(standard.headers.names().any { it.equals("x-router", ignoreCase = true) })
        assertFalse(lite.headers.names().any { it.equals("x-router", ignoreCase = true) })
        assertNotEquals(standard.queryParams()["signature"], lite.queryParams()["signature"])
        assertEquals("POST", standard.method)
        assertEquals("POST", lite.method)
        assertEquals(0L, standard.body?.contentLength())
        assertEquals(0L, lite.body?.contentLength())
    }

    @Test
    fun albumAudioLocatorSerializesToMixsongidWithoutChangingDomainRole() {
        val target = target(KugouBackend.LITE, CommentSongLocator.AlbumAudioId("202"))
        val request = factory.create(target, 2, 20)
        assertTrue(target.locator is CommentSongLocator.AlbumAudioId)
        assertEquals("202", request.queryParams()["mixsongid"])
        assertEquals("2", request.queryParams()["p"])
    }

    @Test
    fun hotLatestAndFloorUseConfirmedEndpointsAndIdentityTuple() {
        val target = target(KugouBackend.LITE, CommentSongLocator.AlbumAudioId("303"))
        val resource = CommentResourceRef("30303", KugouBackend.LITE)
        val hot = factory.createRanked(target, resource, CommentSortMode.Hot, 1, 20)
        val latest = factory.createRanked(target, resource, CommentSortMode.Latest, 2, 20)
        val floor = factory.createReplies(target, resource, "tid-9", 3, 20)

        assertEquals("/mcomment/r/v1/rank/topliked", hot.url.encodedPath)
        assertEquals("/mcomment/r/v1/rank/newest", latest.url.encodedPath)
        assertEquals("/mcomment/v1/hot_replylist", floor.url.encodedPath)
        assertEquals("30303", hot.queryParams()["childrenid"])
        assertEquals(null, hot.queryParams()["mixsongid"])
        assertEquals("303", floor.queryParams()["mixsongid"])
        assertEquals("30303", floor.queryParams()["childrenid"])
        assertEquals("tid-9", floor.queryParams()["tid"])
        assertEquals(KUGOU_SONG_COMMENT_CODE, floor.queryParams()["code"])
    }

    @Test
    fun parserChecksBusinessEnvelopeAndDoesNotRejectRowRenditionMismatchFields() {
        val parser = KugouSongCommentsResponseParser()
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(10002, null)),
            parser.parse("""{"status":0,"err_code":10002}""", KugouBackend.STANDARD),
        )
        val result = parser.parse(
            """{"status":1,"err_code":0,"childrenid":"40404","count":1,"list":[{"id":"row","album_audio_id":"999999","hash":"DIFFERENT","user_id":"u","user_name":"n","content":"ok","reply_num":2,"like":{"count":3}}]}""",
            KugouBackend.LITE,
        ) as RemoteDataResult.Success<CommentsPage>
        assertEquals("row", result.value.comments.single().key.providerCommentId)
        assertEquals(KugouBackend.LITE, result.value.resource.backend)
        assertEquals("ok", result.value.comments.single().body)
        val numeric = parser.parse(
            """{"status":1,"err_code":0,"childrenid":"40404","count":1,"list":[{"id":123456789,"user_id":456,"user_name":"n","content":"ok","reply_num":0,"like":{"count":0}}]}""",
            KugouBackend.LITE,
        ) as RemoteDataResult.Success<CommentsPage>
        assertEquals("123456789", numeric.value.comments.single().key.providerCommentId)
        assertEquals("456", numeric.value.comments.single().author.providerUserId)
    }

    @Test
    fun floorParserMapsReplyToMetadataAndRejectsWrongResource() {
        val parser = KugouSongCommentsResponseParser()
        val resource = CommentResourceRef("50505", KugouBackend.STANDARD)
        val body = """{"status":1,"err_code":0,"childrenid":"50505","count":1,"list":[{"id":"r1","user_id":"u","user_name":"reply","content":"body","puser_id":"p","puser":"parent","pcontent":"old","like":{"count":4}}]}"""
        val page = (parser.parseReplies(body, KugouBackend.STANDARD, resource, "tid") as RemoteDataResult.Success).value
        assertEquals("parent", page.replies.single().repliedToUserName)
        assertEquals("old", page.replies.single().repliedToContent)

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parseReplies(
                """{"status":1,"err_code":0,"childrenid":"60606","count":0,"list":[]}""",
                KugouBackend.STANDARD,
                resource,
                "tid",
            ),
        )
    }

    private fun Request.queryParams(): Map<String, String> =
        url.queryParameterNames.associateWith { name -> checkNotNull(url.queryParameter(name)) }

    private fun target(backend: KugouBackend, locator: CommentSongLocator) =
        CommentsTarget(backend, locator, PlaybackQueueEntryId("occ-${backend.name}-${locator.value}"))
}
