package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchSongResults
import com.wenking.samoyedmusic.feature.search.remoteArtistTargetFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouSearchResponseParserTest {
    private val parser = KugouSearchResponseParser()

    @Test
    fun content_mapsCanonicalIdentityHashArtworkDurationAndUnresolvedAccess() {
        com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics.clearForTesting()
        val result = parser.parse(contentFixture()) as RemoteDataResult.Success<SearchSongResults>
        val songs = result.value.songs
        val first = songs.first()

        assertEquals(384, result.value.totalCount)
        assertEquals(2, songs.size)
        assertEquals("B3A52A7A958BF0AED0EBFBA2E9A818B7", first.song.hash)
        assertEquals("晴天", first.song.title)
        assertEquals("周杰伦", first.song.artist)
        assertEquals("叶惠美", first.song.album)
        assertEquals("32100650", RemoteCatalogRef.parseCanonicalId(first.song.id)?.nativeId)
        assertNull(first.song.providerAlbumAudioId)
        assertEquals("966846", first.song.providerAlbumId)
        assertEquals(269_000L, first.song.durationMs)
        assertEquals("https://imge.kugou.com/stdmusic/400/cover.jpg", first.song.artworkUrl)
        assertEquals(AudioQuality.SuperQuality, first.song.quality)
        assertEquals("SQ", first.qualityLabel)
        assertTrue(first.song.playbackAccess is PlaybackAccess.Unresolved)
        assertTrue(first.song.id.startsWith("remote_kugou_song_"))
        assertTrue(first.song.id.matches(Regex("[A-Za-z0-9_-]+")))
        assertEquals("remote_kugou_artist_MzUyMA", first.song.artistRef?.id)
        assertEquals("周杰伦", first.song.artistRef?.name)
        assertEquals(first.song.artistRef, remoteArtistTargetFor(first))
        assertEquals(
            first.song.hash?.lowercase(),
            com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics
                .snapshotForTesting("32100650")
                ?.searchFileHash,
        )
    }

    @Test
    fun multiSingerRow_preservesDisplayArtistButDoesNotInventSingularArtistTarget() {
        val result = parser.parse(
            """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"size":1,"total":1,"lists":[{"MixSongID":"32100651","SongID":690,"FileHash":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","OriSongName":"合唱曲","FileName":"歌手甲、歌手乙 - 合唱曲","SingerName":"歌手甲、歌手乙","Singers":[{"id":1001,"name":"歌手甲"},{"id":1002,"name":"歌手乙"}],"AlbumID":"966847","AlbumName":"合唱专辑","AlbumImage":"","Image":"","Duration":240,"Bitrate":128000,"trans_param":{"union_cover":""}}]}}""",
        ) as RemoteDataResult.Success<SearchSongResults>

        val row = result.value.songs.single()
        assertEquals("歌手甲、歌手乙", row.song.artist)
        assertNull(row.song.artistRef)
        assertNull(remoteArtistTargetFor(row))
    }

    @Test
    fun songIdCollision_doesNotCollapseDistinctMixSongIds() {
        val songs = (parser.parse(contentFixture()) as RemoteDataResult.Success<SearchSongResults>).value.songs

        assertEquals(2, songs.map { it.song.id }.distinct().size)
        assertFalse(songs[0].song.id == songs[1].song.id)
    }

    @Test
    fun searchMixSongIdentity_doesNotInventProviderAlbumAudioId() {
        val song = (parser.parse(singleSongFixture()) as RemoteDataResult.Success<SearchSongResults>)
            .value.songs.single().song
        val nativeId = RemoteCatalogRef.parseCanonicalId(song.id)?.nativeId

        assertEquals("32100650", nativeId)
        assertNull(song.providerAlbumAudioId)
        assertFalse(nativeId == "689")
    }

    @Test
    fun mixSongIdentity_isStableAcrossReorderedResponses() {
        val first = (parser.parse(contentFixture()) as RemoteDataResult.Success<SearchSongResults>).value.songs
        val reordered = (
            parser.parse(contentFixture(reversed = true)) as RemoteDataResult.Success<SearchSongResults>
        ).value.songs

        assertEquals(
            first.associate { it.song.title to it.song.id },
            reordered.associate { it.song.title to it.song.id },
        )
    }

    @Test
    fun missingOptionalQualityObjects_areToleratedWithoutInventedBadge() {
        val result = parser.parse(singleSongFixture(includeQuality = false)) as RemoteDataResult.Success<SearchSongResults>
        val song = result.value.songs.single()

        assertEquals(AudioQuality.Standard, song.song.quality)
        assertNull(song.qualityLabel)
    }

    @Test
    fun absentOrZeroAlbumId_remainsUnavailablePlaybackMetadata() {
        val absent = parser.parse(singleSongFixture().replace("\"AlbumID\":\"966846\",", ""))
            as RemoteDataResult.Success<SearchSongResults>
        val zero = parser.parse(singleSongFixture().replace("\"AlbumID\":\"966846\"", "\"AlbumID\":\"0\""))
            as RemoteDataResult.Success<SearchSongResults>

        assertNull(absent.value.songs.single().song.providerAlbumId)
        assertNull(zero.value.songs.single().song.providerAlbumId)
        assertTrue(absent.value.songs.single().song.playbackAccess is PlaybackAccess.Unresolved)
        assertTrue(zero.value.songs.single().song.playbackAccess is PlaybackAccess.Unresolved)
    }

    @Test
    fun invalidRequiredMixSongIdentity_failsClosed() {
        val fixture = singleSongFixture()
        val invalidBodies = listOf(
            fixture.replace("\"MixSongID\":\"32100650\",", ""),
            fixture.replace("\"MixSongID\":\"32100650\"", "\"MixSongID\":\"0\""),
            fixture.replace("\"MixSongID\":\"32100650\"", "\"MixSongID\":\"-1\""),
            fixture.replace("\"MixSongID\":\"32100650\"", "\"MixSongID\":\"not-a-number\""),
        )

        invalidBodies.forEach { body ->
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parser.parse(body),
            )
        }
    }

    @Test
    fun blankMixSongIdentity_failsClosed() {
        val fixture = singleSongFixture()

        listOf(
            fixture.replace("\"MixSongID\":\"32100650\"", "\"MixSongID\":\"\""),
            fixture.replace("\"MixSongID\":\"32100650\"", "\"MixSongID\":\"   \""),
        ).forEach { body ->
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parser.parse(body),
            )
        }
    }

    @Test
    fun eachOptionalQualityObject_mayBeAbsentIndependently() {
        val withoutHq = parser.parse(singleSongFixture(qualityJson = "\"SQ\":{}")) as RemoteDataResult.Success<SearchSongResults>
        val withoutSq = parser.parse(singleSongFixture(qualityJson = "\"HQ\":{}")) as RemoteDataResult.Success<SearchSongResults>
        val withoutRes = parser.parse(singleSongFixture(qualityJson = "\"SQ\":{},\"HQ\":{}")) as RemoteDataResult.Success<SearchSongResults>

        assertEquals("SQ", withoutHq.value.songs.single().qualityLabel)
        assertEquals("HQ", withoutSq.value.songs.single().qualityLabel)
        assertEquals("SQ", withoutRes.value.songs.single().qualityLabel)
    }

    @Test
    fun artworkFallsBackToUnionCoverAndNormalizesHttps() {
        val result = parser.parse(singleSongFixture(useUnionCover = true)) as RemoteDataResult.Success<SearchSongResults>

        assertEquals(
            "https://imge.kugou.com/stdmusic/400/fallback.jpg",
            result.value.songs.single().song.artworkUrl,
        )
    }

    @Test
    fun successfulEmpty_usesListsRatherThanProviderDataSize() {
        val result = parser.parse(
            """{"status":1,"error_code":0,"error_msg":"","data":{"page":1,"pagesize":30,"size":3,"total":0,"lists":[]}}""",
        ) as RemoteDataResult.Success<SearchSongResults>

        assertEquals(0, result.value.totalCount)
        assertTrue(result.value.songs.isEmpty())
    }

    @Test
    fun parameterError152_isProviderFailureNotAuthRequired() {
        val result = parser.parse(
            """{"status":1,"error_code":152,"error_msg":"Parameter Error"}""",
        ) as RemoteDataResult.Failure

        assertEquals(RemoteDataError.ProviderFailure(152, "Parameter Error"), result.error)
        assertFalse(result.error is RemoteDataError.AuthRequired)
    }

    @Test
    fun malformedOrIncoherentEnvelope_isInvalidResponse() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("{not-json"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("""{"status":1,"error_code":0,"data":{"total":0}}"""),
        )
    }

    private fun contentFixture(reversed: Boolean = false): String {
        val first = songJson(
            mixSongId = "32100650",
            title = "晴天",
            fileHash = "B3A52A7A958BF0AED0EBFBA2E9A818B7",
            albumId = "966846",
            album = "叶惠美",
            duration = 269,
            image = "http://imge.kugou.com/stdmusic/{size}/cover.jpg",
            quality = "\"SQ\":{}",
        )
        val second = songJson(
            mixSongId = "99887766",
            title = "晴天 (Live)",
            fileHash = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            albumId = "223344",
            album = "Live",
            duration = 300,
            image = "https://imge.kugou.com/stdmusic/{size}/live.jpg",
            quality = "\"HQ\":{}",
        )
        val list = if (reversed) "$second,$first" else "$first,$second"
        return """{"status":1,"error_code":0,"error_msg":"","data":{"page":1,"pagesize":30,"size":99,"total":384,"lists":[$list]}}"""
    }

    private fun singleSongFixture(
        includeQuality: Boolean = true,
        useUnionCover: Boolean = false,
        qualityJson: String? = null,
    ): String {
        val image = if (useUnionCover) "" else "http://imge.kugou.com/stdmusic/{size}/cover.jpg"
        val unionCover = if (useUnionCover) "http://imge.kugou.com/stdmusic/{size}/fallback.jpg" else ""
        val quality = when {
            qualityJson != null -> ",$qualityJson"
            includeQuality -> ",\"HQ\":{}"
            else -> ""
        }
        return """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"size":1,"total":1,"lists":[{"MixSongID":"32100650","SongID":689,"FileHash":"B3A52A7A958BF0AED0EBFBA2E9A818B7","OriSongName":"晴天","FileName":"周杰伦 - 晴天","SingerName":"周杰伦","Singers":[{"id":3520,"name":"周杰伦"}],"AlbumID":"966846","AlbumName":"叶惠美","AlbumImage":"","Image":"$image","Duration":269,"Bitrate":128000,"trans_param":{"union_cover":"$unionCover"}$quality}]}}"""
    }

    private fun songJson(
        mixSongId: String,
        title: String,
        fileHash: String,
        albumId: String,
        album: String,
        duration: Int,
        image: String,
        quality: String,
    ): String = """{"MixSongID":"$mixSongId","SongID":689,"FileHash":"$fileHash","OriSongName":"$title","FileName":"周杰伦 - $title","SingerName":"周杰伦","Singers":[{"id":3520,"name":"周杰伦"}],"AlbumID":"$albumId","AlbumName":"$album","AlbumImage":"","Image":"$image","Duration":$duration,"Bitrate":128000,$quality,"trans_param":{"union_cover":""}}"""
}
