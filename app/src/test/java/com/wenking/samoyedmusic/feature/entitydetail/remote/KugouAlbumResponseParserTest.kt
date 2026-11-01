package com.wenking.samoyedmusic.feature.entitydetail.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAlbumResponseParserTest {
    private val detailParser = KugouAlbumDetailResponseParser()
    private val songsParser = KugouAlbumSongsResponseParser()

    @Test
    fun detail_normalizesNumberAndStringIds_preservesMultiArtistAndNullableTruth() {
        val numeric = detailParser.parse(
            """{"status":1,"error_code":0,"data":[{"album_id":194920827,"album_name":"见幸福","publish_date":"2026-06-11","sizable_cover":"http://imge.kugou.com/stdmusic/{size}/a.jpg","intro":"真实简介","language":"国语","author_name":"甲、乙","authors":[{"author_id":11,"author_name":"甲"},{"author_id":"22","author_name":"乙"}],"quality":99,"type":"pop"}]}""",
            "194920827",
        ) as RemoteDataResult.Success
        val detail = requireNotNull(numeric.value)
        assertEquals("194920827", detail.nativeId)
        assertEquals("见幸福", detail.title)
        assertEquals("甲、乙", detail.artistDisplay)
        assertEquals(listOf("甲", "乙"), detail.artistRefs.map { it.name })
        assertEquals("https://imge.kugou.com/stdmusic/400/a.jpg", detail.artworkUrl)
        assertEquals("国语", detail.language)

        val stringId = detailParser.parse(
            """{"status":1,"error_code":0,"data":[{"album_id":"194920827","album_name":"Minimal"}]}""",
            "194920827",
        ) as RemoteDataResult.Success
        assertNull(requireNotNull(stringId.value).publishDate)
        assertNull(requireNotNull(stringId.value).artworkUrl)
        assertTrue(requireNotNull(stringId.value).artistRefs.isEmpty())
    }

    @Test
    fun detail_successfulEmptyAndMalformedNonEmpty_areDistinguished() {
        assertNull((detailParser.parse("""{"status":1,"error_code":0,"data":[]}""", "1") as RemoteDataResult.Success).value)
        assertNull((detailParser.parse("""{"status":1,"error_code":0,"data":{}}""", "1") as RemoteDataResult.Success).value)
        val direct = detailParser.parse(
            """{"status":1,"error_code":0,"data":{"album_id":"1","album_name":"Direct"}}""",
            "1",
        ) as RemoteDataResult.Success
        assertEquals("Direct", requireNotNull(direct.value).title)
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            detailParser.parse("""{"status":1,"error_code":0,"data":[{"album_id":1}]}""", "1"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20011, "failed")),
            detailParser.parse("""{"status":0,"error_code":20011,"errmsg":"failed"}""", "1"),
        )
    }

    @Test
    fun songs_useBaseAlbumAudioId_only_hashIsAuxiliary_andExplicitMultiArtistHasNoGuessedPrimary() {
        val result = parseSongs(
            total = 1,
            rows = """{"base":{"album_audio_id":960833630,"audio_name":"时间中央","author_name":"甲、乙"},"audio_id":650833611,"audio_info":{"hash":"HASH","duration":313000},"authors":[{"author_id":11,"author_name":"甲"},{"author_id":22,"author_name":"乙"}],"album_info":{"album_name":"见幸福","sizable_cover":"http://imge.kugou.com/stdmusic/{size}/a.jpg"}}""",
        )
        val evidence = result.songs.single()
        val song = evidence.song
        val expected = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "960833630").canonicalId()
        val forbidden = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "650833611").canonicalId()
        val artist11 = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "11").canonicalId()
        val artist22 = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "22").canonicalId()
        assertEquals(expected, song.id)
        assertFalse(song.id == forbidden)
        assertEquals("HASH", song.hash)
        assertEquals(listOf(artist11, artist22), evidence.artistRefs.map { it.id })
        assertNull(song.artistRef)
        assertEquals("甲、乙", song.artist)
        assertEquals("见幸福", song.album)
        assertEquals("https://imge.kugou.com/stdmusic/400/a.jpg", song.artworkUrl)
        assertEquals(313000L, song.durationMs)
        assertEquals(AudioQuality.Unknown, song.quality)
    }

    @Test
    fun songs_duration_usesAlbumDurationMilliseconds_missingStaysNull_negativeFails_andTimelengthIsNotFallback() {
        val milliseconds = parseSongs(
            total = 1,
            rows = """{"base":{"album_audio_id":"DURATION","audio_name":"Duration"},"audio_info":{"duration":185000}}""",
        )
        assertEquals(185000L, milliseconds.songs.single().song.durationMs)

        val missing = parseSongs(
            total = 1,
            rows = """{"base":{"album_audio_id":"MISSING","audio_name":"Missing"},"audio_info":{"hash":"HASH"}}""",
        )
        assertNull(missing.songs.single().song.durationMs)

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            songsParser.parse(
                """{"status":1,"error_code":0,"data":{"total":1,"data":[{"base":{"album_audio_id":"NEGATIVE","audio_name":"Negative"},"audio_info":{"duration":-1}}]}}""",
                pageSize = 30,
            ),
        )

        val legacyTimelengthOnly = parseSongs(
            total = 1,
            rows = """{"base":{"album_audio_id":"TIMELENGTH","audio_name":"Timelength only"},"audio_info":{"timelength":313000}}""",
        )
        assertNull(legacyTimelengthOnly.songs.single().song.durationMs)
    }

    @Test
    fun songs_artistEvidence_handlesZeroSingleAndMalformedExplicitAuthors_withoutNameGuessing() {
        val result = parseSongs(
            total = 3,
            rows = """{"base":{"album_audio_id":"ZERO","audio_name":"Zero","author_name":"Display Only"}},""" +
                """{"base":{"album_audio_id":"ONE","audio_name":"One","author_name":"单"},"authors":[{"author_id":33,"author_name":"单"}]},""" +
                """{"base":{"album_audio_id":"MIXED","audio_name":"Mixed","author_name":"展示名"},"authors":[{"author_name":"Missing id"},{"author_id":44,"author_name":"Valid"},{"author_id":55}]}""",
        )

        val zero = result.songs[0]
        assertTrue(zero.artistRefs.isEmpty())
        assertNull(zero.song.artistRef)
        assertEquals("Display Only", zero.song.artist)

        val one = result.songs[1]
        val artist33 = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "33").canonicalId()
        assertEquals(listOf(artist33), one.artistRefs.map { it.id })
        assertEquals(artist33, one.song.artistRef?.id)

        val mixed = result.songs[2]
        val artist44 = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "44").canonicalId()
        assertEquals(listOf(artist44), mixed.artistRefs.map { it.id })
        assertEquals(artist44, mixed.song.artistRef?.id)
        assertEquals("展示名", mixed.song.artist)
    }

    @Test
    fun stableRawMembershipFingerprint_ignoresMutableDtoFields_butPreservesOrderAndUnknownRawProgress() {
        val first = parseSongs(
            3,
            """{"base":{"album_audio_id":"A","audio_name":"Old"},"audio_id":1,"audio_info":{"hash":"OLD"}},{"base":{"audio_name":"Unknown old"},"audio_id":999},{"base":{"album_audio_id":"B","audio_name":"B"}}""",
        )
        val changedMetadata = parseSongs(
            3,
            """{"base":{"album_audio_id":"A","audio_name":"New"},"audio_id":777,"audio_info":{"hash":"NEW"}},{"base":{"audio_name":"Unknown new"},"audio_id":111},{"base":{"album_audio_id":"B","audio_name":"B2"}}""",
        )
        val reordered = parseSongs(
            3,
            """{"base":{"album_audio_id":"B","audio_name":"B"}},{"base":{"audio_name":"Unknown"}},{"base":{"album_audio_id":"A","audio_name":"A"}}""",
        )
        assertEquals(first.rawPageFingerprint, changedMetadata.rawPageFingerprint)
        assertFalse(first.rawPageFingerprint == reordered.rawPageFingerprint)
        assertEquals(3, first.rawRowCount)
        assertEquals(2, first.songs.size)
        assertEquals(64, first.rawPageFingerprint.length)
    }

    @Test
    fun songs_malformedUsableRowFailsButIdentitylessRawRowIsSafelySkipped() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            songsParser.parse(
                """{"status":1,"error_code":0,"data":{"total":1,"data":[{"base":{"album_audio_id":"A"}}]}}""",
                30,
            ),
        )
        val identityless = parseSongs(1, """{"base":{"audio_name":"No identity"},"audio_id":123}""")
        assertEquals(1, identityless.rawRowCount)
        assertTrue(identityless.songs.isEmpty())
    }

    private fun parseSongs(total: Int, rows: String): KugouAlbumSongPageEvidence =
        (songsParser.parse(
            """{"status":1,"error_code":0,"data":{"total":$total,"data":[$rows]}}""",
            pageSize = 30,
        ) as RemoteDataResult.Success).value
}
