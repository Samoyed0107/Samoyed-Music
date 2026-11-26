package com.wenking.samoyedmusic.feature.entitydetail.remote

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

class KugouArtistResponseParserTest {
    private val detailParser = KugouArtistDetailResponseParser()
    private val songsParser = KugouArtistSongsResponseParser()
    private val albumsParser = KugouArtistAlbumsResponseParser()

    @Test fun malformedOptionalAlbumArtworkDoesNotInvalidateArtistSongs() {
        val result = songsParser.parse(
            """{"status":1,"error_code":0,"data":{"total":2,"songs":[{"album_audio_id":1,"audio_name":"Song","author_name":"Artist","album_id":99,"album_info":[]},{"album_audio_id":2,"audio_name":"Other","author_name":"Artist","album_id":100,"album_info":{"cover":{},"album_name":"Album"}}]}}""", 30,
        ) as RemoteDataResult.Success
        assertEquals(2, result.value.songs.size)
        assertEquals(listOf("99", "100"), result.value.songs.map { it.song.providerAlbumId })
        assertTrue(result.value.songs.all { it.song.artworkUrl == null })
    }

    @Test fun songsRetainActualAlbumInfoCoverWithoutUsingArtistAvatar() {
        val result = songsParser.parse(
            """{"status":1,"error_code":0,"data":{"total":2,"songs":[{"album_audio_id":1,"audio_name":"Song","author_name":"Artist","album_id":99,"album_info":{"album_name":"Album","cover":"http://imge.kugou.com/a/{size}.jpg"}},{"album_audio_id":2,"audio_name":"No Cover","author_name":"Artist","album_id":100}]}}""", 30,
        ) as RemoteDataResult.Success
        assertEquals("https://imge.kugou.com/a/400.jpg", result.value.songs.first().song.artworkUrl)
        assertEquals("Album", result.value.songs.first().song.album)
        assertEquals("99", result.value.songs.first().song.providerAlbumId)
        assertNull(result.value.songs.last().song.artworkUrl)
        assertEquals(2, result.value.songs.size)
    }

    @Test
    fun detail_mapsNumericIdentityAndTruthfulOptionalMetadata() {
        val result = detailParser.parse(
            """{"status":1,"error_code":0,"data":{"author_id":6539,"author_name":"郁可唯","sizable_avatar":"http://singerimg.kugou.com/uploadpic/softhead/{size}/artist.jpg","intro":"真实简介","fansnums":1350827,"song_count":1055,"album_count":123,"mv_count":923}}""",
            "6539",
        ) as RemoteDataResult.Success

        val detail = requireNotNull(result.value)
        assertEquals("6539", detail.nativeId)
        assertEquals("郁可唯", detail.name)
        assertEquals("https://singerimg.kugou.com/uploadpic/softhead/400/artist.jpg", detail.artworkUrl)
        assertEquals("真实简介", detail.introduction)
        assertEquals(1_350_827L, detail.followerCount)
        assertEquals(1055, detail.songCount)
        assertEquals(123, detail.albumCount)
        assertEquals(923, detail.mvCount)
    }

    @Test
    fun detail_stringIdentityMissingOptionalsAndSuccessfulEmptyRemainTruthful() {
        val minimal = detailParser.parse(
            """{"status":1,"error_code":0,"data":{"author_id":"6539","author_name":"Artist"}}""",
            "6539",
        ) as RemoteDataResult.Success
        assertNull(requireNotNull(minimal.value).artworkUrl)
        assertNull(requireNotNull(minimal.value).introduction)
        assertNull(requireNotNull(minimal.value).followerCount)

        val empty = detailParser.parse("""{"status":1,"error_code":0,"data":{}}""", "404") as RemoteDataResult.Success
        assertNull(empty.value)
    }

