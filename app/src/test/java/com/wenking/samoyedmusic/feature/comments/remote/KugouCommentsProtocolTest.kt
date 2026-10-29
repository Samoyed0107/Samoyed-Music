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

class KugouCommentsProtocolTest {
    private val factory = KugouSongCommentsRequestFactory(
        KugouAnonymousContext(mid = "mid", dfid = "dfid", uuid = "uuid"),
        clockSeconds = { 100L },
    )

    @Test
    fun standardAndLiteUseEndpointSpecificProfilesAndNoAuthHeader() {
        val standard = factory.create(target(KugouBackend.STANDARD, CommentSongLocator.MixSongId("101")), 1, 20)
        val lite = factory.create(target(KugouBackend.LITE, CommentSongLocator.MixSongId("101")), 1, 20)

        assertEquals("1005", standard.bodyText()["appid"])
        assertEquals("20489", standard.bodyText()["clientver"])
        assertEquals("3116", lite.bodyText()["appid"])
        assertEquals("11590", lite.bodyText()["clientver"])
        assertEquals("101", standard.bodyText()["mixsongid"])
        assertEquals("101", lite.bodyText()["mixsongid"])
        assertEquals("6", standard.bodyText()["ver"])
        assertEquals("6", lite.bodyText()["ver"])
        assertEquals("1", standard.bodyText()["need_show_image"])
        assertEquals("1", lite.bodyText()["need_show_image"])
        assertEquals("1", standard.bodyText()["show_classify"])
        assertEquals("1", lite.bodyText()["show_hotword_list"])
        assertEquals("0", standard.bodyText()["extdata"])
        assertEquals("0", lite.bodyText()["extdata"])
        for (unsupported in listOf("userid", "kugouid", "clienttoken", "key", "show_weightlist", "show_admin_tags")) {
            assertFalse(standard.bodyText().containsKey(unsupported))
            assertFalse(lite.bodyText().containsKey(unsupported))
        }
        assertFalse(standard.headers.names().any { it.equals("Authorization", ignoreCase = true) })
        assertFalse(lite.headers.names().any { it.equals("Authorization", ignoreCase = true) })
        assertFalse(standard.headers.names().any { it.equals("x-router", ignoreCase = true) })
        assertFalse(lite.headers.names().any { it.equals("x-router", ignoreCase = true) })
        assertNotEquals(standard.bodyText()["signature"], lite.bodyText()["signature"])
    }

    @Test
    fun albumAudioLocatorSerializesToMixsongidWithoutChangingDomainRole() {
        val target = target(KugouBackend.LITE, CommentSongLocator.AlbumAudioId("202"))
        val request = factory.create(target, 2, 20)
        assertTrue(target.locator is CommentSongLocator.AlbumAudioId)
        assertEquals("202", request.bodyText()["mixsongid"])
        assertEquals("2", request.bodyText()["p"])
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
        assertEquals("30303", hot.bodyText()["childrenid"])
        assertEquals(null, hot.bodyText()["mixsongid"])
        assertEquals("303", floor.bodyText()["mixsongid"])
        assertEquals("30303", floor.bodyText()["childrenid"])
        assertEquals("tid-9", floor.bodyText()["tid"])
        assertEquals(KUGOU_SONG_COMMENT_CODE, floor.bodyText()["code"])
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

    private fun target(backend: KugouBackend, locator: CommentSongLocator) =
        CommentsTarget(backend, locator, PlaybackQueueEntryId("occ-${backend.name}-${locator.value}"))
}
