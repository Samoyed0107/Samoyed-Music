package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouSearchPlaylistResponseParserTest {
    private val parser = KugouSearchPlaylistResponseParser()

    @Test
    fun normalSuccess_mapsGidToCanonicalReadOnlyPlaylistAndPreservesProviderOrder() {
        val firstGid = "collection_3_509004397_35_0"
        val secondGid = "collection_3_2248574973_2_0"
        val result = parser.parse(
            envelope(
                total = 2,
                rows = listOf(
                    row(
                        gid = firstGid,
                        specialId = "special-id-must-not-win",
                        title = "真实歌单 A",
                        creator = "Creator A",
                        creatorId = "42",
                        songCount = 31,
                        playCount = 3_250_000L,
                    ),
                    row(
                        gid = secondGid,
                        specialId = "999999",
                        title = "真实歌单 B",
                        creator = "Creator B",
                        creatorId = "43",
                        songCount = 12,
                        playCount = 198_000L,
                    ),
                ),
            ),
        ) as RemoteDataResult.Success

        assertEquals(listOf("真实歌单 A", "真实歌单 B"), result.value.playlists.map { it.playlist.title })
        val first = result.value.playlists.first()
        val expectedId = canonical(firstGid)
        assertEquals(expectedId, first.playlist.id)
        assertEquals(31, first.playlist.songCount)
        assertEquals("简介", first.playlist.description)
        assertEquals(PlaylistOrigin.RemoteCatalog, first.playlist.origin)
        assertEquals(PlaylistWriteOwnership.ReadOnly, first.playlist.writeOwnership)
        assertEquals("Creator A", first.creator)
        assertEquals("42", first.creatorId)
        assertEquals(3_250_000L, first.playCount)
        assertEquals("https://imge.kugou.com/stdmusic/400/cover.jpg", first.artworkUrl)
        assertEquals(firstGid, requireNotNull(RemoteCatalogRef.parseCanonicalId(first.playlist.id)).nativeId)
        assertEquals(
            expectedId,
            AppDestination.PlaylistDetail.playlistIdFromRoute(AppDestination.PlaylistDetail.routeFor(first.playlist.id)),
        )
        assertTrue(first.playlist.id != canonical("special-id-must-not-win"))
    }

    @Test
    fun optionalMetadataRemainsMissing_andUnsafeArtworkIsNeutralNull() {
        val result = parser.parse(
            envelope(
                total = 1,
                rows = listOf(
                    """{"gid":"g-1","specialname":"Bare","img":"http://evil.example/cover.jpg"}""",
                ),
            ),
        ) as RemoteDataResult.Success

        val item = result.value.playlists.single()
        assertNull(item.playlist.songCount)
        assertNull(item.playlist.description)
        assertNull(item.creator)
        assertNull(item.creatorId)
        assertNull(item.playCount)
        assertNull(item.artworkUrl)
        assertNull(item.artworkIdentity)
    }

    @Test
    fun invalidGidRowsAreDropped_successfulZeroUsableListRemainsSuccessfulEmpty() {
        val mixed = parser.parse(
            envelope(
                total = 2,
                rows = listOf(
                    """{"gid":" ","specialid":"fake","specialname":"No identity"}""",
                    """{"gid":"valid","specialname":"Valid"}""",
                ),
            ),
        ) as RemoteDataResult.Success
        assertEquals(listOf("Valid"), mixed.value.playlists.map { it.playlist.title })

        val empty = parser.parse(
            envelope(
                total = 1,
                rows = listOf("""{"gid":"","specialname":"No identity"}"""),
            ),
        ) as RemoteDataResult.Success
        assertTrue(empty.value.playlists.isEmpty())
    }

    @Test
    fun providerFailureMalformedSuccessAndContradictorySuccessFailTruthfully() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "Parameter Error")),
            parser.parse("""{"status":1,"error_code":152,"error_msg":"Parameter Error"}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("""{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":0,"total":0}}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse(envelope(total = 0, rows = listOf("""{"gid":"g-1","specialname":"One"}"""))),
        )
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse("{broken"))
    }

    @Test
    fun artworkNormalizationMatchesAcceptedKugouTrustBoundary() {
        assertEquals(
            "https://imge.kugou.com/stdmusic/400/cover.jpg",
            normalizeKugouSearchPlaylistArtwork("http://imge.kugou.com/stdmusic/{size}/cover.jpg"),
        )
        assertEquals(
            "https://c1.kgimg.com/custom/150/20220323/20220323195740907735.jpg",
            normalizeKugouSearchPlaylistArtwork(
                "http://c1.kgimg.com/custom/150/20220323/20220323195740907735.jpg",
            ),
        )
        assertEquals(
            "https://c1.kgimg.com/stdmusic/150/20220323/20220323195740907735.jpg",
            normalizeKugouSearchPlaylistArtwork(
                "http://c1.kgimg.com/stdmusic/150/20220323/20220323195740907735.jpg",
            ),
        )
        assertEquals(
            "https://cdn.example.com/cover.jpg",
            normalizeKugouSearchPlaylistArtwork("https://cdn.example.com/cover.jpg"),
        )
        assertNull(normalizeKugouSearchPlaylistArtwork("http://cdn.example.com/cover.jpg"))
        assertNull(normalizeKugouSearchPlaylistArtwork("not-a-url"))
    }

    @Test
    fun duplicateMappedPlaylistIds_failClosed_withoutSilentDeduplication() {
        val invalid = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        listOf(
            """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"gid":"7","specialname":"A"},{"gid":"7","specialname":"A"}]}}""",
            """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"gid":"7","specialname":"A"},{"gid":"7","specialname":"B"}]}}""",
        ).forEach { body -> assertEquals(invalid, parser.parse(body)) }

        val distinct = parser.parse(
            """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"gid":"7","specialname":"A"},{"gid":"8","specialname":"B"}]}}""",
        ) as RemoteDataResult.Success
        assertEquals(2, distinct.value.playlists.size)
    }

    private fun envelope(total: Int, rows: List<String>, size: Int = rows.size): String =
        """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":$size,"total":$total,"lists":[${rows.joinToString()}]}}"""

    private fun row(
        gid: String,
        specialId: String,
        title: String,
        creator: String,
        creatorId: String,
        songCount: Int,
        playCount: Long,
    ): String = """{"gid":"$gid","specialid":"$specialId","specialname":"$title","img":"http://imge.kugou.com/stdmusic/{size}/cover.jpg","intro":"简介","suid":"$creatorId","nickname":"$creator","song_count":$songCount,"play_count":$playCount,"total_play_count":999999999}"""

    private fun canonical(nativeId: String): String = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou,
        RemoteCatalogEntityKind.Playlist,
        nativeId,
    ).canonicalId()
}
