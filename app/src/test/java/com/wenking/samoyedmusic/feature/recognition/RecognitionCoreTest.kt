package com.wenking.samoyedmusic.feature.recognition

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionCandidate
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionProtocol
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionTransport
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteResult
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognitionCoreTest {
    @Test
    fun headlessProductionCore_hasNoFakeDiscoverDataFallback() {
        listOf(
            "RecognitionAudioSource.kt",
            "RecognitionCore.kt",
            "KugouRecognitionProtocol.kt",
        ).forEach { fileName ->
            assertFalse(fileName, recognitionCoreSource(fileName).contains("FakeDiscoverData"))
        }
    }

    @Test
    fun canonicalAudio_is8kMonoPcm16LittleEndian_and44100ResamplesToOneSecondSlice() {
        assertEquals(8_000, RECOGNITION_SAMPLE_RATE_HZ)
        assertEquals(16_000, RECOGNITION_CANONICAL_BYTES_PER_SECOND)
        val source = ByteArray(44_100 * 2)
        repeat(44_100) { sample ->
            val value = (sample % Short.MAX_VALUE).toShort().toInt()
            source[sample * 2] = (value and 0xff).toByte()
            source[sample * 2 + 1] = ((value ushr 8) and 0xff).toByte()
        }

        val canonical = resamplePcm16Mono(source, sourceRateHz = 44_100, targetRateHz = 8_000)

        assertEquals(RECOGNITION_CANONICAL_BYTES_PER_SECOND, canonical.size)
        assertEquals(source[0], canonical[0])
        assertEquals(source[1], canonical[1])
        assertEquals(
            listOf(8_000, 8_000, 44_100, 44_100),
            recognitionCaptureCandidates().map { it.sampleRateHz },
        )
        assertEquals(listOf(1, 6, 1, 6), recognitionCaptureCandidates().map { it.audioSource })
    }

    @Test
    fun protocol_buildsExactConceptPublicSignedBinaryRequest_andSignatureIncludesBody() {
        val protocol = KugouRecognitionProtocol(
            context = KugouAnonymousContext(mid = "mid-1", uuid = "uuid-1", dfid = "-", userId = "0"),
            clockSeconds = { 1_700_000_000L },
        )
        val body = byteArrayOf(0, 1, 2, 0xff.toByte())

        val request = protocol.createRequest(fpid = "fpid-1", canonicalPcm = body)

        assertEquals("POST", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals(443, request.url.port)
        assertEquals("/fingerprint.service/v1/music_trackid_mulit", request.url.encodedPath)
        assertEquals(
            setOf("fpid", "area_code", "include_unpublish", "userid", "appid", "dfid", "mid", "uuid", "clientver", "clienttime", "signature"),
            request.url.queryParameterNames,
        )
        assertEquals("fpid-1", request.url.queryParameter("fpid"))
        assertEquals("1", request.url.queryParameter("area_code"))
        assertEquals("1", request.url.queryParameter("include_unpublish"))
        assertEquals("0", request.url.queryParameter("userid"))
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11350", request.url.queryParameter("clientver"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("mid-1", request.url.queryParameter("mid"))
        assertEquals("uuid-1", request.url.queryParameter("uuid"))
        assertEquals("1700000000", request.url.queryParameter("clienttime"))
        assertEquals("8ff4997efd4b5b7c73bf8cefa708beee", request.url.queryParameter("signature"))
        assertEquals("application/octet-stream", request.body?.contentType().toString())
        assertTrue(request.bodyBytes().contentEquals(body))
        assertNull(request.url.queryParameter("token"))

        val changed = protocol.createRequest("fpid-1", body.copyOf().also { it[3] = 3 })
        assertNotEquals(request.url.queryParameter("signature"), changed.url.queryParameter("signature"))
    }

    @Test
    fun remoteDataSource_usesFakeTransport_andSeparatesNoMatchMatchedNetworkAndProviderFailure() = runTest {
        suspend fun run(response: RemoteDataResult<KugouHttpResponse>): RecognitionRemoteResult {
            val transport = FakeRecognitionTransport(response)
            val remote = KugouRecognitionRemoteDataSource(
                protocol = KugouRecognitionProtocol(
                    context = KugouAnonymousContext(mid = "mid-1", uuid = "uuid-1", dfid = "-", userId = "0"),
                    clockSeconds = { 1_700_000_000L },
                ),
                transport = transport,
            )
            val result = remote.recognize("fpid-1", byteArrayOf(1, 2, 3, 4))
            assertEquals(1, transport.requests.size)
            return result
        }

        assertEquals(
            RecognitionRemoteResult.NoMatch,
            run(RemoteDataResult.Success(KugouHttpResponse(200, """{"status":1,"error_code":0,"data":{}}"""))),
        )
        val matched = run(
            RemoteDataResult.Success(
                KugouHttpResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"mixsongid":"9","trackid":"not-canonical","songname":"Song","singername":"Artist","hash_128":"HASH"}]}""",
                ),
            ),
        ) as RecognitionRemoteResult.Matched
        assertEquals("9", matched.candidates.single().mixSongId)
        assertEquals("HASH", matched.candidates.single().hash128)
        assertEquals(
            RecognitionRemoteResult.NetworkFailure,
            run(RemoteDataResult.Failure(RemoteDataError.Network)),
        )
        assertEquals(
            RecognitionRemoteResult.ProviderFailure(73, "provider"),
            run(RemoteDataResult.Success(KugouHttpResponse(200, """{"status":0,"error_code":73,"error_description":"provider"}"""))),
        )
        assertTrue(
            run(RemoteDataResult.Success(KugouHttpResponse(200, """{"status":1,"error_code":0}""")))
                is RecognitionRemoteResult.ProviderFailure,
        )
    }

    @Test
    fun repository_resendsFullCumulativePrefixesAt3_6_9_12_15_withOneFpid_andClearsBuffer() = runTest {
        val source = FakeAudioSource(slices = 15)
        val remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }
        val repository = RecognitionRepository(
            audioSource = source,
            remote = remote,
            mapper = RecognitionCanonicalMapper(),
            fpidProvider = { "run-fpid" },
        )

        val result = repository.recognize()

        assertEquals(RecognitionResult.NoMatch, result)
        assertEquals(listOf(48_000, 96_000, 144_000, 192_000, 240_000), remote.pcmLengths)
        assertEquals(List(5) { "run-fpid" }, remote.fpids)
        assertEquals(0, repository.retainedPcmByteCount)
        assertTrue(repository.lastSessionBufferCleared)
        assertTrue(source.session.closed)
    }

    @Test
    fun repository_distinguishesNoMatch_network_provider_andTimeout() = runTest {
        suspend fun run(remoteResult: RecognitionRemoteResult): RecognitionResult = RecognitionRepository(
            audioSource = FakeAudioSource(slices = 3),
            remote = RecordingRemote { _, _ -> remoteResult },
            mapper = RecognitionCanonicalMapper(),
            fpidProvider = { "fpid" },
        ).recognize()

        assertEquals(RecognitionResult.NoMatch, run(RecognitionRemoteResult.NoMatch))
        assertEquals(RecognitionResult.NetworkFailure, run(RecognitionRemoteResult.NetworkFailure))
        assertEquals(
            RecognitionResult.ProviderFailure(73, "provider"),
            run(RecognitionRemoteResult.ProviderFailure(73, "provider")),
        )

        val slowSource = FakeAudioSource(slices = 1, perSliceDelayMillis = 26_000L)
        val timed = RecognitionRepository(
            audioSource = slowSource,
            remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch },
            mapper = RecognitionCanonicalMapper(),
            fpidProvider = { "fpid" },
        )
        assertEquals(RecognitionResult.TimedOut, timed.recognize())
        assertEquals(0, timed.retainedPcmByteCount)
        assertTrue(timed.lastSessionBufferCleared)
        assertTrue(slowSource.session.closed)
    }

    @Test
    fun canonicalMapper_requiresMixsongid_usesProviderHash_andLeavesPlaybackPrivilegeUnresolved() {
        val mapper = RecognitionCanonicalMapper()
        val candidate = KugouRecognitionCandidate(
            mixSongId = "987654",
            trackId = "track-must-not-be-canonical",
            songName = "Song",
            singerName = "Artist",
            albumName = "Album",
            artworkUrl = "https://img.example/cover.jpg",
            hash128 = "HASH128",
            hash192 = "HASH192",
            hash320 = "HASH320",
            duration128Ms = 123_456L,
        )

        val song = mapper.map(candidate)

        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "987654")
        assertEquals(ref.canonicalId(), song?.id)
        assertEquals("HASH128", song?.hash)
        assertEquals("Song", song?.title)
        assertEquals("Artist", song?.artist)
        assertEquals("Album", song?.album)
        assertEquals(123_456L, song?.durationMs)
        assertEquals(PlaybackAccess.Unresolved, song?.playbackAccess)
        assertFalse(song?.id.orEmpty().contains("track-must-not-be-canonical"))
        assertNull(mapper.map(candidate.copy(mixSongId = null)))
    }

    @Test
    fun repository_missingMixsongidFailsClosedInsteadOfUsingTrackid() = runTest {
        val candidate = KugouRecognitionCandidate(
            mixSongId = null,
            trackId = "track-must-not-be-canonical",
            songName = "Song",
            singerName = "Artist",
            albumName = null,
            artworkUrl = null,
            hash128 = "HASH",
            hash192 = null,
            hash320 = null,
            duration128Ms = null,
        )
        val repository = RecognitionRepository(
            audioSource = FakeAudioSource(slices = 3),
            remote = RecordingRemote { _, _ -> RecognitionRemoteResult.Matched(listOf(candidate)) },
            mapper = RecognitionCanonicalMapper(),
            fpidProvider = { "fpid" },
        )

        val result = repository.recognize()

        assertTrue(result is RecognitionResult.ProviderFailure)
        assertEquals(0, repository.retainedPcmByteCount)
        assertTrue(repository.lastSessionBufferCleared)
    }

    @Test
    fun cancellation_stopsCaptureAndFutureProviderRequests_andEndsCancelled() = runTest {
        val source = FakeAudioSource(slices = 15)
        val requestStarted = CompletableDeferred<Unit>()
        val remote = RecordingRemote { _, _ ->
            requestStarted.complete(Unit)
            awaitCancellation()
        }
        val repository = RecognitionRepository(
            audioSource = source,
            remote = remote,
            mapper = RecognitionCanonicalMapper(),
            fpidProvider = { "cancel-fpid" },
        )
        val owner = RecognitionStateOwner(repository, backgroundScope)

        owner.start()
        requestStarted.await()
        owner.cancel()
        yield()

        assertEquals(RecognitionState.Cancelled, owner.state)
        assertTrue(source.session.cancelled)
        assertTrue(remote.pcmLengths.size <= 1)
        assertEquals(0, repository.retainedPcmByteCount)
        assertTrue(repository.lastSessionBufferCleared)
    }

    @Test
    fun resetAfterCancel_isNotOverwrittenByStaleRecognitionCompletion() = runTest {
        val source = FakeAudioSource(slices = 15)
        val requestStarted = CompletableDeferred<Unit>()
        val remote = RecordingRemote { _, _ ->
            requestStarted.complete(Unit)
            awaitCancellation()
        }
        val repository = RecognitionRepository(
            audioSource = source,
            remote = remote,
            mapper = RecognitionCanonicalMapper(),
            fpidProvider = { "reset-fpid" },
        )
        val owner = RecognitionStateOwner(repository, backgroundScope)

        owner.start()
        requestStarted.await()
        owner.cancel()
        owner.reset()
        yield()

        assertEquals(RecognitionState.Idle, owner.state)
        assertTrue(source.session.cancelled)
    }

    private class FakeAudioSource(
        private val slices: Int,
        private val perSliceDelayMillis: Long = 0L,
    ) : RecognitionAudioSource {
        val session = FakeSession(slices, perSliceDelayMillis)
        override suspend fun open(): RecognitionAudioSource.OpenResult = RecognitionAudioSource.OpenResult.Ready(session)
    }

    private class FakeSession(
        private val slices: Int,
        private val perSliceDelayMillis: Long,
    ) : RecognitionAudioSource.Session {
        private var index = 0
        var cancelled = false
        var closed = false

        override suspend fun readCanonicalSecond(): RecognitionAudioSource.ReadResult {
            if (perSliceDelayMillis > 0) delay(perSliceDelayMillis)
            if (cancelled || index >= slices) return RecognitionAudioSource.ReadResult.End
            index += 1
            return RecognitionAudioSource.ReadResult.Data(ByteArray(RECOGNITION_CANONICAL_BYTES_PER_SECOND) { index.toByte() })
        }

        override fun cancel() { cancelled = true }
        override fun close() { closed = true }
    }

    private class RecordingRemote(
        private val result: suspend (String, ByteArray) -> RecognitionRemoteResult,
    ) : RecognitionRemoteDataSource {
        val fpids = mutableListOf<String>()
        val pcmLengths = mutableListOf<Int>()
        override suspend fun recognize(fpid: String, canonicalPcm: ByteArray): RecognitionRemoteResult {
            fpids += fpid
            pcmLengths += canonicalPcm.size
            return result(fpid, canonicalPcm)
        }
    }

    private class FakeRecognitionTransport(
        private val response: RemoteDataResult<KugouHttpResponse>,
    ) : KugouRecognitionTransport {
        val requests = mutableListOf<okhttp3.Request>()

        override suspend fun execute(request: okhttp3.Request): RemoteDataResult<KugouHttpResponse> {
            requests += request
            return response
        }
    }

    private fun okhttp3.Request.bodyBytes(): ByteArray = Buffer().also { buffer ->
        requireNotNull(body).writeTo(buffer)
    }.readByteArray()

    private fun recognitionCoreSource(fileName: String): String = File("src/main/java")
        .walkTopDown()
        .single { it.isFile && it.name == fileName }
        .readText()

    @Suppress("unused")
    private fun referenceSignature(parameters: Map<String, String>, body: ByteArray): String {
        val appKey = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val canonical = parameters.entries.sortedBy { it.key }.joinToString("") { "${it.key}=${it.value}" }
        return MessageDigest.getInstance("MD5").run {
            update(appKey.toByteArray())
            update(canonical.toByteArray())
            update(body)
            update(appKey.toByteArray())
            digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
