package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouPlaylistResponseParserTest {
    private val detailParser = KugouPlaylistDetailResponseParser()
    private val tracksParser = KugouPlaylistTracksResponseParser()

    @Test
    fun detail_mapsIdentityOptionalMetadataArtworkCreatorAndCount() {
        val result = detailParser.parse(
            """{"status":1,"error_code":0,"data":[{"global_collection_id":"g-1","name":"真实歌单","intro":"简介","pic":"http://imge.kugou.com/stdmusic/{size}/list.jpg","count":31,"list_create_userid":"42","list_create_username":"Creator","create_user_pic":"http://imge.kugou.com/stdmusic/{size}/creator.jpg","tags":["流行",{"name":"夜晚"}],"musiclib_tags":["流行","精选"]}]}""",
            expectedNativeId = "g-1",
        ) as RemoteDataResult.Success

        val detail = result.value
        assertEquals("g-1", detail.nativeId)
        assertEquals("真实歌单", detail.title)
        assertEquals("简介", detail.description)
        assertEquals(31, detail.detailCount)
        assertEquals("Creator", detail.creatorName)
        assertEquals("42", detail.creatorId)
        assertEquals("https://imge.kugou.com/stdmusic/400/list.jpg", detail.artworkUrl)
        assertEquals("https://imge.kugou.com/stdmusic/400/creator.jpg", detail.creatorArtworkUrl)
        assertEquals(listOf("流行", "夜晚", "精选"), detail.tags)
    }

    @Test
    fun detail_missingOptionalMetadataRemainsMissing() {
        val result = detailParser.parse(
            """{"status":1,"error_code":0,"data":[{"global_collection_id":"g-1","name":"Only title","count":0}]}""",
            "g-1",
        ) as RemoteDataResult.Success

        assertNull(result.value.description)
        assertNull(result.value.artworkUrl)
        assertNull(result.value.creatorName)
        assertNull(result.value.creatorId)
        assertNull(result.value.creatorArtworkUrl)
        assertTrue(result.value.tags.isEmpty())
    }

    @Test
    fun detail_missingCreatorIdPreservesOtherCreatorMetadataWithoutFabrication() {
        val result = detailParser.parse(
            """{"status":1,"error_code":0,"data":[{"global_collection_id":"g-1","name":"Creator metadata","count":1,"list_create_username":"Creator","create_user_pic":"http://imge.kugou.com/stdmusic/{size}/creator.jpg"}]}""",
            "g-1",
        ) as RemoteDataResult.Success

        assertNull(result.value.creatorId)
        assertEquals("Creator", result.value.creatorName)
        assertEquals("https://imge.kugou.com/stdmusic/400/creator.jpg", result.value.creatorArtworkUrl)
    }

    @Test
    fun artworkNormalization_keepsHttpsAndRejectsUnsafeOrNonNetworkValues() {
        assertEquals(
            "https://cdn.example.com/cover.jpg",
            normalizeKugouPlaylistArtwork("https://cdn.example.com/cover.jpg"),
        )
        assertNull(normalizeKugouPlaylistArtwork("http://cdn.example.com/cover.jpg"))
        assertNull(normalizeKugouPlaylistArtwork("file:///tmp/cover.jpg"))
        assertNull(normalizeKugouPlaylistArtwork("not-a-url"))
    }

    @Test
    fun detail_providerErrorMalformedSuccessAndIdentityMismatchFailTruthfully() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "Parameter Error")),
            detailParser.parse("""{"status":1,"error_code":152,"error_msg":"Parameter Error"}""", "g-1"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            detailParser.parse("""{"status":1,"error_code":0,"data":[]}""", "g-1"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            detailParser.parse("""{"status":1,"error_code":0,"data":[{"global_collection_id":"g-2","name":"x","count":1}]}""", "g-1"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            detailParser.parse("{broken", "g-1"),
        )
    }

    @Test
    fun tracks_exactStructuredArtistPrefix_isRemovedWithoutChangingSongIdentity() {
        val result = tracksParser.parse(
            trackEnvelope(
                count = 1,
                rows = """{"mixsongid":"m-1","hash":"HASH","name":"孙露 - 珍惜","singerinfo":[{"id":"s-1","name":"孙露"}],"albuminfo":{"album_id":"a-1","name":"Album"},"album_id":"a-1","timelen":269000,"cover":"http://imge.kugou.com/stdmusic/{size}/cover.jpg","shield":0,"fileid":"f-1"}""",
            ),
        ) as RemoteDataResult.Success

        val song = result.value.songs.single()
        assertEquals("珍惜", song.title)
        assertEquals("HASH", song.hash)
        assertEquals("孙露", song.artist)
        assertEquals("Album", song.album)
        assertEquals("a-1", song.providerAlbumId)
        assertNull(song.providerAlbumAudioId)
        assertEquals(269_000L, song.durationMs)
        assertEquals("https://imge.kugou.com/stdmusic/400/cover.jpg", song.artworkUrl)
        assertEquals(
            RemoteCatalogRef(
                provider = RemoteCatalogProvider.Kugou,
                entityKind = RemoteCatalogEntityKind.Song,
                nativeId = "m-1",
            ).canonicalId(),
            song.id,
        )
        assertEquals("remote_kugou_artist_cy0x", song.artistRef?.id)
        assertTrue(song.playbackAccess is PlaybackAccess.Unresolved)
    }

    @Test
    fun tracks_nonAsciiExactStructuredArtistPrefix_isRemoved() {
        val song = singleSong(
            """{"mixsongid":"m-jp","name":"和田薫 - ふたりの気持ち","singerinfo":[{"id":"s-jp","name":"和田薫"}]}""",
        )

        assertEquals("ふたりの気持ち", song.title)
        assertEquals("和田薫", song.artist)
    }

    @Test
    fun tracks_hyphenatedTitleWithoutMatchingArtistPrefix_isPreserved() {
        val song = singleSong(
            """{"mixsongid":"m-love","name":"Love - Story","singerinfo":[{"id":"s-ts","name":"Taylor Swift"}]}""",
        )

        assertEquals("Love - Story", song.title)
        assertEquals("Taylor Swift", song.artist)
    }

    @Test
    fun tracks_mismatchedStructuredArtistPrefix_isPreserved() {
        val song = singleSong(
            """{"mixsongid":"m-mismatch","name":"Artist A - Song","singerinfo":[{"id":"s-b","name":"Artist B"}]}""",
        )

        assertEquals("Artist A - Song", song.title)
        assertEquals("Artist B", song.artist)
    }

    @Test
    fun tracks_missingStructuredArtist_preservesProviderName() {
        val song = singleSong(
            """{"mixsongid":"m-missing","name":"Artist - Song"}""",
        )

        assertEquals("Artist - Song", song.title)
        assertEquals("", song.artist)
    }

    @Test
    fun tracks_exactPrefixWithBlankRemainder_preservesProviderName() {
        val song = singleSong(
            """{"mixsongid":"m-empty","name":"Artist - ","singerinfo":[{"id":"s-a","name":"Artist"}]}""",
        )

        assertEquals("Artist - ", song.title)
        assertEquals("Artist", song.artist)
    }

    @Test
    fun tracks_multipleSingers_useExistingArtistPresentationForExactPrefixOnly() {
        val song = singleSong(
            """{"mixsongid":"m-duet","name":"Singer A、Singer B - Duet","singerinfo":[{"id":"s-a","name":"Singer A"},{"id":"s-b","name":"Singer B"}]}""",
        )

        assertEquals("Duet", song.title)
        assertEquals("Singer A、Singer B", song.artist)
    }

    @Test
    fun tracks_identitylessShieldRowIsCountedRawButNeverFabricated() {
        val result = tracksParser.parse(
            trackEnvelope(
                count = 2,
                rows = """{"shield":1,"fileid":"shield-only"},{"mixsongid":"m-2","name":"Playable identity","timelen":1,"trans_param":{"union_cover":"http://imge.kugou.com/stdmusic/{size}/fallback.jpg"}}""",
            ),
        ) as RemoteDataResult.Success

        assertEquals(2, result.value.rawRowCount)
        assertEquals(1, result.value.songs.size)
        assertEquals("Playable identity", result.value.songs.single().title)
        assertEquals("https://imge.kugou.com/stdmusic/400/fallback.jpg", result.value.songs.single().artworkUrl)
    }

    @Test
    fun tracks_identifiableSongWithoutHashOrOptionalMetadataIsRetainedUnresolved() {
        val result = tracksParser.parse(
            trackEnvelope(count = 1, rows = """{"mixsongid":"m-3","name":"Bare song"}"""),
        ) as RemoteDataResult.Success

        val song = result.value.songs.single()
        assertNull(song.hash)
        assertEquals("", song.artist)
        assertNull(song.album)
        assertNull(song.durationMs)
        assertNull(song.providerAlbumAudioId)
        assertTrue(song.playbackAccess is PlaybackAccess.Unresolved)
    }

    @Test
    fun tracks_preserveOnlyExplicitAlbumAudioIdForMvRelation() {
        val explicit = singleSong(
            """{"mixsongid":"999","album_audio_id":12345,"hash":"HASH-A","name":"Song A"}""",
        )
        assertEquals("12345", explicit.providerAlbumAudioId)

        val mixSongOnly = singleSong(
            """{"mixsongid":"67890","hash":"HASH-B","name":"Song B"}""",
        )
        assertNull(mixSongOnly.providerAlbumAudioId)
        assertEquals("HASH-B", mixSongOnly.hash)
    }

    @Test
    fun tracks_malformedSuccessAndProviderFailureAreNotEmpty() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            tracksParser.parse("""{"status":1,"error_code":0,"data":{"begin_idx":0,"pagesize":30,"count":1}}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20028, "provider")),
            tracksParser.parse("""{"status":1,"error_code":20028,"error_msg":"provider"}"""),
        )
    }

    private fun trackEnvelope(
        count: Int,
        rows: String,
        beginIndex: Int = 0,
        pageSize: Int = 30,
    ): String = """{"status":1,"error_code":0,"data":{"begin_idx":$beginIndex,"pagesize":$pageSize,"count":$count,"songs":[$rows]}}"""

    private fun singleSong(row: String) = (
        tracksParser.parse(trackEnvelope(count = 1, rows = row)) as RemoteDataResult.Success
    ).value.songs.single()
}
