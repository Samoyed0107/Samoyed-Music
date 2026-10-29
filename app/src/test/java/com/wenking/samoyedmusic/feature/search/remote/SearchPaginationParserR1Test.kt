package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPaginationParserR1Test {
    @Test
    fun allEightParsers_acceptVerifiedLaterPageMetadata() {
        assertSuccess(KugouSearchResponseParser().parse(envelope(2, 30, 30, standardSong()), 2))
        assertSuccess(KugouSearchAlbumResponseParser().parse(envelope(2, 30, 30, standardAlbum()), 2))
        assertSuccess(KugouSearchPlaylistResponseParser().parse(envelope(2, 30, 30, standardPlaylist()), 2))
        assertSuccess(KugouSearchVideoResponseParser().parse(envelope(2, 30, 30, standardVideo()), 2))

        assertSuccess(KugouLiteSearchResponseParser().parse(envelope(3, 30, 60, liteSong()), 3))
        assertSuccess(KugouLiteAlbumSearchResponseParser().parse(envelope(3, 20, 40, liteAlbum()), 3, 20))
        assertSuccess(KugouLitePlaylistSearchResponseParser().parse(envelope(3, 30, 60, liteZeroPlaylist()), 3))
        assertSuccess(KugouLiteVideoSearchResponseParser().parse(envelope(3, 30, 60, liteVideo()), 3))
    }

    @Test
    fun everyParser_rejectsReturnedPageOffsetOrPageSizeThatDoesNotMatchRequest() {
        val standardBad = envelope(2, 30, 0, standardSong())
        assertInvalid(KugouSearchResponseParser().parse(standardBad, 2))
        assertInvalid(KugouSearchAlbumResponseParser().parse(envelope(1, 30, 30, standardAlbum()), 2))
        assertInvalid(KugouSearchPlaylistResponseParser().parse(envelope(2, 20, 30, standardPlaylist()), 2))
        assertInvalid(KugouSearchVideoResponseParser().parse(envelope(3, 30, 30, standardVideo()), 2))

        assertInvalid(KugouLiteSearchResponseParser().parse(envelope(3, 30, 30, liteSong()), 3))
        assertInvalid(KugouLiteAlbumSearchResponseParser().parse(envelope(3, 30, 40, liteAlbum()), 3, 20))
        assertInvalid(KugouLitePlaylistSearchResponseParser().parse(envelope(2, 30, 60, liteZeroPlaylist()), 3))
        assertInvalid(KugouLiteVideoSearchResponseParser().parse(envelope(3, 20, 60, liteVideo()), 3))
    }

    @Test
    fun strictParsers_distinguishKnownEmptyEndFromProvider149() {
        assertSuccess(KugouSearchResponseParser().parse(envelope(3, 30, 60, null, total = 60), 3))
        assertSuccess(KugouSearchAlbumResponseParser().parse(envelope(3, 30, 60, null, total = 60), 3))
        assertSuccess(KugouSearchPlaylistResponseParser().parse(envelope(3, 30, 60, null, total = 60), 3))
        assertSuccess(KugouSearchVideoResponseParser().parse(envelope(3, 30, 60, null, total = 60), 3))
        assertSuccess(KugouLiteSearchResponseParser().parse(envelope(3, 30, 60, null, total = 60), 3))
        assertSuccess(KugouLiteAlbumSearchResponseParser().parse(envelope(3, 20, 40, null, total = 40), 3, 20))
        assertSuccess(KugouLitePlaylistSearchResponseParser().parse(envelope(3, 30, 60, null, total = 60), 3))
        assertSuccess(KugouLiteVideoSearchResponseParser().parse(envelope(3, 30, 60, null, total = 60), 3))

        val provider149 = """{"status":1,"error_code":149,"error_msg":"out of range"}"""
        val failures = listOf(
            KugouSearchResponseParser().parse(provider149, 2),
            KugouSearchAlbumResponseParser().parse(provider149, 2),
            KugouSearchPlaylistResponseParser().parse(provider149, 2),
            KugouSearchVideoResponseParser().parse(provider149, 2),
            KugouLiteSearchResponseParser().parse(provider149, 2),
            KugouLiteAlbumSearchResponseParser().parse(provider149, 2, 20),
            KugouLitePlaylistSearchResponseParser().parse(provider149, 2),
            KugouLiteVideoSearchResponseParser().parse(provider149, 2),
        )
        failures.forEach { result ->
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.ProviderFailure(149, "out of range")),
                result,
            )
        }
    }

    @Test
    fun litePlaylist_zeroSpecialIdsRemainDistinctDisplayOnlyRowsByGid() {
        val body = envelope(
            page = 3,
            pageSize = 30,
            from = 60,
            rows = """${liteZeroPlaylist("gid-a")},${liteZeroPlaylist("gid-b")}""",
        )
        val parsed = KugouLitePlaylistSearchResponseParser().parse(body, 3) as RemoteDataResult.Success
        val mapped = KugouLitePlaylistSearchAdapter().map(parsed.value)

        assertEquals(2, mapped.playlists.size)
        assertEquals(2, mapped.playlists.map { it.playlist.id }.distinct().size)
        assertEquals(setOf(false), mapped.playlists.map { it.detailActionEnabled }.toSet())
        assertTrue(mapped.playlists.all { it.playlist.id.startsWith("lite-public-search-gid:") })
    }

    @Test
    fun malformedStandardPlaylistRowFailsInsteadOfShrinkingReturnedWindow() {
        assertInvalid(
            KugouSearchPlaylistResponseParser().parse(
                envelope(2, 30, 30, """{"gid":"7","specialname":" "}"""),
                2,
            ),
        )
    }

    private fun envelope(
        page: Int,
        pageSize: Int,
        from: Int,
        rows: String?,
        total: Int = 100,
    ): String = """{"status":1,"error_code":0,"data":{"page":$page,"pagesize":$pageSize,"from":$from,"size":$pageSize,"total":$total,"lists":[${rows.orEmpty()}]}}"""

    private fun standardSong() = """{"MixSongID":"31","OriSongName":"Song","SingerName":"Singer"}"""
    private fun standardAlbum() = """{"albumid":"41","albumname":"Album"}"""
    private fun standardPlaylist() = """{"gid":"51","specialname":"Playlist"}"""
    private fun standardVideo() = """{"MvID":"61","MvName":"Video"}"""
    private fun liteSong() = """{"MixSongID":"71","OriSongName":"Song","SingerName":"Singer"}"""
    private fun liteAlbum() = """{"albumid":"81","albumname":"Album"}"""
    private fun liteZeroPlaylist(gid: String = "gid-91") =
        """{"specialid":0,"gid":"$gid","specialname":"Playlist $gid"}"""
    private fun liteVideo() = """{"MvID":"101","MvName":"Video"}"""

    private fun assertSuccess(result: RemoteDataResult<*>) {
        assertTrue("expected success, got $result", result is RemoteDataResult.Success)
    }

    private fun assertInvalid(result: RemoteDataResult<*>) {
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), result)
    }
}
