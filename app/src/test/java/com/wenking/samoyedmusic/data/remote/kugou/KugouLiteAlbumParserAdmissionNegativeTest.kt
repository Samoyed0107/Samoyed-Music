package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Independent admission probe against the production parser.
 * Keeps the exact R1 blocker permanently fail-closed.
 */
class KugouLiteAlbumParserAdmissionNegativeTest {
    private val album = LiteAlbumId.of(960399)
    private fun realFixture(): String =
        requireNotNull(javaClass.classLoader?.getResource("lite-album-real/songlist.json")).readText()

    @Test
    fun acceptedRealFixture_isSuccessWithAllElevenMembers() {
        val result = KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, realFixture())
        assertTrue(result.toString(), result is LiteAlbumParsed.Success)
        assertEquals(11, (result as LiteAlbumParsed.Success).value.members.size)
    }

    @Test
    fun missingRowAlbumIdentity_failsClosed() {
        val root = JsonParser.parseString(realFixture()).asJsonObject
        root.getAsJsonObject("data").getAsJsonArray("songs")[0]
            .asJsonObject.getAsJsonObject("base").remove("album_id")

        val result = KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString())
        assertTrue(
            "Missing Provider native row identity must not produce Success: $result",
            result !is LiteAlbumParsed.Success,
        )
        assertTrue(
            "Missing Provider native row identity must fail as malformed native identity: $result",
            result is LiteAlbumParsed.MalformedNativeIdentity,
        )
    }
}
