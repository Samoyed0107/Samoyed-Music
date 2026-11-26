package com.wenking.samoyedmusic.feature.account.albumcollect

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumAuthor
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import org.junit.Assert.*
import org.junit.Test

class LiteAlbumSource2CandidateTest {
    private val albumId = LiteAlbumId.of(789L)
    private fun detail() = LiteAlbumDetail(
        albumId = albumId,
        name = "专辑测试",
        publishDate = null,
        cover = null,
        sizableCover = null,
        intro = null,
        language = null,
        heat = null,
        type = null,
        quality = null,
        authorName = "展示歌手",
        exclusive = null,
        isPublish = null,
        authors = listOf(LiteAlbumAuthor("3520", "原作者")),
        transParam = null,
    )

    @Test
    fun exactNativeAlbumAndSingleVerifiedAuthorBecomeOfflineSource2Proposal() {
        val proposal = requireNotNull(LiteAlbumSource2Candidate.fromQualifiedDetail(albumId, detail()))
        val body = JsonParser.parseString(proposal.proposalBody(7)).asJsonObject
        assertEquals(789L, proposal.nativeAlbumId)
        assertEquals(3520L, proposal.creatorAuthorId)
        assertEquals(2, body["source"].asInt)
        assertEquals(1, body["type"].asInt)
        assertEquals(789L, body["list_create_listid"].asLong)
        assertEquals(3520L, body["list_create_userid"].asLong)
        assertEquals("", body["list_create_gid"].asString)
        assertEquals(0, body["is_pri"].asInt)
        assertEquals(0, body["from_shupinmv"].asInt)
        assertEquals(7L, body["total_ver"].asLong)
        assertFalse(body.has("listid"))
    }

    @Test
    fun collaborationAndMissingCreatorUseUpstreamOmissionInsteadOfGuessingAnAuthor() {
        val baseline = detail()
        for (authors in listOf(null, emptyList(),
            listOf(LiteAlbumAuthor(null, "作者")),
            listOf(LiteAlbumAuthor("0", "作者")),
            listOf(LiteAlbumAuthor("not-id", "作者")),
            listOf(LiteAlbumAuthor("3520", "一"), LiteAlbumAuthor("3521", "二")))) {
            val proposal = requireNotNull(LiteAlbumSource2Candidate.fromQualifiedDetail(albumId,
                baseline.copy(authors = authors)))
            val body = JsonParser.parseString(proposal.proposalBody(7)).asJsonObject
            assertNull(proposal.creatorAuthorId)
            assertFalse(body.has("list_create_userid"))
            assertEquals(789L, body["list_create_listid"].asLong)
            assertEquals(2, body["source"].asInt)
        }
    }

    @Test
    fun repeatedSameNativeAuthorIsNotASecondCreatorAndWrongAlbumStillFails() {
        val baseline = detail()
        val proposal = requireNotNull(LiteAlbumSource2Candidate.fromQualifiedDetail(albumId,
            baseline.copy(authors = listOf(LiteAlbumAuthor("3520", "一"), LiteAlbumAuthor("3520", "一")))))
        assertEquals(3520L, proposal.creatorAuthorId)
        assertNull(LiteAlbumSource2Candidate.fromQualifiedDetail(albumId, baseline.copy(albumId = LiteAlbumId.of(790))))
        assertNull(LiteAlbumSource2Candidate.fromQualifiedDetail(albumId, baseline.copy(name = " ")))
    }
}
