package com.wenking.samoyedmusic.feature.recognition

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.KugouRoutingPolicy
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionCandidate
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionProtocol
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionTransport
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteResult
import com.wenking.samoyedmusic.playback.isEligibleForCurrentStandardResolver
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

        val request = protocol.createRequest(fpid = "1700000000123", canonicalPcm = body)

        assertEquals("POST", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals(443, request.url.port)
        assertEquals("/fingerprint.service/v1/music_trackid_mulit", request.url.encodedPath)
        assertEquals(
            setOf(
                "fpid",
                "area_code",
                "include_unpublish",
                "useid",
                "multi_result",
                "appid",
                "dfid",
                "mid",
                "uuid",
                "clientver",
                "clienttime",
                "signature",
            ),
            request.url.queryParameterNames,
        )
        assertEquals("1700000000123", request.url.queryParameter("fpid"))
        assertEquals("1", request.url.queryParameter("area_code"))
        assertEquals("1", request.url.queryParameter("include_unpublish"))
        assertEquals("0", request.url.queryParameter("useid"))
        assertEquals("1", request.url.queryParameter("multi_result"))
        assertNull(request.url.queryParameter("userid"))
        assertEquals("1005", request.url.queryParameter("appid"))
        assertEquals("20489", request.url.queryParameter("clientver"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("mid-1", request.url.queryParameter("mid"))
        assertEquals("uuid-1", request.url.queryParameter("uuid"))
        assertEquals("1700000000", request.url.queryParameter("clienttime"))
        val signedParameters = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { checkNotNull(request.url.queryParameter(it)) }
        assertEquals(
            KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.sign(signedParameters, body),
            request.url.queryParameter("signature"),
        )
        assertEquals("application/octet-stream", request.body?.contentType().toString())
        assertTrue(request.bodyBytes().contentEquals(body))
        assertNull(request.url.queryParameter("token"))
        assertNull(request.header("x-router"))

        val changed = protocol.createRequest("1700000000123", body.copyOf().also { it[3] = 3 })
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
    fun repository_capturesExactly12Seconds_thenMakesOneRequest_withOneFpid_andClearsBuffer() = runTest {
        val source = FakeAudioSource(slices = 15)
        val remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 1_700_000_000_123L },
        )

        val result = repository.recognize()

        assertEquals(RecognitionResult.NoMatch, result)
        assertEquals(listOf(192_000), remote.pcmLengths)
        assertEquals(listOf("1700000000123"), remote.fpids)
        assertEquals(0, repository.retainedPcmByteCount)
        assertTrue(repository.lastSessionBufferCleared)
        assertTrue(source.session.closed)
    }

    @Test
    fun productionClosure_requiresTypedRecognition_fixedStandard_pauseLifecycle_andQualifiedQueueHandoff() {
        val capabilitySource = File(
            "src/main/java/com/wenking/samoyedmusic/data/remote/kugou/KugouCapabilityRouting.kt",
        ).readText()
        val screenSource = File(
            "src/main/java/com/wenking/samoyedmusic/feature/discover/RecognitionScreen.kt",
        ).readText()
        val navHostSource = File(
            "src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt",
        ).readText()

        assertTrue(capabilitySource.contains("RECOGNIZE_AUDIO"))
        assertTrue(screenSource.contains("onPauseCanonicalAudio"))
        assertTrue(screenSource.contains("Lifecycle.Event.ON_STOP"))
        val recognitionBlock = navHostSource.substringAfter("composable(AppDestination.Recognition.route)")
            .substringBefore("composable(AppDestination.Library.route)")
        assertTrue(recognitionBlock.contains("onPlayerPlayQueueEntries"))
        assertFalse(recognitionBlock.contains("onPlayerPlayQueue(listOf(match.song), 0)"))
    }

    @Test
    fun repository_distinguishesNoMatch_network_provider_andTimeout() = runTest {
        suspend fun run(remoteResult: RecognitionRemoteResult): RecognitionResult = RecognitionRepository(
            audioSource = FakeAudioSource(slices = 12),
            operationPort = operationPort(RecordingRemote { _, _ -> remoteResult }),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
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
            operationPort = operationPort(RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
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

        val match = mapper.map(candidate, standardBinding())
        val song = match?.song

        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "987654")
        assertEquals(ref.canonicalId(), song?.id)
        assertEquals("HASH128", song?.hash)
        assertEquals("Song", song?.title)
        assertEquals("Artist", song?.artist)
        assertEquals("Album", song?.album)
        assertEquals(123_456L, song?.durationMs)
        assertEquals(PlaybackAccess.Unresolved, song?.playbackAccess)
        assertFalse(song?.id.orEmpty().contains("track-must-not-be-canonical"))
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), match?.remoteBinding?.provenance)
        assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, match?.remoteBinding?.nativeIdentity?.role)
        assertEquals("987654", match?.remoteBinding?.nativeIdentity?.value)
        assertEquals(match?.remoteBinding, match?.toPlaybackQueueEntry()?.remoteBinding)
        assertTrue(match?.toPlaybackQueueEntry()?.isEligibleForCurrentStandardResolver() == true)
        assertNull(mapper.map(candidate.copy(mixSongId = null), standardBinding()))
    }

    @Test
    fun idleLifecycleCancellation_doesNotFabricateCancelledState() = runTest {
        val repository = RecognitionRepository(
            audioSource = FakeAudioSource(slices = 12),
            operationPort = operationPort(RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )
        val owner = RecognitionStateOwner(repository, backgroundScope)

        assertFalse(owner.cancelActive())
        assertEquals(RecognitionState.Idle, owner.state)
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
            audioSource = FakeAudioSource(slices = 12),
            operationPort = operationPort(
                RecordingRemote { _, _ -> RecognitionRemoteResult.Matched(listOf(candidate)) },
            ),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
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
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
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
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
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

    @Test
    fun inFlightAttemptKeepsCapturedRequestedBackend_whenPreferenceChanges_andLaterAttemptCapturesNewValue() = runTest {
        val source = FakeAudioSource(slices = 24)
        val firstRequestStarted = CompletableDeferred<Unit>()
        val releaseFirstRequest = CompletableDeferred<Unit>()
        val secondRequestStarted = CompletableDeferred<Unit>()
        var requestCount = 0
        val candidate = KugouRecognitionCandidate(
            mixSongId = "route-capture",
            trackId = "not-canonical",
            songName = "Captured",
            singerName = "Artist",
            albumName = null,
            artworkUrl = null,
            hash128 = "HASH",
            hash192 = null,
            hash320 = null,
            duration128Ms = null,
        )
        val remote = RecordingRemote { _, _ ->
            requestCount += 1
            if (requestCount == 1) {
                firstRequestStarted.complete(Unit)
                releaseFirstRequest.await()
            } else {
                secondRequestStarted.complete(Unit)
            }
            RecognitionRemoteResult.Matched(listOf(candidate))
        }
        val capturedRequests = mutableListOf<KugouBackend>()
        val port = RecognitionOperationPort { requestedBackend ->
            capturedRequests += requestedBackend
            RecognitionOperationBinding.Ready(
                routeBinding = standardBinding(requestedBackend),
                remote = remote,
            )
        }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = port,
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )
        val owner = RecognitionStateOwner(repository, backgroundScope)
        var preference = KugouBackend.LITE

        owner.start(preference)
        firstRequestStarted.await()
        preference = KugouBackend.STANDARD
        assertEquals(listOf(KugouBackend.LITE), capturedRequests)

        releaseFirstRequest.complete(Unit)
        yield()
        val firstMatch = (owner.state as RecognitionState.Matched).matches.single()
        assertEquals(KugouBackend.LITE, firstMatch.routeBinding.requestedBackend)
        assertEquals(KugouBackend.STANDARD, firstMatch.routeBinding.actualBackend)

        owner.reset()
        owner.start(preference)
        secondRequestStarted.await()
        yield()

        assertEquals(listOf(KugouBackend.LITE, KugouBackend.STANDARD), capturedRequests)
        val secondMatch = (owner.state as RecognitionState.Matched).matches.single()
        assertEquals(KugouBackend.STANDARD, secondMatch.routeBinding.requestedBackend)
        assertEquals(KugouBackend.STANDARD, secondMatch.routeBinding.actualBackend)
    }

    @Test
    fun androidCapture_contractUsesNonBlockingReads() {
        val source = recognitionCoreSource("RecognitionAudioSource.kt")
        assertTrue(source.contains("AudioRecord.READ_NON_BLOCKING"))
        assertFalse(source.contains("AudioRecord.READ_BLOCKING"))
    }

    @Test
    fun androidCapture_readPumpPollsZeroBytes_cancelsCooperatively_assemblesOneSecond_andFailsClosed() = runTest {
        val expected = ByteArray(RECOGNITION_CANONICAL_BYTES_PER_SECOND) { (it % 113).toByte() }
        var sourceOffset = 0
        var readCalls = 0
        var waits = 0
        val assembled = readCanonicalRecognitionSecond(
            captureRateHz = RECOGNITION_SAMPLE_RATE_HZ,
            isClosed = { false },
            readPrimitive = RecognitionAudioReadPrimitive { buffer, offset, byteCount ->
                readCalls += 1
                if (readCalls <= 2) {
                    0
                } else {
                    val count = minOf(1_024, byteCount, expected.size - sourceOffset)
                    expected.copyInto(buffer, offset, sourceOffset, sourceOffset + count)
                    sourceOffset += count
                    count
                }
            },
            waitForMoreData = {
                waits += 1
                yield()
            },
        )
        assertTrue(assembled is RecognitionAudioSource.ReadResult.Data)
        assertTrue((assembled as RecognitionAudioSource.ReadResult.Data).pcm.contentEquals(expected))
        assertEquals(2, waits)

        val error = readCanonicalRecognitionSecond(
            captureRateHz = RECOGNITION_SAMPLE_RATE_HZ,
            isClosed = { false },
            readPrimitive = RecognitionAudioReadPrimitive { _, _, _ -> -3 },
            waitForMoreData = {},
        )
        assertEquals(RecognitionAudioSource.ReadResult.AudioUnavailable, error)

        val waiting = CompletableDeferred<Unit>()
        var cancellationReads = 0
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            readCanonicalRecognitionSecond(
                captureRateHz = RECOGNITION_SAMPLE_RATE_HZ,
                isClosed = { false },
                readPrimitive = RecognitionAudioReadPrimitive { _, _, _ ->
                    cancellationReads += 1
                    0
                },
                waitForMoreData = {
                    waiting.complete(Unit)
                    awaitCancellation()
                },
            )
        }
        waiting.await()
        cancelled.cancel()
        yield()
        assertTrue(cancelled.isCancelled)
        assertEquals(1, cancellationReads)
    }

    @Test
    fun remoteParser_rejectsMalformedEnvelopeAndAuthorityBearingIdentity() = runTest {
        suspend fun parse(body: String): RecognitionRemoteResult {
            val transport = FakeRecognitionTransport(RemoteDataResult.Success(KugouHttpResponse(200, body)))
            return KugouRecognitionRemoteDataSource(
                protocol = KugouRecognitionProtocol(
                    context = KugouAnonymousContext(mid = "mid-1", uuid = "uuid-1", dfid = "-", userId = "0"),
                    clockSeconds = { 1_700_000_000L },
                ),
                transport = transport,
            ).recognize("fpid", byteArrayOf(1))
        }

        listOf(
            """{"status":1,"error_code":0,"data":{}}""",
            """{"status":"1","error_code":"0","data":[]}""",
        ).forEach { body ->
            assertEquals(RecognitionRemoteResult.NoMatch, parse(body))
        }

        listOf(
            """{"status":true,"error_code":0,"data":{}}""",
            """{"status":"garbage","error_code":0,"data":{}}""",
            """{"error_code":0,"data":{}}""",
            """{"status":null,"error_code":0,"data":{}}""",
            """{"status":1.5,"error_code":0,"data":{}}""",
            """{"status":1,"error_code":true,"data":{}}""",
            """{"status":1,"error_code":"garbage","data":{}}""",
            """{"status":1,"data":{}}""",
            """{"status":1,"error_code":null,"data":{}}""",
            """{"status":1,"error_code":0.5,"data":{}}""",
            """{"status":999999999999999999999,"error_code":0,"data":{}}""",
            """{"status":{},"error_code":0,"data":{}}""",
            """{"status":[],"error_code":0,"data":{}}""",
            """{"status":1,"error_code":999999999999999999999,"data":{}}""",
            """{"status":1,"error_code":{},"data":{}}""",
            """{"status":1,"error_code":[],"data":{}}""",
            """{"status":1,"error_code":0,"data":true}""",
            """{"status":1,"error_code":0,"data":{"unexpected":1}}""",
        ).forEach { body ->
            assertTrue(body, parse(body) is RecognitionRemoteResult.ProviderFailure)
        }

        val numericId = parse(
            """{"status":1,"error_code":0,"data":[{"mixsongid":123,"songname":"Song","timelength_128":456}]}""",
        ) as RecognitionRemoteResult.Matched
        assertEquals("123", numericId.candidates.single().mixSongId)
        assertEquals(456L, numericId.candidates.single().duration128Ms)

        val stringId = parse(
            """{"status":1,"error_code":0,"data":[{"mixsongid":"00123","songname":"Song","timelength_128":"789"}]}""",
        ) as RecognitionRemoteResult.Matched
        assertEquals("123", stringId.candidates.single().mixSongId)
        assertEquals(789L, stringId.candidates.single().duration128Ms)

        listOf(
            "true",
            "\"garbage\"",
            "\"\"",
            "-1",
            "12.5",
            "{}",
            "[]",
        ).forEach { malformedId ->
            val body = """{"status":1,"error_code":0,"data":[{"mixsongid":$malformedId,"songname":"Song"}]}"""
            assertTrue(body, parse(body) is RecognitionRemoteResult.ProviderFailure)
        }

        listOf("true", "12.5", "\"garbage\"", "-1", "\"999999999999999999999999999999\"").forEach { duration ->
            val body = """{"status":1,"error_code":0,"data":[{"mixsongid":"123","songname":"Song","timelength_128":$duration}]}"""
            val matched = parse(body) as RecognitionRemoteResult.Matched
            assertNull(matched.candidates.single().duration128Ms)
        }

        val displayTypes = parse(
            """{"status":1,"error_code":0,"data":[{"mixsongid":"123","songname":true,"singername":{},"union_cover":[]}]}""",
        ) as RecognitionRemoteResult.Matched
        assertNull(displayTypes.candidates.single().songName)
        assertNull(displayTypes.candidates.single().singerName)
        assertNull(displayTypes.candidates.single().artworkUrl)
    }

    @Test
    fun repository_earlyEndIsLocalAudioUnavailable_withoutProviderCall() = runTest {
        val source = FakeAudioSource(slices = 3)
        val remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )

        assertEquals(RecognitionResult.AudioUnavailable, repository.recognize())
        assertTrue(remote.pcmLengths.isEmpty())
    }

    @Test
    fun repository_cancellationAfterFinalSliceFencesRemoteInvocation() = runTest {
        val source = FakeAudioSource(
            slices = 12,
            onSlice = { index ->
                if (index == 12) currentCoroutineContext()[Job]?.cancel()
            },
        )
        val remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )

        repository.recognize()
        assertTrue(remote.pcmLengths.isEmpty())
    }

    @Test
    fun repository_cancellationAfterFinalSliceClearsReturnedPcm() = runTest {
        val source = FakeAudioSource(
            slices = 12,
            onSlice = { index ->
                if (index == 12) currentCoroutineContext()[Job]?.cancel()
            },
        )
        val remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )

        assertEquals(RecognitionResult.Cancelled, repository.recognize())
        assertTrue(remote.pcmLengths.isEmpty())
        assertTrue(source.session.closed)
        assertEquals(0, repository.retainedPcmByteCount)
        assertTrue(repository.lastSessionBufferCleared)
        assertEquals(12, source.session.returnedSlices.size)
        val finalSlice = source.session.returnedSlices.last()
        assertTrue(
            "Returned final PCM still has ${finalSlice.count { it != 0.toByte() }} nonzero bytes",
            finalSlice.all { it == 0.toByte() },
        )
    }

    @Test
    fun repository_validSlicesAreCopiedBeforeReturnedPcmIsCleared() = runTest {
        val source = FakeAudioSource(slices = 12)
        var requestBody: ByteArray? = null
        val remote = RecordingRemote { _, pcm ->
            requestBody = pcm
            assertEquals(192_000, pcm.size)
            repeat(12) { index ->
                assertTrue(
                    "Canonical slice ${index + 1} was not copied before cleanup",
                    (index * 16_000 until (index + 1) * 16_000).all {
                        pcm[it] == (index + 1).toByte()
                    },
                )
            }
            assertTrue(source.session.returnedSlices.all { slice -> slice.all { it == 0.toByte() } })
            RecognitionRemoteResult.NoMatch
        }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )

        assertEquals(RecognitionResult.NoMatch, repository.recognize())
        assertEquals(listOf(192_000), remote.pcmLengths)
        assertEquals(12, source.session.returnedSlices.size)
        assertTrue(checkNotNull(requestBody).all { it == 0.toByte() })
        assertTrue(source.session.closed)
        assertEquals(0, repository.retainedPcmByteCount)
        assertTrue(repository.lastSessionBufferCleared)
    }

    @Test
    fun repository_wrongSizedReturnedPcmIsClearedOnAudioUnavailable() = runTest {
        val malformedPcm = ByteArray(15_999) { 7 }
        var closed = false
        val session = object : RecognitionAudioSource.Session {
            override suspend fun readCanonicalSecond(): RecognitionAudioSource.ReadResult =
                RecognitionAudioSource.ReadResult.Data(malformedPcm)

            override fun cancel() = Unit
            override fun close() { closed = true }
        }
        val source = object : RecognitionAudioSource {
            override suspend fun open(): RecognitionAudioSource.OpenResult =
                RecognitionAudioSource.OpenResult.Ready(session)
        }
        val remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )

        assertEquals(RecognitionResult.AudioUnavailable, repository.recognize())
        assertTrue(malformedPcm.all { it == 0.toByte() })
        assertTrue(remote.pcmLengths.isEmpty())
        assertTrue(closed)
        assertEquals(0, repository.retainedPcmByteCount)
        assertTrue(repository.lastSessionBufferCleared)
    }

    @Test
    fun repository_cancellationAfterEarlierSliceClearsReturnedPcm() = runTest {
        val source = FakeAudioSource(
            slices = 12,
            onSlice = { index ->
                if (index == 3) currentCoroutineContext()[Job]?.cancel()
            },
        )
        val remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )

        assertEquals(RecognitionResult.Cancelled, repository.recognize())
        assertEquals(3, source.session.returnedSlices.size)
        assertTrue(source.session.returnedSlices.all { slice -> slice.all { it == 0.toByte() } })
        assertTrue(remote.pcmLengths.isEmpty())
        assertTrue(source.session.closed)
        assertEquals(0, repository.retainedPcmByteCount)
        assertTrue(repository.lastSessionBufferCleared)
    }

    @Test
    fun repository_invalidFpidClockFailsClosed_withoutOpeningMicrophoneOrProvider() = runTest {
        var opens = 0
        val source = object : RecognitionAudioSource {
            override suspend fun open(): RecognitionAudioSource.OpenResult {
                opens += 1
                return RecognitionAudioSource.OpenResult.AudioUnavailable
            }
        }
        val remote = RecordingRemote { _, _ -> RecognitionRemoteResult.NoMatch }

        suspend fun run(clock: () -> Long): RecognitionResult = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = clock,
        ).recognize()

        assertTrue(run { -1L } is RecognitionResult.ProviderFailure)
        assertTrue(run { throw IllegalStateException("clock") } is RecognitionResult.ProviderFailure)
        assertEquals(0, opens)
        assertTrue(remote.pcmLengths.isEmpty())
    }

    @Test
    fun repository_oldAttemptFinalizerCannotEraseNewAttemptOwnership() = runTest {
        val secondHalfReached = CompletableDeferred<Unit>()
        val releaseSecondHalf = CompletableDeferred<Unit>()
        val sessions = listOf(
            FakeSession(12, 0L),
            FakeSession(12, 0L) { index ->
                if (index == 6) {
                    secondHalfReached.complete(Unit)
                    releaseSecondHalf.await()
                }
            },
        )
        var openIndex = 0
        val source = object : RecognitionAudioSource {
            override suspend fun open(): RecognitionAudioSource.OpenResult =
                RecognitionAudioSource.OpenResult.Ready(sessions[openIndex++])
        }
        var remoteCalls = 0
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val remote = RecordingRemote { _, _ ->
            remoteCalls += 1
            if (remoteCalls == 1) firstStarted.complete(Unit) else secondStarted.complete(Unit)
            awaitCancellation()
        }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )

        val first = launch { repository.recognize() }
        firstStarted.await()
        repository.cancel()
        val second = launch(start = CoroutineStart.UNDISPATCHED) { repository.recognize() }
        secondHalfReached.await()
        yield()
        assertTrue(first.isCompleted)

        releaseSecondHalf.complete(Unit)
        secondStarted.await()
        assertEquals(192_000, remote.pcmLengths.last())

        repository.cancel()
        yield()

        assertTrue(sessions[1].cancelled)
        assertTrue(second.isCancelled)
        first.cancel()
        second.cancel()
    }

    @Test
    fun repository_lateOldSessionCannotInstallOverNewAttempt() = runTest {
        val firstOpenStarted = CompletableDeferred<Unit>()
        val releaseFirstOpen = CompletableDeferred<Unit>()
        val secondRemoteStarted = CompletableDeferred<Unit>()
        val staleSession = FakeSession(12, 0L)
        val currentSession = FakeSession(12, 0L)
        var opens = 0
        val source = object : RecognitionAudioSource {
            override suspend fun open(): RecognitionAudioSource.OpenResult {
                opens += 1
                return if (opens == 1) {
                    firstOpenStarted.complete(Unit)
                    withContext(NonCancellable) { releaseFirstOpen.await() }
                    RecognitionAudioSource.OpenResult.Ready(staleSession)
                } else {
                    RecognitionAudioSource.OpenResult.Ready(currentSession)
                }
            }
        }
        val remote = RecordingRemote { _, _ ->
            secondRemoteStarted.complete(Unit)
            awaitCancellation()
        }
        val repository = RecognitionRepository(
            audioSource = source,
            operationPort = operationPort(remote),
            mapper = RecognitionCanonicalMapper(),
            fpidClockMillis = { 42L },
        )

        val first = launch { repository.recognize() }
        firstOpenStarted.await()
        val second = launch(start = CoroutineStart.UNDISPATCHED) { repository.recognize() }
        secondRemoteStarted.await()
        releaseFirstOpen.complete(Unit)
        yield()

        assertTrue(staleSession.cancelled)
        repository.cancel()
        yield()
        assertTrue(currentSession.cancelled)
        assertTrue(second.isCancelled)
        first.cancel()
        second.cancel()
    }

    @Test
    fun resolvedMatch_rejectsSongIdentityThatDiffersFromNativeMixSongId() {
        val candidate = KugouRecognitionCandidate(
            mixSongId = "123",
            trackId = null,
            songName = "Song",
            singerName = "Artist",
            albumName = null,
            artworkUrl = null,
            hash128 = null,
            hash192 = null,
            hash320 = null,
            duration128Ms = null,
        )
        val match = checkNotNull(RecognitionCanonicalMapper().map(candidate, standardBinding()))
        val invalid = runCatching {
            match.copy(
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "999"),
                ),
            )
        }
        assertTrue(invalid.isFailure)
    }

    private class FakeAudioSource(
        private val slices: Int,
        private val perSliceDelayMillis: Long = 0L,
        private val onSlice: suspend (Int) -> Unit = {},
    ) : RecognitionAudioSource {
        val session = FakeSession(slices, perSliceDelayMillis, onSlice)
        override suspend fun open(): RecognitionAudioSource.OpenResult = RecognitionAudioSource.OpenResult.Ready(session)
    }

    private class FakeSession(
        private val slices: Int,
        private val perSliceDelayMillis: Long,
        private val onSlice: suspend (Int) -> Unit = {},
    ) : RecognitionAudioSource.Session {
        private var index = 0
        var cancelled = false
        var closed = false
        val returnedSlices = mutableListOf<ByteArray>()

        override suspend fun readCanonicalSecond(): RecognitionAudioSource.ReadResult {
            if (perSliceDelayMillis > 0) delay(perSliceDelayMillis)
            if (cancelled || index >= slices) return RecognitionAudioSource.ReadResult.End
            index += 1
            onSlice(index)
            val pcm = ByteArray(RECOGNITION_CANONICAL_BYTES_PER_SECOND) { index.toByte() }
            returnedSlices += pcm
            return RecognitionAudioSource.ReadResult.Data(pcm)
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

    private fun operationPort(remote: RecognitionRemoteDataSource): RecognitionOperationPort =
        RecognitionOperationPort { requestedBackend ->
            RecognitionOperationBinding.Ready(
                routeBinding = standardBinding(requestedBackend),
                remote = remote,
            )
        }

    private fun standardBinding(
        requestedBackend: KugouBackend = KugouBackend.STANDARD,
    ): KugouOperationRouteBinding = KugouOperationRouteBinding(
        capability = KugouCapability.RECOGNIZE_AUDIO,
        requestedBackend = requestedBackend,
        actualBackend = KugouBackend.STANDARD,
        profileId = KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.id,
        routingPolicy = KugouRoutingPolicy.FixedBackend(KugouBackend.STANDARD),
    )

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
