package com.wenking.samoyedmusic.feature.account.albumcollect

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumCollectCandidateProtocolTest {
    @Test fun v5Candidate_keepsAlbumCatalogIdentitySeparateFromPlaylistMembership() {
        val body = JsonParser.parseString(
            AlbumCollectV5Candidate(1234, 5678, "Example Album").semanticBody(),
        ).asJsonObject
        assertEquals(1, body["type"].asInt)
        assertEquals(2, body["source"].asInt)
        assertEquals(1234L, body["list_create_listid"].asLong)
        assertEquals(5678L, body["list_create_userid"].asLong)
        assertEquals("", body["list_create_gid"].asString)
    }

    @Test fun v2Candidate_usesMembershipNotCatalogAlbumId() {
        val body = JsonParser.parseString(
            AlbumUncollectV2Candidate(9001, 42, 1).semanticBody(),
        ).asJsonObject
        assertEquals(9001L, body["listid"].asLong)
        assertEquals(42L, body["total_ver"].asLong)
        assertEquals(1, body["type"].asInt)
    }

    @Test fun invalidIDs_areRejectedBeforeAnyWrite() {
        assertTrue(runCatching { AlbumCollectV5Candidate(0, 0, "Album") }.isFailure)
        assertTrue(runCatching { AlbumUncollectV2Candidate(0, 0, 1) }.isFailure)
    }
}
