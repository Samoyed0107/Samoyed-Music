package com.wenking.samoyedmusic.feature.player.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricFormat
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsDownloadRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsSearchRequestFactory
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.ParsedLyricDocument
import com.wenking.samoyedmusic.feature.player.ParsedLyricLine
import com.wenking.samoyedmusic.feature.player.toPlayerLyrics
import com.wenking.samoyedmusic.feature.player.lyricsLookupEvidence
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLyricsProviderTest {
    private val decoder = KugouLyricPayloadDecoder()

    @Test
    fun knownKrcFixture_decodesMillisecondsWordsAndAlignsExtensionsBeforeBlankDrop() {
        val result = decoder.decode(KugouLyricDownloadPayload(KugouLyricFormat.Krc, KRC_FIXTURE_BASE64))
        val document = (result as RemoteDataResult.Success).value

        assertEquals(3, document.lines.size)
        assertEquals(0L, document.lines[0].startPositionMs)
        assertEquals(1_000L, document.lines[0].lineDurationMs)
        assertEquals(listOf(0L, 500L), document.lines[0].words.map { it.offsetMs })
        assertEquals(listOf(500L, 500L), document.lines[0].words.map { it.durationMs })

        val lyrics = document.toPlayerLyrics() as LyricsContent.Timed
        assertEquals(2, lyrics.lines.size)
        assertEquals("你好", lyrics.lines[0].text)
        assertEquals("Hello", lyrics.lines[0].translation)
        assertEquals("ni hao", lyrics.lines[0].romanization)
        assertEquals(1_000L, lyrics.lines[1].startPositionMs)
        assertEquals("世界", lyrics.lines[1].text)
        assertEquals("World", lyrics.lines[1].translation)
        assertEquals("shi jie", lyrics.lines[1].romanization)
    }

    @Test
    fun equalTimestamps_preserveProviderOrderAndCoalesceIntoOneDisplayRow() {
        val projected = ParsedLyricDocument(
            listOf(
                ParsedLyricLine("second", 1_000L, providerOrder = 1),
                ParsedLyricLine("first", 1_000L, providerOrder = 0),
                ParsedLyricLine("later", 2_000L, providerOrder = 2),
            ),
        ).toPlayerLyrics() as LyricsContent.Timed

        assertEquals(2, projected.lines.size)
        assertEquals("first\nsecond", projected.lines[0].text)
        assertEquals(1_000L, projected.lines[0].startPositionMs)
        assertEquals("later", projected.lines[1].text)
    }

    @Test
    fun lrc_isDirectUtf8_metadataIsNotDisplayedAndNoTimingFallsBackToPlainText() {
        val timed = decodeLrc("\uFEFF[ar:Artist]\n[00:01.25]One\n[00:01.250]Two") as LyricsContent.Timed
        assertEquals(1, timed.lines.size)
        assertEquals("One\nTwo", timed.lines.single().text)
        assertEquals(1_250L, timed.lines.single().startPositionMs)

        val plain = decodeLrc("[ar:Artist]\nFirst line\nSecond line") as LyricsContent.PlainText
        assertEquals(listOf("First line", "Second line"), plain.lines)
    }

    @Test
    fun languageRowCountMismatch_isDiscardedInsteadOfRealigningToNonblankRows() {
        val languageJson = """{"content":[{"type":1,"lyricContent":[["First translation"],["Second translation"]]}]}"""
        val language = Base64.getEncoder().encodeToString(languageJson.toByteArray(StandardCharsets.UTF_8))
        val payload = encodeKrc(
            "[language:$language]\n" +
                "[0,1000]<0,1000,0>First\n" +
                "[1000,1000]\n" +
                "[2000,1000]<0,1000,0>Second",
        )

        val lyrics = ((decoder.decode(payload) as RemoteDataResult.Success).value.toPlayerLyrics()
            as LyricsContent.Timed)
        assertEquals(listOf("First", "Second"), lyrics.lines.map { it.text })
        assertTrue(lyrics.lines.all { it.translation == null })
    }

    @Test
    fun malformedOptionalLanguageTrack_isDiscardedWithoutLosingOriginalLyrics() {
        val language = Base64.getEncoder().encodeToString(
            "{\"content\":[{\"type\":1,\"lyricContent\":[null]}]}".toByteArray(),
        )
        val payload = encodeKrc("[language:$language]\n[0,1000]<0,1000,0>Original")

        val lyrics = ((decoder.decode(payload) as RemoteDataResult.Success).value.toPlayerLyrics()
            as LyricsContent.Timed)
        assertEquals("Original", lyrics.lines.single().text)
        assertNull(lyrics.lines.single().translation)
    }

    @Test
    fun malformedBase64HeaderZlibAndUtf8_areInvalidResponses() {
        assertInvalid(KugouLyricDownloadPayload(KugouLyricFormat.Krc, "%%%"))
        assertInvalid(
            KugouLyricDownloadPayload(
                KugouLyricFormat.Krc,
                Base64.getEncoder().encodeToString("nope".toByteArray()),
            ),
        )
        assertInvalid(
            KugouLyricDownloadPayload(
                KugouLyricFormat.Krc,
                Base64.getEncoder().encodeToString("krc1not-zlib".toByteArray()),
            ),
        )
        assertInvalid(encodeKrcBytes(byteArrayOf(0xC3.toByte(), 0x28)))
        assertInvalid(encodeKrc("[1000,bad]<0,1000,0>Malformed timing"))
        assertInvalid(
            KugouLyricDownloadPayload(
                KugouLyricFormat.Lrc,
                Base64.getEncoder().encodeToString("[00:99.00]Malformed timing".toByteArray()),
            ),
        )
    }

    @Test
    fun responseParsers_preserveCandidateOrderAndClassifyBodyFailures() {
        val candidates = (KugouLyricSearchResponseParser().parse(
            """{"status":200,"errcode":200,"candidates":[{"id":"b","accesskey":"kb"},{"id":"a","accesskey":"ka"}]}""",
        ) as RemoteDataResult.Success).value
        assertEquals(listOf("b", "a"), candidates.map { it.id })
        assertEquals("b", selectKugouLyricCandidate(candidates)?.id)

        val none = KugouLyricSearchResponseParser().parse(
            """{"status":200,"errcode":200,"candidates":[]}""",
        ) as RemoteDataResult.Success
        assertTrue(none.value.isEmpty())

        val emptySearchEnvelope = KugouLyricSearchResponseParser().parse("{}") as RemoteDataResult.Failure
        assertEquals(RemoteDataError.InvalidResponse, emptySearchEnvelope.error)

        val missingSearchErrorCode = KugouLyricSearchResponseParser().parse(
            """{"status":200,"candidates":[]}""",
        ) as RemoteDataResult.Failure
        assertEquals(RemoteDataError.InvalidResponse, missingSearchErrorCode.error)

        val krcContent = Base64.getEncoder().encodeToString("krc".toByteArray())
        val realShapeKrc = KugouLyricDownloadResponseParser().parse(
            """{"status":200,"error_code":0,"fmt":"krc","content":"$krcContent"}""",
        ) as RemoteDataResult.Success
        assertEquals(KugouLyricFormat.Krc, realShapeKrc.value.format)
        assertEquals(krcContent, realShapeKrc.value.base64Content)

        val lrcContent = Base64.getEncoder().encodeToString("[00:01.00]Line".toByteArray())
        val realShapeLrc = KugouLyricDownloadResponseParser().parse(
            """{"status":200,"error_code":0,"fmt":"lrc","content":"$lrcContent"}""",
        ) as RemoteDataResult.Success
        assertEquals(KugouLyricFormat.Lrc, realShapeLrc.value.format)
        assertEquals(lrcContent, realShapeLrc.value.base64Content)

        val missingDownloadErrorCode = KugouLyricDownloadResponseParser().parse(
            """{"status":200,"fmt":"lrc","content":"$lrcContent"}""",
        ) as RemoteDataResult.Failure
        assertEquals(RemoteDataError.InvalidResponse, missingDownloadErrorCode.error)

        val nonzeroDownloadErrorCode = KugouLyricDownloadResponseParser().parse(
            """{"status":200,"error_code":12345,"info":"Download failed","fmt":"lrc","content":"$lrcContent"}""",
        ) as RemoteDataResult.Failure
        assertEquals(RemoteDataError.ProviderFailure(12345, "Download failed"), nonzeroDownloadErrorCode.error)

        val errcodeOnly = KugouLyricDownloadResponseParser().parse(
            """{"status":200,"errcode":200,"fmt":"lrc","content":"$lrcContent"}""",
        ) as RemoteDataResult.Failure
        assertEquals(RemoteDataError.InvalidResponse, errcodeOnly.error)

        val emptyDownloadEnvelope = KugouLyricDownloadResponseParser().parse("{}") as RemoteDataResult.Failure
        assertEquals(RemoteDataError.InvalidResponse, emptyDownloadEnvelope.error)

        val badAccessKey = KugouLyricDownloadResponseParser().parse(
            """{"status":403,"error_code":20010,"info":"Bad Accesskey","fmt":"","content":""}""",
        ) as RemoteDataResult.Failure
        assertEquals(RemoteDataError.ProviderFailure(20010, "Bad Accesskey"), badAccessKey.error)

        val malformed = KugouLyricDownloadResponseParser().parse("{\"status\":200}")
            as RemoteDataResult.Failure
        assertEquals(RemoteDataError.InvalidResponse, malformed.error)
    }

    @Test
    fun repository_executesSearchThenFirstProviderCandidateDownload() = runTest {
        val requests = mutableListOf<Request>()
        val lrc = Base64.getEncoder().encodeToString("[00:02.00]Remote line".toByteArray())
        val repository = repository { request ->
            requests += request
            when (request.url.encodedPath) {
                "/v1/search" -> RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":200,"errcode":200,"candidates":[{"id":"first","accesskey":"key-1"},{"id":"second","accesskey":"key-2"}]}""",
                    ),
                )
                "/download" -> RemoteDataResult.Success(
                    KugouHttpResponse(200, """{"status":200,"error_code":0,"fmt":"lrc","content":"$lrc"}"""),
                )
                else -> error("Unexpected request")
            }
        }

        val result = repository.load(requireNotNull(remoteSong().lyricsLookupEvidence())) as RemoteDataResult.Success
        val lyrics = result.value as LyricsContent.Timed
        assertEquals("Remote line", lyrics.lines.single().text)
        assertEquals(listOf("/v1/search", "/download"), requests.map { it.url.encodedPath })
        assertEquals("first", requests[1].url.queryParameter("id"))
        assertEquals("key-1", requests[1].url.queryParameter("accesskey"))
    }

    @Test
    fun repository_successfulEmptySearch_isTruthfulNoneAndStopsBeforeDownload() = runTest {
        var calls = 0
        val repository = repository {
            calls++
            RemoteDataResult.Success(
                KugouHttpResponse(200, """{"status":200,"errcode":200,"candidates":[]}"""),
            )
        }

        val result = repository.load(requireNotNull(remoteSong().lyricsLookupEvidence())) as RemoteDataResult.Success
        assertEquals(LyricsContent.None, result.value)
        assertEquals(1, calls)
    }

    @Test
    fun searchSongWithoutExplicitAlbumAudioId_usesHashDurationKeywordAndZeroAlbumAudioId() = runTest {
        val requests = mutableListOf<Request>()
        val song = remoteSong().copy(providerAlbumAudioId = null)
        val result = repository { request ->
            requests += request
            RemoteDataResult.Success(KugouHttpResponse(200, """{"status":200,"errcode":200,"candidates":[]}"""))
        }.load(requireNotNull(song.lyricsLookupEvidence()))

        assertEquals(RemoteDataResult.Success(LyricsContent.None), result)
        val request = requests.single()
        assertEquals("0", request.url.queryParameter("album_audio_id"))
        assertEquals(song.hash, request.url.queryParameter("hash"))
        assertEquals(song.durationMs.toString(), request.url.queryParameter("duration"))
        assertEquals("Artist - Canonical song", request.url.queryParameter("keyword"))
    }

    @Test
    fun explicitAlbumAudioId_isIndependentFromCanonicalMixSongId() = runTest {
        val requests = mutableListOf<Request>()
        val song = remoteSong().copy(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "111").canonicalId(),
            providerAlbumAudioId = "222",
        )
        repository { request ->
            requests += request
            RemoteDataResult.Success(KugouHttpResponse(200, """{"status":200,"errcode":200,"candidates":[]}"""))
        }.load(requireNotNull(song.lyricsLookupEvidence()))

        assertEquals("222", requests.single().url.queryParameter("album_audio_id"))
    }

    @Test
    fun favoriteShape_explicitAlbumAudioIdAndHashWorksWithoutDuration() = runTest {
        val requests = mutableListOf<Request>()
        val song = remoteSong().copy(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "42424242").canonicalId(),
            hash = "MiXeD-Resource-Hash",
            title = "Official Title",
            artist = "Official Artist",
            durationMs = null,
            providerAlbumAudioId = "7000000001",
            providerAlbumId = "9000000003",
        )
        val result = repository { request ->
            requests += request
            RemoteDataResult.Success(KugouHttpResponse(200, """{"status":200,"errcode":200,"candidates":[]}"""))
        }.load(requireNotNull(song.lyricsLookupEvidence()))

        assertEquals(RemoteDataResult.Success(LyricsContent.None), result)
        val request = requests.single()
        assertEquals("7000000001", request.url.queryParameter("album_audio_id"))
        assertEquals("MiXeD-Resource-Hash", request.url.queryParameter("hash"))
        assertEquals("0", request.url.queryParameter("duration"))
    }

    @Test
    fun hashOnlySong_isEligibleAndDispatchesWithoutKeywordAlbumAudioIdOrDuration() = runTest {
        val requests = mutableListOf<Request>()
        val song = remoteSong().copy(
            hash = "Hash-Only-Evidence",
            title = "   ",
            artist = "   ",
            durationMs = null,
            providerAlbumAudioId = null,
        )
        val evidence = requireNotNull(song.lyricsLookupEvidence())
        assertEquals("Hash-Only-Evidence", evidence.hash)
        assertNull(evidence.keyword)
        assertNull(evidence.providerAlbumAudioId)
        assertNull(evidence.durationMs)

        val result = repository { request ->
            requests += request
            RemoteDataResult.Success(KugouHttpResponse(200, """{"status":200,"errcode":200,"candidates":[]}"""))
        }.load(evidence)

        assertEquals(RemoteDataResult.Success(LyricsContent.None), result)
        val request = requests.single()
        assertEquals("Hash-Only-Evidence", request.url.queryParameter("hash"))
        assertEquals("", request.url.queryParameter("keyword"))
        assertEquals("0", request.url.queryParameter("album_audio_id"))
        assertEquals("0", request.url.queryParameter("duration"))
    }

    @Test
    fun keywordOnlySparseSong_isEligibleAndNoEvidenceFailsClosedWithoutHttp() = runTest {
        val requests = mutableListOf<Request>()
        val sparse = remoteSong().copy(
            hash = null,
            durationMs = null,
            providerAlbumAudioId = null,
            title = "Sparse title",
            artist = "Sparse artist",
        )
        val sparseResult = repository { request ->
            requests += request
            RemoteDataResult.Success(KugouHttpResponse(200, """{"status":200,"errcode":200,"candidates":[]}"""))
        }.load(requireNotNull(sparse.lyricsLookupEvidence()))

        assertEquals(RemoteDataResult.Success(LyricsContent.None), sparseResult)
        assertEquals("Sparse artist - Sparse title", requests.single().url.queryParameter("keyword"))
        assertEquals("", requests.single().url.queryParameter("hash"))
        assertEquals("0", requests.single().url.queryParameter("duration"))
        assertEquals("0", requests.single().url.queryParameter("album_audio_id"))

        var forbiddenCalls = 0
        val noEvidence = sparse.copy(title = "   ", artist = "   ")
        val noEvidenceResult = repository {
            forbiddenCalls++
            error("No-evidence lyrics lookup must fail before HTTP")
        }.load(requireNotNull(noEvidence.lyricsLookupEvidence()))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), noEvidenceResult)
        assertEquals(0, forbiddenCalls)
    }

    private fun repository(
        execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    ): KugouRemoteLyricsRepository {
        val context = KugouAnonymousContext(mid = "0123456789abcdef0123456789abcdef")
        return KugouRemoteLyricsRepository(
            searchRequestFactory = KugouLyricsSearchRequestFactory(context) { 1_789_000_000L },
            downloadRequestFactory = KugouLyricsDownloadRequestFactory(context) { 1_789_000_000L },
            executeRequest = execute,
        )
    }

    private fun remoteSong() = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "32054655",
        ).canonicalId(),
        hash = "766877b5ad9e46ffcb142dbbef20cf85",
        title = "Canonical song",
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 252_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )

    private fun decodeLrc(text: String): LyricsContent {
        val payload = KugouLyricDownloadPayload(
            KugouLyricFormat.Lrc,
            Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8)),
        )
        return (decoder.decode(payload) as RemoteDataResult.Success).value.toPlayerLyrics()
    }

    private fun assertInvalid(payload: KugouLyricDownloadPayload) {
        val result = decoder.decode(payload) as RemoteDataResult.Failure
        assertEquals(RemoteDataError.InvalidResponse, result.error)
    }

    private fun encodeKrc(text: String): KugouLyricDownloadPayload =
        encodeKrcBytes(text.toByteArray(StandardCharsets.UTF_8))

    private fun encodeKrcBytes(plain: ByteArray): KugouLyricDownloadPayload {
        val compressed = ByteArrayOutputStream().also { output ->
            DeflaterOutputStream(output).use { it.write(plain) }
        }.toByteArray()
        val encrypted = ByteArray(compressed.size) { index ->
            (compressed[index].toInt() xor KRC_KEY[index % KRC_KEY.size].toInt()).toByte()
        }
        val bytes = "krc1".toByteArray() + encrypted
        return KugouLyricDownloadPayload(
            KugouLyricFormat.Krc,
            Base64.getEncoder().encodeToString(bytes),
        )
    }

    private companion object {
        const val KRC_FIXTURE_BASE64 = "a3JjMTjbPPkTfPcHTfPGsQzR3pEDxbvRa5tQ1cimB7nmxqzrIeEUF6Y6dyOhOl9YIxRV0akqVSmdYjlzv+hK1HNFec6tu+fc8F2tnvvbicHc/3gANa+ydMWBZaCVghEn4pIXKpjP4PKJMJHyI1sddEZJc8VHFQxy9w7KVkx39JDuXHT5QF7t/9mMVg+BFxp4T1Yvnv79IaKI+Ogc7/9mP1sYpCPRPIfb+fwpCDxCLzVcQdyJ7sqKKi5Lrn+8YtoXO0MqDJMDX9E/WiSQl1Alz0nm9pyT6NzAAhQuS+s3MeTMpmUpx+yWlJVQJpi/1cSFC8FekB+vRoyJTg+5gspNVzLQoBkl1A=="
        val KRC_KEY = byteArrayOf(
            0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
            0x51, 0x36, 0x31, 0x2D, 0xCE.toByte(), 0xD2.toByte(), 0x6E, 0x69,
        )
    }
}
