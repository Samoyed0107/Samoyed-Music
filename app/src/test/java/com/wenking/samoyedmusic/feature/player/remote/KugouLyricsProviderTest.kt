package com.wenking.samoyedmusic.feature.player.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.LyricsLookupEvidence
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

    @Test
    fun searchParser_skipsMalformedCandidatesAndParsesOptionalMetadata() {
        val body = """
            {
              "status": 200,
              "errcode": 200,
              "candidates": [
                null,
                "corrupt-primitive",
                {"id": "", "accesskey": "missing-id"},
                {"id": "missing-key"},
                {
                  "id": "valid-1",
                  "accesskey": "key-1",
                  "song": "Night Breeze",
                  "singer": "Artist A",
                  "duration": 245000,
                  "score": 60
                },
                {
                  "id": 98765,
                  "accesskey": "key-2",
                  "song": "Second",
                  "duration": "not-a-number"
                }
              ]
            }
        """.trimIndent()
        val parsed = (KugouLyricSearchResponseParser().parse(body) as RemoteDataResult.Success).value
        assertEquals(2, parsed.size)
        assertEquals("valid-1", parsed[0].id)
        assertEquals("key-1", parsed[0].accessKey)
        assertEquals(4, parsed[0].providerOrder)
        assertEquals("Night Breeze", parsed[0].song)
        assertEquals("Artist A", parsed[0].singer)
        assertEquals(245_000L, parsed[0].duration)
        assertEquals(60, parsed[0].score)
        assertEquals("98765", parsed[1].id)
        assertEquals("key-2", parsed[1].accessKey)
        assertEquals("Second", parsed[1].song)
        assertNull(parsed[1].duration)
    }

    @Test
    fun keywordOnlySearch_loadsLyricsAndPrefersCloseDurationMatch() = runTest {
        val requests = mutableListOf<Request>()
        val song = remoteSong().copy(
            hash = null,
            providerAlbumAudioId = null,
            durationMs = 240_000L,
            title = "Sunny Day",
            artist = "Jay",
        )
        val rightLrc = Base64.getEncoder().encodeToString("[00:05.00]Right duration lyric".toByteArray())
        val wrongLrc = Base64.getEncoder().encodeToString("[00:05.00]Wrong duration lyric".toByteArray())
        val repository = repository { request ->
            requests += request
            when (request.url.encodedPath) {
                "/v1/search" -> RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":200,"errcode":200,"candidates":[
                            {"id":"far","accesskey":"k-far","duration":90000},
                            {"id":"close","accesskey":"k-close","duration":242000}
                        ]}""",
                    ),
                )
                "/download" -> {
                    val content = if (request.url.queryParameter("id") == "close") rightLrc else wrongLrc
                    RemoteDataResult.Success(
                        KugouHttpResponse(200, """{"status":200,"error_code":0,"fmt":"lrc","content":"$content"}"""),
                    )
                }
                else -> error("Unexpected request")
            }
        }

        val result = repository.load(requireNotNull(song.lyricsLookupEvidence())) as RemoteDataResult.Success
        val lyrics = result.value as LyricsContent.Timed
        assertEquals("Right duration lyric", lyrics.lines.single().text)
        assertEquals(listOf("/v1/search", "/download"), requests.map { it.url.encodedPath })
        assertEquals("close", requests[1].url.queryParameter("id"))
    }

    @Test
    fun repository_fallsBackAcrossKrcToLrcAndUpToThreeCandidates() = runTest {
        val downloadAttempts = mutableListOf<Pair<String?, String?>>()
        val validLrc = Base64.getEncoder().encodeToString("[00:03.00]Recovered from candidate 2 lrc".toByteArray())
        val repository = repository { request ->
            when (request.url.encodedPath) {
                "/v1/search" -> RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":200,"errcode":200,"candidates":[
                            {"id":"c1","accesskey":"k1"},
                            {"id":"c2","accesskey":"k2"},
                            {"id":"c3","accesskey":"k3"},
                            {"id":"c4","accesskey":"k4"}
                        ]}""",
                    ),
                )
                "/download" -> {
                    val id = request.url.queryParameter("id")
                    val fmt = request.url.queryParameter("fmt")
                    downloadAttempts += id to fmt
                    when {
                        id == "c1" && fmt == "krc" -> RemoteDataResult.Success(
                            KugouHttpResponse(200, """{"status":200,"error_code":0,"fmt":"krc","content":"%%%"}"""),
                        )
                        id == "c1" && fmt == "lrc" -> RemoteDataResult.Success(
                            KugouHttpResponse(200, """{"status":403,"error_code":20010,"info":"Bad Accesskey","fmt":"","content":""}"""),
                        )
                        id == "c2" && fmt == "krc" -> RemoteDataResult.Failure(RemoteDataError.Timeout)
                        id == "c2" && fmt == "lrc" -> RemoteDataResult.Success(
                            KugouHttpResponse(200, """{"status":200,"error_code":0,"fmt":"lrc","content":"$validLrc"}"""),
                        )
                        else -> error("Should stop after c2 lrc succeeds")
                    }
                }
                else -> error("Unexpected request")
            }
        }

        val result = repository.load(requireNotNull(remoteSong().lyricsLookupEvidence())) as RemoteDataResult.Success
        val lyrics = result.value as LyricsContent.Timed
        assertEquals("Recovered from candidate 2 lrc", lyrics.lines.single().text)
        assertEquals(
            listOf("c1" to "krc", "c1" to "lrc", "c2" to "krc", "c2" to "lrc"),
            downloadAttempts,
        )

        val cappedAttempts = mutableListOf<Pair<String?, String?>>()
        val allFailRepository = repository { request ->
            when (request.url.encodedPath) {
                "/v1/search" -> RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":200,"errcode":200,"candidates":[
                            {"id":"c1","accesskey":"k1"},
                            {"id":"c2","accesskey":"k2"},
                            {"id":"c3","accesskey":"k3"},
                            {"id":"c4","accesskey":"k4"}
                        ]}""",
                    ),
                )
                "/download" -> {
                    cappedAttempts += request.url.queryParameter("id") to request.url.queryParameter("fmt")
                    RemoteDataResult.Failure(RemoteDataError.Network)
                }
                else -> error("Unexpected request")
            }
        }
        val failure = allFailRepository.load(requireNotNull(remoteSong().lyricsLookupEvidence())) as RemoteDataResult.Failure
        assertEquals(RemoteDataError.Network, failure.error)
        assertEquals(
            listOf("c1" to "krc", "c1" to "lrc", "c2" to "krc", "c2" to "lrc", "c3" to "krc", "c3" to "lrc"),
            cappedAttempts,
        )
    }

    @Test
    fun krcParser_skipsMalformedLinesAndDegradesBrokenWordTagsWithoutDroppingDocument() {
        val payload = encodeKrc(
            "[1000,bad]<0,500,0>Malformed line skipped\n" +
                "[0,1000]<0,500,0>你<500,500,0>好\n" +
                "[1000,1000]prefix<0,400,0>世界<unclosed\n" +
                "[2000,1000]<0,1000,0>继续",
        )
        val lyrics = (decoder.decode(payload) as RemoteDataResult.Success).value.toPlayerLyrics() as LyricsContent.Timed
        assertEquals(3, lyrics.lines.size)
        assertEquals("你好", lyrics.lines[0].text)
        assertEquals(2, lyrics.lines[0].words.size)
        assertEquals("prefix世界<unclosed", lyrics.lines[1].text)
        assertTrue(lyrics.lines[1].words.isEmpty())
        assertEquals(1_000L, lyrics.lines[1].startPositionMs)
        assertEquals(1_000L, lyrics.lines[1].lineDurationMs)
        assertEquals("继续", lyrics.lines[2].text)
        assertEquals(1, lyrics.lines[2].words.size)
    }

    @Test
    fun decoder_recoversInvalidUtf8OnlyWhenTimestampedLinesExist() {
        val krcWithCorruptByte = "[0,1000]<0,1000,0>Hello ".toByteArray(StandardCharsets.UTF_8) +
            byteArrayOf(0xC3.toByte(), 0x28) +
            "\n[1000,1000]<0,1000,0>World".toByteArray(StandardCharsets.UTF_8)
        val recovered = (decoder.decode(encodeKrcBytes(krcWithCorruptByte)) as RemoteDataResult.Success)
            .value.toPlayerLyrics() as LyricsContent.Timed
        assertEquals(2, recovered.lines.size)
        assertTrue(recovered.lines[0].text.startsWith("Hello "))
        assertEquals("World", recovered.lines[1].text)

        val lrcWithCorruptByte = "[00:01:25]Hi ".toByteArray(StandardCharsets.UTF_8) +
            byteArrayOf(0xC3.toByte(), 0x28)
        val recoveredLrc = (decoder.decode(
            KugouLyricDownloadPayload(
                KugouLyricFormat.Lrc,
                Base64.getEncoder().encodeToString(lrcWithCorruptByte),
            ),
        ) as RemoteDataResult.Success).value.toPlayerLyrics() as LyricsContent.Timed
        assertEquals(1_250L, recoveredLrc.lines.single().startPositionMs)
        assertTrue(recoveredLrc.lines.single().text.startsWith("Hi "))

        // Pure binary garbage with invalid UTF-8 and no timestamp line still fails.
        assertInvalid(
            KugouLyricDownloadPayload(
                KugouLyricFormat.Lrc,
                Base64.getEncoder().encodeToString(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte())),
            ),
        )

        // Timestamp prefix followed only by invalid UTF-8 bytes or empty line + binary garbage still fails.
        assertInvalid(
            KugouLyricDownloadPayload(
                KugouLyricFormat.Lrc,
                Base64.getEncoder().encodeToString(
                    "[00:01.00]".toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
                ),
            ),
        )
        assertInvalid(
            KugouLyricDownloadPayload(
                KugouLyricFormat.Lrc,
                Base64.getEncoder().encodeToString(
                    "[00:01.00]\n".toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
                ),
            ),
        )
    }

    @Test
    fun lrcParser_supportsColonCentisecondsMultipleTimestampsAndSkipsMalformedLines() {
        val text = "[00:99.00]Bad seconds skipped\n" +
            "[00:bad]Bad line skipped\n" +
            "[00:01:25]Colon centiseconds\n" +
            "[00:02.50][00:10:05]Repeated chorus"
        val timed = decodeLrc(text) as LyricsContent.Timed
        assertEquals(3, timed.lines.size)
        assertEquals(1_250L, timed.lines[0].startPositionMs)
        assertEquals("Colon centiseconds", timed.lines[0].text)
        assertEquals(2_500L, timed.lines[1].startPositionMs)
        assertEquals("Repeated chorus", timed.lines[1].text)
        assertEquals(10_050L, timed.lines[2].startPositionMs)
        assertEquals("Repeated chorus", timed.lines[2].text)
    }

    @Test
    fun languageExtensions_preservePartialNullRowsAndAlignTimedAndTrailingBlankRows() {
        val partialNullJson = """
            {"content":[
              {"type":1,"lyricContent":[["Line one"],null,["Line three"]]},
              {"type":0,"lyricContent":[["yi",null,"hang"],null,["san","hang"]]}
            ]}
        """.trimIndent()
        val partialLanguage = Base64.getEncoder().encodeToString(partialNullJson.toByteArray(StandardCharsets.UTF_8))
        val partialPayload = encodeKrc(
            "[language:$partialLanguage]\n" +
                "[0,1000]<0,1000,0>一行\n" +
                "[1000,1000]<0,1000,0>二行\n" +
                "[2000,1000]<0,1000,0>三行",
        )
        val partialLyrics = (decoder.decode(partialPayload) as RemoteDataResult.Success)
            .value.toPlayerLyrics() as LyricsContent.Timed
        assertEquals(listOf("Line one", null, "Line three"), partialLyrics.lines.map { it.translation })
        assertEquals(listOf("yi hang", null, "san hang"), partialLyrics.lines.map { it.romanization })

        // Un-timed header line + trailing blank row still aligns timed lines cleanly.
        val trailingJson = """{"content":[{"type":1,"lyricContent":[["First trans"],["Second trans"],[""]]}]}"""
        val trailingLanguage = Base64.getEncoder().encodeToString(trailingJson.toByteArray(StandardCharsets.UTF_8))
        val timedWithHeaderPayload = encodeKrc(
            "[language:$trailingLanguage]\n" +
                "Untimed credit header\n" +
                "[0,1000]<0,1000,0>First\n" +
                "[1000,1000]<0,1000,0>Second",
        )
        val alignedLyrics = (decoder.decode(timedWithHeaderPayload) as RemoteDataResult.Success)
            .value.toPlayerLyrics() as LyricsContent.Timed
        assertEquals(listOf("First", "Second"), alignedLyrics.lines.map { it.text })
        assertEquals(listOf("First trans", "Second trans"), alignedLyrics.lines.map { it.translation })

        // Interior blank line + trailing blank line with 3 non-blank translations must not shift tB/tC.
        val interiorShiftJson = """{"content":[{"type":1,"lyricContent":[["tA"],["tB"],["tC"]]}]}"""
        val interiorShiftLanguage = Base64.getEncoder().encodeToString(interiorShiftJson.toByteArray(StandardCharsets.UTF_8))
        val interiorShiftPayload = encodeKrc(
            "[language:$interiorShiftLanguage]\n" +
                "[0,1000]<0,1000,0>A\n" +
                "[1000,1000]<0,1000,0>\n" +
                "[2000,1000]<0,1000,0>B\n" +
                "[3000,1000]<0,1000,0>",
        )
        val unshiftedLyrics = (decoder.decode(interiorShiftPayload) as RemoteDataResult.Success)
            .value.toPlayerLyrics() as LyricsContent.Timed
        assertEquals(listOf(null, null), unshiftedLyrics.lines.map { it.translation })
    }

    @Test
    fun keywordOnlyRanking_prefersOriginalArtistAndTitleOverCloserDurationDjCover() = runTest {
        val evidence = LyricsLookupEvidence(
            canonicalSongRef = null,
            providerAlbumAudioId = null,
            hash = null,
            durationMs = 281_000L, // 4:41 — DJ cover is exact duration match, original is 1s away (4:42)
            keyword = "于文文 - 体面",
        )
        val candidates = listOf(
            KugouLyricCandidate(
                id = "dj-cover",
                accessKey = "k-dj",
                providerOrder = 0,
                song = "体面 (DJ版)",
                singer = "翻唱歌手",
                duration = 281_000L,
                score = 90,
            ),
            KugouLyricCandidate(
                id = "original",
                accessKey = "k-orig",
                providerOrder = 1,
                song = "体面",
                singer = "于文文",
                duration = 282_000L,
                score = 60,
            ),
        )
        val ordered = orderKugouLyricCandidates(candidates, evidence)
        assertEquals(listOf("original", "dj-cover"), ordered.map { it.id })

        // End-to-end repository check with keyword-only song downloads the original first.
        val requests = mutableListOf<Request>()
        val origLrc = Base64.getEncoder().encodeToString("[00:01.00]分手应该体面".toByteArray())
        val djLrc = Base64.getEncoder().encodeToString("[00:01.00]DJ版歌词".toByteArray())
        val repo = repository { request ->
            requests += request
            when (request.url.encodedPath) {
                "/v1/search" -> RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":200,"errcode":200,"candidates":[
                            {"id":"dj-cover","accesskey":"k-dj","song":"体面 (DJ版)","singer":"翻唱歌手","duration":281000,"score":90},
                            {"id":"original","accesskey":"k-orig","song":"体面","singer":"于文文","duration":282000,"score":60}
                        ]}""",
                    ),
                )
                "/download" -> {
                    val content = if (request.url.queryParameter("id") == "original") origLrc else djLrc
                    RemoteDataResult.Success(
                        KugouHttpResponse(200, """{"status":200,"error_code":0,"fmt":"lrc","content":"$content"}"""),
                    )
                }
                else -> error("Unexpected request")
            }
        }
        val result = repo.load(evidence) as RemoteDataResult.Success
        val lyrics = result.value as LyricsContent.Timed
        assertEquals("分手应该体面", lyrics.lines.single().text)
        assertEquals("original", requests[1].url.queryParameter("id"))
    }

    @Test
    fun keywordOnlyRanking_worksWithoutDurationAndDoesNotPenalizeRequestedLiveVariant() {
        // Ranks cleanly when durationMs == null.
        val noDurationEvidence = LyricsLookupEvidence(
            canonicalSongRef = null,
            providerAlbumAudioId = null,
            hash = null,
            durationMs = null,
            keyword = "于文文 - 体面",
        )
        val noDurationCandidates = listOf(
            KugouLyricCandidate("dj", "k1", providerOrder = 0, song = "体面 (DJ版)", singer = "翻唱歌手", duration = 281_000L, score = 100),
            KugouLyricCandidate("full", "k2", providerOrder = 1, song = "体面 (完整版)", singer = "于文文", duration = 282_000L, score = 50),
            KugouLyricCandidate("orig", "k3", providerOrder = 2, song = "体面", singer = "于文文", duration = 282_000L, score = 50),
        )
        assertEquals(
            listOf("orig", "full", "dj"),
            orderKugouLyricCandidates(noDurationCandidates, noDurationEvidence).map { it.id },
        )

        // Does NOT penalize Live when query keyword itself asks for Live.
        val liveEvidence = LyricsLookupEvidence(
            canonicalSongRef = null,
            providerAlbumAudioId = null,
            hash = null,
            durationMs = 240_000L,
            keyword = "周杰伦 - 晴天 (Live)",
        )
        val liveCandidates = listOf(
            KugouLyricCandidate("studio", "k1", providerOrder = 0, song = "晴天", singer = "周杰伦", duration = 240_000L),
            KugouLyricCandidate("live", "k2", providerOrder = 1, song = "晴天 (Live)", singer = "周杰伦", duration = 240_000L),
            KugouLyricCandidate("live-dj", "k3", providerOrder = 2, song = "晴天 (Live DJ版)", singer = "周杰伦", duration = 240_000L),
        )
        assertEquals(
            listOf("live", "studio", "live-dj"),
            orderKugouLyricCandidates(liveCandidates, liveEvidence).map { it.id },
        )

        // Multi-artist overlap beats mismatched artist; English words like "Alive"/"Discover" are not penalized.
        val multiArtistEvidence = LyricsLookupEvidence(
            canonicalSongRef = null,
            providerAlbumAudioId = null,
            hash = null,
            durationMs = null,
            keyword = "周杰伦、费玉清 - 千里之外",
        )
        val multiArtistCandidates = listOf(
            KugouLyricCandidate("other", "k1", providerOrder = 0, song = "千里之外", singer = "翻唱达人"),
            KugouLyricCandidate("overlap", "k2", providerOrder = 1, song = "千里之外", singer = "周杰伦 / 费玉清"),
        )
        assertEquals(
            listOf("overlap", "other"),
            orderKugouLyricCandidates(multiArtistCandidates, multiArtistEvidence).map { it.id },
        )

        val aliveQuery = parseKeywordQuery("Sia - Alive")
        val aliveCandidate = KugouLyricCandidate("alive", "k1", providerOrder = 0, song = "Alive", singer = "Sia")
        assertEquals(180, scoreKeywordCandidate(aliveCandidate, aliveQuery, targetDurationMs = null))
    }

    @Test
    fun searchParserTreatsZeroDurationAsMissingAndIdentityAndMetadataLessOrderingUnchanged() {
        val body = """
            {
              "status": 200,
              "errcode": 200,
              "candidates": [
                {"id": "zero-dur", "accesskey": "k0", "duration": 0},
                {"id": "far-dur", "accesskey": "k1", "duration": 90000},
                {"id": "close-dur", "accesskey": "k2", "duration": 241000}
              ]
            }
        """.trimIndent()
        val parsed = (KugouLyricSearchResponseParser().parse(body) as RemoteDataResult.Success).value
        assertNull(parsed[0].duration)
        assertEquals(90_000L, parsed[1].duration)
        assertEquals(241_000L, parsed[2].duration)

        // Zero duration (treated as missing) enters bucket 1: after close-dur (bucket 0) and before far-dur (bucket 2).
        val keywordEvidence = LyricsLookupEvidence(
            canonicalSongRef = null,
            providerAlbumAudioId = null,
            hash = null,
            durationMs = 240_000L,
            keyword = "Artist - Song",
        )
        assertEquals(
            listOf("close-dur", "zero-dur", "far-dur"),
            orderKugouLyricCandidates(parsed, keywordEvidence).map { it.id },
        )

        // Metadata-less candidates all get metadata score 0 when duration is absent, preserving provider order.
        val parsedQuery = parseKeywordQuery("于文文 - 体面")
        val metadataLess = listOf(
            KugouLyricCandidate("m0", "k0", providerOrder = 0),
            KugouLyricCandidate("m1", "k1", providerOrder = 1),
        )
        assertTrue(metadataLess.all { scoreKeywordCandidate(it, parsedQuery, targetDurationMs = null) == 0 })
        assertEquals(
            listOf("m0", "m1"),
            orderKugouLyricCandidates(metadataLess, keywordEvidence.copy(durationMs = null)).map { it.id },
        )

        // Hash or providerAlbumAudioId searches keep existing duration-bucket + provider-order logic unchanged.
        val hashEvidence = LyricsLookupEvidence(
            canonicalSongRef = null,
            providerAlbumAudioId = null,
            hash = "0123456789abcdef0123456789abcdef",
            durationMs = 282_000L,
            keyword = "于文文 - 体面",
        )
        val albumAudioIdEvidence = hashEvidence.copy(hash = null, providerAlbumAudioId = "7000000001")
        val providerOrdered = listOf(
            KugouLyricCandidate("provider-first", "k1", providerOrder = 0, song = "体面 (DJ版)", singer = "翻唱歌手", duration = 282_000L),
            KugouLyricCandidate("provider-second", "k2", providerOrder = 1, song = "体面", singer = "于文文", duration = 282_000L),
        )
        assertEquals(
            listOf("provider-first", "provider-second"),
            orderKugouLyricCandidates(providerOrdered, hashEvidence).map { it.id },
        )
        assertEquals(
            listOf("provider-first", "provider-second"),
            orderKugouLyricCandidates(providerOrdered, albumAudioIdEvidence).map { it.id },
        )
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
