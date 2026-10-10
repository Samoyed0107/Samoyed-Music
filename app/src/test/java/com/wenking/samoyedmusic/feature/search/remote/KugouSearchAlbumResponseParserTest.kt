package com.wenking.samoyedmusic.feature.search.remote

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

class KugouSearchAlbumResponseParserTest {
    private val parser = KugouSearchAlbumResponseParser()

    @Test
    fun normalSuccess_mapsCanonicalAlbumTruthfulMetadataAndStructuredSingerIdentity() {
        val result = parser.parse(
            envelope(
                total = 1,
                size = 5,
                rows = """{"albumid":960399,"albumname":"魔杰座","title":"魔杰座 - 周杰伦","singer":"周杰伦","singerid":"0","singers":[{"id":3520,"name":"周杰伦"}],"singerids":[3520],"img":"http://imge.kugou.com/stdmusic/240/cover.jpg","publish_time":"2008-10-15","songcount":11}""",
            ),
        ) as RemoteDataResult.Success

        val album = result.value.albums.single()
        val expectedAlbumId = canonical(RemoteCatalogEntityKind.Album, "960399")
        assertEquals(expectedAlbumId, album.id)
        assertEquals("魔杰座", album.title)
        assertEquals("周杰伦", album.artist)
        assertEquals(canonical(RemoteCatalogEntityKind.Artist, "3520"), album.artistRef?.id)
        assertEquals("周杰伦", album.artistRef?.name)
        assertEquals("https://imge.kugou.com/stdmusic/240/cover.jpg", album.artworkUrl)
        assertEquals("2008-10-15", album.releaseLabel)
        assertEquals(11, album.songCount)
        assertEquals(expectedAlbumId, AppDestination.AlbumDetail.albumIdFromRoute(AppDestination.AlbumDetail.routeFor(album.id)))
    }

    @Test
    fun multipleOrNoValidStructuredSinger_neverGuessesSingularArtistRef() {
        val multiple = parser.parse(
            envelope(
                total = 1,
                rows = """{"albumid":"a1","albumname":"Duet","singer":"A、B","singerid":"999","singers":[{"id":"1","name":"A"},{"id":"2","name":"B"}]}""",
            ),
        ) as RemoteDataResult.Success
        assertNull(multiple.value.albums.single().artistRef)

        val none = parser.parse(
            envelope(
                total = 1,
                rows = """{"albumid":"a2","albumname":"Bare","singer":"Display only","singerid":"42","singers":[]}""",
            ),
        ) as RemoteDataResult.Success
        assertEquals("Display only", none.value.albums.single().artist)
        assertNull(none.value.albums.single().artistRef)
    }

    @Test
    fun missingOptionalMetadata_remainsMissingWithoutFabrication() {
        val result = parser.parse(
            envelope(total = 1, rows = """{"albumid":"bare","albumname":"Bare"}"""),
        ) as RemoteDataResult.Success
        val album = result.value.albums.single()
        assertNull(album.artist)
        assertNull(album.artistRef)
        assertNull(album.artworkUrl)
        assertNull(album.releaseLabel)
        assertNull(album.songCount)
        assertNull(album.typeLabel)
    }

    @Test
    fun successfulEmptyAndSizeMismatch_doNotTreatDataSizeAsListCount() {
        val empty = parser.parse(envelope(total = 0, size = 5, rows = "")) as RemoteDataResult.Success
        assertTrue(empty.value.albums.isEmpty())

        val one = parser.parse(
            envelope(total = 1, size = 5, rows = """{"albumid":"one","albumname":"One"}"""),
        ) as RemoteDataResult.Success
        assertEquals(1, one.value.albums.size)
    }

    @Test
    fun providerFailureAndMalformedContradictorySuccess_failTruthfully() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "Parameter Error")),
            parser.parse("""{"status":1,"error_code":152,"error_msg":"Parameter Error"}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse(envelope(total = 0, rows = """{"albumid":"one","albumname":"One"}""")),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("""{"status":1,"error_code":0,"data":{"page":2,"pagesize":30,"from":30,"size":0,"total":0,"lists":[]}}"""),
        )
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse("{broken"))
    }

    @Test
    fun duplicateMappedAlbumIds_failClosed_withoutWeakeningDistinctControls() {
        val invalid = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        listOf(
            """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"albumid":7,"albumname":"A"},{"albumid":"7","albumname":"A"}]}}""",
            """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"albumid":"dup","albumname":"A"},{"albumid":"dup","albumname":"B"}]}}""",
        ).forEach { body -> assertEquals(invalid, parser.parse(body)) }

        val distinct = parser.parse(
            """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"albumid":7,"albumname":"A"},{"albumid":8,"albumname":"B"}]}}""",
        ) as RemoteDataResult.Success
        assertEquals(2, distinct.value.albums.size)
    }

    private fun envelope(total: Int, rows: String, size: Int = if (rows.isBlank()) 0 else 1): String =
        """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":$size,"total":$total,"lists":[${rows}]}}"""

    private fun canonical(kind: RemoteCatalogEntityKind, nativeId: String): String = RemoteCatalogRef(
        provider = RemoteCatalogProvider.Kugou,
        entityKind = kind,
        nativeId = nativeId,
    ).canonicalId()
}