    @Test
    fun songs_useAlbumAudioIdAsCanonicalIdentityAndNeverAudioId() {
        val result = songsParser.parse(
            """{"status":1,"error_code":0,"data":{"total":1,"songs":[{"album_audio_id":960833630,"audio_id":650833611,"audio_name":"时间中央","author_name":"郁可唯","author_id":6539,"album_id":194920827,"authors":[{"base":{"author_id":6539,"author_name":"郁可唯"}}],"audio_info":{"hash":"HASH","timelength":20000}}]}}""",
            pageSize = 100,
        ) as RemoteDataResult.Success

        val evidence = result.value.songs.single()
        val expectedSong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "960833630").canonicalId()
        val forbiddenAudioId = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "650833611").canonicalId()
        assertEquals(expectedSong, evidence.song.id)
        assertFalse(evidence.song.id == forbiddenAudioId)
        assertEquals("HASH", evidence.song.hash)
        assertEquals(20_000L, evidence.song.durationMs)
        assertEquals(64, result.value.rawPageFingerprint.length)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "194920827").canonicalId(),
            evidence.albumCanonicalId,
        )
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "6539").canonicalId(),
            evidence.song.artistRef?.id,
        )
    }

    @Test
    fun albums_preserveProviderOrderCanonicalIdentityArtworkReleaseAndAuthors() {
        val result = albumsParser.parse(
            """{"status":1,"error_code":0,"total":2,"data":[{"album_id":194920827,"album_name":"见幸福","publish_date":"2026-06-11","sizable_cover":"http://imge.kugou.com/stdmusic/{size}/a.jpg","author_name":"郁可唯","authors":[{"author_id":6539,"author_name":"郁可唯"}],"intro":"A"},{"album_id":"184059531","album_name":"讯号","author_name":"多人"}]}""",
            pageSize = 30,
        ) as RemoteDataResult.Success

        assertEquals(listOf("见幸福", "讯号"), result.value.albums.map { it.title })
        val first = result.value.albums.first()
        assertEquals(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "194920827").canonicalId(), first.id)
        assertEquals("2026-06-11", first.year)
        assertEquals("郁可唯", first.artistName)
        assertEquals("https://imge.kugou.com/stdmusic/400/a.jpg", first.artworkUrl)
        assertEquals("A", first.description)
        assertEquals(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "6539").canonicalId(), first.artistRefs.single().id)
        assertEquals(64, result.value.rawPageFingerprint.length)
    }

    @Test
    fun songRawPageFingerprint_samePrimaryMembershipIgnoresMutableMetadata() {
        val first = songFingerprint(
            total = 1,
            rows = """{"album_audio_id":100,"audio_id":10,"audio_name":"Original","author_name":"Artist A","author_id":1,"authors":[{"author_id":1,"author_name":"Artist A"}],"album_id":50,"audio_info":{"hash":"HASH-A","timelength":1000}}""",
        )
        val changedMetadata = songFingerprint(
            total = 1,
            rows = """{"album_audio_id":100,"audio_id":10,"audio_name":"Renamed","author_name":"Artist B","author_id":2,"authors":[{"author_id":2,"author_name":"Artist B"}],"album_id":99,"audio_info":{"hash":"HASH-B","timelength":9000}}""",
        )

        assertEquals(first, changedMetadata)
    }

    @Test
    fun albumRawPageFingerprint_sameMembershipIgnoresMutableMetadata() {
        val first = albumFingerprint(
            total = 1,
            rows = """{"album_id":100,"album_name":"Original","publish_date":"2026-01-01","sizable_cover":"http://imge.kugou.com/stdmusic/{size}/a.jpg","author_name":"Artist A","authors":[{"author_id":1,"author_name":"Artist A"}],"intro":"Old"}""",
        )
        val changedMetadata = albumFingerprint(
            total = 1,
            rows = """{"album_id":100,"album_name":"Renamed","publish_date":"2030-12-31","sizable_cover":"http://imge.kugou.com/stdmusic/{size}/b.jpg","author_name":"Artist B","authors":[{"author_id":2,"author_name":"Artist B"}],"intro":"New"}""",
        )

        assertEquals(first, changedMetadata)
    }

    @Test
    fun songRawPageFingerprint_primaryAndFallbackMembershipChangesAreDetected() {
        val primaryA = songFingerprint(
            total = 1,
            rows = """{"album_audio_id":100,"audio_name":"Song"}""",
        )
        val primaryB = songFingerprint(
            total = 1,
            rows = """{"album_audio_id":101,"audio_name":"Song"}""",
        )
        val audioFallbackA = songFingerprint(
            total = 1,
            rows = """{"audio_id":200,"audio_name":"Raw","audio_info":{"hash":"HASH-A"}}""",
        )
        val audioFallbackB = songFingerprint(
            total = 1,
            rows = """{"audio_id":201,"audio_name":"Raw","audio_info":{"hash":"HASH-A"}}""",
        )
        val hashFallbackA = songFingerprint(
            total = 1,
            rows = """{"audio_name":"Raw","audio_info":{"hash":"HASH-A"}}""",
        )
        val hashFallbackB = songFingerprint(
            total = 1,
            rows = """{"audio_name":"Raw","audio_info":{"hash":"HASH-B"}}""",
        )

        assertFalse(primaryA == primaryB)
        assertFalse(audioFallbackA == audioFallbackB)
        assertFalse(hashFallbackA == hashFallbackB)
    }

    @Test
    fun albumRawPageFingerprint_membershipIdentityChangeIsDetected() {
        val first = albumFingerprint(
            total = 1,
            rows = """{"album_id":100,"album_name":"Album"}""",
        )
        val changed = albumFingerprint(
            total = 1,
            rows = """{"album_id":101,"album_name":"Album"}""",
        )

        assertFalse(first == changed)
    }

    @Test
    fun rawMembershipFingerprint_preservesOrderAndMultiplicity() {
        val ab = songFingerprint(
            total = 2,
            rows = """{"album_audio_id":"A","audio_name":"A"},{"album_audio_id":"B","audio_name":"B"}""",
        )
        val ba = songFingerprint(
            total = 2,
            rows = """{"album_audio_id":"B","audio_name":"B"},{"album_audio_id":"A","audio_name":"A"}""",
        )
        val aab = songFingerprint(
            total = 3,
            rows = """{"album_audio_id":"A","audio_name":"A"},{"album_audio_id":"A","audio_name":"A2"},{"album_audio_id":"B","audio_name":"B"}""",
        )

        assertFalse(ab == ba)
        assertFalse(aab == ab)
    }

    @Test
    fun rawMembershipFingerprint_unknownRowsParticipateButIgnoreMutableMetadata() {
        val withUnknown = songFingerprint(
            total = 3,
            rows = """{"album_audio_id":"A","audio_name":"A"},{"audio_name":"Unknown old","author_name":"Old","audio_info":{"timelength":1000}},{"album_audio_id":"B","audio_name":"B"}""",
        )
        val changedUnknownMetadata = songFingerprint(
            total = 3,
            rows = """{"album_audio_id":"A","audio_name":"A"},{"audio_name":"Unknown new","author_name":"New","audio_info":{"timelength":9000}},{"album_audio_id":"B","audio_name":"B"}""",
        )
        val withoutUnknown = songFingerprint(
            total = 2,
            rows = """{"album_audio_id":"A","audio_name":"A"},{"album_audio_id":"B","audio_name":"B"}""",
        )
        val unknownFirst = songFingerprint(
            total = 3,
            rows = """{"audio_name":"Unknown"},{"album_audio_id":"A","audio_name":"A"},{"album_audio_id":"B","audio_name":"B"}""",
        )
        val twoUnknowns = songFingerprint(
            total = 4,
            rows = """{"album_audio_id":"A","audio_name":"A"},{"audio_name":"Unknown 1"},{"audio_name":"Unknown 2"},{"album_audio_id":"B","audio_name":"B"}""",
        )
        val albumUnknownOld = albumFingerprint(
            total = 2,
            rows = """{"album_name":"Unknown old"},{"album_id":"A","album_name":"A"}""",
        )
        val albumUnknownNew = albumFingerprint(
            total = 2,
            rows = """{"album_name":"Unknown new","intro":"Changed"},{"album_id":"A","album_name":"A"}""",
        )

        assertEquals(withUnknown, changedUnknownMetadata)
        assertFalse(withUnknown == withoutUnknown)
        assertFalse(withUnknown == unknownFirst)
        assertFalse(withUnknown == twoUnknowns)
        assertEquals(albumUnknownOld, albumUnknownNew)
    }

    @Test
    fun malformedProviderFailuresAndUntrustedArtworkFailOrDegradeTruthfully() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20011, "failed")),
            songsParser.parse("""{"status":0,"error_code":20011,"errmsg":"failed"}""", 100),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            detailParser.parse("{broken", "6539"),
        )
        assertNull(normalizeKugouArtistArtwork("file:///tmp/a.jpg"))
        assertNull(normalizeKugouArtistArtwork("https://example.com/a.jpg"))
        assertTrue(normalizeKugouArtistArtwork("https://imge.kugou.com/stdmusic/{size}/a.jpg")!!.contains("/400/"))
    }

    private fun songFingerprint(total: Int, rows: String): String =
        (songsParser.parse(
            """{"status":1,"error_code":0,"data":{"total":$total,"songs":[$rows]}}""",
            pageSize = 100,
        ) as RemoteDataResult.Success).value.rawPageFingerprint

    private fun albumFingerprint(total: Int, rows: String): String =
        (albumsParser.parse(
            """{"status":1,"error_code":0,"total":$total,"data":[$rows]}""",
            pageSize = 30,
        ) as RemoteDataResult.Success).value.rawPageFingerprint
}
